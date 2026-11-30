package cn.ianzb.njuschedulex

import java.time.*
import org.junit.Assert.*
import org.junit.Test

class LearningTest {
    private val exam = Exam(id = 7, tableId = 1, title = "离散数学", date = "2026-12-20", time = "09:00",
        reminderMinutes = 60)
    private val now = LocalDateTime.parse("2026-12-14T12:00")

    @Test fun reviewSkipsPastAndExistingStepsAndKeepsCorrectExam() {
        val first = reviewDrafts(exam, emptyList(), now)
        assertEquals(listOf(3, 1), first.map { it.step })
        assertEquals("2026-12-17T19:00", first.first().due)
        assertEquals(7L, first.first().examId)
        assertEquals(listOf(1), reviewDrafts(exam, listOf(first.first()), now).map { it.step })
        assertEquals("2026-12-19T19:00", first.first().shift(2).due)
    }

    @Test fun completedTasksAndUntimedExamsDoNotNotify() {
        val task = StudyTask(id = 2, tableId = 1, title = "作业", due = "2026-12-20T10:00", reminderMinutes = 30)
        val zone = ZoneId.of("Asia/Shanghai")
        val alerts = StudySnapshot(listOf(task), listOf(exam)).alerts(zone)
        assertEquals(listOf("离散数学", "作业"), alerts.map { it.title })
        assertEquals(Instant.parse("2026-12-20T00:00:00Z"), alerts.first().at)
        assertTrue(StudySnapshot(listOf(task.copy(completed = true)), listOf(exam.copy(time = null))).alerts(zone).isEmpty())
        assertEquals(2, StudySnapshot(listOf(task.copy(completed = false)), listOf(exam)).alerts(zone).size)
    }

    @Test fun dateOnlyExamRemainsTodayAndExpiredTimedExamDoesNot() {
        val time = LocalDateTime.parse("2026-12-20T10:00")
        assertTrue(listOf(exam).upcoming(time).isEmpty())
        val rangedExam = exam.copy(endTime = "10:30")
        assertEquals(listOf(rangedExam), listOf(rangedExam).upcoming(time))
        assertTrue(listOf(rangedExam).upcoming(time.plusHours(1)).isEmpty())
        assertEquals(1, listOf(exam.copy(time = null)).upcoming(time).size)
        assertTrue(listOf(exam.copy(time = null)).upcoming(time.plusDays(1)).isEmpty())
    }

    @Test fun todayUsesMovedOccurrenceAndFiltersFinishedLessons() {
        val table = Timetable(id = 1, source = "", term = "秋", firstMonday = "2026-12-14",
            periods = "08:00-08:50")
        val entry = CourseEntry(Course(id = 8, tableId = 1, name = "微积分"),
            listOf(Meeting(id = 9, courseId = 8, day = 1, start = 1, end = 1, weeks = "1", place = "A")), null)
        val moved = ScheduleChange(9, 1, "2026-12-15", 1, 1, "B")
        assertTrue(todayCourses(table, listOf(entry), listOf(moved), LocalDateTime.parse("2026-12-14T07:00")).isEmpty())
        assertEquals("B", todayCourses(table, listOf(entry), listOf(moved),
            LocalDateTime.parse("2026-12-15T08:30")).single().slot.meeting.place)
        assertTrue(todayCourses(table, listOf(entry), listOf(moved), LocalDateTime.parse("2026-12-15T08:50")).isEmpty())
    }
}

