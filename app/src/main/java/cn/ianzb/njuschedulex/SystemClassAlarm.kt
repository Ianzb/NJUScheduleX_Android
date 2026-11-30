// SPDX-License-Identifier: AGPL-3.0-only
package cn.ianzb.njuschedulex

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.AlarmClock
import android.widget.Toast
import androidx.compose.runtime.*
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.preference.ArrowPreference

internal enum class ClassAlarmMode {
    InApp, SystemClock;

    companion object {
        fun fromName(value: String?) = entries.firstOrNull { it.name == value } ?: InApp
    }
}

internal enum class SystemAlarmResult {
    Sent, AlreadySent, NoAlarm, TooEarly, ClockUnavailable,
}

internal data class ManagedClockAlarm(val at: Instant, val label: String)

internal fun systemAlarmSubmitAt(trigger: Instant): Instant = trigger.minus(Duration.ofHours(12))

internal fun canSubmitSystemAlarm(trigger: Instant, now: Instant, zone: ZoneId): Boolean =
    now >= systemAlarmSubmitAt(trigger) && canTransferToClock(trigger, now, zone)

/** The public clock contract sets the next occurrence of a time of day. */
internal fun canTransferToClock(trigger: Instant, now: Instant, zone: ZoneId): Boolean {
    if (trigger < now.plusSeconds(30) || trigger != trigger.truncatedTo(ChronoUnit.MINUTES)) return false
    val localTarget = trigger.atZone(zone).toLocalDateTime()
    val day = now.atZone(zone).toLocalDate()
    val today = day.atTime(localTarget.toLocalTime())
    val next = if (today.atZone(zone).toInstant() > now) today else today.plusDays(1)
    if (zone.rules.getValidOffsets(next).size != 1) return false
    return next.atZone(zone).toInstant() == trigger
}

internal fun RuleEvent.systemAlarmIntent(zone: ZoneId, label: String? = null): Intent {
    val localTime = trigger.atZone(zone).toLocalTime()
    val title = courseName?.let { "NJUScheduleX · $it" } ?: "NJUScheduleX"
    return Intent(AlarmClock.ACTION_SET_ALARM)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        .putExtra(AlarmClock.EXTRA_HOUR, localTime.hour)
        .putExtra(AlarmClock.EXTRA_MINUTES, localTime.minute)
        .putExtra(AlarmClock.EXTRA_MESSAGE, label ?: title)
        .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
}

internal fun recentSystemAlarms(values: Set<String>, now: Instant): Set<Long> {
    val oldest = now.minus(Duration.ofMinutes(10)).toEpochMilli()
    return values.mapNotNull(String::toLongOrNull).filterTo(mutableSetOf()) { it >= oldest }
}

@Composable
internal fun systemAlarmSubmissionText(trigger: Instant, now: Instant, submitted: Set<Long>): String {
    val at = systemAlarmSubmitAt(trigger)
    return when {
        trigger.toEpochMilli() in submitted -> stringResource(R.string.system_alarm_status_sent)
        now < at -> stringResource(R.string.system_alarm_status_scheduled, formatAutomationTime(at))
        else -> stringResource(R.string.system_alarm_status_pending)
    }
}

@Composable
internal fun SystemAlarmTransferPreference() {
    val context = LocalContext.current
    val reminders = (context.applicationContext as ScheduleApplication).reminders
    val scope = rememberCoroutineScope()
    ArrowPreference(title = stringResource(R.string.add_next_system_alarm),
        summary = stringResource(R.string.add_next_system_alarm_summary),
        onClick = {
            scope.launch {
                val message = when (reminders.transferNextAlarm { context.startActivity(it) }) {
                    SystemAlarmResult.Sent -> R.string.system_alarm_sent
                    SystemAlarmResult.AlreadySent -> R.string.system_alarm_already_sent
                    SystemAlarmResult.NoAlarm -> R.string.system_alarm_no_event
                    SystemAlarmResult.TooEarly -> R.string.system_alarm_too_early
                    SystemAlarmResult.ClockUnavailable -> R.string.system_alarm_unavailable
                }
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        })
}

internal fun Intent.openClock(start: (Intent) -> Unit): Boolean = try {
    start(this)
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
} catch (_: IllegalStateException) {
    false
}
