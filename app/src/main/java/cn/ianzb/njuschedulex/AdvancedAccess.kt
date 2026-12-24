// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import android.os.UserHandle
import android.provider.AlarmClock
import androidx.annotation.Keep
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

internal enum class AdvancedBackend { None, Shizuku, Root }

internal val inOwnerProfile get() = Process.myUserHandle() == UserHandle.getUserHandleForUid(0)
internal const val ADVANCED_PREFS = "advanced_automation"
internal const val ADVANCED_BACKEND = "backend"
internal const val ADVANCED_RESIDENT = "resident"
internal const val ADVANCED_HANDOFF = "clock_handoff"

internal fun Context.advancedPreferences() = getSharedPreferences(ADVANCED_PREFS, Context.MODE_PRIVATE)
internal fun Context.advancedBackend() =
    AdvancedBackend.entries.firstOrNull { it.name == advancedPreferences().getString(ADVANCED_BACKEND, null) }
        ?.takeUnless { it == AdvancedBackend.Root && !isXiaomiDevice() }
        ?: AdvancedBackend.None

internal fun shizukuReady(): Boolean = runCatching {
    Shizuku.pingBinder() && Shizuku.getVersion() >= 13 &&
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
}.getOrDefault(false)

private const val APP_PACKAGE = "cn.ianzb.njuschedulex"
private const val DESCRIPTOR = "$APP_PACKAGE.AdvancedAccess"
private const val BATTERY = IBinder.FIRST_CALL_TRANSACTION
private const val SET_ALARM = IBinder.FIRST_CALL_TRANSACTION + 1
private const val DISMISS_ALARM = IBinder.FIRST_CALL_TRANSACTION + 2
private const val GRANT_CLASS_QUIET = IBinder.FIRST_CALL_TRANSACTION + 3
private const val DESTROY = 16777115
internal val managedAlarmLabel = Regex("NJUScheduleX-[a-f0-9]{24}")

private fun batteryCommand(enable: Boolean) =
    listOf("/system/bin/cmd", "deviceidle", "whitelist", (if (enable) "+" else "-") + APP_PACKAGE)

private fun grantClassQuietCommand() = listOf("/system/bin/cmd", "notification", "allow_dnd", APP_PACKAGE, "0")

private fun setAlarmCommand(label: String, hour: Int, minute: Int): List<String> {
    require(managedAlarmLabel.matches(label) && hour in 0..23 && minute in 0..59)
    return listOf("/system/bin/am", "start", "--user", "0", "-a", AlarmClock.ACTION_SET_ALARM,
        "--ei", AlarmClock.EXTRA_HOUR, hour.toString(), "--ei", AlarmClock.EXTRA_MINUTES, minute.toString(),
        "--es", AlarmClock.EXTRA_MESSAGE, label, "--ez", AlarmClock.EXTRA_SKIP_UI, "true")
}

private fun dismissAlarmCommand(label: String): List<String> {
    require(managedAlarmLabel.matches(label))
    return listOf("/system/bin/am", "start", "--user", "0", "-a", AlarmClock.ACTION_DISMISS_ALARM,
        "--es", AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_LABEL,
        "--es", AlarmClock.EXTRA_MESSAGE, label)
}

private fun execute(arguments: List<String>, timeoutSeconds: Long = 5): String? = runCatching {
    val child = ProcessBuilder(arguments).redirectErrorStream(true).start()
    when (val result = CommandProcessRunner.run(child, TimeUnit.SECONDS.toMillis(timeoutSeconds))) {
        is CommandProcessResult.TimedOut -> null
        is CommandProcessResult.Finished -> if (result.exitCode != 0) null else result.output
            .takeUnless { "Error:" in it || "Exception" in it || "Permission Denial" in it }
    }
}.getOrNull()

private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

private fun root(arguments: List<String>, timeoutSeconds: Long = 5) =
    execute(listOf("su", "-c", arguments.joinToString(" ") { shellQuote(it) }), timeoutSeconds)

internal suspend fun checkRootAccess(): Boolean = withContext(Dispatchers.IO) {
    isXiaomiDevice() && inOwnerProfile && root(listOf("/system/bin/id", "-u"), timeoutSeconds = 20)?.trim() == "0"
}

/** Loaded by Shizuku. Only the submitting app's owner-profile UID can invoke these fixed actions. */
@Keep
class ScheduleShizukuService(context: Context) : Binder() {
    private val clientUid = context.applicationInfo.uid

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (code == DESTROY) {
            check(getCallingUid() == clientUid || getCallingUid() in setOf(0, 2000))
            reply?.writeNoException()
            android.os.Process.killProcess(android.os.Process.myPid())
            return true
        }
        if (code !in BATTERY..GRANT_CLASS_QUIET) return super.onTransact(code, data, reply, flags)
        check(getCallingUid() == clientUid && UserHandle.getUserHandleForUid(clientUid) == UserHandle.getUserHandleForUid(0))
        data.enforceInterface(DESCRIPTOR)
        val command = when (code) {
            BATTERY -> batteryCommand(data.readInt() == 1)
            SET_ALARM -> setAlarmCommand(requireNotNull(data.readString()), data.readInt(), data.readInt())
            GRANT_CLASS_QUIET -> grantClassQuietCommand()
            else -> dismissAlarmCommand(requireNotNull(data.readString()))
        }
        reply?.writeNoException()
        reply?.writeInt(if (execute(command) != null) 1 else 0)
        return true
    }
}

private val shizukuUse = Mutex()

private suspend fun Context.callShizuku(code: Int, write: (Parcel) -> Unit): Boolean = shizukuUse.withLock {
    if (!shizukuReady()) return@withLock false
    val args = Shizuku.UserServiceArgs(ComponentName(this, ScheduleShizukuService::class.java))
        .processNameSuffix("automation_access").daemon(false).version(2)
    val ready = kotlinx.coroutines.CompletableDeferred<IBinder?>()
    val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) { ready.complete(service) }
        override fun onServiceDisconnected(name: ComponentName) { ready.complete(null) }
    }
    try {
        Shizuku.bindUserService(args, connection)
        val service = withTimeoutOrNull(3_000) { ready.await() } ?: return@withLock false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DESCRIPTOR)
            write(data)
            if (!service.transact(code, data, reply, 0)) return@withLock false
            reply.readException()
            reply.readInt() == 1
        } finally {
            data.recycle()
            reply.recycle()
        }
    } catch (_: android.os.RemoteException) {
        false
    } catch (_: RuntimeException) {
        false
    } finally {
        runCatching { Shizuku.unbindUserService(args, connection, true) }
    }
}

private suspend fun Context.runAdvanced(code: Int, command: List<String>, write: (Parcel) -> Unit): Boolean =
    withContext(Dispatchers.IO) {
        if (!inOwnerProfile) return@withContext false
        when (advancedBackend()) {
            AdvancedBackend.None -> false
            AdvancedBackend.Root -> root(command) != null
            AdvancedBackend.Shizuku -> callShizuku(code, write)
        }
    }

internal suspend fun Context.grantClassQuietAccess(): Boolean = hasClassQuietAccess() ||
    (runAdvanced(GRANT_CLASS_QUIET, grantClassQuietCommand()) {} && hasClassQuietAccess())

internal suspend fun Context.setBatteryExemption(enable: Boolean) =
    runAdvanced(BATTERY, batteryCommand(enable)) { it.writeInt(if (enable) 1 else 0) }

internal suspend fun Context.submitManagedAlarm(intent: Intent): Boolean {
    val label = intent.getStringExtra(AlarmClock.EXTRA_MESSAGE)?.takeIf(managedAlarmLabel::matches) ?: return false
    val hour = intent.getIntExtra(AlarmClock.EXTRA_HOUR, -1)
    val minute = intent.getIntExtra(AlarmClock.EXTRA_MINUTES, -1)
    if (hour !in 0..23 || minute !in 0..59) return false
    return runAdvanced(SET_ALARM, setAlarmCommand(label, hour, minute)) {
        it.writeString(label)
        it.writeInt(hour)
        it.writeInt(minute)
    }
}

internal suspend fun Context.dismissManagedAlarm(label: String): Boolean =
    managedAlarmLabel.matches(label) && runAdvanced(DISMISS_ALARM, dismissAlarmCommand(label)) { it.writeString(label) }
