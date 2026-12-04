// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.dp
import java.time.*
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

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
) {
    val strings = LocalResources.current
    val day = now.toLocalDate()
    val time = now.toLocalTime()
    val padding = LocalSchedulePagePadding.current
    val lessons = remember(table, courses, changes, day) {
        todayCourses(table, courses, changes, day.atStartOfDay(), includeFinished = true)
    }
    val classes = remember(table, courses, changes) {
        table?.let { semesterClasses(it, courses, changes) }.orEmpty()
    }
    val week = table?.let { academicWeek(it, day).takeIf { number -> number in 1..it.totalWeeks } }
    val ongoing = lessons.firstOrNull { it.isInProgressAt(time) }
    val next = classes.firstOrNull { it.date > day || it.date == day && it.lesson.start?.let { start -> start > time } == true }
    val weekStart = currentMonday(day)
    val nextWeek = weekStart.plusWeeks(1)
    val finishing = remember(classes, weekStart) {
        classes.associate { it.lesson.slot.entry.course.id to it.date }.values.count { it in weekStart..<nextWeek }
    }
    val due = remember(data.tasks, day) {
        data.tasks.byDeadline().filter { !it.completed && it.due?.substringBefore('T') == day.toString() }
    }
    val upcoming = remember(data.exams, now) { data.exams.upcoming(now) }
    val examsNextWeek = remember(data.exams, nextWeek) {
        data.exams.count { it.date.dateOrNull()?.let { date -> date in nextWeek..<nextWeek.plusWeeks(1) } == true }
    }
    val classesPanel: @Composable (Modifier) -> Unit = { modifier ->
        DashboardPanel(strings.getString(R.string.todays_classes), lessons.size, strings.getString(R.string.no_classes_today), modifier) {
            lessons.forEach {
                val state = when {
                    it.end != null && it.end <= time -> strings.getString(R.string.class_ended_prefix)
                    it.start == null -> ""
                    it.isInProgressAt(time) -> strings.getString(R.string.class_in_progress_prefix)
                    else -> strings.getString(R.string.class_upcoming_prefix)
                }
                ArrowPreference(title = it.slot.entry.course.name, summary = state + it.caption(strings),
                    startAction = { CourseColorDot(it.slot.entry.courseAccent()) },
                    onClick = { course(it.slot.entry.course.id) })
            }
        }
    }
    val tasksPanel: @Composable (Modifier) -> Unit = { modifier ->
        DashboardPanel(strings.getString(R.string.due_today), due.size, strings.getString(R.string.no_tasks_due_today), modifier) {
            due.forEach { ArrowPreference(title = it.title, summary = it.due?.substringAfter('T'), onClick = { task(it.id) }) }
        }
    }
    val examsPanel: @Composable (Modifier) -> Unit = { modifier ->
        DashboardPanel(strings.getString(R.string.upcoming_exams), upcoming.size, strings.getString(R.string.no_upcoming_exams), modifier) {
            upcoming.take(3).forEach {
                ArrowPreference(title = it.displayTitle(courses, strings), summary = it.caption(), onClick = { exam(it.id) })
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val fontScale = LocalDensity.current.fontScale
        val width = maxWidth - SchedulePageMargin * 2
        val wide = width >= (650 * fontScale).dp
        val split = width >= (320 * fontScale).dp
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = SchedulePageMargin, end = SchedulePageMargin,
                top = padding.calculateTopPadding() + ControlSpacing,
                bottom = padding.calculateBottomPadding() + SchedulePageMargin),
            verticalArrangement = Arrangement.spacedBy(SchedulePageMargin),
        ) {
            item {
                Card(Modifier.fillMaxWidth(), colors = backgroundCardColors()) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(listOfNotNull(strings.weekday(day.dayOfWeek.value),
                                week?.let { strings.getString(R.string.teaching_week_number, it) }).joinToString(" · "),
                                style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.primary)
                            Text(displayDate(day), style = MiuixTheme.textStyles.title1)
                            if (finishing > 0) Text(strings.getString(R.string.semester_finishing_courses, finishing),
                                style = MiuixTheme.textStyles.footnote1)
                            if (examsNextWeek > 0) Text(strings.getString(R.string.semester_next_week_exams, examsNextWeek),
                                style = MiuixTheme.textStyles.footnote1)
                        }
                        if (classes.isNotEmpty() && split) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                SemesterProgressRing(classes, now, 76.dp)
                                Text(strings.getString(R.string.semester_progress), style = MiuixTheme.textStyles.footnote1)
                            }
                        }
                    }
                    if (classes.isNotEmpty() && !split) {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            SemesterProgressRing(classes, now, 84.dp)
                            Text(strings.getString(R.string.semester_progress), style = MiuixTheme.textStyles.body2)
                        }
                    }
                    val featured = ongoing ?: next?.lesson
                    if (featured != null) {
                        val status = if (ongoing != null) R.string.in_class else R.string.semester_next_class
                        val date = next?.date?.takeIf { ongoing == null && it != day }?.let { displayDate(it) }
                        ArrowPreference(title = featured.slot.entry.course.name,
                            summary = listOfNotNull(strings.getString(status), date, featured.caption(strings)).joinToString(" · "),
                            startAction = { CourseColorDot(featured.slot.entry.courseAccent()) },
                            onClick = { course(featured.slot.entry.course.id) })
                    }
                    if (table == null) ArrowPreference(title = strings.getString(R.string.import_nju_timetable), onClick = onImport)
                    else ArrowPreference(title = strings.getString(R.string.today_view_schedule), onClick = {
                        if (week == null && next != null) onWeek(next.week) else onTimetable()
                    })
                }
            }
            if (wide) item {
                Row(horizontalArrangement = Arrangement.spacedBy(SchedulePageMargin)) {
                    classesPanel(Modifier.weight(1.35f))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(SchedulePageMargin)) {
                        tasksPanel(Modifier.fillMaxWidth())
                        examsPanel(Modifier.fillMaxWidth())
                    }
                }
            } else {
                item { classesPanel(Modifier.fillMaxWidth()) }
                if (split) item {
                    Row(horizontalArrangement = Arrangement.spacedBy(SchedulePageMargin)) {
                        tasksPanel(Modifier.weight(1f))
                        examsPanel(Modifier.weight(1f))
                    }
                } else {
                    item { tasksPanel(Modifier.fillMaxWidth()) }
                    item { examsPanel(Modifier.fillMaxWidth()) }
                }
            }
        }
    }
}

@Composable
private fun DashboardPanel(
    title: String, count: Int, empty: String, modifier: Modifier, content: @Composable ColumnScope.() -> Unit,
) {
    Card(modifier, colors = backgroundCardColors()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, Modifier.weight(1f), style = MiuixTheme.textStyles.subtitle)
            if (count > 0) Text(java.text.NumberFormat.getIntegerInstance(LocalResources.current.configuration.locales[0]).format(count),
                style = MiuixTheme.textStyles.subtitle, color = MiuixTheme.colorScheme.primary)
        }
        if (count == 0) Description(empty) else content()
    }
}
