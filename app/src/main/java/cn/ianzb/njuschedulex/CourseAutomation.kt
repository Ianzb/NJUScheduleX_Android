// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import androidx.compose.runtime.*
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.TimeLapse
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal fun RuleEvent.relatesToCourse(courseId: Long): Boolean =
    courseSlot?.entry?.course?.id == courseId || courseId in summaryCourseIds || courseId in triggerCourseIds ||
        courseSlot == null && rule.courseId == courseId

@Composable
internal fun CourseAutomation(courseId: Long, snapshot: RuleSnapshot, now: LocalDateTime, onRule: (CourseRule) -> Unit) {
    val strings = LocalResources.current
    val zone = ZoneId.systemDefault()
    val instant = now.atZone(zone).toInstant()
    val day = now.toLocalDate()
    val reminders = (LocalContext.current.applicationContext as ScheduleApplication).reminders
    val skipped by reminders.skippedRuns.collectAsStateWithLifecycle()
    val events by produceState<List<RuleEvent>?>(null, courseId, snapshot, day, zone, skipped, strings) {
        value = null
        value = withContext(Dispatchers.Default) {
            val start = day.minusDays(2).atStartOfDay(zone).toInstant()
            val end = weekMonday(snapshot.timetable, snapshot.timetable.totalWeeks + 1)
                .plusDays(2).atStartOfDay(zone).toInstant()
            buildEvents(snapshot.copy(skippedRuns = skipped), start, end, zone, strings)
                .filter { it.relatesToCourse(courseId) }
        }
    }
    val shown = remember(events, instant, snapshot.rules, courseId, zone) {
        val relevant = events.orEmpty().groupBy { it.rule.id }
        snapshot.rules.mapNotNull { rule ->
            val next = relevant[rule.id]?.firstOrNull {
                it.trigger >= instant || it.rule.action.controlsQuiet && it.isTimelineActiveAt(instant, zone)
            }
            if (next != null || rule.courseId == courseId && rule.isValid()) rule to next else null
        }.sortedWith(compareBy({ it.second?.trigger ?: Instant.MAX }, { it.first.sortOrder }, { it.first.id }))
    }
    Group(strings.getString(R.string.course_automation)) {
        if (events == null) Description(strings.getString(R.string.processing))
        else if (shown.isEmpty()) Description(strings.getString(R.string.course_automation_empty))
        else shown.forEach { (rule, event) ->
            val timing = when {
                !rule.enabled -> strings.getString(R.string.rule_paused)
                event == null -> strings.getString(R.string.no_upcoming_automation)
                event.rule.action.controlsQuiet && event.trigger < instant ->
                    strings.getString(R.string.quiet_release_at, formatAutomationTime(event.quietEnds(zone)))
                else -> strings.getString(R.string.next_run) + " · " + formatAutomationTime(event.trigger)
            }
            ArrowPreference(title = rule.title(strings),
                summary = if (rule.name.isBlank()) timing
                    else listOf(strings.getString(rule.action.labelRes), timing).joinToString(" · "),
                startAction = {
                    Icon(MiuixIcons.Glass.TimeLapse, contentDescription = null, modifier = Modifier.size(24.dp),
                        tint = if (event == null) MiuixTheme.colorScheme.onSurfaceVariantSummary else MiuixTheme.colorScheme.primary)
                },
                onClick = { onRule(rule) })
        }
    }
}
