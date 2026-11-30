// SPDX-License-Identifier: AGPL-3.0-only
package cn.ianzb.njuschedulex

import org.junit.Assert.*
import org.junit.Test

class CourseFileImportTest {
    @Test fun readsWakeUpBackupWithOddWeeksAndPeriodTimes() {
        val file = """
            {"name":"节次"}
            [{"node":1,"startTime":"08:00","endTime":"08:50"},{"node":2,"startTime":"09:00","endTime":"09:50"}]
            {"tableName":"大一课表","startDate":"2026-09-07","maxWeek":20}
            [{"id":3,"courseName":"线性代数"}]
            [{"id":3,"day":2,"room":"A-101","teacher":"张老师","startNode":1,"step":2,"startWeek":1,"endWeek":6,"type":1}]
        """.trimIndent()
        val parsed = readCourseFile(CourseFileSource.WakeUp, file)
        assertEquals("大一课表", parsed.term)
        assertEquals("2026-09-07", parsed.firstMonday)
        assertEquals(20, parsed.totalWeeks)
        assertEquals(listOf("08:00-08:50", "09:00-09:50"), parsed.periods)
        val meeting = parsed.courses.single().meetings.single()
        assertEquals("1,3,5", meeting.weeks)
        assertEquals(2, meeting.end)
    }

    @Test fun readsShiguangFileGroupingSessionsAndRespectsItsTimings() {
        val file = """
            {
              "courses": [
                {"id":"a","name":"大学物理","teacher":"李老师","position":"A-101","day":1,"startSection":1,"endSection":1,"weeks":[1,3]},
                {"id":"b","name":"大学物理","teacher":"李老师","position":"A-102","day":3,"startSection":1,"endSection":1,"weeks":[2,3]}
              ],
              "timeSlots": [{"number":1,"startTime":"10:30","endTime":"12:05"}],
              "config": {"semesterStartDate":"2026-09-09","semesterTotalWeeks":16}
            }
        """.trimIndent()
        val parsed = readCourseFile(CourseFileSource.Shiguang, file)
        assertEquals("2026-09-07", parsed.firstMonday)
        assertEquals(16, parsed.totalWeeks)
        assertEquals(listOf("10:30-12:05"), parsed.periods)
        assertEquals(listOf("A-101", "A-102"), parsed.courses.single().meetings.map(Meeting::place))
        assertThrows(IllegalArgumentException::class.java) {
            readCourseFile(CourseFileSource.Shiguang, file.replace("\"day\":3", "\"day\":8"))
        }
    }
}

