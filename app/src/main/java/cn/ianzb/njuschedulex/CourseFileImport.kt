// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters
import org.json.JSONArray
import org.json.JSONObject

internal enum class CourseFileSource(val labelRes: Int, val descriptionRes: Int, internal val defaultName: String) {
    WakeUp(R.string.source_wakeup, R.string.source_wakeup_summary, "WakeUp 课程表"),
    Shiguang(R.string.source_shiguang, R.string.source_shiguang_summary, "拾光课程表"),
    Ics(R.string.calendar_import, R.string.calendar_import_summary, "ICS"),
}

internal fun readCourseFile(source: CourseFileSource, input: String, calendarName: String = "ICS"): IncomingSchedule {
    val clean = input.trim().removePrefix("\uFEFF")
    return when (source) {
        CourseFileSource.WakeUp -> readWakeUp(clean)
        CourseFileSource.Shiguang -> readShiguang(clean)
        CourseFileSource.Ics -> readCalendarFile(clean, calendarName)
    }
}

private fun readWakeUp(input: String): IncomingSchedule {
    val sections = input.lineSequence().filter(String::isNotBlank).toList()
    require(sections.size == 5)
    val config = JSONObject(sections[2])
    val times = readPeriods(JSONArray(sections[1]), "node")
    val courses = JSONArray(sections[3]).rows()
    val rows = JSONArray(sections[4]).rows().groupBy { it.getInt("id") }
    require(courses.isNotEmpty())
    val planned = courses.map { base ->
        val id = base.getInt("id")
        val details = rows[id].orEmpty()
        val course = Course(tableId = 0, sourceKey = id.toString(), name = base.getString("courseName").trim(),
            teacher = details.map { it.optString("teacher") }.filter(String::isNotBlank).distinct().joinToString("、"))
        val meetings = details.map { row ->
            val first = row.getInt("startWeek")
            val last = row.getInt("endWeek")
            val type = row.optInt("type", 0)
            require(first in teachingWeeks && last in first..teachingWeeks.last && type in 0..2)
            val weeks = (first..last).filter { type == 0 || it % 2 == type % 2 }
            val start = row.getInt("startNode")
            importedMeeting(row.getInt("day"), start, start + row.getInt("step") - 1, weeks, row.optString("room"))
        }
        require(course.name.isNotBlank())
        PlannedCourse(course, meetings.distinct())
    }
    return importedSchedule(config.optString("tableName"), config.optString("startDate"), config.optInt("maxWeek"), times, planned,
        CourseFileSource.WakeUp)
}

private fun readShiguang(input: String): IncomingSchedule {
    val data = JSONObject(input)
    val config = data.optJSONObject("config")
    val times = readPeriods(data.optJSONArray("timeSlots") ?: JSONArray(), "number")
    val rows = data.getJSONArray("courses").rows()
    val planned = rows.groupBy { it.getString("name").trim() to it.optString("teacher") }.map { (key, sections) ->
        require(key.first.isNotBlank())
        val course = Course(tableId = 0, sourceKey = "${key.first}\n${key.second}", name = key.first, teacher = key.second)
        val meetings = sections.map { row ->
            val weeks = row.getJSONArray("weeks").let { array -> (0 until array.length()).map { array.getInt(it) } }
            importedMeeting(row.getInt("day"), row.getInt("startSection"), row.getInt("endSection"), weeks,
                row.optString("position"))
        }
        PlannedCourse(course, meetings.distinct())
    }
    return importedSchedule(config?.optString("semesterName").orEmpty(), config?.optString("semesterStartDate").orEmpty(),
        config?.optInt("semesterTotalWeeks") ?: 0, times, planned, CourseFileSource.Shiguang)
}

private fun importedSchedule(
    name: String, firstDay: String, weeks: Int, periods: List<String>,
    courses: List<PlannedCourse>, source: CourseFileSource,
): IncomingSchedule {
    require(courses.isNotEmpty() && courses.distinctBy { it.course.sourceKey }.size == courses.size)
    if (periods.isNotEmpty()) require(courses.flatMap(PlannedCourse::meetings).all { it.end <= periods.size })
    val date = firstDay.dateOrNull()?.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    return IncomingSchedule(name.ifBlank { listOfNotNull(source.defaultName, date?.toString()).joinToString(" · ") }, courses, 0,
        date?.toString(), weeks.takeIf { it in teachingWeeks }, periods.takeIf(List<String>::isNotEmpty))
}

private fun importedMeeting(day: Int, start: Int, end: Int, weeks: List<Int>, room: String): Meeting {
    require(day in 1..7 && start in 1..30 && end in start..30 && weeks.isNotEmpty() && weeks.all { it in teachingWeeks })
    return Meeting(day = day, start = start, end = end, weeks = weeks.distinct().sorted().joinToString(","), place = room)
}

private fun readPeriods(rows: JSONArray, numberKey: String): List<String> = rows.rows()
    .sortedBy { it.getInt(numberKey) }.mapIndexed { index, item ->
        require(item.getInt(numberKey) == index + 1)
        val start = LocalTime.parse(item.getString("startTime")).withSecond(0).withNano(0)
        val end = LocalTime.parse(item.getString("endTime")).withSecond(0).withNano(0)
        "$start-$end".also { require(validPeriod(it)) }
    }.also { require(it.size <= 30) }

private fun JSONArray.rows(): List<JSONObject> {
    require(length() <= 10_000)
    return (0 until length()).map { getJSONObject(it) }
}
