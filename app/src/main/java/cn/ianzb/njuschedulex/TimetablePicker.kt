// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import android.content.res.Resources
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.dp
import java.text.Collator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.Add
import top.yukonga.miuix.kmp.preference.ArrowPreference

internal enum class TimetableSort(val label: Int) {
    Newest(R.string.table_sort_newest),
    Oldest(R.string.table_sort_oldest),
    Name(R.string.table_sort_name),
    FirstDay(R.string.table_sort_first_day);

    fun order(tables: List<Timetable>, strings: Resources): List<Timetable> = when (this) {
        Newest -> tables.sortedByDescending(Timetable::id)
        Oldest -> tables.sortedBy(Timetable::id)
        FirstDay -> tables.sortedWith(compareBy(Timetable::firstMonday, Timetable::firstDayOffset, Timetable::id))
        Name -> {
            val collator = Collator.getInstance(strings.configuration.locales[0])
            tables.sortedWith(compareBy<Timetable, String>(collator) { it.displayName(strings) }.thenBy(Timetable::id))
        }
    }

    companion object {
        fun read(value: String?) = entries.firstOrNull { it.name == value } ?: Newest
    }
}

@Composable
internal fun TimetablePicker(
    tables: List<Timetable>, activeId: Long?, sort: TimetableSort, onSort: (TimetableSort) -> Unit,
    close: () -> Unit, show: Boolean, finish: () -> Unit, pick: (Long) -> Unit,
    create: suspend (String) -> Long,
) {
    val strings = LocalResources.current
    val scope = rememberCoroutineScope()
    val ordered = remember(tables, sort, strings) { sort.order(tables, strings) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    fun back() {
        if (busy) return
        failed = false
        if (creating) creating = false else close()
    }
    fun change(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        failed = false
        scope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
            }
        }
    }
    val title = if (creating) R.string.table_create else R.string.pick_table
    GlassDialog(show = show, onDismissFinished = finish, title = strings.getString(title),
        backdrop = LocalScheduleBackdrop.current, onDismissRequest = ::back) {
        when {
            creating -> Input(strings.getString(R.string.timetable_name), name, glass = true) { name = it.take(80) }
            else -> {
                DialogScrollList(Modifier.heightIn(max = 320.dp), spacing = ControlSpacing) {
                    item(key = "sort") {
                        GlassCard(Modifier.fillMaxWidth()) {
                            GlassDropdownPreference(title = strings.getString(R.string.table_sort),
                                items = TimetableSort.entries.map { strings.getString(it.label) }, selectedIndex = sort.ordinal,
                                onSelectedIndexChange = { onSort(TimetableSort.entries[it]) }, backdrop = LocalScheduleBackdrop.current)
                        }
                    }
                    if (ordered.isEmpty()) item(key = "empty") {
                        GlassCard(Modifier.fillMaxWidth()) {
                            Description(strings.getString(R.string.no_timetable))
                        }
                    }
                    items(ordered.size, key = { ordered[it].id }) { index ->
                        val table = ordered[index]
                        GlassCard(Modifier.fillMaxWidth()) {
                            ArrowPreference(title = table.displayName(strings),
                                summary = strings.getString(R.string.table_active).takeIf { table.id == activeId },
                                enabled = show && !busy,
                                onClick = { pick(table.id) })
                        }
                    }
                }
                GlassCard(Modifier.fillMaxWidth().padding(top = ControlSpacing)) {
                    ActionPreference(strings.getString(R.string.table_create), MiuixIcons.Glass.Add, enabled = show && !busy) {
                        name = ""
                        creating = true
                    }
                }
            }
        }
        if (failed) FieldError(strings.getString(R.string.table_change_failed))
        DialogActions {
            DialogAction(strings.getString(if (creating) R.string.cancel else R.string.close_dialog),
                ::back, Modifier.weight(1f), enabled = show && !busy)
            if (creating) DialogAction(strings.getString(R.string.save), {
                change { pick(create(name)) }
            }, Modifier.weight(1f), GlassDialogButtonRole.Primary, enabled = show && !busy && name.isNotBlank())
        }
    }
}
