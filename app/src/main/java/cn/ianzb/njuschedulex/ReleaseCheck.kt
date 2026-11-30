// SPDX-License-Identifier: AGPL-3.0-only
package cn.ianzb.njuschedulex

import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal object ReleaseCheck {
    val configured get() = BuildConfig.RELEASE_REPOSITORY.isNotBlank()

    suspend fun latest(): String? = withContext(Dispatchers.IO) {
        val repository = BuildConfig.RELEASE_REPOSITORY
        val connection = (URL("https://api.github.com/repos/$repository/releases/latest").openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 8_000
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        try {
            check(connection.responseCode == HttpURLConnection.HTTP_OK)
            val tag = JSONObject(connection.inputStream.bufferedReader().use { it.readText() }).getString("tag_name")
            val remote = versionNumbers(tag)
            val installed = versionNumbers(BuildConfig.VERSION_NAME)
            check(remote != null && installed != null)
            tag.takeIf { remote.zip(installed).firstOrNull { (a, b) -> a != b }?.let { (a, b) -> a > b } == true }
        } finally {
            connection.disconnect()
        }
    }

    private fun versionNumbers(tag: String) = Regex("^v?(\\d+)\\.(\\d+)\\.(\\d+)$", RegexOption.IGNORE_CASE)
        .matchEntire(tag)?.groupValues?.drop(1)?.map { it.toLong() }
}
