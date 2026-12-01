// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import android.content.res.Configuration
import android.content.res.Resources
import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ScheduleLocalizationTest {
    @Test fun signingOutInvalidatesInFlightCampusSyncAndRequiresSchoolPage() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val fixture = "campus-session-test-${UUID.randomUUID()}"
        val isolated = object : ContextWrapper(app) {
            override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(fixture, mode)
            override fun getNoBackupFilesDir() = java.io.File(app.cacheDir, fixture)
        }
        try {
            val inFlight = MobileSchoolSession(isolated)
            inFlight.requireCurrent()
            MobileSchoolSession(isolated).signOut()
            assertThrows(SchoolSessionExpired::class.java) { inFlight.requireCurrent(allowNewSignIn = true) }
            inFlight.invalidate()
            val next = MobileSchoolSession(isolated)
            assertThrows(SchoolSessionExpired::class.java) { next.requireCurrent() }
            next.requireCurrent(allowNewSignIn = true)
        } finally {
            app.deleteSharedPreferences(fixture)
        }
    }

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
        val supplies = CourseField(SuppliesField, "需要携带物品", true)
        assertEquals("Items", supplies.displayName(english))
        assertEquals("物品", supplies.displayName(chinese))
        assertEquals("Items", supplies.copy(name = "携带物品").displayName(english))
        assertEquals("My equipment", CourseField("user-equipment", "My equipment", true).displayName(english))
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
