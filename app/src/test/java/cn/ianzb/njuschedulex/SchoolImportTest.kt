package cn.ianzb.njuschedulex

import java.time.LocalDate
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SchoolImportTest {
    @Test fun onlyAuthenticationFailuresRequireSignIn() {
        val endpoint = "https://ehallapp.nju.edu.cn/gsapp/sys/yddwdkbappnju/wdkb/getBaseData.do"
        assertTrue(schoolResponseRequiresSignIn(endpoint, 401, null))
        assertTrue(schoolResponseRequiresSignIn(endpoint, 302,
            "https://authserver.nju.edu.cn/authserver/login?service=https%3A%2F%2Fehallapp.nju.edu.cn"))
        assertFalse(schoolResponseRequiresSignIn(endpoint, 403, null))
        assertFalse(schoolResponseRequiresSignIn(endpoint, 302, "/maintenance"))
        assertFalse(schoolResponseRequiresSignIn(endpoint, 302, "https://authserver.nju.edu.cn.example.org/authserver/login"))
    }

    @Test fun mobileRowsCombineWeeklyOccurrencesAndFormatRanges() {
        val course = JSONObject().put("KCMC", "测试课程").put("KCDM", "TEST101")
            .put("BJDM", "A").put("XQ", 1).put("KSJCDM", 1).put("JSJCDM", 2).put("JASMC", "教室")
        val incoming = NativeScheduleClient.decodeMobileRows("测试学期", LocalDate.of(2026, 9, 7), 18,
            listOf(1 to course, 2 to course, 4 to course), null)
        assertEquals("2026-09-07", incoming.firstMonday)
        assertEquals(18, incoming.totalWeeks)
        val meeting = incoming.courses.single().meetings.single()
        assertEquals(1, meeting.day)
        assertEquals(2, meeting.end)
        assertEquals("1-2, 4", formatWeekRanges(meeting.weeks))
    }

    @Test fun mobileImportMatchesUniqueCourseCodeAcrossSources() {
        val local = CourseEntry(Course(id = 9, tableId = 1, sourceKey = "desktop", name = "测试课程（旧）", code = "TEST101"),
            emptyList(), Personal(courseId = 9, notes = "保留"))
        val incoming = PlannedCourse(Course(tableId = 0, sourceKey = "mobile", name = "测试课程", code = "TEST101"), emptyList())
        val review = changesFor(listOf(local), listOf(incoming), matchAcrossSources = true).single()
        assertEquals(Change.Changed, review.type)
        assertEquals(9L, review.local?.course?.id)
        assertEquals("保留", CourseSourceSync(incoming, review.local).apply().third?.notes)
        val ambiguous = incoming.copy(course = incoming.course.copy(sourceKey = "other-section"))
        assertEquals(listOf(Change.New, Change.New, Change.Missing),
            changesFor(listOf(local), listOf(incoming, ambiguous), matchAcrossSources = true).map { it.type })
    }
    @Test fun actualWeekParityAndUpperBounds() {
        assertEquals(listOf(1, 2, 3, 7, 9, 12, 14), SchoolImport.parseWeeks("1–3周，6-10周(单)，11-15双周"))
        assertNull(SchoolImport.parseWeeks("2-4,时间待定"))
        assertNull(SchoolImport.parseWeeks("1-54"))
    }

    @Test fun undergraduateDayFirstAndMultipleSegments() {
        val (meetings, warnings) = SchoolImport.parseMeetings(
            "周三 2-4节 1-3周,10-13周 仙Ⅱ-304,周二 5-8节 2-18周(双) 仙1-216；自由时间"
        )
        assertEquals(0, warnings)
        assertEquals(listOf(3, 2, 0), meetings.map { it.day })
        assertEquals("1,2,3,10,11,12,13", meetings.first().weeks)
        assertEquals("2,4,6,8,10,12,14,16,18", meetings[1].weeks)
        assertEquals(4, meetings.first().end)
        assertEquals("仙Ⅱ-304", meetings.first().place)
    }

    @Test fun graduateWeekFirstAndSinglePeriod() {
        val (meetings, warnings) = SchoolImport.parseMeetings(
            "5-9单周,13-17单周 星期五[3-4节]仙Ⅰ-319;4-18周 星期一[7节];未识别安排"
        )
        assertEquals(1, warnings)
        assertEquals("5,7,9,13,15,17", meetings.first().weeks)
        assertEquals(5, meetings.first().day)
        assertEquals(7, meetings.last().start)
        assertEquals(7, meetings.last().end)
    }

    @Test fun onlyMatchingOfficialPagesCanBeRead() {
        val channel = SchoolSource.UndergraduateOffice
        val target = "https://ehallapp.nju.edu.cn/jwapp/sys/wdkb/*default/index.do#/xskcb"
        assertTrue(channel.canRead(target))
        assertFalse(channel.canRead(target.replace("nju.edu.cn", "nju.edu.cn.invalid")))
        assertFalse(channel.canRead(target.replace("https:", "http:")))
        assertFalse(channel.canRead(target.replace("#/xskcb", "#/other")))
        assertFalse(SchoolSource.GraduateOffice.canRead(target))
    }

    @Test fun decodeGroupsMeetingsAndKeepsValidRowsDuringPartialFailure() {
        val result = SchoolImport.decode("""
            {"term":"2026秋","courses":[
              {"name":"高等数学","code":"M101","section":"A","teacher":"教师甲","schedule":"周一 2-3节 1-4周 仙Ⅰ-101"},
              {"name":"高等数学","code":"M101","section":"A","teacher":"教师甲","schedule":"周三 5节 3-8周 仙Ⅰ-102;无法读取"},
              {"name":"高等数学","code":"M101","section":"B","teacher":"教师甲","schedule":"周四 2节 3-9周 仙Ⅱ-101"},
              {"name":"实践","schedule":null}
            ]}
        """.trimIndent())
        assertEquals("2026秋", result.term)
        assertEquals(3, result.courses.size)
        assertEquals(1, result.warnings)
        assertEquals(2, result.courses.first().meetings.size)
        assertEquals(0, result.courses.last().meetings.single().day)
    }

    @Test fun reimportLeavesManualAndMakesMissingExplicit() {
        val meeting = Meeting(day = 1, start = 3, end = 4, weeks = "1,2", place = "A")
        val incoming = Course(tableId = 0, sourceKey = "school-a", name = "数学")
        val previous = listOf(
            CourseEntry(incoming.copy(id = 1, tableId = 3), listOf(meeting.copy(id = 1, courseId = 1)),
                Personal(1, notes = "个人笔记")),
            CourseEntry(Course(2, 3, "school-missing", "待确认"), emptyList(), null),
            CourseEntry(Course(3, 3, null, "手动课程"), emptyList(), null),
        )
        val changes = changesFor(previous, listOf(PlannedCourse(incoming, listOf(meeting.copy(place = "B")))))
        assertEquals(listOf(Change.Changed, Change.Missing), changes.map { it.type })
        assertEquals("个人笔记", changes.first().local?.personal?.notes)
    }

    @Test fun rejectsEmptyOfficialResponse() {
        assertThrows(IllegalStateException::class.java) {
            SchoolImport.decode("""{"term":"2026秋","courses":[]}""")
        }
    }
}

