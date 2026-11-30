package cn.ianzb.njuschedulex

import org.junit.Assert.*
import org.junit.Test

class SchoolImportTest {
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

