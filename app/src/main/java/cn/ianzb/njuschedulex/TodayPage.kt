// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import androidx.compose.ui.platform.LocalResources
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import java.time.*
import top.yukonga.miuix.kmp.preference.ArrowPreference

internal data class TodayCourse(val slot: CourseSlot, val start: LocalTime?, val end: LocalTime?) {
    fun isInProgressAt(time: LocalTime): Boolean = start != null && end != null && time >= start && time < end

    fun caption(strings: android.content.res.Resources) = listOfNotNull(
        if (start != null && end != null) "$start–$end" else strings.periodLabel(slot.meeting),
        slot.meeting.place.takeIf(String::isNotBlank),
    ).joinToString(" · ")
}

internal fun CourseSlot.withPeriodTimes(periods: List<String>): TodayCourse = TodayCourse(
    this,
    periods.getOrNull(meeting.start - 1)?.substringBefore('-')?.timeOrNull(),
    periods.getOrNull(meeting.end - 1)?.substringAfter('-')?.timeOrNull(),
)

internal fun activeWeekSlots(
    slots: List<CourseSlot>, monday: LocalDate, periods: List<String>, now: LocalDateTime,
): Set<CourseSlot> {
    val day = now.dayOfWeek.value
    if (now.toLocalDate() != monday.plusDays(day - 1L)) return emptySet()
    return slots.filterTo(mutableSetOf()) {
        it.meeting.day == day && it.withPeriodTimes(periods).isInProgressAt(now.toLocalTime())
    }
}

internal fun todayCourses(table: Timetable?, courses: List<CourseEntry>, changes: List<ScheduleChange>,
    now: LocalDateTime, includeFinished: Boolean = false): List<TodayCourse> {
    table ?: return emptyList()
    val week = academicWeek(table, now.toLocalDate())
    if (week !in 1..table.totalWeeks) return emptyList()
    val times = table.periodTimes()
    return visibleSlots(table, courses, changes, week).filter { it.meeting.day == now.dayOfWeek.value }
        .map { it.withPeriodTimes(times) }.filter { includeFinished || it.end == null || it.end > now.toLocalTime() }
}

@Composable
internal fun TodayPage(
    table: Timetable?, courses: List<CourseEntry>, changes: List<ScheduleChange>, data: StudySnapshot,
    now: LocalDateTime, course: (Long) -> Unit, task: (Long) -> Unit, exam: (Long) -> Unit,
    onTimetable: () -> Unit, onImport: () -> Unit,
    onWeek: (Int) -> Unit,
) = PageList {
    val strings = LocalResources.current
    val lessons = todayCourses(table, courses, changes, now, includeFinished = true)
    val week = table?.let { current -> academicWeek(current, now.toLocalDate()).takeIf { it in 1..current.totalWeeks } }
    val header = listOfNotNull(displayDate(now.toLocalDate()), week?.let {
        stringResource(R.string.teaching_week_number, it)
    }).joinToString(" · ")
    Group(header) {
        if (table == null) ArrowPreference(title = strings.getString(R.string.import_nju_timetable), onClick = onImport)
        else ArrowPreference(title = stringResource(R.string.today_view_schedule), onClick = onTimetable)
    }
    Group(strings.getString(R.string.todays_classes)) {
        if (lessons.isEmpty()) Description(strings.getString(R.string.no_classes_today))
        lessons.forEach {
            val state = when {
                it.end != null && it.end <= now.toLocalTime() -> strings.getString(R.string.class_ended_prefix)
                it.start == null -> ""
                it.start <= now.toLocalTime() -> strings.getString(R.string.class_in_progress_prefix)
                else -> strings.getString(R.string.class_upcoming_prefix)
            }
            ArrowPreference(title = it.slot.entry.course.name, summary = state + it.caption(strings),
                startAction = { CourseColorDot(it.slot.entry.courseAccent()) },
                onClick = { course(it.slot.entry.course.id) })
        }
    }
    Group(strings.getString(R.string.due_today)) {
        val items = data.tasks.byDeadline().filter {
            !it.completed && it.due?.substringBefore('T') == now.toLocalDate().toString()
        }
        if (items.isEmpty()) Description(strings.getString(R.string.no_tasks_due_today))
        items.forEach { ArrowPreference(title = it.title, summary = it.due?.substringAfter('T'), onClick = { task(it.id) }) }
    }
    Group(strings.getString(R.string.upcoming_exams)) {
        val upcoming = data.exams.upcoming(now).take(3)
        if (upcoming.isEmpty()) Description(strings.getString(R.string.no_upcoming_exams))
        upcoming.forEach { next ->
            ArrowPreference(title = next.displayTitle(courses, strings), summary = next.caption(), onClick = { exam(next.id) })
        }
    }
    if (table != null) SemesterProgress(table, courses, changes, data.exams, now, onWeek)
}
