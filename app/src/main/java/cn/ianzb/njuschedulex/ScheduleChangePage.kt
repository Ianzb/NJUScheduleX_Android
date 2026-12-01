// SPDX-License-Identifier: Apache-2.0

package cn.ianzb.njuschedulex

import androidx.compose.ui.platform.LocalResources
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.Refresh
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference

@Composable
internal fun ScheduleChangePage(
    table: Timetable,
    meeting: Meeting,
    initialWeek: Int,
    changes: List<ScheduleChange>,
    onSave: suspend (ScheduleChange) -> Unit,
    onReset: suspend (ScheduleChange) -> Unit,
) {
    val strings = LocalResources.current
    val available = (1..table.totalWeeks).filter(meeting::occurs)
    var selectedWeek by rememberSaveable { mutableIntStateOf(initialWeek.takeIf { it in available } ?: available.firstOrNull() ?: 0) }
    val selected = selectedWeek.takeIf { it in available }
    val current = changes.firstOrNull { it.meetingId == meeting.id && it.originalWeek == selected }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val editor = LocalEditorActions.current

    fun change(message: String, action: suspend () -> Unit) {
        if (busy) return
        error = ""
        busy = true
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = message
            } finally {
                busy = false
            }
        }
    }

    PageList {
        Group(strings.getString(R.string.original_class_session)) {
            if (selected == null) Description(strings.getString(R.string.no_sessions_this_term))
            else {
                GlassDropdownPreference(
                    title = strings.getString(R.string.original_week), items = available.map { strings.getString(R.string.week_number, it) }, selectedIndex = available.indexOf(selected),
                    onSelectedIndexChange = { index ->
                        val next = available[index]
                        if (next != selected) editor?.requestExit {
                            error = ""
                            selectedWeek = next
                        }
                    }, backdrop = LocalScheduleBackdrop.current,
                )
                Description(strings.getString(R.string.original_session_description,
                    displayDate(weekMonday(table, selected).plusDays(meeting.day - 1L)), strings.periodLabel(meeting)))
            }
        }
        if (selected != null) key(selected, current) {
            val initialCancelled = current != null && current.newDate == null
            val initialDate = current?.newDate ?: weekMonday(table, selected).plusDays(meeting.day - 1L).toString()
            val initialStart = current?.start ?: meeting.start
            val initialEnd = current?.end ?: meeting.end
            val initialPlace = current?.place ?: meeting.place
            var cancelled by rememberSaveable { mutableStateOf(initialCancelled) }
            var date by rememberSaveable { mutableStateOf(initialDate) }
            var start by rememberSaveable { mutableIntStateOf(initialStart) }
            var end by rememberSaveable { mutableIntStateOf(initialEnd) }
            var place by rememberSaveable { mutableStateOf(initialPlace) }
            if (error.isNotBlank()) FormFields { EditorError(error) }
            Group(strings.getString(R.string.class_session_change)) {
                SwitchPreference(title = strings.getString(R.string.cancel_class_session), checked = cancelled, onCheckedChange = { cancelled = it })
                ExpandableContent(!cancelled) {
                    val termStart = table.firstDay()
                    DatePreference(strings.getString(R.string.new_date), date.dateOrNull(), termStart..weekMonday(table, table.totalWeeks + 1).minusDays(1)) {
                        date = it.toString()
                    }
                    val lastPeriod = maxOf(table.periodTimes().size, meeting.end, current?.end ?: 0)
                    NumberPreference(strings.getString(R.string.start_period), start, 1..lastPeriod, label = { strings.getString(R.string.period_number, it) }) {
                        start = it
                        end = maxOf(it, end)
                    }
                    NumberPreference(strings.getString(R.string.end_period), end, start..lastPeriod, label = { strings.getString(R.string.period_number, it) }) { end = it }
                    FormFields { Input(strings.getString(R.string.new_location), place) { place = it } }
                }
            }

            val dirty = cancelled != initialCancelled || date != initialDate ||
                start != initialStart || end != initialEnd || place != initialPlace
            RegisterEditorActions(dirty, busy) {
                val target = if (cancelled) null else runCatching { LocalDate.parse(date.trim()) }.getOrNull()
                val startPeriod = if (cancelled) meeting.start else start
                val endPeriod = if (cancelled) meeting.end else end
                if (!cancelled && (target == null || target < table.firstDay() || academicWeek(table, target) !in 1..table.totalWeeks)) {
                    error = strings.getString(R.string.select_date_in_term)
                } else if (startPeriod !in 1..30 ||
                    endPeriod !in startPeriod..30) {
                    error = strings.getString(R.string.select_valid_periods)
                } else {
                    val revision = ScheduleChange(meeting.id, selected, target?.toString(), startPeriod, endPeriod, place.trim())
                    change(strings.getString(R.string.save_session_failed)) { onSave(revision) }
                }
            }
            if (current != null) {
                PageAction(strings.getString(R.string.restore_original_session), MiuixIcons.Glass.Refresh, enabled = !busy) {
                    change(strings.getString(R.string.restore_original_session_failed)) { onReset(current) }
                }
            }
        }
    }
}
