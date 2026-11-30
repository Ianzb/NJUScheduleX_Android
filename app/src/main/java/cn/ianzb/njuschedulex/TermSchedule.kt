// SPDX-License-Identifier: AGPL-3.0-only
package cn.ianzb.njuschedulex

import java.time.LocalTime

internal const val DefaultTermWeeks = 18
internal val teachingWeeks = 1..53
internal val njuPeriods = listOf(
    "08:00-08:50", "09:00-09:50", "10:10-11:00", "11:10-12:00",
    "14:00-14:50", "15:00-15:50", "16:10-17:00", "17:10-18:00",
    "18:30-19:20", "19:30-20:20", "20:30-21:20", "21:30-22:20",
)
internal val njuPeriodText = njuPeriods.joinToString("\n")

internal fun Timetable.periodTimes(): List<String> = if (periods.isBlank()) njuPeriods else periods.lines()

internal data class PeriodDraft(val originalNumber: Int?, val time: String)

internal fun List<PeriodDraft>.chronologicalPeriods(): List<PeriodDraft> =
    sortedWith(compareBy({ it.time.substringBefore('-').timeOrNull() ?: LocalTime.MAX },
        { it.time.substringAfter('-').timeOrNull() ?: LocalTime.MAX }))

internal fun periodsOverlap(first: String, second: String): Boolean {
    if (!validPeriod(first) || !validPeriod(second)) return false
    return first.substringBefore('-') < second.substringAfter('-') &&
        second.substringBefore('-') < first.substringAfter('-')
}

internal fun Map<Int, Int>.remapPeriodRange(start: Int, end: Int): IntRange {
    val mappedStart = this[start] ?: throw TermValidation(R.string.term_period_in_use, start)
    for (period in start..end) {
        val mapped = this[period] ?: throw TermValidation(R.string.term_period_in_use, period)
        if (mapped != mappedStart + (period - start)) {
            throw TermValidation(R.string.term_period_breaks_session, start, end)
        }
    }
    return mappedStart..(mappedStart + end - start)
}

internal fun Iterable<Meeting>.lastScheduledWeek(): Int =
    maxOfOrNull { SchoolImport.parseWeeks(it.weeks)?.lastOrNull() ?: 1 } ?: 1

internal fun Timetable.minimumWeeks(entries: List<CourseEntry>, changes: List<ScheduleChange>): Int =
    maxOf(entries.flatMap(CourseEntry::meetings).lastScheduledWeek(), changes.maxOfOrNull {
        maxOf(it.originalWeek, it.newDate?.dateOrNull()?.let { date -> academicWeek(this, date) } ?: 1)
    } ?: 1)

internal fun validPeriod(value: String): Boolean {
    val parts = value.split('-')
    if (parts.size != 2 || parts.any { !it.matches(Regex("""\d{2}:\d{2}""")) }) return false
    return runCatching { LocalTime.parse(parts[0]) < LocalTime.parse(parts[1]) }.getOrDefault(false)
}
