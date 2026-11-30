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
    @Test fun overwritesOnlyAnUnambiguousMatchingCourseAndKeepsLocalChanges() = runBlocking {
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
            repository.applyAutomaticSync(table, incoming)
            val current = dao.snapshot(table.id).associateBy { it.course.id }
            assertEquals(setOf(first, second, missing), current.keys)
            assertEquals("自用备注", current[first]?.personal?.notes)
            assertEquals("新教室", current[first]?.meetings?.single()?.place)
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
