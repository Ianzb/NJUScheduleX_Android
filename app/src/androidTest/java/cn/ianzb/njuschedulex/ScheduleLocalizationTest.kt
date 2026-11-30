// SPDX-License-Identifier: AGPL-3.0-only
package cn.ianzb.njuschedulex

import android.content.res.Configuration
import android.content.res.Resources
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ScheduleLocalizationTest {
    private fun resources(locale: Locale): Resources {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val configuration = Configuration(context.resources.configuration).apply { setLocale(locale) }
        return context.createConfigurationContext(configuration).resources
    }

    @Test fun englishAndChineseUseTheSameTimetableConcepts() {
        val english = resources(Locale.ENGLISH)
        val chinese = resources(Locale.SIMPLIFIED_CHINESE)
        val meeting = Meeting(day = 1, start = 2, end = 3, weeks = "1", place = "A-101")
        assertEquals("Monday", english.weekday(meeting.day))
        assertEquals("Periods 2–3", english.periodLabel(meeting))
        assertEquals("第 2–3 节", chinese.periodLabel(meeting))
        assertEquals("Week 2", english.getString(R.string.week_number, 2))
        assertEquals("第 2 周", chinese.getString(R.string.week_number, 2))
        assertEquals("1 day", english.getQuantityString(R.plurals.day_count, 1, 1))
        assertEquals("2 days", english.getQuantityString(R.plurals.day_count, 2, 2))
        val supplies = defaultCourseFields.first { it.id == SuppliesField }
        assertEquals("Items to bring", supplies.displayName(english))
        assertEquals("需要携带物品", supplies.displayName(chinese))
        assertEquals("My equipment", supplies.copy(name = "My equipment").displayName(english))
    }

    @Test fun previousSyncStatusAndLiveTemplatesStillWorkAfterSwitchingLanguage() {
        val english = resources(Locale.ENGLISH)
        val chinese = resources(Locale.SIMPLIFIED_CHINESE)
        val status = checkNotNull(SyncStatus.decode("已更新 2 门课程，另有 1 项待核对。"))
        assertEquals(status, SyncStatus.decode(status.encode()))
        assertEquals("Courses updated: 2. Changes to review: 1.", status.display(english))
        assertEquals("已更新 2 门课程，另有 1 项待核对。", status.display(chinese))

        val start = Instant.parse("2026-11-30T08:00:00Z")
        val course = CourseEntry(Course(tableId = 1, name = "Physics"), emptyList(), null)
        val slot = CourseSlot(course, Meeting(day = 1, start = 1, end = 1, weeks = "", place = "A-101"))
        val rule = RulePreset.Live.newRule(1)
        val event = RuleEvent(rule, slot, start, start.plusSeconds(3000), start.minusSeconds(600))
        assertEquals("Physics · 10 min",
            event.renderLiveText("{课名} · {倒计时}", start.minusSeconds(600), ZoneOffset.UTC, english))
        assertEquals("Physics · 10 分钟",
            event.renderLiveText("{course} · {countdown}", start.minusSeconds(600), ZoneOffset.UTC, chinese))
    }
}
