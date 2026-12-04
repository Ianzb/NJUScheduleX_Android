// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import androidx.compose.ui.platform.LocalResources
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.*
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

@Composable
internal fun CourseFieldPresetsPage(table: Timetable, save: suspend (List<CourseField>, String?) -> Unit) = PageList {
    val strings = LocalResources.current
    val fields = remember(table.courseFields) { configuredCourseFields(table.courseFields) }
    var selected by remember { mutableStateOf<CourseField?>(null) }
    var editing by remember { mutableStateOf(false) }
    var pickingBuiltIn by remember { mutableStateOf(false) }
    var removal by remember { mutableStateOf<CourseField?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    fun commit(next: List<CourseField>, eraseFieldId: String? = null) {
        if (busy) return
        busy = true
        error = ""
        scope.launch {
            try { save(next, eraseFieldId); editing = false; removal = null; error = "" }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { error = strings.getString(R.string.save_failed) }
            finally { busy = false }
        }
    }
    PageAction(strings.getString(R.string.add_preset_field), MiuixIcons.Glass.Add, enabled = !busy && fields.size < 50) {
        selected = null
        editing = true
    }
    val available = standardTimetableFields.filter { standard -> fields.none { it.id == standard.id } }
    if (available.isNotEmpty()) PageAction(strings.getString(R.string.enable_builtin_course_field), MiuixIcons.Glass.Add,
        enabled = !busy && fields.size < 50) { pickingBuiltIn = true }
    RetainedDialog(available.takeIf { pickingBuiltIn }) { choices, show, finish ->
        ChoiceDialog(strings.getString(R.string.enable_builtin_course_field), choices.map { it.displayName(strings) },
            { pickingBuiltIn = false }, show, finish) { index -> commit(fields + choices[index]) }
    }
    Group(strings.getString(R.string.preset_course_fields)) {
        Description(strings.getString(R.string.preset_fields_explanation))
        if (fields.isEmpty()) Description(strings.getString(R.string.no_preset_course_fields))
        fields.forEach { field ->
            ArrowPreference(title = field.displayName(strings), summary = if (field.list) strings.getString(R.string.multiple_values) else strings.getString(R.string.single_value),
                enabled = !busy, onClick = {
                    if (field.isStandardTimetableField()) removal = field
                    else { selected = field; editing = true }
                })
        }
        if (!editing && removal == null && error.isNotBlank()) Description(error)
    }
    RetainedDialog(Unit.takeIf { editing }) { _, show, finish ->
        val old = selected
        CourseFieldDialog(old?.let { CourseFieldValue(it) }, fields.filterNot { it.id == old?.id }.flatMap { listOf(it.name, it.displayName(strings)) },
            schemaOnly = true, busy = busy, close = { editing = false; error = "" }, show = show, finish = finish, error = error,
            remove = old?.let { { editing = false; removal = old } },
        ) { revised ->
            commit(if (old == null) fields + revised.field else fields.map { if (it.id == old.id) revised.field else it })
        }
    }
    RetainedDialog(removal) { field, show, finish ->
        GlassDialog(show = show, title = strings.getString(R.string.remove_course_preset_title, field.displayName(strings)),
            summary = strings.getString(R.string.remove_course_preset_summary), backdrop = LocalScheduleBackdrop.current,
            onDismissRequest = { if (!busy) removal = null }, onDismissFinished = finish) {
            if (error.isNotBlank()) FieldError(error)
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ControlSpacing)) {
                DialogAction(strings.getString(R.string.keep_course_field_values), {
                    commit(fields.filterNot { it.id == field.id })
                }, Modifier.fillMaxWidth(), GlassDialogButtonRole.Primary, enabled = show && !busy)
                DialogAction(strings.getString(R.string.erase_course_field_values), {
                    commit(fields.filterNot { it.id == field.id }, field.id)
                }, Modifier.fillMaxWidth(), GlassDialogButtonRole.Destructive, enabled = show && !busy)
                DialogAction(strings.getString(R.string.cancel), { removal = null }, Modifier.fillMaxWidth(), enabled = show && !busy)
            }
        }
    }
}

@Composable
internal fun CourseFieldDialog(
    original: CourseFieldValue?, reservedNames: List<String>, schemaOnly: Boolean = false,
    lockedField: Boolean = false, busy: Boolean = false, close: () -> Unit, remove: (() -> Unit)? = null,
    show: Boolean, finish: () -> Unit,
    error: String = "",
    save: (CourseFieldValue) -> Unit,
) {
    val strings = LocalResources.current
    val initialName = original?.field?.displayName(strings).orEmpty()
    var name by remember { mutableStateOf(initialName) }
    var list by remember { mutableStateOf(original?.field?.list ?: false) }
    var values by remember { mutableStateOf(original?.values?.ifEmpty { listOf("") } ?: listOf("")) }
    val finalExam = original?.field?.id == FinalExamField
    val valid = name.isNotBlank() && reservedNames.none { it.equals(name.trim(), ignoreCase = true) }
    GlassDialog(show = show, onDismissFinished = finish, title = original?.field?.displayName(strings) ?: strings.getString(R.string.add_course_field), backdrop = LocalScheduleBackdrop.current,
        largeScreen = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 480,
        onDismissRequest = { if (!busy) close() }) {
        DialogScrollColumn(Modifier.heightIn(max = 218.dp), spacing = 6.dp) {
            if (!lockedField) Input(strings.getString(R.string.field_name), name, glass = true) { name = it.take(60) }
            if (original == null) GlassCard(Modifier.fillMaxWidth()) {
                SwitchPreference(title = strings.getString(R.string.multiple_values), summary = strings.getString(R.string.multiple_values_summary),
                    checked = list, onCheckedChange = {
                        list = it
                        if (!it) values = listOf(values.firstOrNull().orEmpty())
                    })
            }
            if (!schemaOnly) {
                if (finalExam) {
                    val time = values.firstOrNull().orEmpty()
                    val date = time.take(10).dateOrNull()
                    DatePreference(strings.getString(R.string.exam_date), date) {
                        values = listOf(time.drop(11).timeOrNull()?.let(it::atTime)?.toString() ?: it.toString())
                    }
                    if (date != null) TimePreference(strings.getString(R.string.exam_time), time.drop(11).timeOrNull()) {
                        values = listOf(date.atTime(it).toString())
                    }
                    if (time.isNotBlank()) {
                        if (date == null) Description(time)
                        ActionPreference(strings.getString(R.string.clear_time), MiuixIcons.Glass.Remove) { values = listOf("") }
                    }
                } else if (list) {
                    values.forEachIndexed { index, value ->
                        InlineFieldAction(strings.getString(R.string.remove), MiuixIcons.Glass.Close,
                            onClick = { values = values.filterIndexed { i, _ -> i != index } }) {
                            GlassTextField(value = value, label = strings.getString(R.string.item_number, index + 1),
                                modifier = Modifier.weight(1f), singleLine = true, onValueChange = { text ->
                                    values = values.mapIndexed { i, old -> if (i == index) text.take(500) else old }
                                })
                        }
                    }
                } else Input(strings.getString(R.string.value), values.firstOrNull().orEmpty(), glass = true) {
                    values = listOf(it.take(500))
                }
            }
            if (!valid && name.isNotBlank()) FieldError(strings.getString(R.string.duplicate_field_name))
        }
        if (!schemaOnly && !finalExam && list) {
            ActionPreference(strings.getString(R.string.add_item), MiuixIcons.Glass.Add, enabled = !busy && values.size < 50) {
                values = values + ""
            }
        }
        if (error.isNotBlank()) FieldError(error)
        DialogActions {
            DialogAction(strings.getString(R.string.cancel), close, Modifier.weight(1f), enabled = show && !busy)
            if (remove != null) DialogAction(strings.getString(R.string.remove), remove, Modifier.weight(1f),
                GlassDialogButtonRole.Destructive, enabled = show && !busy)
            DialogAction(if (schemaOnly) strings.getString(R.string.save) else strings.getString(R.string.ok), onClick = {
                val chosenName = if (original != null && name.trim() == initialName) original.field.name else name.trim()
                val field = original?.field?.copy(name = chosenName) ?: CourseField(name = chosenName, list = list)
                val revised = if (schemaOnly) emptyList() else distinctItems(values)
                save(if (original?.values == revised && original.field == field) original else CourseFieldValue(field, revised))
            }, modifier = Modifier.weight(1f), enabled = show && valid && !busy, role = GlassDialogButtonRole.Primary)
        }
    }
}
