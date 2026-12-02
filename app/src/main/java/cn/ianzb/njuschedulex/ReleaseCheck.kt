// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal object ReleaseCheck {
    data class Release(val tag: String, val pageUrl: String)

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
            findUpdate(response, BuildConfig.VERSION_NAME)
        } finally {
            connection.disconnect()
        }
    }

    internal fun findUpdate(response: JSONObject, installedVersion: String): Release? {
        val tag = response.getString("tag_name")
        val remote = checkNotNull(versionNumbers(tag))
        val installed = checkNotNull(versionNumbers(installedVersion))
        val difference = remote.zip(installed).firstOrNull { (a, b) -> a != b }
        if (difference == null || difference.first < difference.second) return null

        val page = URI(response.getString("html_url"))
        check(page.scheme == "https" && page.host.equals("github.com", ignoreCase = true) &&
            page.userInfo == null && page.port == -1 && page.path.endsWith("/releases/tag/$tag"))
        return Release(tag, page.toString())
    }

    private fun versionNumbers(tag: String) = Regex("^v?(\\d+)\\.(\\d+)\\.(\\d+)$", RegexOption.IGNORE_CASE)
        .matchEntire(tag)?.groupValues?.drop(1)?.map { it.toLong() }
}
