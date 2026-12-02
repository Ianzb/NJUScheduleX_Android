// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class CourseFieldSummaryTest {
    @Test fun editingAndClearingItemsReplaceLegacyStructuredValues() {
        val legacy = CourseFieldValue(CourseField(SuppliesField, "携带物品", true), listOf("旧物品"))
        val other = CourseFieldValue(CourseField("reading", "阅读", false), listOf("第一章"))
        val course = entry(1, 1, "旧副本")
        val stored = requireNotNull(course.personal).copy(courseFieldValues = encodeFieldValues(listOf(legacy, other)))
        assertEquals(listOf("旧物品"), course.copy(personal = stored).itemsToBring())

        val updated = stored.withEditedItems(encodeItems(listOf("实验手册（A, B）", "水杯")))
        assertEquals(listOf("实验手册（A, B）", "水杯"), course.copy(personal = updated).itemsToBring())
        assertEquals(listOf(other), decodeFieldValues(updated.courseFieldValues))
        assertTrue(course.copy(personal = updated.withEditedItems("")).itemsToBring().isEmpty())
    }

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

    @Test fun catalogSeparatesBuiltInPresetAndCourseSpecificFields() {
        val preset = CourseField("reading", "教材", true)
        val custom = CourseField("own-reading", "教材", true)
        val configured = table.copy(courseFields = encodeCourseFields(listOf(CourseField(SuppliesField, "携带物品", true), preset)))
        val course = entry(1, 1, "计算器").copy(personal = Personal(courseId = 1, supplies = "计算器",
            courseFieldValues = encodeFieldValues(listOf(CourseFieldValue(preset, listOf("第一章")), CourseFieldValue(custom, listOf("第二章"))))))
        val options = summaryFieldChoices(configured, listOf(course))
        assertEquals(7, options.count { it.group == SummaryFieldGroup.Information })
        assertEquals(listOf("preset:supplies", "preset:reading"), options.filter { it.group == SummaryFieldGroup.Timetable }.map { it.key })
        assertEquals(listOf("name:教材"), options.filter { it.group == SummaryFieldGroup.Course }.map { it.key })
        assertTrue(options.single { it.key == "preset:$SuppliesField" }.selected(setOf("name:携带物品")))
        assertEquals("物品：计算器", summarizeCourseFields(configured, listOf(course), setOf("name:携带物品")))
    }

    @Test fun editorOnlyShowsConfiguredFieldsAndPreviouslyEnteredValues() {
        val configured = table.copy(courseFields = encodeCourseFields(listOf(CourseField(FinalExamField, "旧标题", false))))
        val saved = entry(1, 1, "").copy(personal = Personal(courseId = 1, textbooks = "已有教材"))
        assertEquals(listOf(TextbooksField), courseEditorFields(configured, saved).map { it.field.id })
        assertTrue(courseEditorFields(configured, null).isEmpty())
    }

    @Test fun importInitializesStandardExtrasAndPreservesExplicitList() {
        val configured = configuredCourseFields(importedTimetableFields(""))
        assertEquals(setOf(SchoolNotesField, TextbooksField, PersonalNotesField, SuppliesField),
            configured.map { it.id }.toSet())
        assertEquals("物品", configured.single { it.id == SuppliesField }.name)
        assertEquals("[]", importedTimetableFields("[]"))
    }

    @Test fun informationSummaryUsesScheduleAndLinkedStudyRecords() {
        val course = entry(1, 1, "").let { it.copy(course = it.course.copy(teacher = "教师甲", code = "C101")) }
        val study = StudySnapshot(listOf(StudyTask(tableId = 1, courseId = 1, title = "作业")),
            listOf(Exam(tableId = 1, courseId = 1, title = "期中考试", date = "2026-09-12")))
        val slots = listOf(java.time.LocalDate.parse("2026-09-09") to CourseSlot(course, course.meetings.single()))
        val summary = summarizeCourseFields(table, listOf(course),
            setOf("info:course-name", "info:teacher", "info:course-code", "info:course-color", "info:class-sessions",
                "preset:study-tasks", "info:study-exams"), study = study, scheduledSessions = slots)
        assertTrue(summary.contains("课程名称：课程 1"))
        assertTrue(summary.contains("教师：教师甲"))
        assertTrue(summary.contains("课程编号：C101"))
        assertTrue(summary.contains("课程颜色：#"))
        assertTrue(summary.contains("上课安排：课程 1 · 2026-09-09"))
        assertTrue(summary.contains("关联待办：作业"))
        assertTrue(summary.contains("考试安排：期中考试 · 2026-09-12"))
    }

    @Test fun notificationsDeduplicateTheFieldsOfCoursesInScope() {
        val rules = listOf(CourseRule(1, table.id, null, RuleKind.Summary.name, automation = options.encode()))
        val courses = listOf(entry(1, 1, "计算器、教材"), entry(2, 1, "教材、纸"), entry(3, 2, "实验服"))
        val events = buildEvents(RuleSnapshot(table, courses, rules, emptyList()), rangeStart, rangeEnd, ZoneOffset.UTC)
        assertEquals(listOf("物品：计算器、教材、纸", "物品：实验服"), events.map(RuleEvent::summary))
        assertTrue(events.all { it.courseSlot == null })
    }

    @Test fun notificationTextCombinesMultipleSummaryFields() {
        val field = CourseField("custom", "阅读|资料+{下次}", true)
        val courses = listOf(entry(1, 1, "计算器、教材"), entry(2, 1, "教材、纸"), entry(3, 2, "实验服"))
            .map { course ->
                val value = if (course.course.id == 1L) "第一章" else "第二章"
                course.copy(personal = course.personal?.copy(
                    courseFieldValues = encodeFieldValues(listOf(CourseFieldValue(field, listOf(value))))))
            }
        val fields = summaryFieldChoices(table, courses)
        val supplies = fields.single { it.key == "preset:$SuppliesField" }.notificationToken()
        val reading = fields.single { it.key == "name:阅读|资料+{下次}" }.notificationToken("summary")
        val message = "带：$supplies\n阅读：$reading"
        val reminder = CourseRule(1, table.id, null, RuleKind.Reminder.name, message = message,
            automation = options.copy(summaryFields = emptySet(), days = setOf(1)).encode())
        val event = buildEvents(RuleSnapshot(table, courses, listOf(reminder), emptyList()),
            rangeStart, rangeEnd, ZoneOffset.UTC).single()
        assertEquals("带：计算器、教材、纸\n阅读：第一章、第二章", event.summary)
    }

    @Test fun liveNotificationRendersTheSummaryFromAnAppearancePreset() {
        val courses = listOf(entry(1, 1, "计算器"), entry(2, 1, "计算器、教材"))
        val token = summaryFieldChoices(table, courses).single { it.key == "preset:$SuppliesField" }.notificationToken()
        val reminder = CourseRule(1, table.id, null, RuleKind.Live.name,
            automation = AutomationOptions(trigger = RuleTrigger.FirstClass).encode())
        val preset = LiveText(island = mapOf(IslandField.Left to "{课名} · $token"))
        val schedule = RuleSnapshot(table, courses, listOf(reminder), emptyList(), islandPresets = mapOf(LivePhase.Before to preset))
        val event = buildEvents(schedule, rangeStart, rangeEnd, ZoneOffset.UTC).single()
        assertEquals("课程 1 · 计算器、教材", event.renderLiveText(preset.island.getValue(IslandField.Left), event.trigger, ZoneOffset.UTC))
        assertEquals(ExpandedIslandIcon.Course, preset.expandedIcon)
        assertTrue(preset.expandedGlow)
    }

    @Test fun nextDaySummaryUsesAdjustedClassDatesAndCanFilterCourses() {
        val revised = options.copy(summaryRange = SummaryRange.Tomorrow)
        val rule = CourseRule(1, table.id, 1, RuleKind.Summary.name, automation = revised.encode())
        val moved = ScheduleChange(1, 1, "2026-09-08", 1, 1, "实验室")
        val courses = listOf(entry(1, 1, "计算器"), entry(2, 2, "其他物品"))
        val events = buildEvents(RuleSnapshot(table, courses, listOf(rule), listOf(moved)), rangeStart, rangeEnd, ZoneOffset.UTC)
        assertEquals("物品：计算器", events.single().summary)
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
