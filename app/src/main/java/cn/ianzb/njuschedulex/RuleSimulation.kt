// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import android.content.res.Resources
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalResources
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun RuleEvent.notificationText(zone: ZoneId, strings: Resources): Pair<String, String> {
    val time = starts.atZone(zone).format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
    val content = listOf(time, courseSlot?.meeting?.place.orEmpty()).filter(String::isNotBlank).joinToString(" · ")
    val body = if (rule.action in setOf(RuleKind.Summary, RuleKind.Reminder)) summary ?: rule.message else rule.message
    val title = listOfNotNull(rule.title(strings), courseName).joinToString(" · ")
    return title to listOf(content, body).filter(String::isNotBlank).joinToString("\n")
}

@Composable
internal fun RuleSimulation(snapshot: RuleSnapshot) {
    val strings = LocalResources.current
    val zone = ZoneId.systemDefault()
    val rule = snapshot.rules.single()
    val term = snapshot.timetable
    var selected by rememberSaveable(term.id) { mutableStateOf<String?>(null) }
    val date = selected?.let(LocalDate::parse)
    DatePreference(strings.getString(R.string.rule_simulation_date), date) { selected = it.toString() }
    if (date == null) return
    val runs by produceState<List<RuleEvent>?>(null, snapshot, date, zone, strings) {
        value = null
        value = withContext(Dispatchers.Default) {
            eventsOnDate(snapshot, date, zone, strings)
        }
    }
    val events = runs
    if (events.isNullOrEmpty()) {
        val reason = when {
            !rule.enabled -> R.string.rule_paused
            !rule.isValid() -> R.string.invalid_rule_time
            events == null -> R.string.processing
            else -> R.string.simulation_no_runs_on_date
        }
        Description(strings.getString(reason))
    } else events.forEach { event ->
        val text = when {
            event.rule.action.controlsQuiet -> strings.getString(R.string.quiet_release_at,
                formatAutomationTime(event.quietEnds(zone)))
            event.rule.action == RuleKind.Live -> event.liveAppearance(event.trigger, zone, strings).let {
                listOf(it.title, it.detail, it[IslandField.ExpandedTitle], it[IslandField.Secondary])
                    .filter(String::isNotBlank).distinct().joinToString("\n")
            }
            else -> event.notificationText(zone, strings).toList().joinToString("\n")
        }
        Description(eventSummary(event) + "\n" + text)
        if (event.summaryCourses.isNotEmpty()) Description(strings.getString(R.string.simulation_summary_courses,
            event.summaryCourses.joinToString(strings.listSeparator())))
    }
}
