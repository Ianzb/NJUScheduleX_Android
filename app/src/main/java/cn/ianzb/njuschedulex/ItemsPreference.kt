// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.Add
import top.yukonga.miuix.kmp.icon.glass.Close
import top.yukonga.miuix.kmp.preference.ArrowPreference

private const val ITEM_LIST_PREFIX = "items:v1:"

internal fun distinctItems(values: Iterable<String>): List<String> =
    values.map(String::trim).filter(String::isNotBlank).distinct()

internal fun itemNames(value: String): List<String> {
    val items = if (value.startsWith(ITEM_LIST_PREFIX)) runCatching {
        val array = JSONArray(value.removePrefix(ITEM_LIST_PREFIX))
        (0 until array.length()).map(array::getString)
    }.getOrNull() else null
    return distinctItems(items ?: value.split(Regex("[、，,；;\\n]+")))
}

internal fun encodeItems(values: Iterable<String>): String =
    distinctItems(values).takeIf(List<String>::isNotEmpty)?.let { ITEM_LIST_PREFIX + JSONArray(it) }.orEmpty()

private data class ItemDraft(val id: Int, val value: String)

private val itemDraftSaver = listSaver<List<ItemDraft>, Any>(
    save = { items -> items.flatMap { listOf(it.id, it.value) } },
    restore = { saved -> saved.chunked(2).map { ItemDraft(it[0] as Int, it[1] as String) } },
)

@Composable
internal fun ItemsPreference(title: String, value: String, onChange: (String) -> Unit) {
    val strings = LocalResources.current
    val selected = remember(value) { itemNames(value) }
    var open by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    ArrowPreference(title = title,
        summary = selected.takeIf(List<String>::isNotEmpty)?.joinToString(strings.listSeparator())
            ?: strings.getString(R.string.enter_items),
        onClick = { focus.clearFocus(); open = true })
    RetainedDialog(Unit.takeIf { open }) { _, show, finish ->
        val initial = selected.ifEmpty { listOf("") }
        var items by rememberSaveable(stateSaver = itemDraftSaver) {
            mutableStateOf(initial.mapIndexed(::ItemDraft))
        }
        var nextId by rememberSaveable { mutableIntStateOf(initial.size) }
        GlassDialog(show = show, onDismissFinished = finish, title = title, backdrop = LocalScheduleBackdrop.current,
            onDismissRequest = { open = false }) {
            DialogScrollList(Modifier.heightIn(max = 220.dp), spacing = ControlSpacing) {
                items(items.size, key = { items[it].id }) { index ->
                    val item = items[index]
                    InlineFieldAction(strings.getString(R.string.remove_item), MiuixIcons.Glass.Close,
                        onClick = { items = items.filterNot { it.id == item.id } }) {
                        Input(strings.getString(R.string.item_number, index + 1), item.value, Modifier.weight(1f)) { value ->
                            items = items.map { if (it.id == item.id) it.copy(value = value) else it }
                        }
                    }
                }
            }
            ActionPreference(strings.getString(R.string.add_item), MiuixIcons.Glass.Add) {
                items = items + ItemDraft(nextId++, "")
            }
            DialogActions {
                DialogAction(strings.getString(R.string.cancel), { open = false }, Modifier.weight(1f))
                DialogAction(strings.getString(R.string.ok), {
                    val revised = distinctItems(items.map(ItemDraft::value))
                    if (revised != selected) onChange(encodeItems(revised))
                    open = false
                }, Modifier.weight(1f), GlassDialogButtonRole.Primary)
            }
        }
    }
}
