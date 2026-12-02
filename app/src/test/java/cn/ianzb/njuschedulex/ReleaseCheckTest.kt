// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ReleaseCheckTest {
    @Test
    fun detectsNewerReleaseAndUsesItsPage() {
        val page = "https://github.com/Ianzb/NJUScheduleX_Android/releases/tag/0.2.0"
        val update = ReleaseCheck.findUpdate(release("0.2.0", page), "0.1.0")

        assertEquals(ReleaseCheck.Release("0.2.0", page), update)
    }

    @Test
    fun comparesVersionNumbersAndAcceptsVPrefix() {
        val release = release("v0.10.0")

        assertEquals("v0.10.0", ReleaseCheck.findUpdate(release, "0.9.9")?.tag)
        assertNull(ReleaseCheck.findUpdate(release, "0.10.0"))
        assertNull(ReleaseCheck.findUpdate(release, "1.0.0"))
    }

    @Test
    fun rejectsInvalidReleaseMetadata() {
        assertThrows(IllegalStateException::class.java) {
            ReleaseCheck.findUpdate(release("invalid"), "0.1.0")
        }
        assertThrows(IllegalStateException::class.java) {
            ReleaseCheck.findUpdate(release("0.2.0", "https://example.com/releases/tag/0.2.0"), "0.1.0")
        }
    }

    private fun release(
        tag: String,
        page: String = "https://github.com/Ianzb/NJUScheduleX_Android/releases/tag/$tag",
    ) = JSONObject().put("tag_name", tag).put("html_url", page)
}
