package cn.ianzb.njuschedulex

import org.junit.Assert.*
import org.junit.Test

class BackupCodecTest {
    private val options = AppOptions(startup = 2, blur = false, appearance = Appearance.Dark, wideRail = false, classQuietControl = ClassQuietControl.Both)
    private val timetable = Timetable(source = "GraduateOffice", term = "2026秋", firstMonday = "2026-09-07",
        periods = "08:00-08:50")
    private val entry = CourseEntry(
        Course(tableId = 0, sourceKey = "course-01", name = "高等代数", teacher = "教师甲"),
        listOf(Meeting(day = 1, start = 2, end = 3, weeks = "1,2,3", place = "A")),
        Personal(textbooks = "教材", supplies = "练习册", notes = "自用"),
    )
    private val example = BackupFile(options, listOf(BackupTable(timetable, listOf(entry))), 0)

    @Test fun roundTripPreservesCourseTimingsPersonalDataAndSettings() {
        val rendered = BackupCodec.encode(example)
        assertEquals(example, BackupCodec.read(rendered.byteInputStream()))
        assertFalse(rendered.contains("tableId"))
        assertFalse(rendered.contains("courseId"))
    }

    @Test fun olderBackupInfersTermLengthFromExistingClasses() {
        val entryWithLateClass = entry.copy(meetings = listOf(entry.meetings.single().copy(weeks = "20,22")))
        val file = BackupFile(options, listOf(BackupTable(timetable.copy(totalWeeks = 22), listOf(entryWithLateClass))), 0)
        val encoded = BackupCodec.encode(file)
        assertEquals(file, BackupCodec.decode(encoded))

        val beforeTermLength = org.json.JSONObject(encoded)
        beforeTermLength.getJSONArray("timetables").getJSONObject(0).remove("totalWeeks")
        assertEquals(file, BackupCodec.decode(beforeTermLength.toString()))
    }

    @Test fun readsBothPreviousBackupFormats() {
        for (version in 1..2) {
            val old = org.json.JSONObject(BackupCodec.encode(example))
            old.put("version", version)
            val table = old.getJSONArray("timetables").getJSONObject(0)
            table.remove("tasks")
            table.remove("exams")
            if (version == 1) {
                table.remove("rules")
                table.remove("changes")
            }
            assertEquals(example, BackupCodec.decode(old.toString()))
        }
    }

    @Test fun courseColorAndExamRangeSurviveBackup() {
        val color = 0xFF2D956B.toInt()
        val custom = entry.copy(personal = entry.personal?.copy(colorArgb = color))
        val exam = Exam(tableId = 0, title = "期中考试", date = "2026-11-30", time = "09:00",
            endTime = "10:30", type = ExamType.Midterm.name)
        val session = StudyClassSession(java.time.LocalDate.of(2026, 11, 30), 3, 4)
        val customExam = exam.copy(title = "实验考核", type = ExamType.Custom.name, classSession = session.encode())
        val task = StudyTask(tableId = 0, title = "交报告", due = "2026-11-30T09:00", classSession = session.encode())
        val file = BackupFile(options, listOf(BackupTable(timetable, listOf(custom),
            exams = listOf(BackupExam(0, exam), BackupExam(0, customExam)),
            tasks = listOf(BackupTask(0, null, task)))), 0)
        assertEquals(file, BackupCodec.decode(BackupCodec.encode(file)))
        assertEquals(session, StudyClassSession.decode(session.encode()))
        assertEquals(ExamType.Custom, customExam.copy(type = null).editorType())
        assertEquals(ExamType.Midterm, exam.copy(type = null).editorType())
        assertNull(exam.copy(title = "", type = null).editorType())
        val older = BackupCodec.decode(BackupCodec.encode(example))
        assertNull(older.tables.single().entries.single().personal?.colorArgb)
        assertEquals(automaticCourseColor(42), automaticCourseColor(42))
        assertTrue((1L..30L).map(::automaticCourseColor).toSet().size > 1)
    }

    @Test fun liveNotificationStyleSurvivesBackupAndLegacyFilesDefaultToNative() {
        val config = options.copy(liveNotificationStyle = LiveNotificationStyle.XiaomiIsland)
        val file = BackupFile(config, emptyList(), null)
        val encoded = BackupCodec.encode(file)
        assertEquals(file, BackupCodec.decode(encoded))

        val legacy = org.json.JSONObject(encoded)
        legacy.getJSONObject("settings").remove("liveNotificationStyle")
        assertEquals(LiveNotificationStyle.Native, BackupCodec.decode(legacy.toString()).options.liveNotificationStyle)
    }

    @Test fun weekGridStyleSurvivesBackupInTheChosenFieldOrder() {
        val display = WeekDisplay(fontSize = 17, rowHeight = 72,
            details = listOf(WeekCardField.Time, WeekCardField.Teacher, WeekCardField.Location))
        val file = BackupFile(options.copy(weekDisplay = display), emptyList(), null)
        val encoded = BackupCodec.encode(file)
        assertEquals(file, BackupCodec.decode(encoded))
        val legacy = org.json.JSONObject(encoded)
        legacy.getJSONObject("settings").remove("weekDisplay")
        assertEquals(WeekDisplay(), BackupCodec.decode(legacy.toString()).options.weekDisplay)
    }

    @Test fun systemAlarmModeSurvivesBackupAndOldFilesDefaultToInApp() {
        val file = BackupFile(options.copy(classAlarmMode = ClassAlarmMode.SystemClock), emptyList(), null)
        val encoded = BackupCodec.encode(file)
        assertEquals(file, BackupCodec.decode(encoded))
        val legacy = org.json.JSONObject(encoded)
        legacy.getJSONObject("settings").remove("classAlarmMode")
        assertEquals(ClassAlarmMode.InApp, BackupCodec.decode(legacy.toString()).options.classAlarmMode)
    }

    @Test fun portableSettingsAndSyncFlagsRoundTrip() {
        val preferences = BackupPreferences(BackupBackground("AQID", 45, 8, 60, 55),
            "Student", "BAUG", AdvancedBackend.Shizuku, true, false,
            "https://example.com/dav", "Backups", "student")
        val file = example.copy(preferences = preferences, tables = example.tables.map { it.copy(autoSync = true) })
        assertEquals(file, BackupCodec.decode(BackupCodec.encode(file)))
    }

    @Test fun settingsOnlyBackupCanBeRestored() {
        val file = BackupFile(options, emptyList(), null)
        assertEquals(file, BackupCodec.decode(BackupCodec.encode(file)))
    }

    @Test fun rejectsIncompatibleVersionAndInvalidScheduleBeforeRestore() {
        val valid = BackupCodec.encode(example)
        assertThrows(IllegalArgumentException::class.java) {
            BackupCodec.decode(valid.replace("\"version\": 4", "\"version\": 5"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupCodec.decode(valid.replace("2026-09-07", "2026-09-08"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupCodec.decode(valid.replace("\"end\": 3", "\"end\": 1"))
        }
    }

    @Test fun rejectsDeeplyNestedBackupJson() {
        val root = org.json.JSONObject(BackupCodec.encode(example))
        val nested = org.json.JSONArray()
        var current = nested
        repeat(17) {
            val child = org.json.JSONArray()
            current.put(child)
            current = child
        }
        root.put("extra", nested)
        assertThrows(IllegalArgumentException::class.java) { BackupCodec.decode(root.toString()) }
    }
}

