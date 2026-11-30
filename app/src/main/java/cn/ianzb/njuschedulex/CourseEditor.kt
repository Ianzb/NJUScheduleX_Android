// SPDX-License-Identifier: AGPL-3.0-only

package cn.ianzb.njuschedulex

import androidx.compose.ui.platform.LocalResources
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.*
import top.yukonga.miuix.kmp.theme.MiuixTheme

private data class MeetingDraft(
    val day: Int = 1, val start: Int = 1, val end: Int = 2,
    val weeks: Set<Int>, val place: String = "", val unspecifiedWeeks: Boolean = false,
) {
    fun parsed(): Meeting? {
        if (weeks.isEmpty() && !(day == 0 && unspecifiedWeeks)) return null
        return Meeting(
            day = day, start = if (day == 0) 0 else start, end = if (day == 0) 0 else end,
            weeks = if (day == 0 && unspecifiedWeeks) "" else weeks.sorted().joinToString(","),
            place = place.trim(),
        )
    }
}

@Composable
internal fun CourseEditor(
    entry: CourseEntry?,
    table: Timetable?,
    totalWeeks: Int,
    periodCount: Int,
    onSave: suspend (PlannedCourse, Personal) -> Unit,
) {
    val strings = LocalResources.current
    val original = entry?.course ?: Course(tableId = 0, name = "")
    val personal = entry?.personal ?: Personal()
    val weeks = 1..totalWeeks
    val initialMeetings = remember(entry, totalWeeks) {
        entry?.meetings?.map {
            val activeWeeks = SchoolImport.parseWeeks(it.weeks).orEmpty()
            MeetingDraft(it.day, it.start.coerceAtLeast(1), it.end.coerceAtLeast(1),
                if (it.weeks.isBlank()) weeks.toSet() else activeWeeks.toSet(), it.place, unspecifiedWeeks = it.weeks.isBlank())
        } ?: listOf(MeetingDraft(end = minOf(2, periodCount), weeks = weeks.toSet()))
    }
    var name by remember { mutableStateOf(original.name) }
    var teacher by remember { mutableStateOf(original.teacher) }
    var textbooks by remember { mutableStateOf(personal.textbooks) }
    val presets = remember(table?.courseFields) { decodeCourseFields(table?.courseFields.orEmpty()) }
    val initialFields = remember(entry, presets) { courseFields(table, entry) }
    var fields by remember { mutableStateOf(initialFields) }
    var editField by remember { mutableStateOf<String?>(null) }
    var notes by remember { mutableStateOf(personal.notes) }
    var colorArgb by rememberSaveable { mutableStateOf(personal.colorArgb) }
    val automaticArgb = rememberSaveable { automaticCourseColor(original.id.takeIf { it != 0L } ?: kotlin.random.Random.nextLong()) }
    var meetings by remember { mutableStateOf(initialMeetings) }
    var picker by remember { mutableStateOf<Int?>(null) }
    var showErrors by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val finalExam = fields.find { it.field.id == FinalExamField }
    val supplies = fields.find { it.field.id == SuppliesField }
    val originalExam = initialFields.find { it.field.id == FinalExamField }
    val originalSupplies = initialFields.find { it.field.id == SuppliesField }
    val examPlace = fields.find { it.field.id == ExamPlaceField }
    val sourceNotes = fields.find { it.field.id == SchoolNotesField }
    val draft = original.copy(name = name, teacher = teacher,
        examTime = if (original.sourceKey != null || finalExam == originalExam) original.examTime else finalExam?.values?.firstOrNull().orEmpty(),
        examPlace = if (original.sourceKey != null) original.examPlace else examPlace?.values?.firstOrNull().orEmpty(),
        sourceNotes = if (original.sourceKey != null) original.sourceNotes else sourceNotes?.values.orEmpty().joinToString("\n"))
    val personalDraft = personal.copy(textbooks = textbooks,
        supplies = if (supplies == originalSupplies) personal.supplies else supplies?.values.orEmpty().joinToString("\n"),
        notes = notes, colorArgb = colorArgb,
        courseFieldValues = if (fields == initialFields) personal.courseFieldValues else encodeFieldValues(fields))
    val dirty = draft != original || personalDraft != personal || meetings != initialMeetings

    fun modify(index: Int, changed: MeetingDraft) {
        meetings = meetings.mapIndexed { idx, old -> if (idx == index) changed else old }
    }

    fun save() {
        if (busy) return
        showErrors = true
        val valid = meetings.mapNotNull(MeetingDraft::parsed)
        if (valid.size != meetings.size || name.isBlank()) return
        busy = true
        failure = false
        scope.launch {
            try {
                onSave(
                    PlannedCourse(draft.copy(name = name.trim(), teacher = teacher.trim()), valid.distinct()),
                    personalDraft,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failure = true
            } finally {
                busy = false
            }
        }
    }
    RegisterEditorActions(dirty, busy, onSave = ::save)

    PageList {
        val firstBadMeeting = if (showErrors && name.isNotBlank()) meetings.indexOfFirst { it.parsed() == null } else -1
        if (failure) FormFields { EditorError(strings.getString(R.string.save_failed), reveal = true) }
        Group(strings.getString(R.string.course_information)) {
            CourseColorPreference(colorArgb, automaticArgb, enabled = !busy, showAutomaticSwatch = original.id != 0L) { colorArgb = it }
            FormFields {
                Input(strings.getString(R.string.course_name), name) { name = it }
                if (showErrors && name.isBlank()) EditorError(strings.getString(R.string.enter_course_name))
                Input(strings.getString(R.string.instructor), teacher) { teacher = it }
            }
        }
        meetings.forEachIndexed { index, meeting ->
            Group(strings.getString(R.string.class_session_number, index + 1)) {
                val weekdays = (listOf(strings.getString(R.string.unscheduled)) + strings.weekdays())
                ArrowPreference(title = weekdays[meeting.day], onClick = { picker = index })
                FormFields {
                    WeekButtons(weeks, meeting.weeks) { week ->
                        val revised = if (week in meeting.weeks) meeting.weeks - week else meeting.weeks + week
                        modify(index, meeting.copy(weeks = revised, unspecifiedWeeks = false))
                    }
                    if (meeting.day != 0) {
                        val lastPeriod = maxOf(periodCount, meeting.end)
                        NumberPreference(strings.getString(R.string.start_period), meeting.start, 1..lastPeriod, label = { strings.getString(R.string.period_number, it) }) {
                            modify(index, meeting.copy(start = it, end = maxOf(it, meeting.end)))
                        }
                        NumberPreference(strings.getString(R.string.end_period), meeting.end, meeting.start..lastPeriod, label = { strings.getString(R.string.period_number, it) }) {
                            modify(index, meeting.copy(end = it))
                        }
                    }
                    Input(strings.getString(R.string.location), meeting.place) { modify(index, meeting.copy(place = it)) }
                    if (showErrors && meeting.parsed() == null) EditorError(strings.getString(R.string.select_one_week), reveal = index == firstBadMeeting)
                }
                ActionPreference(strings.getString(R.string.remove_session), MiuixIcons.Glass.Remove) {
                    meetings = meetings.filterIndexed { pos, _ -> pos != index }
                }
            }
        }
        PageAction(strings.getString(R.string.add_session), MiuixIcons.Glass.Add) {
            meetings = meetings + MeetingDraft(end = minOf(2, periodCount), weeks = weeks.toSet())
        }
        Group(strings.getString(R.string.personal_details)) {
            FormFields {
                Input(strings.getString(R.string.textbooks), textbooks) { textbooks = it }
                Input(strings.getString(R.string.personal_notes), notes, lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 5)) { notes = it }
            }
        }
        val presetIds = presets.mapTo(mutableSetOf(), CourseField::id)
        if (presets.isNotEmpty()) Group(strings.getString(R.string.preset_course_fields)) {
            fields.filter { it.field.id in presetIds }.forEach { item ->
                ArrowPreference(title = item.field.displayName(strings), summary = fieldPreview(item, strings), onClick = { editField = item.field.id })
            }
        }
        PageAction(strings.getString(R.string.add_course_field), MiuixIcons.Glass.Add, enabled = !busy && fields.size < 100) {
            editField = ""
        }
        val customFields = fields.filterNot { it.field.id in presetIds }
        if (customFields.isNotEmpty()) Group(strings.getString(R.string.custom_course_fields)) {
            customFields.forEach { item ->
                ArrowPreference(title = item.field.displayName(strings), summary = fieldPreview(item, strings), onClick = { editField = item.field.id })
            }
        }
        if (busy) Description(strings.getString(R.string.saving_dots))
    }
    val editedField = editField?.let { id -> id to fields.firstOrNull { it.field.id == id } }
    RetainedDialog(editedField) { (id, item), show, finish ->
        val locked = presets.any { it.id == id }
        CourseFieldDialog(item, if (locked) emptyList() else fields.filterNot { it.field.id == id }.flatMap { listOf(it.field.name, it.field.displayName(strings)) },
            lockedField = locked, close = { editField = null }, show = show, finish = finish,
            remove = if (item != null && !locked && id != SchoolNotesField && id != ExamPlaceField && id != FinalExamField) {
                { fields = fields.filterNot { it.field.id == id }; editField = null }
            } else null,
        ) { revised ->
            fields = if (item == null) fields + revised else fields.map { if (it.field.id == id) revised else it }
            editField = null
        }
    }
    RetainedDialog(picker) { index, show, finish ->
        ChoiceDialog(strings.getString(R.string.select_weekday), listOf(strings.getString(R.string.unscheduled)) + strings.weekdays(),
            { picker = null }, show, finish) { day ->
            meetings.getOrNull(index)?.let { modify(index, it.copy(day = day)) }
        }
    }
}

internal fun fieldPreview(item: CourseFieldValue, strings: android.content.res.Resources) =
    item.values.joinToString(strings.listSeparator()).take(140).ifBlank { strings.getString(R.string.empty_value) }

@Composable
internal fun FormFields(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
internal fun Input(
    label: String,
    value: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    lineLimits: TextFieldLineLimits = TextFieldLineLimits.SingleLine,
    change: (String) -> Unit,
) {
    val state = rememberTextFieldState(initialText = value)
    val onChange by rememberUpdatedState(change)
    var synchronizedValue by remember { mutableStateOf(value) }
    LaunchedEffect(value) {
        if (value != synchronizedValue) {
            synchronizedValue = value
            state.setTextAndPlaceCursorAtEnd(value)
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.collect { text ->
            if (synchronizedValue != text) {
                synchronizedValue = text
                onChange(text)
            }
        }
    }
    TextField(state = state, modifier = modifier, label = label, lineLimits = lineLimits)
}

@Composable
internal fun FieldError(message: String, modifier: Modifier = Modifier) {
    Text(message, modifier = modifier, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.error)
}

internal fun parseMonday(text: String): LocalDate? =
    runCatching { LocalDate.parse(text.trim()) }.getOrNull()?.takeIf { it.dayOfWeek.value == 1 }
