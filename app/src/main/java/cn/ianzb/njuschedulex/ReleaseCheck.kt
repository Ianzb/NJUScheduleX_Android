// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal object ReleaseCheck {
    data class Release(val tag: String, val apk: Apk?, val notes: String)
    data class Apk(val url: URI, val size: Long, val sha256: String?)
    private const val maxApkSize = 100L * 1024 * 1024
    private val downloadHosts = setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")
    private val versionPattern = Regex("^v?(\\d+)\\.(\\d+)\\.(\\d+)$", RegexOption.IGNORE_CASE)
    private val sha256Pattern = Regex("sha256:[0-9a-fA-F]{64}")

    val configured get() = BuildConfig.RELEASE_REPOSITORY.isNotBlank()

    suspend fun latest(): Release? = withContext(Dispatchers.IO) {
        val repository = BuildConfig.RELEASE_REPOSITORY
        val connection = (URL("https://api.github.com/repos/$repository/releases/latest").openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 8_000
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "NJUScheduleX/${BuildConfig.VERSION_NAME}")
        }
        try {
            check(connection.responseCode == HttpURLConnection.HTTP_OK)
            val response = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            findUpdate(response, BuildConfig.VERSION_NAME, repository)
        } finally {
            connection.disconnect()
        }
    }

    internal fun findUpdate(
        response: JSONObject, installedVersion: String, repository: String,
    ): Release? {
        val tag = response.getString("tag_name")
        val remote = checkNotNull(versionNumbers(tag))
        val installed = checkNotNull(versionNumbers(installedVersion))
        val difference = remote.zip(installed).firstOrNull { (a, b) -> a != b }
        if (difference == null || difference.first < difference.second) return null

        val assets = response.optJSONArray("assets")
        val names = setOf("NJUScheduleX_$tag.apk", "NJUScheduleX_${tag.removePrefix("v")}.apk")
        val asset = (0 until (assets?.length() ?: 0)).mapNotNull { assets?.optJSONObject(it) }
            .filter { it.optString("name") in names && it.optString("state") == "uploaded" }.let { matches ->
                check(matches.size <= 1)
                matches.singleOrNull()
            }
        val notes = if (response.isNull("body")) "" else response.optString("body")
        return Release(tag, asset?.let { parseApk(it, tag, repository) }, notes)
    }

    private fun parseApk(asset: JSONObject, tag: String, repository: String): Apk {
        val url = URI(asset.getString("browser_download_url"))
        check(isDownloadUrl(url) && url.host.equals("github.com", ignoreCase = true) &&
            url.path == "/$repository/releases/download/$tag/${asset.getString("name")}" &&
            url.query == null)
        val size = asset.getLong("size")
        check(size in 1..maxApkSize)
        val digest = asset.optString("digest").takeUnless { it.isBlank() || it == "null" }
        check(digest == null || digest.matches(sha256Pattern))
        return Apk(url, size, digest?.substringAfter(':'))
    }

    fun cachedApk(context: Context) = File(context.cacheDir, "updates/update.apk")

    suspend fun download(context: Context, release: Release, onProgress: (Int) -> Unit) = withContext(Dispatchers.IO) {
        val apk = checkNotNull(release.apk)
        val target = cachedApk(context)
        val directory = checkNotNull(target.parentFile)
        check(directory.isDirectory || directory.mkdirs())
        val temporary = File.createTempFile("download-", ".apk", directory)
        try {
            val connection = downloadConnection(apk.url)
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L
                var progress = -1
                connection.inputStream.use { input ->
                    temporary.outputStream().buffered().use { output ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            downloaded += count
                            check(downloaded <= apk.size)
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                            val percent = (downloaded * 100 / apk.size).toInt()
                            if (percent != progress) {
                                progress = percent
                                withContext(Dispatchers.Main) { onProgress(percent) }
                            }
                        }
                    }
                }
                check(downloaded == apk.size)
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                check(apk.sha256 == null || actual.equals(apk.sha256, ignoreCase = true))
            } finally {
                connection.disconnect()
            }
            val archive = checkNotNull(context.packageManager.getPackageArchiveInfo(temporary.path, 0))
            val installed = context.packageManager.getPackageInfo(context.packageName, 0)
            check(archive.packageName == installed.packageName && archive.longVersionCode > installed.longVersionCode &&
                versionNumbers(archive.versionName.orEmpty()) == versionNumbers(release.tag))
            java.nio.file.Files.move(temporary.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        } finally {
            temporary.delete()
        }
        Unit
    }

    private fun isDownloadUrl(url: URI): Boolean = url.scheme == "https" &&
        url.host?.lowercase(Locale.ROOT) in downloadHosts && url.userInfo == null && url.port == -1 &&
        url.fragment == null

    private fun downloadConnection(initial: URI): HttpURLConnection {
        var url = initial
        repeat(5) {
            check(isDownloadUrl(url))
            val connection = (url.toURL().openConnection() as HttpURLConnection).apply {
                connectTimeout = 12_000
                readTimeout = 20_000
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/octet-stream")
                setRequestProperty("User-Agent", "NJUScheduleX/${BuildConfig.VERSION_NAME}")
            }
            try {
                when (connection.responseCode) {
                    HttpURLConnection.HTTP_OK -> return connection
                    301, 302, 303, 307, 308 -> url = url.resolve(checkNotNull(connection.getHeaderField("Location")))
                    else -> error("APK download failed")
                }
            } catch (failure: Exception) {
                connection.disconnect()
                throw failure
            }
            connection.disconnect()
        }
        error("Too many APK redirects")
    }

    private fun versionNumbers(tag: String) = versionPattern
        .matchEntire(tag)?.groupValues?.drop(1)?.map { it.toLong() }
}
