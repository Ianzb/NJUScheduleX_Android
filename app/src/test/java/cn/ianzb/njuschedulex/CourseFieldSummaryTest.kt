// SPDX-License-Identifier: AGPL-3.0-only
package cn.ianzb.njuschedulex

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class CourseFieldSummaryTest {
    private val table = Timetable(id = 1, source = "", term = "测试", firstMonday = "2026-09-07")
    private val rangeStart = Instant.parse("2026-09-07T00:00:00Z")
    private val rangeEnd = Instant.parse("2026-09-09T00:00:00Z")
    private val options = AutomationOptions(trigger = RuleTrigger.AtTime, clock = LocalTime.of(7, 0),
        summaryFields = setOf("preset:$SuppliesField"))

    private fun entry(id: Long, day: Int, supplies: String) = CourseEntry(
        Course(id, table.id, name = "课程 $id"),
        listOf(Meeting(id, id, day, id.toInt(), id.toInt(), "1", "")),
        Personal(courseId = id, supplies = supplies),
    )

    @Test fun notificationsDeduplicateTheFieldsOfCoursesInScope() {
        val rules = listOf(CourseRule(1, table.id, null, RuleKind.Summary.name, automation = options.encode()))
        val courses = listOf(entry(1, 1, "计算器、教材"), entry(2, 1, "教材、纸"), entry(3, 2, "实验服"))
        val events = buildEvents(RuleSnapshot(table, courses, rules, emptyList()), rangeStart, rangeEnd, ZoneOffset.UTC)
        assertEquals(listOf("需要携带物品：计算器、教材、纸", "需要携带物品：实验服"), events.map(RuleEvent::summary))
        assertTrue(events.all { it.courseSlot == null })
    }

    @Test fun nextDaySummaryUsesAdjustedClassDatesAndCanFilterCourses() {
        val revised = options.copy(summaryRange = SummaryRange.Tomorrow)
        val rule = CourseRule(1, table.id, 1, RuleKind.Summary.name, automation = revised.encode())
        val moved = ScheduleChange(1, 1, "2026-09-08", 1, 1, "实验室")
        val courses = listOf(entry(1, 1, "计算器"), entry(2, 2, "其他物品"))
        val events = buildEvents(RuleSnapshot(table, courses, listOf(rule), listOf(moved)), rangeStart, rangeEnd, ZoneOffset.UTC)
        assertEquals("需要携带物品：计算器", events.single().summary)
        assertEquals(Instant.parse("2026-09-07T07:00:00Z"), events.single().trigger)
    }

    @Test fun removingPresetRetainsValuesAndBackupRestoresCustomItems() {
        val field = CourseField("sample", "阅读材料", true)
        val values = listOf(CourseFieldValue(field, listOf("第一章", "第二章")))
        val course = entry(1, 1, "计算器")
        val saved = course.copy(personal = course.personal?.copy(courseFieldValues = encodeFieldValues(values)))
        val presetTable = table.copy(id = 0, courseFields = encodeCourseFields(listOf(field)))
        assertEquals(values, courseFields(presetTable.copy(courseFields = "[]"), saved).filter { it.field.id == field.id })
        val rule = CourseRule(tableId = 0, courseId = null, kind = RuleKind.Summary.name,
            name = "晨间通知", sortOrder = 2, automation = options.encode())
        val backup = BackupFile(AppOptions(widgetFontSize = 18), listOf(
            BackupTable(presetTable, listOf(saved), rules = listOf(BackupRule(null, rule))),
        ), 0)
        val restored = BackupCodec.decode(BackupCodec.encode(backup))
        assertEquals(18, restored.options.widgetFontSize)
        assertEquals(rule, restored.tables.single().rules.single().rule)
        assertEquals(listOf(field), decodeCourseFields(restored.tables.single().table.courseFields))
        assertEquals(values, decodeFieldValues(restored.tables.single().entries.single().personal?.courseFieldValues.orEmpty()))
    }
}
