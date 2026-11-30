// SPDX-License-Identifier: AGPL-3.0-only
package cn.ianzb.njuschedulex

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.Refresh
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal enum class WeekCardField(@param:StringRes val label: Int) {
    Location(R.string.week_field_location),
    Teacher(R.string.week_field_teacher),
    Time(R.string.week_field_time),
    Period(R.string.week_field_period);

    fun text(course: TodayCourse, strings: android.content.res.Resources?): String = when (this) {
        Location -> course.slot.meeting.place
        Teacher -> course.slot.entry.course.teacher
        Time -> {
            val start = course.start
            val end = course.end
            if (start != null && end != null && start < end) "$start–$end" else ""
        }
        Period -> {
            val meeting = course.slot.meeting
            strings?.periodLabel(meeting) ?: if (meeting.start == meeting.end) "${meeting.start}" else "${meeting.start}–${meeting.end}"
        }
    }
}

internal data class WeekDisplay(
    val fontSize: Int = 13,
    val rowHeight: Int = 54,
    val details: List<WeekCardField> = listOf(WeekCardField.Location),
) {
    fun encode(): JSONObject = JSONObject().apply {
        put("fontSize", fontSize)
        put("rowHeight", rowHeight)
        put("details", JSONArray(details.map(WeekCardField::name)))
    }

    fun cardDetails(course: TodayCourse, strings: android.content.res.Resources? = null): List<String> = details.map { it.text(course, strings) }.filter(String::isNotBlank)

    companion object {
        val fontSizes = 9..18
        val rowHeights = 36..96
        const val maxDetails = 3

        fun decode(json: JSONObject?): WeekDisplay {
            val defaults = WeekDisplay()
            if (json == null) return defaults
            val fields = json.optJSONArray("details")?.let { array ->
                (0 until array.length().coerceAtMost(20)).mapNotNull { index ->
                    WeekCardField.entries.firstOrNull { it.name == array.optString(index) }
                }.distinct().take(maxDetails)
            } ?: defaults.details
            return WeekDisplay(json.optInt("fontSize", defaults.fontSize).coerceIn(fontSizes),
                json.optInt("rowHeight", defaults.rowHeight).coerceIn(rowHeights), fields)
        }
    }
}

@Composable
internal fun WeekDisplaySettings(initial: WeekDisplay, onSave: (WeekDisplay) -> Unit) = PageList {
    var draft by rememberSaveable { mutableStateOf(initial.encode().toString()) }
    val options = remember(draft) { WeekDisplay.decode(JSONObject(draft)) }
    fun onChange(value: WeekDisplay) { draft = value.encode().toString() }
    RegisterEditorActions(options != initial, busy = false) { onSave(options) }
    Group(stringResource(R.string.week_grid_settings)) {
        NumberPreference(stringResource(R.string.week_grid_font), options.fontSize, WeekDisplay.fontSizes,
            label = { "$it sp" }) { onChange(options.copy(fontSize = it)) }
        NumberPreference(stringResource(R.string.week_grid_height), options.rowHeight, WeekDisplay.rowHeights,
            label = { "$it dp" }) { onChange(options.copy(rowHeight = it)) }
    }
    Group(stringResource(R.string.week_card_format)) {
        Description(stringResource(R.string.week_course_name_first))
        for (index in 0 until minOf(options.details.size + 1, WeekDisplay.maxDetails)) {
            val field = options.details.getOrNull(index)
            val choices = listOf(null) + WeekCardField.entries.filter { it == field || it !in options.details }
            GlassDropdownPreference(
                title = stringResource(R.string.week_card_detail, index + 1),
                items = choices.map { stringResource(it?.label ?: R.string.week_field_none) },
                selectedIndex = choices.indexOf(field),
                onSelectedIndexChange = {
                    val chosen = choices[it]
                    val details = options.details.toMutableList()
                    when {
                        chosen == null && field != null -> details.removeAt(index)
                        chosen != null && field == null -> details.add(chosen)
                        chosen != null -> details[index] = chosen
                    }
                    onChange(options.copy(details = details))
                },
                backdrop = LocalScheduleBackdrop.current,
            )
        }
    }
    Group(stringResource(R.string.week_grid_preview)) {
        val name = stringResource(R.string.week_example_course)
        val teacher = stringResource(R.string.week_example_teacher)
        val location = stringResource(R.string.week_example_location)
        val meeting = Meeting(day = 1, start = 1, end = 1, weeks = "", place = location)
        val slot = CourseSlot(CourseEntry(Course(tableId = 0, name = name, teacher = teacher), listOf(meeting), null), meeting)
        val course = slot.withPeriodTimes(njuPeriods)
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WeekCourseTile(name, options.cardDetails(course, androidx.compose.ui.platform.LocalResources.current), MiuixTheme.colorScheme.primary, active = false,
                options, Modifier.width(100.dp).height(options.rowHeight.dp))
        }
    }
    PageAction(stringResource(R.string.week_grid_reset), MiuixIcons.Glass.Refresh, enabled = options != WeekDisplay()) {
        onChange(WeekDisplay())
    }
}
