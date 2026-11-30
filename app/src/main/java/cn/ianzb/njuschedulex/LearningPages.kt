// SPDX-License-Identifier: AGPL-3.0-only
package cn.ianzb.njuschedulex

import androidx.compose.ui.platform.LocalResources
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.time.*
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.*
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.glass.GlassTabRow
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.CheckboxPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

private fun StudyTask.caption(strings: android.content.res.Resources) =
    due?.replace('T', ' ') ?: strings.getString(R.string.no_due_date)
internal fun Exam.caption() = listOfNotNull(
    date, time?.let { start -> endTime?.let { "$start–$it" } ?: start }, place.takeIf(String::isNotBlank),
).joinToString(" · ")

internal fun Exam.displayTitle(courses: List<CourseEntry>, strings: android.content.res.Resources): String {
    val name = courses.firstOrNull { it.course.id == courseId }?.course?.name
    val category = localizedTitle(strings)
    return if (name.isNullOrBlank() || category == name) category else "$name · $category"
}

@Composable
internal fun LearningPage(
    examsSelected: Boolean,
    data: StudySnapshot,
    courses: List<CourseEntry>,
    onTask: (Long) -> Unit,
    onToggle: (StudyTask) -> Unit,
    onExam: (Long) -> Unit,
    onConfirmImported: (Course) -> Unit,
    onCourse: (Long) -> Unit,
) = PageList {
    val strings = LocalResources.current
    if (examsSelected) {
        PageAction(strings.getString(R.string.add_exam), MiuixIcons.Glass.Add) { onExam(0) }
        val upcoming = data.exams.upcoming()
        val previous = data.exams.filterNot { it in upcoming }.sortedByDescending(Exam::date)
        listOf(strings.getString(R.string.upcoming_exams) to upcoming, strings.getString(R.string.past_exams) to previous).forEach { (label, rows) ->
            if (rows.isNotEmpty()) Group(label) {
                rows.forEach { exam -> ArrowPreference(title = exam.displayTitle(courses, strings), summary = exam.caption(),
                    onClick = { onExam(exam.id) }) }
            }
        }
        val imports = courses.map(CourseEntry::course).filter { it.examTime.isNotBlank() || it.examPlace.isNotBlank() }
        if (imports.isNotEmpty()) Group(strings.getString(R.string.imported_exam_info)) {
            imports.forEach { course ->
                ArrowPreference(title = course.name, summary = listOf(course.examTime, course.examPlace)
                    .filter(String::isNotBlank).joinToString(" · "), onClick = { onCourse(course.id) })
                if (data.exams.none { it.courseId == course.id }) {
                    ArrowPreference(title = strings.getString(R.string.confirm_imported_exam_date, course.name), onClick = { onConfirmImported(course) })
                }
            }
        }
        if (data.exams.isEmpty() && imports.isEmpty()) Description(strings.getString(R.string.no_exams))
    } else {
        PageAction(strings.getString(R.string.add_task), MiuixIcons.Glass.Add) { onTask(0) }
        val now = LocalDateTime.now()
        val groups = data.tasks.byDeadline().groupBy {
            when {
                it.completed -> 3
                it.due == null -> 2
                LocalDateTime.parse(it.due) < now -> 0
                else -> 1
            }
        }
        listOf(strings.getString(R.string.overdue), strings.getString(R.string.due_soon), strings.getString(R.string.no_due_date), strings.getString(R.string.completed)).forEachIndexed { index, title ->
            groups[index]?.let { rows -> Group(title) {
                rows.forEach { task ->
                    CheckboxPreference(checked = task.completed, onCheckedChange = { onToggle(task) },
                        title = task.title, summary = task.caption(strings), endActions = {
                            InlineIconAction(strings.getString(R.string.details), MiuixIcons.Glass.ChevronForward) { onTask(task.id) }
                        })
                }
            } }
        }
        if (data.tasks.isEmpty()) Description(strings.getString(R.string.no_tasks))
    }
}

@Composable
private fun LinkedCourse(courses: List<CourseEntry>, selected: Long?, onChange: (Long?) -> Unit) {
    val strings = LocalResources.current
    val ids = listOf(null) + courses.map { it.course.id }
    GlassDropdownPreference(
        title = strings.getString(R.string.linked_course), items = listOf(strings.getString(R.string.no_linked_course)) + courses.map { it.course.name },
        selectedIndex = ids.indexOf(selected).coerceAtLeast(0), onSelectedIndexChange = { onChange(ids[it]) },
        backdrop = LocalScheduleBackdrop.current,
    )
}

@Composable
internal fun StudyTaskEditor(
    original: StudyTask,
    courses: List<CourseEntry>,
    save: suspend (StudyTask) -> Unit,
    remove: suspend () -> Unit,
) = PageList {
    val strings = LocalResources.current
    var title by rememberSaveable { mutableStateOf(original.title) }
    var notes by rememberSaveable { mutableStateOf(original.notes) }
    var due by rememberSaveable { mutableStateOf(original.due?.replace('T', ' ').orEmpty()) }
    var reminder by rememberSaveable { mutableStateOf(original.reminderMinutes?.toString().orEmpty()) }
    var course by rememberSaveable { mutableStateOf(original.courseId) }
    var completed by rememberSaveable { mutableStateOf(original.completed) }
    val action = rememberLearningAction()
    var invalidField by remember { mutableStateOf<String?>(null) }
    action.error?.let { FormFields { EditorError(it) } }
    Group(strings.getString(R.string.task_details)) {
        LinkedCourse(courses, course) { course = it }
        FormFields {
            Input(strings.getString(R.string.title), title) { title = it; invalidField = null }
            if (invalidField == "title") EditorError(strings.getString(R.string.enter_title))
            Input(strings.getString(R.string.notes), notes) { notes = it }
            Input(strings.getString(R.string.reminder_minutes), reminder) { reminder = it; invalidField = null }
            if (invalidField == "reminder") EditorError(strings.getString(R.string.task_reminder_invalid))
        }
        DateTimePreferences(due.dateTimeOrNull(), optional = true) {
            due = it?.toString().orEmpty()
            invalidField = null
            if (it == null) reminder = ""
        }
        if (invalidField == "date") FormFields { EditorError(strings.getString(R.string.invalid_due_time)) }
        SwitchPreference(title = strings.getString(R.string.completed), checked = completed, onCheckedChange = { completed = it })
    }
    val dirty = title != original.title || notes != original.notes ||
        due.dateTimeOrNull() != original.due?.dateTimeOrNull() ||
        reminder != original.reminderMinutes?.toString().orEmpty() ||
        course != original.courseId || completed != original.completed
    RegisterEditorActions(dirty, action.busy) {
        val deadline = due.dateTimeOrNull()
        val minutes = reminder.toIntOrNull()?.takeIf { it in 0..10080 }
        invalidField = when {
            title.isBlank() -> "title"
            due.isNotBlank() && deadline == null -> "date"
            reminder.isNotBlank() && (minutes == null || deadline == null) -> "reminder"
            else -> null
        }
        if (invalidField == null) action.run {
            save(original.copy(title = title.trim(), notes = notes, courseId = course, due = deadline?.toString(),
                reminderMinutes = minutes, completed = completed))
        }
    }
    if (original.id != 0L) StudyDelete(strings.getString(R.string.delete_task), action, remove)
}

@Composable
internal fun ExamEditor(
    original: Exam,
    courses: List<CourseEntry>,
    tasks: List<StudyTask>,
    onReview: () -> Unit,
    save: suspend (Exam, Long?) -> Unit,
    remove: suspend () -> Unit,
) = PageList {
    val strings = LocalResources.current
    val examTypes = listOf(stringResource(R.string.exam_midterm), stringResource(R.string.exam_final))
    val initialType = ExamType.entries.indexOfFirst { it.name == original.type }.takeIf { it >= 0 } ?: when (original.title) {
        "期中考试", "Midterm exam" -> 0
        "期末考试", "Final exam" -> 1
        else -> -1
    }
    var typeIndex by rememberSaveable { mutableIntStateOf(initialType) }
    var date by rememberSaveable { mutableStateOf(original.date) }
    var time by rememberSaveable { mutableStateOf(original.time.orEmpty()) }
    var endTime by rememberSaveable { mutableStateOf(original.endTime.orEmpty()) }
    var place by rememberSaveable { mutableStateOf(original.place) }
    var notes by rememberSaveable { mutableStateOf(original.notes) }
    var reminder by rememberSaveable { mutableStateOf(original.reminderMinutes?.toString().orEmpty()) }
    var course by rememberSaveable { mutableStateOf(original.courseId) }
    val action = rememberLearningAction()
    var invalidField by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<Pair<Exam, Long>?>(null) }
    val linked = tasks.filter { it.examId == original.id && original.id != 0L }
    action.error?.let { FormFields { EditorError(it) } }
    Group(strings.getString(R.string.exam_information)) {
        LinkedCourse(courses, course) { course = it }
        GlassDropdownPreference(
            title = stringResource(R.string.exam_type),
            items = listOf(stringResource(R.string.choose_exam_type)) + examTypes,
            selectedIndex = typeIndex + 1,
            onSelectedIndexChange = { typeIndex = it - 1; invalidField = null },
            backdrop = LocalScheduleBackdrop.current,
        )
        if (invalidField == "type") FormFields { EditorError(strings.getString(R.string.choose_exam_type)) }
        DatePreference(stringResource(R.string.exam_date), date.dateOrNull()) {
            date = it.toString()
            invalidField = null
        }
        if (invalidField == "date") FormFields { EditorError(strings.getString(R.string.choose_exam_date)) }
        TimePreference(strings.getString(R.string.start_time), time.timeOrNull()) { time = it.toString(); invalidField = null }
        if (invalidField == "start") FormFields { EditorError(strings.getString(R.string.choose_start_time)) }
        TimePreference(strings.getString(R.string.end_time), endTime.timeOrNull()) { endTime = it.toString(); invalidField = null }
        if (invalidField == "end") FormFields { EditorError(strings.getString(R.string.choose_end_after_start)) }
        FormFields {
            Input(strings.getString(R.string.location), place) { place = it }
            Input(strings.getString(R.string.notes), notes) { notes = it }
            Input(strings.getString(R.string.reminder_minutes), reminder) { reminder = it; invalidField = null }
            if (invalidField == "reminder") EditorError(strings.getString(R.string.invalid_reminder_minutes))
        }
    }
    if (original.id != 0L) {
        PageAction(strings.getString(R.string.generate_study_plan), MiuixIcons.Glass.Add,
            enabled = !action.busy, summary = strings.getString(R.string.generate_study_plan_summary), onClick = onReview)
        if (linked.isNotEmpty()) Group(strings.getString(R.string.review_plan)) {
            linked.forEach { Description(it.title + " · " + it.caption(strings)) }
        }
    }
    val dirty = typeIndex != initialType || date != original.date ||
        time.timeOrNull() != original.time?.timeOrNull() ||
        endTime.timeOrNull() != original.endTime?.timeOrNull() ||
        place != original.place || notes != original.notes || course != original.courseId ||
        reminder != original.reminderMinutes?.toString().orEmpty()
    RegisterEditorActions(dirty, action.busy) {
        val title = examTypes.getOrNull(typeIndex)
        val day = date.dateOrNull()
        val start = time.timeOrNull()
        val end = endTime.timeOrNull()
        val minutes = reminder.toIntOrNull()?.takeIf { it in 0..10080 }
        invalidField = when {
            title == null -> "type"
            day == null -> "date"
            start == null -> "start"
            end == null || end <= start -> "end"
            reminder.isNotBlank() && minutes == null -> "reminder"
            else -> null
        }
        if (title != null && day != null && start != null && end != null && invalidField == null) {
            val revised = original.copy(title = title, type = ExamType.entries[typeIndex].name, date = day.toString(), time = start.toString(), endTime = end.toString(),
                place = place.trim(), notes = notes, courseId = course, reminderMinutes = minutes)
            val days = original.date.dateOrNull()?.let { ChronoUnit.DAYS.between(it, day) } ?: 0
            if (days != 0L && linked.any { !it.completed && it.due != null }) pending = revised to days
            else action.run { save(revised, null) }
        }
    }
    if (original.id != 0L) StudyDelete(strings.getString(R.string.delete_exam), action, remove)
    var shiftAfterDismiss by remember { mutableStateOf<Boolean?>(null) }
    RetainedDialog(pending) { (exam, days), show, finish ->
        top.yukonga.miuix.kmp.glass.GlassDialog(show = show, backdrop = LocalScheduleBackdrop.current,
            title = strings.getString(R.string.move_study_tasks_title), summary = strings.getString(R.string.move_study_tasks_summary),
            onDismissRequest = { pending = null }, onDismissFinished = {
                val shouldShift = shiftAfterDismiss
                shiftAfterDismiss = null
                finish()
                if (shouldShift != null) action.run { save(exam, days.takeIf { shouldShift }) }
            }) {
            DialogActions {
                DialogAction(strings.getString(R.string.move_exam_only),
                    { shiftAfterDismiss = false; pending = null }, Modifier.weight(1f), enabled = show)
                DialogAction(strings.getString(R.string.move_exam_and_tasks),
                    { shiftAfterDismiss = true; pending = null }, Modifier.weight(1f), enabled = show)
            }
        }
    }
}

@Composable
internal fun ReviewPage(exam: Exam, existing: List<StudyTask>, save: suspend (List<StudyTask>) -> Unit) = PageList {
    val strings = LocalResources.current
    val initial = remember(exam.id) { reviewDrafts(exam, existing, LocalDateTime.now(), strings) }
    var drafts by remember(exam.id) { mutableStateOf(initial) }
    val action = rememberLearningAction()
    var showErrors by remember { mutableStateOf(false) }
    val invalid = if (showErrors) drafts.firstOrNull { it.title.isBlank() || it.due?.dateTimeOrNull() == null } else null
    action.error?.let { FormFields { EditorError(it) } }
    if (drafts.isEmpty()) Description(strings.getString(R.string.no_study_plan_tasks))
    drafts.forEach { item -> key(item.step) {
        fun edit(revised: StudyTask) { drafts = drafts.map { if (it.step == revised.step) revised else it } }
        Group(strings.getQuantityString(R.plurals.before_exam_days, item.step ?: 0, item.step ?: 0)) {
            FormFields {
                Input(strings.getString(R.string.title), item.title) { edit(item.copy(title = it)) }
                if (invalid == item && item.title.isBlank()) EditorError(strings.getString(R.string.enter_title))
                DateTimePreferences(item.due?.dateTimeOrNull()) { edit(item.copy(due = it?.toString())) }
                if (invalid == item && item.title.isNotBlank()) EditorError(strings.getString(R.string.choose_due_time))
            }
            ActionPreference(strings.getString(R.string.remove_item), MiuixIcons.Glass.Remove) {
                drafts = drafts.filterNot { it.step == item.step }
            }
        }
    } }
    RegisterEditorActions(dirty = drafts != initial, busy = action.busy, canSave = drafts.isNotEmpty()) {
        showErrors = true
        if (drafts.all { it.title.isNotBlank() && it.due?.dateTimeOrNull() != null }) action.run {
            save(drafts.map { it.copy(title = it.title.trim(), due = it.due?.dateTimeOrNull().toString()) })
        }
    }
}

private class LearningAction(private val strings: android.content.res.Resources, private val launch: (suspend () -> Unit) -> Unit) {
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    fun run(task: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        launch {
            try { task() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { error = strings.getString(R.string.save_failed) }
            finally { busy = false }
        }
    }
}

@Composable
private fun rememberLearningAction(): LearningAction {
    val scope = rememberCoroutineScope()
    val strings = LocalResources.current
    return remember(scope, strings) { LearningAction(strings) { block -> scope.launch { block() } } }
}

@Composable
private fun StudyDelete(label: String, action: LearningAction, remove: suspend () -> Unit) {
    val strings = LocalResources.current
    var confirm by remember { mutableStateOf(false) }
    PageAction(label, MiuixIcons.Glass.Delete, enabled = !action.busy) { confirm = true }
    ConfirmDialog(confirm, strings.getString(R.string.confirm_question, label), strings.getString(R.string.delete_record_summary), { confirm = false }) {
        confirm = false
        action.run(remove)
    }
}
