package cn.ianzb.njuschedulex

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDateTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LearningIntegrationTest {
    @Test fun importedFinalExamUsesSchoolTimeAndDoesNotDuplicateExistingExam() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, ScheduleDatabase::class.java).build()
        try {
            val repo = ScheduleRepository(db)
            val table = Timetable(source = "UndergraduateOffice", term = "测试学期", firstMonday = "2026-09-07")
            val row = PlannedCourse(Course(tableId = 0, sourceKey = "C1", name = "统计学",
                examTime = "2026年12月20日 09:00–11:00", examPlace = "教学楼"), emptyList())
            val preview = repo.preview(table.source, table.term, listOf(row))
            val id = repo.applyImport(table, preview.second, setOf(0))
            repo.importExistingFinalExams()
            val exam = repo.dao.exams(id).single()
            assertEquals(ExamType.Final.name, exam.type)
            assertEquals("2026-12-20", exam.date)
            assertEquals("09:00", exam.time)
            assertEquals("11:00", exam.endTime)
            assertEquals("教学楼", exam.place)
            assertFalse(configuredCourseFields(repo.dao.findTable(table.source, table.term)!!.courseFields)
                .any { it.id == FinalExamField || it.id == ExamPlaceField })
            repo.dao.saveExam(exam.copy(place = ""))
            repo.importExistingFinalExams(includeMissing = false)
            assertEquals("教学楼", repo.dao.exams(id).single().place)
            repo.dao.saveExam(exam.copy(place = "手动设置的考场"))
            repo.importExistingFinalExams(includeMissing = false)
            assertEquals("手动设置的考场", repo.dao.exams(id).single().place)
        } finally {
            db.close()
        }
    }

    @Test fun learningFollowsCourseImportAndBackupAndSurvivesCourseDeletion() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val first = Room.inMemoryDatabaseBuilder(context, ScheduleDatabase::class.java).build()
        val second = Room.inMemoryDatabaseBuilder(context, ScheduleDatabase::class.java).build()
        try {
            val repo = ScheduleRepository(first)
            val restored = ScheduleRepository(second)
            val table = Timetable(source = "UndergraduateOffice", term = "测试学期", firstMonday = "2026-09-07")
            val incoming = PlannedCourse(Course(tableId = 0, sourceKey = "C1", name = "统计学", examTime = "等待通知"),
                emptyList())
            val preview = repo.preview(table.source, table.term, listOf(incoming))
            val tableId = repo.applyImport(table, preview.second, setOf(0))
            val courseId = repo.dao.snapshot(tableId).single().course.id
            val exam = Exam(tableId = tableId, courseId = courseId, title = "统计学期末", date = "2026-12-20", time = "09:00")
            val examId = repo.dao.insertExam(exam)
            val planned = reviewDrafts(exam.copy(id = examId), emptyList(), LocalDateTime.parse("2026-12-10T00:00"))
            repo.dao.insertReview(planned)
            repo.dao.insertReview(planned)
            assertEquals(3, repo.dao.tasks(tableId).size)
            repo.saveLearningExam(exam.copy(id = examId, date = "2026-12-22"), 2)
            assertEquals("2026-12-15T19:00", repo.dao.tasks(tableId).first().due)
            val moved = incoming.copy(course = incoming.course.copy(examTime = "教务更新"))
            val updated = repo.preview(table.source, table.term, listOf(moved))
            repo.applyImport(table, updated.second, setOf(0))
            assertEquals("2026-12-22", repo.dao.exams(tableId).single().date)

            val file = BackupCodec.decode(BackupCodec.encode(repo.exportBackup(AppOptions(startup = 3), tableId)))
            val result = restored.restoreBackup(file)
            val restoredId = requireNotNull(result.activeId)
            val restoredExam = restored.dao.exams(restoredId).single()
            val restoredTasks = restored.dao.tasks(restoredId)
            assertEquals(3, restoredTasks.size)
            assertTrue(restoredTasks.all { it.examId == restoredExam.id && it.courseId == restoredExam.courseId })
            assertEquals(1, restored.restoreBackup(file).matched)
            restored.dao.deleteCourse(requireNotNull(restoredExam.courseId))
            assertNull(restored.dao.exams(restoredId).single().courseId)
            assertTrue(restored.dao.tasks(restoredId).all { it.courseId == null })
            restored.dao.deleteExam(restored.dao.exams(restoredId).single())
            assertTrue(restored.dao.tasks(restoredId).all { it.examId == null })
        } finally {
            first.close()
            second.close()
        }
    }
}

