package cn.ianzb.njuschedulex

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class NativeScheduleSyncTest {
    @Test fun parsesOfficeSchedulePayloadWithoutAWebView() {
        val rows = JSONArray(
            """[{"KCH":"CS101","JXBID":"A01","KCM":"程序设计","SKJS":"00001",
                "SKJS_DISPLAY":"张老师","ZCXQJCDD":"1-16周 星期一 3-4节 计算机楼101"}]""",
        )
        val result = NativeScheduleClient.decodeRows("2026-2027学年第1学期", rows)
        assertEquals(0, result.warnings)
        assertEquals("2026-2027学年第1学期", result.term)
        val entry = result.courses.single()
        assertEquals("张老师", entry.course.teacher)
        assertEquals("CS101", entry.course.code)
        val meeting = entry.meetings.single()
        assertEquals("计算机楼101", meeting.place)
        assertEquals(listOf(1, 3, 4), listOf(meeting.day, meeting.start, meeting.end))
        assertTrue(meeting.occurs(16))
        assertFalse(meeting.occurs(17))
    }

    @Test fun importsTeachingClassNamesAndTheObservedScheduleFormats() {
        val rows = JSONArray(
            """
            [
              {"KCH":"A100","JXBID":"a1","JXBMC":"大学英语",
               "ZCXQJCDD":"周二 3-4节 1-16周 教室A,周四 5-6节 2-16周(双) 教室B"},
              {"KCH":"B100","JXBID":"b1","JXBMC":"实验课程","ZCXQJCDD":"自由时间 1-4周"},
              {"KCH":"C100","JXBID":"c1","JXBMC":"时间待核对","ZCXQJCDD":"学校扩展格式"}
            ]
            """.trimIndent(),
        )
        val result = NativeScheduleClient.decodeRows("示例学期", rows)
        assertEquals(listOf("大学英语", "实验课程", "时间待核对"), result.courses.map { it.course.name })
        assertEquals(listOf(2, 4), result.courses[0].meetings.map { it.day })
        assertEquals("教室B", result.courses[0].meetings[1].place)
        assertEquals("1,2,3,4", result.courses[1].meetings.single().weeks)
        assertEquals(0, result.courses[2].meetings.single().day)
        assertFalse(result.courses[2].scheduleComplete)
        assertEquals(1, result.warnings)
    }

    @Test fun emptyTermAndUnrecognizedRecordsHaveSeparateMessages() {
        val empty = assertThrows(SchoolEmptyTerm::class.java) {
            NativeScheduleClient.decodeRows("示例学期", JSONArray())
        }
        assertTrue(empty.message.orEmpty().contains("示例学期"))
        val malformed = assertThrows(IllegalStateException::class.java) {
            NativeScheduleClient.decodeRows("示例学期", JSONArray("""[{"KCH":"A100"}]"""))
        }
        assertTrue(malformed.message.orEmpty().contains("课程名称"))
    }

    @Test fun nativeRetrievalCanStartBeforeTheWebScheduleRenders() {
        val source = SchoolSource.UndergraduateOffice
        assertTrue(source.canConnect("https://ehallapp.nju.edu.cn/jwapp/sys/wdkb/*default/index.do"))
        assertFalse(source.canConnect(source.entry))
        assertFalse(source.canConnect("https://example.org/jwapp/sys/wdkb/*default/index.do"))
        assertFalse(SchoolSource.UndergraduateSelection.supportsNativeSync)
    }
}
