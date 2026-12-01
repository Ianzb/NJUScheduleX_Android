// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import android.app.AlarmManager
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.content.edit
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

@Composable
internal fun AdvancedSettingsPage() = PageList {
    val context = LocalContext.current
    val preferences = remember(context) { context.advancedPreferences() }
    val scope = rememberCoroutineScope()
    val power = context.getSystemService(PowerManager::class.java)
    val alarms = context.getSystemService(AlarmManager::class.java)
    val packageUri = Uri.fromParts("package", context.packageName, null)
    val running by AutomationService.running.collectAsStateWithLifecycle()
    var backend by remember { mutableStateOf(context.advancedBackend()) }
    var resident by remember { mutableStateOf(preferences.getBoolean(ADVANCED_RESIDENT, false)) }
    var handoff by remember { mutableStateOf(preferences.getBoolean(ADVANCED_HANDOFF, false)) }
    var shizuku by remember { mutableStateOf(shizukuReady()) }
    var exempt by remember { mutableStateOf(power.isIgnoringBatteryOptimizations(context.packageName)) }
    var exact by remember { mutableStateOf(alarms.canScheduleExactAlarms()) }
    var lastRestored by remember { mutableLongStateOf(preferences.getLong(AutomationRecovery.LAST_RESTORED, 0)) }
    var islandAllowed by remember { mutableStateOf(isXiaomiDevice() && miuiFocusAllowed(context)) }
    val quietAccess = rememberClassQuietAccess()
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableIntStateOf(0) }

    fun select(mode: AdvancedBackend) {
        backend = mode
        preferences.edit {
            putString(ADVANCED_BACKEND, mode.name)
            if (mode == AdvancedBackend.None) putBoolean(ADVANCED_HANDOFF, false)
        }
        AutomationRecovery.updateJob(context)
        if (mode == AdvancedBackend.None) handoff = false
    }

    LifecycleResumeEffect(context) {
        resident = preferences.getBoolean(ADVANCED_RESIDENT, false)
        shizuku = shizukuReady()
        exempt = power.isIgnoringBatteryOptimizations(context.packageName)
        exact = alarms.canScheduleExactAlarms()
        lastRestored = preferences.getLong(AutomationRecovery.LAST_RESTORED, 0)
        islandAllowed = isXiaomiDevice() && miuiFocusAllowed(context)
        onPauseOrDispose {}
    }
    DisposableEffect(Unit) {
        val received = Shizuku.OnBinderReceivedListener { shizuku = shizukuReady() }
        val died = Shizuku.OnBinderDeadListener { shizuku = false }
        val permission = Shizuku.OnRequestPermissionResultListener { request, _ ->
            if (request == 724) {
                shizuku = shizukuReady()
                if (shizuku) select(AdvancedBackend.Shizuku)
                else feedback = R.string.advanced_access_denied
            }
        }
        Shizuku.addBinderReceivedListenerSticky(received)
        Shizuku.addBinderDeadListener(died)
        Shizuku.addRequestPermissionResultListener(permission)
        onDispose {
            Shizuku.removeBinderReceivedListener(received)
            Shizuku.removeBinderDeadListener(died)
            Shizuku.removeRequestPermissionResultListener(permission)
        }
    }

    Group(stringResource(R.string.advanced_access)) {
        if (!inOwnerProfile) Description(stringResource(R.string.advanced_owner_only))
        ArrowPreference(title = "Shizuku / Sui",
            summary = stringResource(if (shizuku) R.string.advanced_authorized else R.string.advanced_shizuku_summary),
            enabled = inOwnerProfile && !busy, onClick = {
                feedback = 0
                if (shizukuReady()) select(AdvancedBackend.Shizuku)
                else runCatching {
                    check(Shizuku.pingBinder() && Shizuku.getVersion() >= 13)
                    Shizuku.requestPermission(724)
                }.onFailure { feedback = R.string.advanced_shizuku_unavailable }
            })
        if (isXiaomiDevice()) ArrowPreference(title = stringResource(R.string.advanced_root),
            summary = stringResource(R.string.advanced_root_summary), enabled = inOwnerProfile && !busy,
            onClick = {
                busy = true
                scope.launch {
                    try {
                        if (checkRootAccess()) {
                            select(AdvancedBackend.Root)
                            feedback = 0
                        } else feedback = R.string.advanced_access_denied
                    } finally {
                        busy = false
                    }
                }
            })
        Description(stringResource(R.string.advanced_selected, when (backend) {
            AdvancedBackend.None -> stringResource(R.string.advanced_system_access)
            AdvancedBackend.Shizuku -> "Shizuku / Sui"
            AdvancedBackend.Root -> stringResource(R.string.advanced_root)
        }))
        if (backend != AdvancedBackend.None) {
            ArrowPreference(title = stringResource(R.string.advanced_disconnect), enabled = !busy,
                onClick = { feedback = 0; select(AdvancedBackend.None) })
        }
        if (feedback != 0) Description(stringResource(feedback))
    }
    Group(stringResource(R.string.class_quiet_rules)) {
        ArrowPreference(
            title = stringResource(if (quietAccess) R.string.advanced_quiet_granted else R.string.advanced_quiet_grant),
            summary = if (quietAccess) null else stringResource(R.string.advanced_quiet_summary),
            enabled = !quietAccess && !busy,
            onClick = {
                if (backend == AdvancedBackend.None) {
                    runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
                } else {
                    busy = true
                    scope.launch {
                        try {
                            if (context.grantClassQuietAccess()) {
                                feedback = 0
                                (context.applicationContext as ScheduleApplication).reminders.refresh()
                            } else {
                                feedback = R.string.advanced_change_failed
                            }
                        } finally {
                            busy = false
                        }
                    }
                }
            },
        )
    }
    Group(stringResource(R.string.advanced_background)) {
        SwitchPreference(title = stringResource(R.string.advanced_resident),
            summary = stringResource(when {
                running -> R.string.advanced_resident_running
                resident -> R.string.advanced_resident_pending
                else -> R.string.advanced_resident_summary
            }), checked = resident, onCheckedChange = { enabled ->
                resident = enabled
                preferences.edit { putBoolean(ADVANCED_RESIDENT, enabled) }
                AutomationRecovery.updateJob(context)
                if (enabled) AutomationService.startIfEnabled(context)
                else context.stopService(Intent(context, AutomationService::class.java))
            })
        SwitchPreference(title = stringResource(R.string.advanced_handoff),
            summary = stringResource(R.string.advanced_handoff_summary), checked = handoff,
            enabled = backend != AdvancedBackend.None, onCheckedChange = { enabled ->
                handoff = enabled
                preferences.edit { putBoolean(ADVANCED_HANDOFF, enabled) }
                AutomationRecovery.updateJob(context)
                scope.launch {
                    val reminders = (context.applicationContext as ScheduleApplication).reminders
                    reminders.refresh()
                    if (enabled) reminders.tryBackgroundHandoff()
                }
            })
        Description(stringResource(R.string.advanced_boot_explanation))
        if (lastRestored > 0) {
            Description(stringResource(R.string.advanced_last_restored,
                formatAutomationTime(java.time.Instant.ofEpochMilli(lastRestored))))
        }
        ArrowPreference(title = stringResource(if (exact) R.string.advanced_exact_granted else R.string.advanced_exact),
            onClick = {
                runCatching { context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri)) }
            })
        ArrowPreference(title = stringResource(R.string.advanced_battery),
            summary = stringResource(if (exempt) R.string.advanced_battery_exempt else R.string.advanced_battery_restricted),
            enabled = !busy, onClick = {
                if (backend == AdvancedBackend.None) {
                    runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                } else {
                    busy = true
                    val requested = !exempt
                    scope.launch {
                        try {
                            context.setBatteryExemption(requested)
                            exempt = power.isIgnoringBatteryOptimizations(context.packageName)
                            feedback = if (exempt == requested) 0 else R.string.advanced_change_failed
                        } finally {
                            busy = false
                        }
                    }
                }
            })
    }
    if (isXiaomiDevice()) Group(stringResource(R.string.live_notification_xiaomi)) {
        ArrowPreference(title = stringResource(R.string.advanced_island_settings),
            summary = stringResource(if (islandAllowed) R.string.advanced_island_available else R.string.advanced_island_unavailable),
            onClick = {
                runCatching { context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) }
            })
    }
}
