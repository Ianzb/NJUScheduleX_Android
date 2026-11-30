// SPDX-License-Identifier: AGPL-3.0-only
package cn.ianzb.njuschedulex

import android.app.AutomaticZenRule
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.service.notification.Condition

internal class ClassQuietMode(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val prefs = context.getSharedPreferences("class_zen", Context.MODE_PRIVATE)

    fun apply(quiet: Boolean, dnd: Boolean) {
        if (!manager.isNotificationPolicyAccessGranted) return
        apply(RuleKind.Quiet, quiet, NotificationManager.INTERRUPTION_FILTER_ALARMS)
        apply(RuleKind.DoNotDisturb, dnd, NotificationManager.INTERRUPTION_FILTER_PRIORITY)
    }

    private fun apply(kind: RuleKind, active: Boolean, filter: Int) {
        runCatching {
            val strings = context.scheduleResources()
            val label = strings.getString(kind.labelRes)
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
            val state = "$id/$active"
            if (prefs.getString(kind.name, null) != state) {
                manager.setAutomaticZenRuleState(id, Condition(uri, label,
                    if (active) Condition.STATE_TRUE else Condition.STATE_FALSE))
                prefs.edit().putString(kind.name, state).apply()
            }
        }
    }
}
