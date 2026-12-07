// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TimetableWidgetTest {
    private val monday = LocalDate.parse("2026-09-07")
    private val table = Timetable(id = 1, source = "", term = "测试", firstMonday = monday.toString(), totalWeeks = 2)
    private val course = CourseEntry(Course(id = 1, tableId = 1, name = "课程"),
        listOf(Meeting(id = 1, courseId = 1, day = 1, start = 1, end = 1, weeks = "1,2", place = "教室")), null)

    @Test fun roomForCoursesGrowsWithWidgetHeightAndKeepsDetailsWhenTheyFit() {
        assertEquals(WidgetRows(2, false), widgetRowCapacity(55f, 24f, 14f, 6, true))
        assertEquals(WidgetRows(5, false), widgetRowCapacity(125f, 24f, 14f, 6, true))
        assertEquals(WidgetRows(6, true), widgetRowCapacity(240f, 24f, 14f, 6, true))
        assertEquals(WidgetRows(0, true), widgetRowCapacity(240f, 24f, 14f, 0, true))
    }

    @Test fun twoDaysCrossesIntoTheNextTeachingWeek() {
        val sunday = monday.plusDays(6)
        val snapshot = RuleSnapshot(table, listOf(course), emptyList(), emptyList())
        val days = TimetableWidgetRange.TwoDays.days(snapshot, sunday)
        assertEquals(listOf(sunday, sunday.plusDays(1)), days.map { it.date })
        assertTrue(days.first().lessons.isEmpty())
        assertEquals("课程", days.last().lessons.single().slot.entry.course.name)
        assertEquals(days.last(), TimetableWidgetRange.Tomorrow.days(snapshot, sunday).single())
    }

    @Test fun weekStartsOnMondayAndShowsRescheduledClassesOnTheirActualDay() {
        val friday = monday.plusDays(4)
        val change = ScheduleChange(1, 1, friday.toString(), 2, 2, "调课教室")
        val snapshot = RuleSnapshot(table, listOf(course), emptyList(), listOf(change))
        val days = TimetableWidgetRange.Week.days(snapshot, friday)
        assertEquals((0L..6L).map(monday::plusDays), days.map { it.date })
        assertTrue(days.first().lessons.isEmpty())
        assertEquals("调课教室", days[4].lessons.single().slot.meeting.place)
    }
}
