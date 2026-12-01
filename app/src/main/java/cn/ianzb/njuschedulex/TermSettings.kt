// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.platform.LocalResources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.*
import java.time.LocalTime

internal class TermValidation(private val labelRes: Int, private vararg val args: Any) : IllegalArgumentException() {
    fun display(strings: android.content.res.Resources): String = strings.getString(labelRes, *args)
}

private val periodDraftSaver = listSaver<List<PeriodDraft>, String>(
    save = { draft -> draft.map { "${it.originalNumber ?: 0}:${it.time}" } },
    restore = { rows -> rows.map { PeriodDraft(it.substringBefore(':').toInt().takeIf { number -> number > 0 }, it.substringAfter(':')) } },
)

@Composable
internal fun TermSettings(table: Timetable, onSave: suspend (Timetable, Timetable, List<PeriodDraft>) -> Unit) = PageList {
    val strings = LocalResources.current
    val originalMonday = rememberSaveable { table.firstMonday }
    val originalOffset = rememberSaveable { table.firstDayOffset }
    val originalWeeks = rememberSaveable { table.totalWeeks }
    val originalPeriods = rememberSaveable { table.periodTimes().joinToString("\n") }
    val original = remember(table.id, originalMonday, originalOffset, originalWeeks, originalPeriods) {
        table.copy(firstMonday = originalMonday, firstDayOffset = originalOffset, totalWeeks = originalWeeks, periods = originalPeriods)
    }
    val originals = remember(original) { original.periodTimes().mapIndexed { index, time -> PeriodDraft(index + 1, time) } }
    var firstDay by rememberSaveable { mutableStateOf(original.firstDay().toString()) }
    var totalWeeks by rememberSaveable { mutableIntStateOf(original.totalWeeks) }
    var draft by rememberSaveable(stateSaver = periodDraftSaver) { mutableStateOf(originals) }
    var editing by rememberSaveable { mutableIntStateOf(-1) }
    var deleting by rememberSaveable { mutableIntStateOf(-1) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    if (error.isNotBlank()) FormFields { EditorError(error) }
    Group(strings.getString(R.string.term_settings)) {
        NumberPreference(strings.getString(R.string.term_week_count), totalWeeks, teachingWeeks, enabled = !busy,
            label = { strings.getQuantityString(R.plurals.week_count, it, it) }) {
            totalWeeks = it
            error = ""
        }
        FirstWeekPreferences(firstDay.dateOrNull(), enabled = !busy, totalWeeks = totalWeeks, anyDay = true) {
            firstDay = it.toString()
            error = ""
        }
    }
    PageAction(strings.getString(R.string.add_period), MiuixIcons.Glass.Add, enabled = !busy && draft.size < 30) {
        editing = draft.size
    }
    Group(strings.getString(R.string.period_times)) {
        draft.forEachIndexed { index, period ->
            val label = strings.getString(R.string.period_number, index + 1)
            BasicComponent(title = label, summary = period.time.replace('-', '–'), enabled = !busy,
                onClick = { editing = index }, endActions = {
                    InlineIconAction(strings.getString(R.string.term_delete_period_button, label), MiuixIcons.Glass.Delete,
                        enabled = !busy && draft.size > 1) { deleting = index }
                })
        }
    }
    val defaults = njuPeriods.mapIndexed { index, time -> PeriodDraft(originals.getOrNull(index)?.originalNumber, time) }
    PageAction(strings.getString(R.string.restore_nju_periods), MiuixIcons.Glass.Refresh,
        enabled = !busy && draft != defaults) {
        draft = defaults
        error = ""
    }

    val dirty = firstDay != original.firstDay().toString() || totalWeeks != original.totalWeeks || draft != originals
    RegisterEditorActions(dirty, busy) {
        if (busy) return@RegisterEditorActions
        busy = true
        error = ""
        scope.launch {
            try {
                val date = checkNotNull(firstDay.dateOrNull())
                val revised = original.copy(firstMonday = currentMonday(date).toString(), firstDayOffset = date.dayOfWeek.value - 1,
                    totalWeeks = totalWeeks, periods = draft.joinToString("\n") { it.time })
                onSave(original, revised, draft)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (invalid: TermValidation) {
                error = invalid.display(strings)
            } catch (_: IllegalArgumentException) {
                error = strings.getString(R.string.check_term_periods)
            } catch (_: Exception) {
                error = strings.getString(R.string.save_failed)
            } finally {
                busy = false
            }
        }
    }

    val editingPeriod = editing.takeIf { it in 0..draft.size }?.let { it to draft.getOrNull(it) }
    RetainedDialog(editingPeriod) { (index, existing), show, finish ->
        val initial = existing?.time ?: draft.mapNotNull { it.time.substringAfter('-').timeOrNull() }.maxOrNull()
            ?.takeIf { it <= LocalTime.of(22, 59) }
            ?.let { "${it.plusMinutes(10)}-${it.plusMinutes(60)}" } ?: njuPeriods.first()
        key(index) {
            TimeRangeDialog(
                if (existing == null) strings.getString(R.string.add_period) else strings.getString(R.string.period_number, index + 1),
                initial, onClose = { editing = -1 }, show = show, finish = finish,
                validationError = { range ->
                    strings.getString(R.string.term_period_overlap).takeIf {
                        range != existing?.time && draft.withIndex().any { (position, other) ->
                            index != position && periodsOverlap(range, other.time)
                        }
                    }
                },
            ) { range ->
                if (range != existing?.time) {
                    val row = PeriodDraft(existing?.originalNumber, range)
                    val updated = draft.toMutableList()
                    if (existing == null) updated.add(row) else updated[index] = row
                    draft = updated.chronologicalPeriods()
                }
                editing = -1
                error = ""
            }
        }
    }
    RetainedDialog(deleting.takeIf { it in draft.indices }) { removed, show, finish ->
        val label = strings.getString(R.string.period_number, removed + 1)
        ConfirmDialog(show, strings.getString(R.string.term_delete_period_title, label),
            strings.getString(R.string.term_delete_period_summary), { deleting = -1 }, finish = finish) {
            draft = draft.filterIndexed { index, _ -> index != removed }.chronologicalPeriods()
            deleting = -1
            error = ""
        }
    }
}
