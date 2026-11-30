// SPDX-License-Identifier: AGPL-3.0-only
package cn.ianzb.njuschedulex

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Handler
import android.os.Looper

internal const val CLASS_ALARM = "class_alarm"
private const val RINGING_CHANNEL = "ringing_alarm"
private const val RINGING_ID = 19271
private const val STOP_ALARM = "cn.ianzb.njuschedulex.STOP_RINGING"

class ClassAlarmService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val stop = Runnable { stopSelf() }
    private var ringtone: Ringtone? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == STOP_ALARM) {
            stopSelf()
            return START_NOT_STICKY
        }
        val strings = scheduleResources()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(RINGING_CHANNEL, strings.getString(R.string.alarm_controls), NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null)
        })
        val close = PendingIntent.getService(this, 0, Intent(this, ClassAlarmService::class.java).setAction(STOP_ALARM),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = Notification.Builder(this, RINGING_CHANNEL)
            .setSmallIcon(R.drawable.ic_class_notification)
            .setContentTitle(intent.getStringExtra("title") ?: strings.getString(R.string.class_alarm))
            .setContentText(intent.getStringExtra("message"))
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setOngoing(true)
            .setDeleteIntent(close)
            .addAction(Notification.Action.Builder(null, strings.getString(R.string.stop_alarm), close).build())
            .build()
        startForeground(RINGING_ID, notification)
        if (ringtone == null) {
            val uri = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ringtone = runCatching {
                RingtoneManager.getRingtone(this, uri)?.apply {
                    audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
                    isLooping = true
                    play()
                }
            }.getOrNull()
        }
        handler.removeCallbacks(stop)
        handler.postDelayed(stop, 180_000)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(stop)
        ringtone?.stop()
        super.onDestroy()
    }

    companion object {
        fun ring(context: Context, title: String, message: String): Boolean = runCatching {
            context.startForegroundService(Intent(context, ClassAlarmService::class.java)
                .putExtra("title", title).putExtra("message", message))
        }.isSuccess
    }
}
