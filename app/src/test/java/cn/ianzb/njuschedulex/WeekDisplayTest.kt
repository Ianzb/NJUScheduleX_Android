// SPDX-License-Identifier: AGPL-3.0-only
package cn.ianzb.njuschedulex

import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.*
import org.junit.Test

class WeekDisplayTest {
    private val monday = LocalDate.parse("2026-09-07")
    private val table = Timetable(id = 1, source = "", term = "测试", firstMonday = monday.toString())
    private val meeting = Meeting(id = 1, courseId = 1, day = 1, start = 1, end = 2, weeks = "1", place = "A101")
    private val entry = CourseEntry(Course(id = 1, tableId = table.id, name = "高数", teacher = "李老师"), listOf(meeting), null)
    private val periods = table.periodTimes()

    @Test fun activeSlotUsesActualWeekDateAndPeriodEnd() {
        val slots = visibleSlots(table, listOf(entry), emptyList(), 1)
        fun active(time: String, startOfWeek: LocalDate = monday) =
            activeWeekSlots(slots, startOfWeek, periods, LocalDateTime.parse(time))
        assertTrue(active("2026-09-07T07:59").isEmpty())
        assertEquals(slots.toSet(), active("2026-09-07T08:00"))
        assertEquals(slots.toSet(), active("2026-09-07T09:49"))
        assertTrue(active("2026-09-07T09:50").isEmpty())
        assertTrue(active("2026-09-08T08:00").isEmpty())
        assertTrue(active("2026-09-07T08:00", monday.plusWeeks(1)).isEmpty())
    }

    @Test fun highlightFollowsMovedAndCancelledClasses() {
        val moved = ScheduleChange(1, 1, "2026-09-09", 3, 3, "B101")
        val slots = visibleSlots(table, listOf(entry), listOf(moved), 1)
        val active = activeWeekSlots(slots, monday, periods, LocalDateTime.parse("2026-09-09T10:10"))
        assertEquals("B101", active.single().meeting.place)
        assertTrue(activeWeekSlots(slots, monday, periods, LocalDateTime.parse("2026-09-07T08:00")).isEmpty())

        val cancelled = visibleSlots(table, listOf(entry), listOf(moved.copy(newDate = null)), 1)
        assertTrue(activeWeekSlots(cancelled, monday, periods, LocalDateTime.parse("2026-09-07T08:00")).isEmpty())
    }

    @Test fun cardFormatsUseConfiguredOrderAndSkipEmptyValues() {
        val options = WeekDisplay(details = listOf(WeekCardField.Time, WeekCardField.Teacher, WeekCardField.Location))
        val slot = CourseSlot(entry, meeting.copy(place = ""))
        assertEquals(listOf("08:00–09:50", "李老师"), options.cardDetails(slot.withPeriodTimes(periods)))
        assertEquals(listOf("李老师"), options.cardDetails(slot.withPeriodTimes(emptyList())))
    }
}
