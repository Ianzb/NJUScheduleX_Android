// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import org.junit.Assert.*
import org.junit.Test

class CourseSourceSyncTest {
    private val slot = Meeting(day = 1, start = 2, end = 3, weeks = "1,2", place = "A101")
    private val initial = PlannedCourse(
        Course(tableId = 0, sourceKey = "aa", name = "微积分", teacher = "张老师",
            examTime = "2026-12-03T08:00", examPlace = "考场 A", sourceNotes = "带证件\n提前十分钟到达"),
        listOf(slot),
    )

    private fun saved(): CourseEntry {
        val (course, meetings, personal) = CourseSourceSync(initial, null).apply()
        return CourseEntry(course.copy(id = 9, tableId = 1), meetings.map { it.copy(id = 5, courseId = 9) },
            personal?.copy(courseId = 9))
    }

    @Test fun importKeepsExamInformationSeparateFromAdditionalFields() {
        val entry = saved()
        val fields = courseFields(null, entry).associateBy { it.field.id }
        assertTrue(entry.course.sourceSnapshot.isNotBlank())
        assertEquals("2026-12-03T08:00", entry.effectiveExamInfo().examTime)
        assertEquals("考场 A", entry.effectiveExamInfo().examPlace)
        assertEquals(listOf("带证件", "提前十分钟到达"), fields.getValue(SchoolNotesField).values)
        assertFalse(FinalExamField in fields)
        assertFalse(ExamPlaceField in fields)
    }

    @Test fun comparesAgainstSchoolBaselineAndLetsUserResolveFieldsIndependently() {
        val entry = saved()
        val stored = requireNotNull(entry.personal)
        val manualValues = decodeFieldValues(stored.courseFieldValues) +
            CourseFieldValue(CourseField(ExamPlaceField, "考试地点", false), listOf("我选的考场"))
        val edited = entry.copy(course = entry.course.copy(teacher = "我填的教师"),
            personal = stored.copy(courseFieldValues = encodeFieldValues(manualValues)))
        assertTrue(CourseSourceSync(initial, edited).changes.isEmpty())
        val moved = initial.copy(course = initial.course.copy(examPlace = "学校新考场", teacher = "学校新教师"))
        val review = CourseSourceSync(moved, edited)
        assertEquals(setOf(CourseSyncField.ExamPlace, CourseSyncField.Teacher),
            review.changes.filter(CourseSyncChange::conflict).map(CourseSyncChange::field).toSet())
        assertEquals("考场 A", review.changes.single { it.field == CourseSyncField.ExamPlace }.previous)
        val (course, meetings, personal) = review.apply(setOf(CourseSyncField.Teacher))
        assertEquals("学校新教师", course.teacher)
        assertEquals(listOf("我选的考场"), decodeFieldValues(personal!!.courseFieldValues)
            .single { it.field.id == ExamPlaceField }.values)
        assertTrue(CourseSourceSync(moved, CourseEntry(course, meetings, personal)).changes.isEmpty())
        val (revisedCourse, revisedMeetings, replaced) = review.apply(setOf(CourseSyncField.ExamPlace))
        assertEquals("学校新考场", CourseEntry(revisedCourse, revisedMeetings, replaced).effectiveExamInfo().examPlace)
        assertFalse(decodeFieldValues(replaced!!.courseFieldValues).any { it.field.id == ExamPlaceField })
    }

    @Test fun aMovedLessonWithLocalAdjustmentRequiresConfirmationAndIncompleteImportsKeepTheSchedule() {
        val entry = saved()
        val moved = initial.copy(meetings = listOf(slot.copy(place = "B101")))
        assertFalse(CourseSourceSync(moved, entry).changes.single().conflict)
        assertTrue(CourseSourceSync(moved, entry, protectedMeetings = setOf(5)).changes.single().conflict)
        val incomplete = initial.copy(meetings = emptyList(), scheduleComplete = false)
        assertEquals(entry.meetings, CourseSourceSync(incomplete, entry).apply().second)
    }
}
