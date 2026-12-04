// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarImportTest {
    @Test
    fun importsWeeklyEventsWithExcludedDatesAndRetainsAllDayDetails() {
        val text = """
            BEGIN:VCALENDAR
            VERSION:2.0
            X-WR-CALNAME:Fall schedule
            BEGIN:VEVENT
            UID:weekly
            DTSTART;TZID=Asia/Shanghai:20260907T080000
            DTEND;TZID=Asia/Shanghai:20260907T085000
            RRULE:FREQ=WEEKLY;COUNT=3
            EXDATE;TZID=Asia/Shanghai:20260914T080000
            SUMMARY:Linear
             Algebra
            LOCATION:A\, 101
            END:VEVENT
            BEGIN:VEVENT
            UID:all-day
            DTSTART;VALUE=DATE:20260909
            DTEND;VALUE=DATE:20260911
            SUMMARY:Reading days
            DESCRIPTION:Read chapter 1\nThen review
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()
        val result = readCalendarFile(text, "Fallback", ZoneId.of("Asia/Shanghai"))
        val weekly = result.courses.first()
        val allDay = result.courses.last()
        assertEquals("Fall schedule", result.term)
        assertEquals("2026-09-07", result.firstMonday)
        assertEquals(3, result.totalWeeks)
        assertEquals(listOf("08:00-08:50"), result.periods)
        assertEquals("LinearAlgebra", weekly.course.name)
        assertEquals("1,3", weekly.meetings.single().weeks)
        assertEquals("A, 101", weekly.meetings.single().place)
        assertTrue(allDay.meetings.isEmpty())
        assertTrue(allDay.course.sourceNotes.contains("2026-09-09 – 2026-09-10"))
        assertTrue(allDay.course.sourceNotes.contains("Read chapter 1\nThen review"))
        assertEquals(0, result.warnings)
    }

    @Test
    fun keepsExactTimesWhenEventsOverlapOrHaveGapsAndConvertsUtc() {
        val text = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:early
            DTSTART:20260907T000000Z
            DTEND:20260907T010000Z
            SUMMARY:Early
            END:VEVENT
            BEGIN:VEVENT
            UID:late
            DTSTART:20260907T003000Z
            DTEND:20260907T013000Z
            SUMMARY:Late
            END:VEVENT
            BEGIN:VEVENT
            UID:separate
            DTSTART:20260907T020000Z
            DTEND:20260907T030000Z
            SUMMARY:Separate
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()
        val result = readCalendarFile(text, "Agenda", ZoneId.of("Asia/Shanghai"))
        assertEquals(listOf("08:00-08:30", "08:30-09:00", "09:00-09:30", "10:00-11:00"), result.periods)
        assertEquals(listOf(1 to 2, 2 to 3, 4 to 4), result.courses.map { it.meetings.single().let { m -> m.start to m.end } })
    }
}
