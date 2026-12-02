package cn.ianzb.njuschedulex

import android.app.job.JobScheduler
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AutomaticSyncTest {
    @Test fun previewShowsCollisionAndRescheduledReminderAndCalendarReflectsMove() {
        val strings = InstrumentationRegistry.getInstrumentation().targetContext.scheduleResources()
        val table = Timetable(id = 1, source = "", term = "测试", firstMonday = "2026-09-07", totalWeeks = 1)
        val meeting = Meeting(id = 1, courseId = 1, day = 1, start = 1, end = 1, weeks = "1", place = "原教室")
        val course = CourseEntry(Course(id = 1, tableId = 1, name = "实验", sourceKey = "lab"), listOf(meeting), null)
        val other = CourseEntry(Course(id = 2, tableId = 1, name = "数学"),
            listOf(meeting.copy(id = 2, courseId = 2, day = 2)), null)
        val incoming = PlannedCourse(course.course, listOf(meeting.copy(day = 2, place = "新教室").withoutIds()))
        val review = changesFor(listOf(course, other), listOf(incoming))
        val reminder = CourseRule(id = 1, tableId = 1, courseId = 1, kind = RuleKind.Reminder.name)
        val before = RuleSnapshot(table, listOf(course, other), listOf(reminder), emptyList())
        val impact = syncImpact(before, table, review, setOf(0), mapOf(0 to setOf(CourseSyncField.Meetings)),
            java.time.Instant.parse("2026-09-06T00:00:00Z"), java.time.ZoneOffset.UTC, strings)
        assertEquals(1, impact.conflicts.size)
        assertEquals(86400, java.time.Duration.between(impact.removedRuns.single().trigger,
            impact.addedRuns.single().trigger).seconds)
        val ics = calendarIcs(table, listOf(course), listOf(ScheduleChange(1, 1, "2026-09-08", 1, 1, "新教室")),
            listOf(Exam(id = 1, tableId = 1, title = "考试", date = "2026-09-09")), strings, true, false, false)
        assertTrue(ics.contains("LOCATION:新教室\r\n"))
        assertFalse(ics.contains("原教室"))
        assertTrue(ics.contains("DTSTART;VALUE=DATE:20260909\r\n"))
    }

    @Test fun optedInTableRegistersARealNetworkJob() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val jobs = context.getSystemService(JobScheduler::class.java)
        val id = Long.MAX_VALUE
        try {
            SchoolSync.setEnabled(context, id, true)
            assertTrue(SchoolSync.enabled(context, id))
            assertTrue(jobs.allPendingJobs.any { it.service.className == SchoolSyncJob::class.java.name && it.isPeriodic })
        } finally {
            SchoolSync.setEnabled(context, id, false)
        }
    }
    @Test fun timetableChangesWaitForReviewAndKeepLocalChanges() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, ScheduleDatabase::class.java).build()
        try {
            val repository = ScheduleRepository(db)
            val dao = repository.dao
            val table = Timetable(source = SchoolSource.UndergraduateOffice.name,
                term = "2026-2027 学年第 1 学期", firstMonday = "2026-09-07")
                .let { it.copy(id = dao.insertTable(it)) }
            val base = Meeting(day = 1, start = 3, end = 4, weeks = "1,2,3", place = "原教室")
            suspend fun seeded(course: Course): Long =
                dao.insertCourse(CourseSourceSync(PlannedCourse(course, listOf(base)), null).apply().first)
            val first = seeded(Course(tableId = table.id, sourceKey = "web-1", name = "程序设计", code = "CS101"))
            val second = seeded(Course(tableId = table.id, sourceKey = "web-2", name = "数学", code = "MA100"))
            val missing = dao.insertCourse(Course(tableId = table.id, sourceKey = "web-3", name = "历史"))
            dao.insertMeetings(listOf(base.copy(courseId = first), base.copy(courseId = second)))
            dao.savePersonal(Personal(courseId = first, notes = "自用备注"))
            dao.saveRule(CourseRule(tableId = table.id, courseId = first, kind = RuleKind.Reminder.name))
            val adjusted = dao.courseMeetings(second).single()
            dao.saveChange(ScheduleChange(adjusted.id, 2, null, 4, 5, "自己改的教室"))

            val moved = base.copy(place = "新教室")
            val incoming = IncomingSchedule("2026-2027学年第1学期", listOf(
                PlannedCourse(Course(tableId = 0, sourceKey = "native-1", name = "程序设计", code = "CS101"), listOf(moved)),
                PlannedCourse(Course(tableId = 0, sourceKey = "native-2", name = "数学", code = "MA100"), listOf(moved)),
            ), warnings = 0)
            assertTrue(repository.applyAutomaticSync(table, incoming).needsReview)
            val current = dao.snapshot(table.id).associateBy { it.course.id }
            assertEquals(setOf(first, second, missing), current.keys)
            assertEquals("自用备注", current[first]?.personal?.notes)
            assertEquals("原教室", current[first]?.meetings?.single()?.place)
            assertEquals(adjusted, current[second]?.meetings?.single())
            assertEquals(first, dao.rules(table.id).single().courseId)
            assertEquals(adjusted.id, dao.changes(table.id).single().meetingId)
            repository.applyAutomaticSync(table, incoming.copy(term = "2027-2028学年第1学期"))
            assertEquals(current, dao.snapshot(table.id).associateBy { it.course.id })
        } finally {
            db.close()
        }
    }
}
