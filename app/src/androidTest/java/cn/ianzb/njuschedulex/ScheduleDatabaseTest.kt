package cn.ianzb.njuschedulex

import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ScheduleDatabaseTest {
    @Test fun itemsAndCustomFieldsPersistTogetherWhenCourseIsReloaded() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, ScheduleDatabase::class.java).build()
        try {
            val repo = ScheduleRepository(db)
            val table = Timetable(source = "", term = "Items", firstMonday = "2026-09-07")
                .let { it.copy(id = repo.dao.insertTable(it)) }
            val course = Course(tableId = table.id, name = "Course").let { it.copy(id = repo.dao.insertCourse(it)) }
            val old = CourseFieldValue(CourseField(SuppliesField, "物品", true), listOf("旧物品"))
            repo.dao.savePersonal(Personal(course.id, courseFieldValues = encodeFieldValues(listOf(old))))
            suspend fun reload() = repo.dao.snapshot(table.id).single()
            val items = old.copy(values = listOf("水杯"))
            val extra = CourseFieldValue(CourseField("equipment-note", "实验须知", false), listOf("穿实验服"))
            val draft = PlannedCourse(course, emptyList())
            val changed = requireNotNull(reload().personal).withCourseFieldEdits(listOf(old), listOf(items, extra))
            assertEquals(listOf("旧物品"), reload().itemsToBring())
            repo.saveEdit(table, draft, changed)
            assertEquals(listOf("水杯"), reload().itemsToBring())
            assertEquals(listOf(extra), courseEditorFields(table, reload()))
            val cleared = requireNotNull(reload().personal).withCourseFieldEdits(
                listOf(items, extra), listOf(items.copy(values = emptyList()), extra))
            repo.saveEdit(table, draft, cleared)
            assertTrue(reload().itemsToBring().isEmpty())
            assertEquals(listOf(extra), courseEditorFields(table, reload()))
        } finally {
            db.close()
        }
    }

    @Test fun removingPresetKeepsValuesUnlessErasingTheExactFieldId() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, ScheduleDatabase::class.java).build()
        try {
            val repo = ScheduleRepository(db)
            val preset = CourseField("shared-reading", "阅读材料", false)
            val sameName = CourseField("private-reading", "阅读材料", false)
            val term = Timetable(source = "", term = "Test", firstMonday = "2026-09-07",
                courseFields = encodeCourseFields(listOf(preset)))
            val tableId = repo.dao.insertTable(term)
            val courseId = repo.dao.insertCourse(Course(tableId = tableId, name = "Course"))
            val values = listOf(CourseFieldValue(preset, listOf("A")), CourseFieldValue(sameName, listOf("B")))
            repo.dao.savePersonal(Personal(courseId, courseFieldValues = encodeFieldValues(values)))

            repo.saveCourseFields(term.copy(id = tableId), emptyList())
            val unconfigured = requireNotNull(repo.dao.findTable("", "Test"))
            assertEquals(values, decodeFieldValues(repo.dao.personal(courseId)!!.courseFieldValues))
            repo.saveCourseFields(unconfigured, listOf(preset))
            val configured = requireNotNull(repo.dao.findTable("", "Test"))
            repo.saveCourseFields(configured, emptyList(), preset.id)
            assertEquals(listOf(values.last()), decodeFieldValues(repo.dao.personal(courseId)!!.courseFieldValues))
        } finally {
            db.close()
        }
    }

    @Test fun insertingAnEarlierPeriodRemapsMeetingsChangesAndRulesTogether() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, ScheduleDatabase::class.java).build()
        try {
            val repo = ScheduleRepository(db)
            val term = Timetable(source = "", term = "Test", firstMonday = "2026-09-07",
                periods = "08:00-08:50\n09:00-09:50")
            val original = term.copy(id = repo.dao.insertTable(term))
            val course = repo.dao.insertCourse(Course(tableId = original.id, name = "Course"))
            repo.dao.insertMeetings(listOf(Meeting(courseId = course, day = 1, start = 1, end = 2, weeks = "1", place = "A")))
            val meeting = repo.dao.courseMeetings(course).single()
            repo.dao.saveChange(ScheduleChange(meeting.id, 1, "2026-09-08", 2, 2, "B"))
            repo.dao.saveRule(CourseRule(tableId = original.id, courseId = course, kind = RuleKind.Alarm.name,
                automation = AutomationOptions(periods = setOf(1)).encode()))
            val draft = listOf(PeriodDraft(null, "07:00-07:45"), PeriodDraft(1, "08:00-08:50"), PeriodDraft(2, "09:00-09:50"))
            val revised = original.copy(periods = draft.joinToString("\n") { it.time })
            repo.updateTerm(original, revised, draft)

            assertEquals(meeting.copy(start = 2, end = 3), repo.dao.courseMeetings(course).single())
            val changed = repo.dao.changes(original.id).single()
            assertEquals(3, changed.start)
            assertEquals(3, changed.end)
            assertEquals(setOf(2), repo.dao.rules(original.id).single().options.periods)
            assertEquals(revised.periods, repo.dao.findTable("", "Test")?.periods)
        } finally {
            db.close()
        }
    }

    @Test fun migrationAddsNjuDefaultsAndKeepsCustomPeriodsAndLateWeeks() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val callback = object : SupportSQLiteOpenHelper.Callback(4) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE Timetable(id INTEGER PRIMARY KEY, firstMonday TEXT NOT NULL, periods TEXT NOT NULL)")
                db.execSQL("CREATE TABLE Course(id INTEGER PRIMARY KEY, tableId INTEGER)")
                db.execSQL("CREATE TABLE Meeting(id INTEGER PRIMARY KEY, courseId INTEGER, weeks TEXT NOT NULL)")
                db.execSQL("CREATE TABLE ScheduleChange(meetingId INTEGER, originalWeek INTEGER, newDate TEXT)")
                db.execSQL("INSERT INTO Timetable VALUES (1, '2026-09-07', ''), (2, '2026-09-07', '08:30-09:20')")
                db.execSQL("INSERT INTO Course VALUES (1, 1), (2, 2)")
                db.execSQL("INSERT INTO Meeting VALUES (1, 1, '1,20'), (2, 2, '1,21')")
                db.execSQL("INSERT INTO ScheduleChange VALUES (1, 20, '2027-02-01')")
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).callback(callback).build(),
        ).use { helper ->
            val db = helper.writableDatabase
            ScheduleDatabase.FROM_4_TO_5.migrate(db)
            db.query("SELECT totalWeeks, periods FROM Timetable ORDER BY id").use { tables ->
                assertTrue(tables.moveToNext())
                assertEquals(22, tables.getInt(0))
                assertEquals(
                    listOf(
                        "08:00-08:50", "09:00-09:50", "10:10-11:00", "11:10-12:00",
                        "14:00-14:50", "15:00-15:50", "16:10-17:00", "17:10-18:00",
                        "18:30-19:20", "19:30-20:20", "20:30-21:20", "21:30-22:20",
                    ),
                    tables.getString(1).lines(),
                )
                assertTrue(tables.moveToNext())
                assertEquals(21, tables.getInt(0))
                assertEquals("08:30-09:20", tables.getString(1))
            }
        }
    }

    @Test fun reimportRetainsPersonalAndManualRowsAndRejectsStalePreview() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, ScheduleDatabase::class.java).build()
        try {
            val repository = ScheduleRepository(db)
            val term = Timetable(source = "GraduateOffice", term = "2026秋", firstMonday = "2026-09-07")
            val initial = PlannedCourse(
                Course(tableId = 0, sourceKey = "course-01", name = "高等代数"),
                listOf(Meeting(day = 1, start = 2, end = 3, weeks = "1,2,3", place = "A")),
            )
            val firstPreview = repository.preview(term.source, term.term, listOf(initial))
            val id = repository.applyImport(term, firstPreview.second, setOf(0))
            val saved = repository.dao.snapshot(id).single()
            repository.saveEdit(term.copy(id = id), PlannedCourse(saved.course, saved.meetings), Personal(notes = "自用"))
            repository.saveEdit(
                term.copy(id = id), PlannedCourse(Course(tableId = id, name = "手工课程"), emptyList()), Personal(),
            )

            val customColor = 0xFF537CE0.toInt()
            repository.setCourseColor(saved.course.id, customColor)
            val moved = initial.copy(meetings = listOf(initial.meetings.single().copy(place = "B")))
            val (_, preview) = repository.preview(term.source, term.term, listOf(moved))
            assertEquals(listOf(Change.Changed), preview.map { it.type })
            repository.applyImport(term, preview, setOf(0))
            val entries = repository.dao.snapshot(id)
            assertEquals(2, entries.size)
            val imported = entries.single { it.course.sourceKey != null }
            assertEquals(saved.course.id, imported.course.id)
            assertEquals("B", imported.meetings.single().place)
            assertEquals("自用", imported.personal?.notes)
            assertEquals(customColor, imported.personal?.colorArgb)

            val staleFailure = runCatching { repository.applyImport(term, preview, setOf(0)) }.exceptionOrNull()
            assertTrue(staleFailure is IllegalStateException)
            assertEquals(entries, repository.dao.snapshot(id))
        } finally {
            db.close()
        }
    }
}
