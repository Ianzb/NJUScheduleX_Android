// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import android.app.AutomaticZenRule
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import android.media.AudioManager
import android.content.SharedPreferences
import androidx.core.content.edit
import android.net.Uri
import android.os.Build
import android.service.notification.Condition

internal enum class ClassQuietControl(val labelRes: Int, val startLabel: Int, val endLabel: Int) {
    Silent(R.string.class_quiet_only_silent, R.string.island_start_quiet, R.string.island_end_quiet),
    DoNotDisturb(R.string.class_quiet_only_dnd, R.string.island_start_dnd, R.string.island_end_dnd),
    Both(R.string.class_quiet_both, R.string.island_start_both, R.string.island_end_both);

    fun actionLabel(active: Boolean): Int = if (active) endLabel else startLabel

    companion object {
        const val KEY = "classQuietControl"
        fun fromName(name: String?) = entries.firstOrNull { it.name == name } ?: Silent
        fun read(prefs: SharedPreferences) = fromName(prefs.getString(KEY, null))
    }
}

internal fun Context.hasClassQuietAccess() =
    getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted

internal const val OPEN_QUIET_ACCESS = "cn.ianzb.njuschedulex.OPEN_QUIET_ACCESS"

internal fun Context.openClassQuietAccess() {
    android.widget.Toast.makeText(this, scheduleResources().getString(R.string.dnd_access_instructions),
        android.widget.Toast.LENGTH_LONG).show()
    runCatching { startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
}

@Composable
internal fun rememberClassQuietAccess(): Boolean {
    val context = LocalContext.current
    var granted by remember(context) { mutableStateOf(context.hasClassQuietAccess()) }
    LifecycleResumeEffect(context) {
        granted = context.hasClassQuietAccess()
        onPauseOrDispose { }
    }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                granted = context.hasClassQuietAccess()
            }
        }
        ContextCompat.registerReceiver(context, receiver,
            IntentFilter(NotificationManager.ACTION_NOTIFICATION_POLICY_ACCESS_GRANTED_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        granted = context.hasClassQuietAccess()
        onDispose { context.unregisterReceiver(receiver) }
    }
    return granted
}

internal class ClassQuietMode(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val prefs = context.getSharedPreferences("class_zen", Context.MODE_PRIVATE)

    fun apply(active: Boolean, control: ClassQuietControl) {
        if (!manager.isNotificationPolicyAccessGranted) return
        // Release the alarms-only rule used by versions that implemented silent mode through Zen.
        applyZen(RuleKind.Quiet, false, NotificationManager.INTERRUPTION_FILTER_ALARMS, R.string.silent_mode_during_class)
        val silence = active && control != ClassQuietControl.DoNotDisturb
        if (silence) applyRinger(true)
        applyZen(RuleKind.DoNotDisturb, active && control != ClassQuietControl.Silent,
            NotificationManager.INTERRUPTION_FILTER_PRIORITY, R.string.dnd_during_class)
        if (!silence) applyRinger(false)
    }

    private fun applyRinger(active: Boolean) {
        runCatching {
            val key = "ringer_before_class"
            val previous = prefs.getInt(key, -1)
            if (active && previous == -1) {
                val systemMode = audio.ringerMode
                if (systemMode != AudioManager.RINGER_MODE_SILENT) {
                    prefs.edit { putInt(key, systemMode) }
                    try {
                        audio.ringerMode = AudioManager.RINGER_MODE_SILENT
                    } catch (failure: RuntimeException) {
                        prefs.edit { remove(key) }
                        throw failure
                    }
                    if (audio.ringerMode != AudioManager.RINGER_MODE_SILENT) prefs.edit { remove(key) }
                }
            } else if (!active && previous != -1) {
                if (audio.ringerMode != previous) audio.ringerMode = previous
                if (audio.ringerMode == previous) prefs.edit { remove(key) }
            }
        }
    }

    private fun applyZen(kind: RuleKind, active: Boolean, filter: Int, labelRes: Int) {
        runCatching {
            val strings = context.scheduleResources()
            val label = strings.getString(labelRes)
            val uri = Uri.Builder().scheme(Condition.SCHEME).authority(context.packageName).appendPath(kind.name).build()
            val rules = manager.automaticZenRules
            var id = rules.entries.firstOrNull { it.value.conditionId == uri }?.key
            if (id == null) {
                if (!active) return
                id = manager.addAutomaticZenRule(AutomaticZenRule(
                    strings.getString(R.string.timetable_quiet_mode, label), null, ComponentName(context, MainActivity::class.java),
                    uri, null, filter, true,
                ))
            }
            val zenRule = rules[id]
            if (zenRule != null && !zenRule.isEnabled) {
                prefs.edit().remove(kind.name).apply()
                return
            }
            val ownedActivation = prefs.getString(kind.name, null) == "$id/true"
            if (active == ownedActivation) return
            // Leave an already active system mode in effect when the class ends.
            if (active && Build.VERSION.SDK_INT >= 35 &&
                manager.getAutomaticZenRuleState(id) == Condition.STATE_TRUE) return
            manager.setAutomaticZenRuleState(id, Condition(uri, label,
                if (active) Condition.STATE_TRUE else Condition.STATE_FALSE))
            prefs.edit {
                if (active) putString(kind.name, "$id/true") else remove(kind.name)
            }
        }
    }
}
