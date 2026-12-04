// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import org.json.JSONObject
import org.json.JSONArray
import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ReleaseCheckTest {
    private val repository = "Ianzb/NJUScheduleX_Android"

    @Test
    fun detectsNewerReleaseAndUsesItsApkAsset() {
        val apk = apkUrl("0.2.0")
        val update = ReleaseCheck.findUpdate(release("0.2.0", apk), "0.1.0", repository)
        assertEquals(ReleaseCheck.Release("0.2.0", ReleaseCheck.Apk(URI(apk), 123L, "a".repeat(64)), "Release notes"), update)
    }

    @Test
    fun showsNotesWhenReleaseHasNoDownloadableApk() {
        val metadata = release("0.2.0").put("assets", JSONArray())
        assertEquals(ReleaseCheck.Release("0.2.0", null, "Release notes"),
            ReleaseCheck.findUpdate(metadata, "0.1.0", repository))
    }

    @Test
    fun comparesVersionNumbersAndAcceptsVPrefix() {
        val release = release("v0.10.0")

        assertEquals("v0.10.0", ReleaseCheck.findUpdate(release, "0.9.9", repository)?.tag)
        assertNull(ReleaseCheck.findUpdate(release, "0.10.0", repository))
        assertNull(ReleaseCheck.findUpdate(release, "1.0.0", repository))
    }

    @Test
    fun rejectsInvalidReleaseMetadata() {
        assertThrows(IllegalStateException::class.java) {
            ReleaseCheck.findUpdate(release("invalid"), "0.1.0", repository)
        }
        assertThrows(IllegalStateException::class.java) {
            ReleaseCheck.findUpdate(release("0.2.0", "https://example.com/release.apk"), "0.1.0", repository)
        }
        assertThrows(IllegalStateException::class.java) {
            ReleaseCheck.findUpdate(release("0.2.0", apkUrl("0.2.0").replace("Ianzb", "Other")), "0.1.0", repository)
        }
    }

    private fun release(
        tag: String,
        apk: String = apkUrl(tag),
    ) = JSONObject().put("tag_name", tag).put("body", "Release notes").put("assets", JSONArray().put(JSONObject()
        .put("name", "NJUScheduleX_$tag.apk").put("state", "uploaded")
        .put("browser_download_url", apk).put("size", 123L).put("digest", "sha256:" + "a".repeat(64))))

    private fun apkUrl(tag: String) =
        "https://github.com/$repository/releases/download/$tag/NJUScheduleX_$tag.apk"
}
