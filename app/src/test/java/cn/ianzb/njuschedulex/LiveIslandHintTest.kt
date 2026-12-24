package cn.ianzb.njuschedulex

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class LiveIslandHintTest {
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
