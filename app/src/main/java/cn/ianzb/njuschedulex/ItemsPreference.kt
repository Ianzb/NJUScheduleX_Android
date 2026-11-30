// SPDX-License-Identifier: AGPL-3.0-only
package cn.ianzb.njuschedulex

import androidx.compose.ui.platform.LocalResources
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.Add
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.CheckboxPreference

internal fun itemNames(value: String): List<String> =
    value.split(Regex("[、，,；;\\n]+")).map(String::trim).filter(String::isNotBlank).distinct()

@Composable
internal fun ItemsPreference(title: String, value: String, suggestions: List<String> = emptyList(), onChange: (String) -> Unit) {
    val strings = LocalResources.current
    val selected = itemNames(value)
    var open by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    ArrowPreference(title = title, summary = selected.takeIf { it.isNotEmpty() }?.joinToString(strings.listSeparator()) ?: strings.getString(R.string.select_items),
        onClick = { focus.clearFocus(); open = true })
    RetainedDialog(Unit.takeIf { open }) { _, show, finish ->
        val preset = listOf(strings.getString(R.string.textbooks), strings.getString(R.string.notebook), strings.getString(R.string.stationery), strings.getString(R.string.laptop), strings.getString(R.string.charger), strings.getString(R.string.student_id), strings.getString(R.string.lab_coat))
        var options by rememberSaveable { mutableStateOf(ArrayList((preset + suggestions + selected).distinct())) }
        var checked by rememberSaveable { mutableStateOf(ArrayList(selected)) }
        var item by rememberSaveable { mutableStateOf("") }
        GlassDialog(show = show, onDismissFinished = finish, title = title, backdrop = LocalScheduleBackdrop.current, onDismissRequest = { open = false }) {
            DialogScrollList(Modifier.heightIn(max = 160.dp)) {
                items(options.size, key = { options[it] }) { index ->
                    val name = options[index]
                    CheckboxPreference(title = name, checked = name in checked, onCheckedChange = {
                        checked = ArrayList(if (it) checked + name else checked - name)
                    })
                }
            }
            val name = item.trim()
            InlineFieldAction(strings.getString(R.string.add), MiuixIcons.Glass.Add,
                enabled = name.isNotEmpty() && itemNames(name).singleOrNull() == name, onClick = {
                    options = ArrayList((options + name).distinct())
                    checked = ArrayList((checked + name).distinct())
                    item = ""
                    focus.clearFocus()
                }) {
                Input(strings.getString(R.string.item_name), item, Modifier.weight(1f)) { item = it }
            }
            DialogActions {
                DialogAction(strings.getString(R.string.cancel), { open = false }, Modifier.weight(1f))
                DialogAction(strings.getString(R.string.ok), { onChange(checked.joinToString("\n")); open = false },
                    Modifier.weight(1f), GlassDialogButtonRole.Primary)
            }
        }
    }
}
