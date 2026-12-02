// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import org.json.JSONArray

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
