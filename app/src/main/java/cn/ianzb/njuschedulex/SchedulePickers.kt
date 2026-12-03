// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import androidx.compose.ui.platform.LocalResources
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.NumberPicker
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun WeekButtons(weeks: IntRange, selectedWeeks: Set<Int>, onToggle: (Int) -> Unit) {
    val strings = LocalResources.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(strings.getString(R.string.class_weeks), style = MiuixTheme.textStyles.body2)
        ScheduleSelectionButtons(weeks, selectedWeeks, Int::toString,
            { strings.getString(R.string.week_number, it) }, onToggle)
        if (weeks.count() > 7) Text(strings.getString(R.string.swipe_to_see_weeks), style = MiuixTheme.textStyles.footnote1)
    }
}

@Composable
internal fun ScheduleSelectionButtons(
    values: IntRange, selection: Set<Int>, label: (Int) -> String, description: (Int) -> String, onToggle: (Int) -> Unit,
) {
        Row(
            Modifier.fillMaxWidth().claimPagerSwipe().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            values.forEach { value ->
                val active = value in selection
                TextButton(
                    label(value), { onToggle(value) },
                    modifier = Modifier.semantics {
                        contentDescription = description(value)
                        selected = active
                    },
                    minWidth = 44.dp, minHeight = 44.dp, insideMargin = PaddingValues(8.dp),
                    colors = if (active) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors(),
                )
            }
        }
}

@Composable
internal fun NumberPreference(
    title: String, value: Int, range: IntRange,
    enabled: Boolean = true, label: (Int) -> String = Int::toString, onChange: (Int) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    ArrowPreference(title = title, summary = label(value), enabled = enabled, onClick = {
        focus.clearFocus()
        open = true
    })
    RetainedDialog(Unit.takeIf { open }) { _, show, finish ->
        var draft by rememberSaveable { mutableIntStateOf(value.coerceIn(range)) }
        PickerDialog(title, onClose = { open = false }, show, finish, onConfirm = { onChange(draft); open = false }) {
            NumberPicker(draft, { draft = it }, Modifier.fillMaxWidth(), range = range, label = label, visibleItemCount = 3,
                itemHeight = if (it) 32.dp else 42.dp)
        }
    }
}

@Composable
internal fun TimePreference(title: String, time: LocalTime?, onChange: (LocalTime) -> Unit) {
    val strings = LocalResources.current
    var open by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    ArrowPreference(title = title, summary = time?.toString() ?: strings.getString(R.string.choose_time), onClick = {
        focus.clearFocus()
        open = true
    })
    RetainedDialog(Unit.takeIf { open }) { _, show, finish ->
        TimeDialog(title, time, onClose = { open = false }, show, finish) {
            onChange(it)
            open = false
        }
    }
}

@Composable
internal fun DatePreference(
    title: String, date: LocalDate?, dates: ClosedRange<LocalDate>? = null, onChange: (LocalDate) -> Unit,
) {
    val strings = LocalResources.current
    var open by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    ArrowPreference(title = title, summary = date?.let { displayDate(it) } ?: strings.getString(R.string.choose_date), onClick = {
        focus.clearFocus()
        open = true
    })
    RetainedDialog(Unit.takeIf { open }) { _, show, finish ->
        val initial = date ?: LocalDate.now()
        CalendarDateDialog(dates?.let { initial.coerceIn(it.start, it.endInclusive) } ?: initial,
            onClose = { open = false }, dates = dates, show = show, finish = finish) {
            onChange(it)
            open = false
        }
    }
}

@Composable
internal fun DateTimePreferences(
    dateTime: LocalDateTime?, optional: Boolean = false, onChange: (LocalDateTime?) -> Unit,
) {
    val strings = LocalResources.current
    DatePreference(strings.getString(R.string.due_date), dateTime?.toLocalDate()) { date ->
        onChange(date.atTime(dateTime?.toLocalTime() ?: LocalTime.of(23, 59)))
    }
    if (dateTime != null) {
        TimePreference(strings.getString(R.string.due_time), dateTime.toLocalTime()) { onChange(dateTime.toLocalDate().atTime(it)) }
        if (optional) ArrowPreference(title = strings.getString(R.string.clear_due_date), onClick = { onChange(null) })
    }
}

@Composable
private fun TimeDialog(title: String, initial: LocalTime?, onClose: () -> Unit, show: Boolean, finish: () -> Unit, onChoose: (LocalTime) -> Unit) {
    val strings = LocalResources.current
    var hour by rememberSaveable { mutableIntStateOf(initial?.hour ?: 8) }
    var minute by rememberSaveable { mutableIntStateOf(initial?.minute ?: 0) }
    PickerDialog(title, onClose, show, finish, { onChoose(LocalTime.of(hour, minute)) }) { compact ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberPicker(hour, { hour = it }, Modifier.weight(1f), range = 0..23, label = { strings.getString(R.string.picker_hour, it) },
                visibleItemCount = 3, itemHeight = if (compact) 32.dp else 42.dp)
            NumberPicker(minute, { minute = it }, Modifier.weight(1f), range = 0..59, label = { strings.getString(R.string.picker_minute, it) },
                visibleItemCount = 3, itemHeight = if (compact) 32.dp else 42.dp)
        }
    }
}

@Composable
internal fun TimeRangeDialog(
    title: String, initial: String, onClose: () -> Unit, show: Boolean, finish: () -> Unit,
    validationError: (String) -> String? = { null },
    onChoose: (String) -> Unit,
) {
    val strings = LocalResources.current
    var start by rememberSaveable { mutableIntStateOf(initial.substringBefore('-').timeOrNull()?.toSecondOfDay()?.div(60) ?: 480) }
    var end by rememberSaveable { mutableIntStateOf(initial.substringAfter('-').timeOrNull()?.toSecondOfDay()?.div(60) ?: 530) }
    var editingEnd by rememberSaveable { mutableStateOf(false) }
    val time = if (editingEnd) end else start
    val valid = end > start
    val compact = LocalConfiguration.current.screenHeightDp < 480
    GlassDialog(show = show, onDismissFinished = finish, title = title, backdrop = LocalScheduleBackdrop.current, onDismissRequest = onClose,
        largeScreen = true.takeIf { compact }, insideMargin = DpSize(24.dp, if (compact) 10.dp else 24.dp)) {
        val startText = LocalTime.ofSecondOfDay(start * 60L).toString()
        val endText = LocalTime.ofSecondOfDay(end * 60L).toString()
        val range = "$startText-$endText"
        val error = if (valid) validationError(range) else strings.getString(R.string.end_after_start)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(strings.getString(R.string.starts_at, startText), { editingEnd = false }, Modifier.weight(1f), minHeight = 36.dp, insideMargin = PaddingValues(4.dp),
                colors = if (!editingEnd) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors())
            TextButton(strings.getString(R.string.ends_at, endText), { editingEnd = true }, Modifier.weight(1f), minHeight = 36.dp, insideMargin = PaddingValues(4.dp),
                colors = if (editingEnd) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors())
        }
        fun setTime(value: Int) { if (editingEnd) end = value else start = value }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val height = if (compact) 24.dp else 42.dp
            NumberPicker(time / 60, { setTime(it * 60 + time % 60) }, Modifier.weight(1f), range = 0..23,
                label = { strings.getString(R.string.picker_hour, it) }, visibleItemCount = 3, itemHeight = height)
            NumberPicker(time % 60, { setTime(time / 60 * 60 + it) }, Modifier.weight(1f), range = 0..59,
                label = { strings.getString(R.string.picker_minute, it) }, visibleItemCount = 3, itemHeight = height)
        }
        error?.let { FieldError(it) }
        DialogActions {
            DialogAction(strings.getString(R.string.cancel), onClose, Modifier.weight(1f))
            DialogAction(strings.getString(R.string.ok), { onChoose(range) },
                Modifier.weight(1f), GlassDialogButtonRole.Primary, enabled = show && error == null)
        }
    }
}

@Composable
private fun PickerDialog(title: String, onClose: () -> Unit, show: Boolean, finish: () -> Unit, onConfirm: () -> Unit, content: @Composable (Boolean) -> Unit) {
    val strings = LocalResources.current
    val compact = LocalConfiguration.current.screenHeightDp < 480
    GlassDialog(
        show = show, onDismissFinished = finish, title = title, backdrop = LocalScheduleBackdrop.current, onDismissRequest = onClose,
        largeScreen = true.takeIf { compact }, insideMargin = DpSize(24.dp, if (compact) 12.dp else 24.dp),
    ) {
        content(compact)
        DialogActions {
            DialogAction(strings.getString(R.string.cancel), onClose, Modifier.weight(1f))
            DialogAction(strings.getString(R.string.ok), onConfirm, Modifier.weight(1f), GlassDialogButtonRole.Primary, enabled = show)
        }
    }
}
