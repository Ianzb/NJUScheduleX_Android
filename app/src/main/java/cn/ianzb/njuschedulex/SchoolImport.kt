// SPDX-License-Identifier: Apache-2.0

package cn.ianzb.njuschedulex

import java.net.URI
import java.security.MessageDigest
import org.json.JSONObject
import org.json.JSONTokener

internal fun formatWeekRanges(raw: String): String {
    val weeks = SchoolImport.parseWeeks(raw) ?: return raw
    if (weeks.isEmpty()) return ""
    val ranges = mutableListOf<IntRange>()
    var start = weeks.first()
    var end = start
    for (week in weeks.drop(1)) {
        if (week != end + 1) {
            ranges += start..end
            start = week
        }
        end = week
    }
    ranges += start..end
    return ranges.joinToString(", ") { if (it.first == it.last) "${it.first}" else "${it.first}-${it.last}" }
}

enum class SchoolSource(
    val labelRes: Int,
    val descriptionRes: Int,
    val entry: String,
    private val destination: String,
    private val redirect: String? = null,
) {
    MobileApp(
        R.string.school_mobile, R.string.school_mobile_summary,
        "https://ehallapp.nju.edu.cn/gsapp/sys/yddwdkbappnju/*default/index.do",
        "https://ehallapp.nju.edu.cn/gsapp/sys/yddwdkbappnju/*default/index.do",
    ),
    UndergraduateOffice(
        R.string.school_undergrad_academics, R.string.school_undergrad_academics_summary,
        "https://authserver.nju.edu.cn/authserver/login?service=https%3A%2F%2Fehallapp.nju.edu.cn%2Fjwapp%2Fsys%2Fwdkb%2F*default%2Findex.do%23%2Fxskcb",
        "https://ehallapp.nju.edu.cn/jwapp/sys/wdkb/*default/index.do#/xskcb",
    ),
    UndergraduateSelection(
        R.string.school_undergrad_enrollment, R.string.school_undergrad_enrollment_summary,
        "https://xk.nju.edu.cn",
        "https://xk.nju.edu.cn/xsxkapp/sys/xsxkapp/*default/grablessons.do",
    ),
    GraduateOffice(
        R.string.school_grad_academics, R.string.school_grad_academics_summary,
        "https://authserver.nju.edu.cn/authserver/login?service=https%3A%2F%2Fehallapp.nju.edu.cn%2Fgsapp%2Fsys%2Fwdkbapp%2F*default%2Findex.do%23%2Fxskcb",
        "https://ehallapp.nju.edu.cn/gsapp/sys/wdkbapp/*default/index.do#/xskcb",
    ),
    GraduateSelection(
        R.string.school_grad_enrollment, R.string.school_grad_enrollment_summary,
        "https://yjsxk.nju.edu.cn/yjsxkapp/sys/xsxkapp/index_nju.html",
        "https://yjsxk.nju.edu.cn/yjsxkapp/sys/xsxkapp/xsxkCourse/loadStdCourseInfo.do",
        "https://yjsxk.nju.edu.cn/yjsxkapp/sys/xsxkapp/course_nju.html",
    );

    fun allows(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val hostname = uri.host?.lowercase() ?: return false
        return uri.scheme == "https" && uri.userInfo == null && uri.port in setOf(-1, 443) &&
            (hostname == "nju.edu.cn" || hostname.endsWith(".nju.edu.cn"))
    }

    fun canRead(url: String?): Boolean = url != null && matches(url, destination)

    fun canConnect(url: String?): Boolean = url != null && when (this) {
        MobileApp, UndergraduateOffice, GraduateOffice -> matches(url, destination.substringBefore('#'))
        GraduateSelection -> canRead(url) || redirect?.let { matches(url, it) } == true
        UndergraduateSelection -> canRead(url)
    }

    private fun matches(url: String, endpoint: String): Boolean {
        if (!allows(url)) return false
        val actual = URI(url)
        val expected = URI(endpoint)
        return actual.host.equals(expected.host, ignoreCase = true) && actual.path == expected.path &&
            (expected.fragment == null || actual.fragment?.substringBefore('?') == expected.fragment)
    }
}

data class IncomingSchedule(
    val term: String,
    val courses: List<PlannedCourse>,
    val warnings: Int,
    val firstMonday: String? = null,
    val totalWeeks: Int? = null,
    val periods: List<String>? = null,
)

internal open class SchoolReadFailure(private val labelRes: Int, message: String) : IllegalStateException(message) {
    open fun display(strings: android.content.res.Resources): String = strings.getString(labelRes)
}

internal class SchoolEmptyTerm(private val term: String) : SchoolReadFailure(
    R.string.school_timetable_empty,
    if (term.isBlank()) "学校返回的课表为空。" else "学校未返回「$term」的课程。",
) {
    override fun display(strings: android.content.res.Resources): String = if (term.isBlank()) super.display(strings)
    else strings.getString(R.string.school_term_empty, term)

    fun syncStatus() = if (term.isBlank()) SyncStatus(SyncState.Empty) else SyncStatus(SyncState.EmptyTerm, term)
}

object SchoolImport {
    private val weekPart = Regex("""(\d{1,2})(?:\s*-\s*(\d{1,2}))?\s*周?\s*(?:\(?([单双])\)?周?)?""")
    private val weeksText = """(?:\d{1,2}(?:\s*-\s*\d{1,2})?\s*周?\s*(?:\(?[单双]\)?周?)?)(?:\s*,\s*\d{1,2}(?:\s*-\s*\d{1,2})?\s*周?\s*(?:\(?[单双]\)?周?)?)*"""
    private val dayMarkers = Regex("""(?:星期|周)[一二三四五六日天]\s*[\[(]?\s*\d""")
    private val dayFirst = Regex("""^(?:周|星期)([一二三四五六日天])\s*(\d+)(?:\s*-\s*(\d+))?\s*节\s*($weeksText)\s*(.*)$""")
    private val weekFirst = Regex("""^($weeksText)\s*(?:星期|周)([一二三四五六日天])\s*\[?(\d+)(?:\s*-\s*(\d+))?\s*节\]?\s*(.*)$""")

    fun parseWeeks(raw: String): List<Int>? {
        val normalized = normalize(raw)
        if (normalized.isBlank()) return emptyList()
        val result = sortedSetOf<Int>()
        for (part in normalized.split(',')) {
            val match = weekPart.matchEntire(part.trim()) ?: return null
            val first = match.groupValues[1].toInt()
            val last = match.groupValues[2].toIntOrNull() ?: first
            if (first !in 1..53 || last !in first..53) return null
            val parity = mapOf("单" to 1, "双" to 0)[match.groupValues[3]]
            result += (first..last).filter { parity == null || it % 2 == parity }
        }
        return result.toList().takeIf { it.isNotEmpty() }
    }

    fun parseMeetings(raw: String): Pair<List<Meeting>, Int> {
        if (raw.isBlank()) return listOf(Meeting(day = 0, start = 0, end = 0, weeks = "", place = "")) to 0
        var warnings = 0
        val meetings = normalize(raw, multiline = true).split(Regex("[;\\n]+")).flatMap { section ->
            val markers = dayMarkers.findAll(section).map { it.range.first }.toList()
            if (markers.size > 1 && markers.first() == 0) {
                markers.zip(markers.drop(1) + section.length).map { (start, end) -> section.substring(start, end) }
            } else listOf(section)
        }.mapNotNull { chunk ->
            val value = chunk.trim(' ', ',', '\t')
            if (value.isBlank()) return@mapNotNull null
            val meeting = if (value.contains("自由时间") && !dayMarkers.containsMatchIn(value)) {
                val weeks = Regex(weeksText).find(value)?.value?.let(::parseWeeks).orEmpty()
                Meeting(day = 0, start = 0, end = 0, weeks = weeks.joinToString(","), place = "")
            } else {
                val weekdayFirst = dayFirst.matchEntire(value)?.destructured
                val scheduleFirst = weekFirst.matchEntire(value)?.destructured
                when {
                    weekdayFirst != null -> {
                        val (day, start, end, weeks, place) = weekdayFirst
                        scheduled(day, start, end, weeks, place)
                    }
                    scheduleFirst != null -> {
                        val (weeks, day, start, end, place) = scheduleFirst
                        scheduled(day, start, end, weeks, place)
                    }
                    else -> null
                }
            }
            if (meeting == null) warnings++
            meeting
        }.distinct()
        return meetings to warnings
    }

    fun decode(webViewValue: String): IncomingSchedule {
        val outer = JSONTokener(webViewValue).nextValue()
        val result = when (outer) {
            is JSONObject -> outer
            is String -> JSONObject(outer)
            else -> throw SchoolReadFailure(R.string.school_page_waiting, "Timetable not returned")
        }
        if (result.has("error")) throw SchoolReadFailure(R.string.school_open_timetable, "School timetable unavailable")
        val term = result.value("term")
        val rows = result.getJSONArray("courses")
        if (rows.length() == 0) throw SchoolEmptyTerm(term)
        val courses = mutableListOf<PlannedCourse>()
        var warnings = 0
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index)
            val name = row?.value("name").orEmpty()
            if (row == null || name.isBlank()) {
                warnings++
                continue
            }
            val schedule = row.value("schedule")
            val (meetings, issues) = parseMeetings(schedule)
            warnings += issues
            val arranged = meetings.ifEmpty { listOf(Meeting(day = 0, start = 0, end = 0, weeks = "", place = "")) }
            val code = row.value("code")
            val section = row.value("section")
            val teacher = row.value("teacher")
            val key = when {
                code.isBlank() -> null
                section.isNotBlank() -> identity("section", code, section)
                else -> identity("code", code, name, teacher)
            }
            courses += PlannedCourse(
                Course(tableId = 0, sourceKey = key, name = name, teacher = teacher, code = code,
                    examTime = row.value("examTime"), examPlace = row.value("examPlace"), sourceNotes = row.value("notes")),
                arranged,
                scheduleComplete = issues == 0,
            )
        }
        val grouped = courses.groupBy {
            val course = it.course
            course.sourceKey ?: identity("group", course.name, course.teacher, course.sourceNotes)
        }.values.map { group ->
            val first = group.first().course
            val details = first.copy(
                examTime = group.firstNotNullOfOrNull { it.course.examTime.takeIf(String::isNotBlank) }.orEmpty(),
                examPlace = group.firstNotNullOfOrNull { it.course.examPlace.takeIf(String::isNotBlank) }.orEmpty(),
                sourceNotes = group.map { it.course.sourceNotes }.filter(String::isNotBlank).distinct().joinToString("\n"),
            )
            val meetings = group.flatMap { it.meetings }.distinct()
            PlannedCourse(
                details.copy(sourceKey = first.sourceKey ?: identity("exact", details.toString(), meetings.toString())),
                meetings,
                scheduleComplete = group.all { it.scheduleComplete },
            )
        }
        if (grouped.isEmpty()) throw SchoolReadFailure(R.string.school_course_names_missing, "学校返回了课程记录，但缺少可识别的课程名称。")
        return IncomingSchedule(term, grouped, warnings)
    }

    private fun scheduled(day: String, start: String, end: String, weeks: String, place: String): Meeting? {
        val weekday = "一二三四五六日天".indexOf(day).coerceAtMost(6) + 1
        val first = start.toIntOrNull()?.takeIf { it in 1..30 } ?: return null
        val last = end.ifBlank { start }.toIntOrNull()?.takeIf { it in first..30 } ?: return null
        val active = parseWeeks(weeks) ?: return null
        return Meeting(day = weekday, start = first, end = last, weeks = active.joinToString(","), place = place.trim())
    }

    private fun normalize(value: String, multiline: Boolean = false): String = value.trim()
        .replace('，', ',').replace('；', ';').replace('（', '(').replace('）', ')')
        .replace('［', '[').replace('］', ']').replace('–', '-').replace('—', '-').replace('－', '-')
        .replace('\u00a0', ' ')
        .replace(if (multiline) Regex("[ \t]+") else Regex("\\s+"), " ")

    private fun JSONObject.value(key: String) = optString(key, "").trim().takeUnless { it == "null" }.orEmpty()

    private fun identity(vararg parts: String): String = MessageDigest.getInstance("SHA-256")
        .digest(parts.joinToString("\u0000").toByteArray())
        .joinToString("") { "%02x".format(it) }
}
