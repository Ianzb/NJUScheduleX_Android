// SPDX-License-Identifier: AGPL-3.0-only
package cn.ianzb.njuschedulex

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

class AutomationService : Service() {
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val app get() = application as ScheduleApplication
    private val shizukuConnected = Shizuku.OnBinderReceivedListener {
        work.launch { app.reminders.tryBackgroundHandoff() }
    }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            advancedPreferences().edit { putBoolean(ADVANCED_RESIDENT, false) }
            AutomationRecovery.updateJob(this)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!advancedPreferences().getBoolean(ADVANCED_RESIDENT, false)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (running.value) return START_STICKY
        val strings = scheduleResources()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, strings.getString(R.string.advanced_resident),
            NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0, Intent(this, AutomationService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notice = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_class_notification)
            .setContentTitle(strings.getString(R.string.advanced_resident))
            .setContentText(strings.getString(R.string.advanced_service_message))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, strings.getString(R.string.advanced_stop), stop).build())
            .build()
        try {
            ServiceCompat.startForeground(this, 3705, notice,
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
        } catch (_: RuntimeException) {
            stopSelf()
            return START_NOT_STICKY
        }
        running.value = true
        Shizuku.addBinderReceivedListener(shizukuConnected)
        work.launch {
            app.reminders.refresh()
            while (isActive) {
                app.reminders.tryBackgroundHandoff()
                delay(15 * 60_000L)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(shizukuConnected)
        work.cancel()
        running.value = false
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "automation_service"
        private const val STOP = "cn.ianzb.njuschedulex.STOP_AUTOMATION"
        internal val running = MutableStateFlow(false)

        internal fun startIfEnabled(context: Context): Boolean =
            context.advancedPreferences().getBoolean(ADVANCED_RESIDENT, false) && (running.value || runCatching {
                ContextCompat.startForegroundService(context, Intent(context, AutomationService::class.java))
            }.isSuccess)
    }
}
