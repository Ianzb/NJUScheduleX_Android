// SPDX-License-Identifier: AGPL-3.0-only
package cn.ianzb.njuschedulex

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import androidx.core.content.edit
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal object AutomationRecovery {
    private const val JOB_ID = 3706
    private const val BOOT_GENERATION = "recovered_boot"
    const val LAST_RESTORED = "last_restored"
    private val mutex = Mutex()

    fun updateJob(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        val preferences = context.advancedPreferences()
        if (!preferences.getBoolean(ADVANCED_RESIDENT, false) && !preferences.getBoolean(ADVANCED_HANDOFF, false)) {
            scheduler.cancel(JOB_ID)
        } else if (scheduler.getPendingJob(JOB_ID) == null) {
            scheduler.schedule(JobInfo.Builder(JOB_ID, ComponentName(context, AutomationRecoveryJob::class.java))
                .setPeriodic(15 * 60_000L)
                .setPersisted(true)
                .build())
        }
    }

    suspend fun restore(app: ScheduleApplication, force: Boolean) {
        mutex.withLock {
            val preferences = app.advancedPreferences()
            val generation = Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, -1)
            if (force || generation != preferences.getInt(BOOT_GENERATION, Int.MIN_VALUE)) {
                if (force) updateJob(app)
                SchoolSync.restoreSchedule(app)
                app.reminders.refresh()
                StudyWidgets.refresh(app)
                preferences.edit {
                    putInt(BOOT_GENERATION, generation)
                    putLong(LAST_RESTORED, System.currentTimeMillis())
                }
            }
        }
        if (!AutomationService.startIfEnabled(app)) app.reminders.tryBackgroundHandoff()
    }
}

class AutomationRecoveryJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as ScheduleApplication
        work = app.background.launch {
            var retry = false
            try {
                AutomationRecovery.restore(app, force = false)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                android.util.Log.w("AutomationRecovery", "Unable to restore scheduling", failure)
                retry = true
            } finally {
                if (isActive) jobFinished(params, retry)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true
    }
}
