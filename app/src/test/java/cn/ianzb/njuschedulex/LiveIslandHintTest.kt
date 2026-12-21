package cn.ianzb.njuschedulex

import java.time.Instant
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class LiveIslandHintTest {
    private fun appearance(statusLabel: String, locationLabel: String, locationValue: String) = LiveAppearance(
        title = "", detail = "", chip = "", publicText = "",
        island = mapOf(
            IslandField.StatusLabel to statusLabel,
            IslandField.LocationLabel to locationLabel,
            IslandField.LocationValue to locationValue,
        ),
        timer = LiveTimer(Instant.EPOCH, true), rightTimer = null, expandedTimer = null,
        icon = true, highlightLeft = false, highlightRight = false, extraSecondary = emptyList(),
        extraDetails = emptyList(), expandedIcon = ExpandedIslandIcon.None, courseAccentArgb = 0,
        expandedGlow = false, expandedGlowArgb = null, expandedQuietToggle = true,
    )

    @Test fun locationLineJoinsLabelAndValueForBaseInfoRow() {
        assertEquals("地点 · 逸夫楼", appearance("距离上课", "地点", "逸夫楼").islandLocationLine())
        assertEquals("Location · Room 101", appearance("Class begins in", "Location", "Room 101").islandLocationLine())
        assertEquals("上课地点 · 南京大学仙林校区计算机科学与技术楼一楼报告厅",
            appearance("距离上课", "上课地点", "南京大学仙林校区计算机科学与技术楼一楼报告厅").islandLocationLine())
        assertEquals("南京大学仙林校区计算机科学与技术楼一楼报告厅",
            appearance("", "", "南京大学仙林校区计算机科学与技术楼一楼报告厅").islandLocationLine())
        assertEquals("逸夫楼", appearance("距离上课", "", "逸夫楼").islandLocationLine())
        assertEquals("", appearance("距离上课", "地点", "").islandLocationLine())
        assertEquals("", appearance("距离上课", "", "").islandLocationLine())
        assertEquals("", appearance("", "地点", "").islandLocationLine())
    }

    @Test fun legacyTemplateKeepsCustomLocationLabelAcrossReadAndSave() {
        val legacy = JSONObject("""{"island":{"LocationLabel":"上课地点","LocationValue":"{location}"}}""")
        val template = LiveText.decode(legacy)
        assertEquals("上课地点", template.island[IslandField.LocationLabel])
        val options = AutomationOptions(liveTexts = mapOf(LivePhase.Before to template))
        val restored = AutomationOptions.decode(options.encode()).liveTexts.getValue(LivePhase.Before)
        assertEquals("上课地点", restored.island[IslandField.LocationLabel])
        assertEquals("{location}", restored.island[IslandField.LocationValue])
        assertEquals("", LiveText.decode(JSONObject("""{"island":{"LocationLabel":""}}""")).island[IslandField.LocationLabel])
    }
}
