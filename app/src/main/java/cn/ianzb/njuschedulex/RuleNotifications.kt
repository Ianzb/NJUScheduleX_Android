// SPDX-License-Identifier: Apache-2.0

package cn.ianzb.njuschedulex

import android.Manifest
import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import android.net.Uri
import androidx.room.Room
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class ScheduleApplication : Application() {
    internal val database by lazy {
        Room.databaseBuilder(this, ScheduleDatabase::class.java, "schedule.db")
            .addMigrations(ScheduleDatabase.FROM_1_TO_2, ScheduleDatabase.FROM_4_TO_5, ScheduleDatabase.FROM_5_TO_6, ScheduleDatabase.FROM_6_TO_7, ScheduleDatabase.FROM_7_TO_8, ScheduleDatabase.FROM_8_TO_9, ScheduleDatabase.FROM_9_TO_10)
            .build()
    }
    internal val repository by lazy { ScheduleRepository(database) }
    internal val reminders by lazy { RuleNotifications(this, repository) }
    internal val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
}

class RuleAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val application = context.applicationContext as ScheduleApplication
        val dispatch = goAsync()
        application.background.launch {
            try {
                val lane = when (intent.action) {
                    RuleNotifications.ALARM_ACTION -> DeliveryLane.Alarm
                    RuleNotifications.NOTICE_ACTION -> DeliveryLane.Notice
                    RuleNotifications.STUDY_ACTION -> DeliveryLane.Study
                    RuleNotifications.TIMELINE_ACTION -> DeliveryLane.Timeline
                    RuleNotifications.CLOCK_HANDOFF_ACTION -> DeliveryLane.ClockHandoff
                    else -> null
                }
                if (intent.action == RuleNotifications.QUIET_ACTION) {
                    intent.data?.lastPathSegment?.let { application.reminders.toggleQuiet(it) }
                } else if (lane != null) {
                    val at = intent.getLongExtra(RuleNotifications.EXPECTED_AT, 0)
                    if (at > 0) application.reminders.deliver(lane, Instant.ofEpochMilli(at))
                    if (lane == DeliveryLane.ClockHandoff) application.reminders.tryBackgroundHandoff()
                } else {
                    when (intent.action) {
                        Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED ->
                            AutomationRecovery.restore(application, force = true)
                        else -> {
                            application.reminders.refresh()
                            StudyWidgets.refresh(application)
                        }
                    }
                }
            } finally {
                dispatch.finish()
            }
        }
    }
}

internal enum class DeliveryLane { Alarm, Notice, Study, Timeline, ClockHandoff }

internal class RuleNotifications(
    private val context: Context,
    private val repository: ScheduleRepository,
) {
    private val strings get() = context.scheduleResources()
    private val alarmManager = context.getSystemService(AlarmManager::class.java)
    private val notificationManager = context.getSystemService(NotificationManager::class.java)
    private val mutex = Mutex()
    private val quietMode = ClassQuietMode(context)
    private var quietTest: QuietTest? = null
    private var quietTestRelease: Job? = null
    private val preferences = context.getSharedPreferences("live_classes", Context.MODE_PRIVATE)
    private val alarmHandoffs = context.getSharedPreferences("system_alarm_handoffs", Context.MODE_PRIVATE)

    private val handoffRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val clockHandoffRequests = handoffRequests.asSharedFlow()
    private val submittedTimes = MutableStateFlow(systemAlarmHandoffs(Instant.now()))
    val submittedAlarmTimes = submittedTimes.asStateFlow()
    private val skipped = MutableStateFlow(preferences.getStringSet("skipped_runs", emptySet()).orEmpty().toSet())
    val skippedRuns = skipped.asStateFlow()

    suspend fun setRunSkipped(event: RuleEvent, skip: Boolean): Boolean = mutex.withLock {
        val now = Instant.now()
        if (event.trigger <= now || (skip && event.rule.action == RuleKind.Alarm &&
                event.trigger.toEpochMilli() in systemAlarmHandoffs(now))) return@withLock false
        val key = event.runKey()
        // Keep recent entries so a late receiver cannot deliver a skipped run.
        val retained = skipped.value.filterTo(mutableSetOf()) {
            (it.substringBefore(':').toLongOrNull() ?: 0) >= now.minusSeconds(86400).toEpochMilli()
        }
        val updated = if (skip) retained + key else retained - key
        if (!preferences.edit().putStringSet("skipped_runs", updated).commit()) return@withLock false
        skipped.value = updated
        val state = snapshot()
        schedule(state, now)
        scheduleClockHandoff(state, now)
        reconcileTimeline(state, now)
        true
    }

    private fun systemAlarmModeEnabled(): Boolean = ClassAlarmMode.fromName(
        context.getSharedPreferences("appearance", Context.MODE_PRIVATE).getString("classAlarmMode", null),
    ) == ClassAlarmMode.SystemClock

    private fun upcomingClockAlarms(state: RuleSnapshot, now: Instant, zone: ZoneId): List<RuleEvent> =
        buildEvents(state.copy(rules = state.rules.filter { it.kind == RuleKind.Alarm.name }),
            now, now.plus(Duration.ofDays(380)), zone)

    suspend fun transferNextAlarm(automatic: Boolean = false, launch: (Intent) -> Unit): SystemAlarmResult =
        transferNextAlarmUsing(automatic) { it.openClock(launch) }

    suspend fun tryBackgroundHandoff() {
        if (context.advancedPreferences().getBoolean(ADVANCED_HANDOFF, false)) {
            transferNextAlarmUsing(automatic = true) { context.submitManagedAlarm(it) }
        }
    }

    private suspend fun transferNextAlarmUsing(automatic: Boolean, send: suspend (Intent) -> Boolean): SystemAlarmResult = mutex.withLock {
        if (!systemAlarmModeEnabled()) return@withLock SystemAlarmResult.NoAlarm
        val state = snapshot() ?: return@withLock SystemAlarmResult.NoAlarm
        val now = Instant.now()
        val zone = ZoneId.systemDefault()
        val transfers = systemAlarmHandoffs(now)
        val upcoming = upcomingClockAlarms(state, now, zone)
            .firstOrNull { !automatic || it.trigger.toEpochMilli() !in transfers }
            ?: return@withLock SystemAlarmResult.NoAlarm
        val stamp = upcoming.trigger.toEpochMilli()
        if (stamp in transfers) return@withLock SystemAlarmResult.AlreadySent
        if (!canSubmitSystemAlarm(upcoming.trigger, Instant.now(), zone)) return@withLock SystemAlarmResult.TooEarly
        val label = "NJUScheduleX-" + java.util.UUID.randomUUID().toString().replace("-", "").take(24)
        if (!send(upcoming.systemAlarmIntent(zone, label))) return@withLock SystemAlarmResult.ClockUnavailable
        alarmHandoffs.edit {
            putStringSet("sent", (transfers + stamp).mapTo(mutableSetOf(), Long::toString))
            val saved = alarmHandoffs.getStringSet("managed", emptySet()).orEmpty().filterTo(mutableSetOf()) {
                val storedStamp = it.substringBefore(':').toLongOrNull()
                storedStamp != null && storedStamp > now.toEpochMilli()
            }
            putStringSet("managed", saved + "$stamp:${upcoming.rule.id}:$label")
        }
        submittedTimes.value = transfers + stamp
        val updatedAt = Instant.now()
        schedule(state, updatedAt, only = DeliveryLane.Alarm)
        scheduleClockHandoff(state, updatedAt)
        SystemAlarmResult.Sent
    }

    suspend fun obsoleteManagedAlarms(ruleId: Long): List<ManagedClockAlarm> = mutex.withLock {
        val now = Instant.now()
        val current = snapshot()?.let { upcomingClockAlarms(it, now, ZoneId.systemDefault()) }.orEmpty()
            .mapTo(mutableSetOf()) { it.trigger.toEpochMilli() }
        alarmHandoffs.getStringSet("managed", emptySet()).orEmpty().mapNotNull { encoded ->
            val parts = encoded.split(':', limit = 3)
            val stamp = parts.first().toLongOrNull() ?: return@mapNotNull null
            val label = parts.getOrNull(2)?.takeIf(managedAlarmLabel::matches) ?: return@mapNotNull null
            if (parts[1].toLongOrNull() == ruleId && stamp > now.toEpochMilli() && stamp !in current) {
                ManagedClockAlarm(Instant.ofEpochMilli(stamp), label)
            } else null
        }.sortedBy { it.at }
    }

    private fun systemAlarmHandoffs(now: Instant): Set<Long> =
        recentSystemAlarms(alarmHandoffs.getStringSet("sent", emptySet()).orEmpty(), now)

    suspend fun refresh() = mutex.withLock {
        val state = snapshot()
        schedule(state, Instant.now())
        scheduleStudy(state, Instant.now())
        scheduleClockHandoff(state, Instant.now())
        reconcileTimeline(state, Instant.now())
    }

    private suspend fun scheduleStudy(state: RuleSnapshot?, now: Instant) {
        val next = if (state == null || !notificationsAllowed()) null else {
            repository.learning(state.timetable.id).alerts(ZoneId.systemDefault()).firstOrNull { it.at > now }
        }
        if (next == null) pending(DeliveryLane.Study, null)?.let(alarmManager::cancel)
        else {
            val stamp = next.at.toEpochMilli()
            pending(DeliveryLane.Study, stamp)?.let { operation ->
                try {
                    if (alarmManager.canScheduleExactAlarms()) {
                        alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, stamp, operation)
                    } else alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, stamp, operation)
                } catch (_: SecurityException) {
                    alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, stamp, operation)
                }
            }
        }
    }

    private fun notifyStudy(item: StudyAlert) {
        if (!notificationsAllowed()) return
        createChannels()
        val displayTime = item.starts.atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
        val destination = if (item.exam) "exam" else "task"
        val intent = PendingIntent.getActivity(context, item.id.hashCode(),
            Intent(context, MainActivity::class.java).setAction("study.$destination")
                .putExtra("studyId", item.id).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val message = Notification.Builder(context, CLASS_NOTICE)
            .setSmallIcon(R.drawable.ic_class_notification)
            .setContentTitle(strings.getString(if (item.exam) R.string.exam_reminder_title else R.string.task_reminder_title, item.title))
            .setContentText(displayTime).setContentIntent(intent).setOnlyAlertOnce(true).setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE).build()
        notificationManager.notify(listOf(destination, item.id, item.at).hashCode(), message)
    }

    suspend fun deliver(lane: DeliveryLane, expected: Instant) = mutex.withLock {
        val state = snapshot()
        val now = Instant.now()
        if (lane == DeliveryLane.ClockHandoff) {
            scheduleClockHandoff(state, now)
            return@withLock
        }
        if (lane == DeliveryLane.Timeline) {
            reconcileTimeline(state, now)
            return@withLock
        }
        if (lane == DeliveryLane.Study) {
            if (state != null && expected <= now.plusSeconds(3) && expected >= now.minusSeconds(3600)) {
                repository.learning(state.timetable.id).alerts(ZoneId.systemDefault(), strings)
                    .filter { it.at >= expected && it.at <= now && (!it.exam || it.starts >= now.minusSeconds(60)) }
                    .forEach(::notifyStudy)
            }
            scheduleStudy(state, now)
            return@withLock
        }
        if (state != null && expected <= now.plusSeconds(3) && expected >= now.minusSeconds(3600)) {
            val zone = ZoneId.systemDefault()
            val transferred = if (lane == DeliveryLane.Alarm) systemAlarmHandoffs(now) else emptySet()
            buildEvents(state, expected.minusMillis(1), now.plusSeconds(3), zone, strings)
                .filter { it.lane() == lane && it.trigger.toEpochMilli() !in transferred }.forEach {
                val cutoff = when {
                    lane != DeliveryLane.Alarm -> maxOf(it.ends, it.trigger).plusSeconds(120)
                    it.trigger < it.starts -> minOf(it.starts.plusSeconds(60), it.trigger.plusSeconds(300))
                    else -> it.trigger.plusSeconds(300)
                }
                if (now <= cutoff) notify(it, zone)
            }
        }
        schedule(state, now, only = lane)
        if (lane == DeliveryLane.Alarm) scheduleClockHandoff(state, now)
    }

    private fun scheduleClockHandoff(state: RuleSnapshot?, now: Instant) {
        val zone = ZoneId.systemDefault()
        val transferred = systemAlarmHandoffs(now)
        val candidates = if (state == null || !systemAlarmModeEnabled()) emptyList()
        else upcomingClockAlarms(state, now, zone).filter { it.trigger.toEpochMilli() !in transferred }

        val due = candidates.firstOrNull { canSubmitSystemAlarm(it.trigger, now, zone) }
        if (due != null) handoffRequests.tryEmit(Unit)
        if (due == null || !notificationsAllowed()) {
            notificationManager.cancel(CLOCK_HANDOFF_ID)
        } else {
            notificationManager.createNotificationChannel(NotificationChannel(
                CLOCK_HANDOFF_CHANNEL, strings.getString(R.string.class_alarm_system_clock),
                NotificationManager.IMPORTANCE_DEFAULT,
            ))
            val message = Notification.Builder(context, CLOCK_HANDOFF_CHANNEL)
                .setSmallIcon(R.drawable.ic_class_notification)
                .setContentTitle(strings.getString(R.string.system_alarm_handoff_prompt))
                .setContentText(strings.getString(R.string.system_alarm_handoff_prompt_time,
                    due.trigger.atZone(zone).format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))))
                .setContentIntent(openApp())
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setOnlyAlertOnce(true).setAutoCancel(true)
                .setTimeoutAfter(Duration.between(now, due.trigger).toMillis())
                .build()
            notificationManager.notify(CLOCK_HANDOFF_ID, message)
        }

        val nextWindow = candidates.asSequence().map { systemAlarmSubmitAt(it.trigger) }.firstOrNull { it > now }
        val retry = if (due != null && context.advancedPreferences().getBoolean(ADVANCED_HANDOFF, false)) {
            now.plus(Duration.ofMinutes(10)).takeIf { canSubmitSystemAlarm(due.trigger, it, zone) }
        } else null
        val next = listOfNotNull(nextWindow, retry).minOrNull()
        if (next == null) pending(DeliveryLane.ClockHandoff, null)?.let(alarmManager::cancel)
        else pending(DeliveryLane.ClockHandoff, next.toEpochMilli())?.let {
            scheduleSignal(DeliveryLane.ClockHandoff, next.toEpochMilli(), it)
        }
    }

    private suspend fun snapshot(): RuleSnapshot? {
        val prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
        val snapshot = repository.reminderSnapshot(prefs.getLong("table", 0))
            ?.copy(skippedRuns = skipped.value) ?: return null
        return if (isXiaomiDevice() && LiveNotificationStyle.read(prefs) == LiveNotificationStyle.XiaomiIsland)
            snapshot.copy(islandPresets = readIslandPresets(prefs))
        else snapshot
    }

    private fun schedule(state: RuleSnapshot?, now: Instant, only: DeliveryLane? = null) {
        val events = if (state == null || !notificationsAllowed()) emptyList() else {
            buildEvents(state, now, now.plus(Duration.ofDays(380)), ZoneId.systemDefault())
        }
        val transferred = systemAlarmHandoffs(now)
        for (lane in only?.let(::listOf) ?: listOf(DeliveryLane.Alarm, DeliveryLane.Notice)) {
            val next = events.firstOrNull { it.lane() == lane &&
                (lane != DeliveryLane.Alarm || it.trigger.toEpochMilli() !in transferred) }
            if (next == null) {
                pending(lane, null)?.let(alarmManager::cancel)
                continue
            }
            val trigger = next.trigger.toEpochMilli()
            val operation = pending(lane, trigger) ?: continue
            scheduleSignal(lane, trigger, operation)
        }
    }

    suspend fun toggleQuiet(key: String) = mutex.withLock {
        if (!context.hasClassQuietAccess()) return@withLock
        val now = Instant.now()
        val state = snapshot()
        val test = quietTest?.takeIf { it.key == key && now < it.ends }
        if (test != null) {
            val enabled = preferences.getLong(QUIET_TEST_UNTIL, 0) > now.toEpochMilli()
            quietTestRelease?.cancel()
            preferences.edit {
                if (enabled) remove(QUIET_TEST_UNTIL) else putLong(QUIET_TEST_UNTIL, test.ends.toEpochMilli())
            }
            if (!enabled) {
                val app = context.applicationContext as ScheduleApplication
                quietTestRelease = app.background.launch {
                    delay(Duration.between(Instant.now(), test.ends).toMillis().coerceAtLeast(0) + 1)
                    mutex.withLock { reconcileTimeline(snapshot(), Instant.now()) }
                }
            }
            reconcileTimeline(state, now)
            if (notificationsAllowed()) runCatching { postQuietTest(test, now, quiet = !enabled) }
            return@withLock
        }
        if (state == null) return@withLock
        val zone = ZoneId.systemDefault()
        val active = activeTimelineEvents(timelineEvents(state, now, zone, before = now), now, zone)
        val event = active.firstOrNull { it.rule.action == RuleKind.Live && it.liveOverrideKey() == key && now < it.ends }
            ?: return@withLock
        val overrides = preferences.getStringSet("quiet_overrides", emptySet()).orEmpty().toMutableSet()
        val enable = !isQuiet(event, active, overrides, now)
        overrides.remove("+$key")
        overrides.remove("-$key")
        overrides += (if (enable) "+" else "-") + key
        preferences.edit { putStringSet("quiet_overrides", overrides) }
        reconcileTimeline(state, now)
    }

    private fun timelineEvents(
        state: RuleSnapshot, now: Instant, zone: ZoneId, before: Instant = now.plus(Duration.ofDays(380)),
    ) = buildEvents(state.copy(rules = state.rules.filter { it.action == RuleKind.Live || it.action.controlsQuiet }),
        now.minus(Duration.ofDays(3)), before, zone)

    private fun activeTimelineEvents(events: List<RuleEvent>, now: Instant, zone: ZoneId) =
        events.filter { it.isTimelineActiveAt(now, zone) }

    private fun RuleEvent.liveOverrideKey(): String =
        listOf(rule.tableId, courseSlot?.entry?.course?.id ?: 0, courseSlot?.meeting?.id ?: 0,
            starts.toEpochMilli()).joinToString("_")

    private fun isQuiet(
        event: RuleEvent, events: List<RuleEvent>, overrides: Set<String>, now: Instant,
    ): Boolean {
        val key = event.liveOverrideKey()
        if ("+$key" in overrides && now < event.ends) return true
        return "-$key" !in overrides && events.any {
            it.rule.action.controlsQuiet && it.liveOverrideKey() == key
        }
    }

    private fun reconcileTimeline(state: RuleSnapshot?, now: Instant) {
        val zone = ZoneId.systemDefault()
        val events = state?.let { timelineEvents(it, now, zone) }.orEmpty()
        val eligible = events.filter { now >= it.trigger }
        val ongoing = activeTimelineEvents(eligible, now, zone)
        val overrideKeys = ongoing.mapTo(mutableSetOf()) { it.liveOverrideKey() }
        val oldOverrides = preferences.getStringSet("quiet_overrides", emptySet()).orEmpty()
        val overrides = oldOverrides.filter { it.drop(1) in overrideKeys }.toSet()
        if (overrides != oldOverrides) preferences.edit { putStringSet("quiet_overrides", overrides) }
        val quietControl = classQuietControl()
        val quietClassKeys = ongoing.asSequence().filter { it.rule.action.controlsQuiet }
            .map { it.liveOverrideKey() }.filter { "-$it" !in overrides }.toSet()
        val manuallyQuiet = ongoing.any { it.rule.action == RuleKind.Live && "+${it.liveOverrideKey()}" in overrides }
        val testUntil = preferences.getLong(QUIET_TEST_UNTIL, 0)
        val testActive = testUntil > now.toEpochMilli()
        if (!testActive && testUntil != 0L) {
            preferences.edit { remove(QUIET_TEST_UNTIL) }
            quietTest?.takeIf { now < it.event.ends && notificationsAllowed() }?.let { test ->
                runCatching { postQuietTest(test, now, quiet = false) }
            }
        }
        quietMode.apply(quietClassKeys.isNotEmpty() || manuallyQuiet || testActive, quietControl)

        val canNotify = notificationsAllowed()
        val canControlQuiet = notificationManager.isNotificationPolicyAccessGranted
        val visible = if (canNotify) eligible.filter {
            val options = it.rule.options
            it.rule.action == RuleKind.Live && now < it.liveEnd(options.liveUntil, options.liveAfterMinutes)
        } else emptyList()
        val desiredIds = visible.mapTo(mutableSetOf()) { it.eventKey().hashCode().toString() }
        val posted = preferences.getStringSet("live_ids", emptySet()).orEmpty()
        (posted - desiredIds).forEach { notificationManager.cancel(CLASS_LIVE, it.toInt()) }
        if (posted != desiredIds) preferences.edit { putStringSet("live_ids", desiredIds) }
        if (visible.isNotEmpty()) {
            createChannels()
            val style = liveNotificationStyle().availableOn(context)
            val canPromote = canPromote(style)
            for (event in visible) {
                val key = event.liveOverrideKey()
                val toggle = if (now < event.ends) quietAction(key, key in quietClassKeys || "+$key" in overrides) else null
                notificationManager.notify(CLASS_LIVE, event.eventKey().hashCode(),
                    event.liveNotification(context, now, zone, openApp(event), toggle, style, canPromote))
            }
        }

        val transitions = events.asSequence().flatMap { event ->
            when (event.rule.action) {
                RuleKind.Live -> if (canNotify) {
                    val options = event.rule.options
                    val until = event.liveEnd(options.liveUntil, options.liveAfterMinutes)
                    sequenceOf(event.trigger, event.starts, event.ends,
                        event.liveEnd(options.liveChipUntil, options.liveChipMinutes), until)
                        .filter { it <= until }
                } else emptySequence()
                else -> if (canControlQuiet) sequenceOf(event.trigger, event.quietEnds(zone))
                    else emptySequence()
            }
        }
        val manualReleases = ongoing.asSequence().filter {
            it.rule.action == RuleKind.Live && "+"+it.liveOverrideKey() in overrides
        }.map(RuleEvent::ends)
        val upcoming = (transitions + manualReleases + sequenceOf(Instant.ofEpochMilli(testUntil)))
            .filter { it > now }.minOrNull()
        if (upcoming == null) pending(DeliveryLane.Timeline, null)?.let(alarmManager::cancel)
        else pending(DeliveryLane.Timeline, upcoming.toEpochMilli())?.let { operation ->
            scheduleSignal(DeliveryLane.Timeline, upcoming.toEpochMilli(), operation)
        }
    }

    suspend fun testLive(
        phase: LivePhase,
        requestedStyle: LiveNotificationStyle = liveNotificationStyle(),
        example: RuleEvent? = null,
    ): LiveNotificationStyle? = mutex.withLock {
        if (!notificationsAllowed()) return@withLock null
        stopQuietTest()
        createChannels()
        val now = Instant.now()
        val preview = liveTestEvent(phase, now, strings, example = example)
        val style = requestedStyle.availableOn(context)
        fun post(using: LiveNotificationStyle) {
            quietTest = null
            if (now < preview.ends) {
                val test = QuietTest(preview, "test:$now", using)
                postQuietTest(test, now, quiet = false)
                quietTest = test
            } else {
                notificationManager.notify(CLASS_LIVE, -1, preview.liveNotification(context, now, ZoneId.systemDefault(),
                    openApp(), null, using, canPromote(using), isTest = true))
            }
        }
        try {
            post(style)
            style
        } catch (problem: RuntimeException) {
            if (style == LiveNotificationStyle.Native) throw problem
            post(LiveNotificationStyle.Native)
            LiveNotificationStyle.Native
        }
    }

    private data class QuietTest(val event: RuleEvent, val key: String, val style: LiveNotificationStyle) {
        val ends: Instant get() = event.ends
    }

    private fun quietAction(key: String, quiet: Boolean): Notification.Action {
        val intent = Intent(context, RuleAlarmReceiver::class.java).setAction(QUIET_ACTION)
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            .setData(Uri.Builder().scheme("njuschedulex").authority("class-quiet").appendPath(key).build())
        val granted = context.hasClassQuietAccess()
        val pending = if (granted) PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        else PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java)
            .setAction(OPEN_QUIET_ACCESS).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE)
        val label = strings.getString(if (granted) classQuietControl().actionLabel(quiet) else R.string.island_authorize_quiet)
        return Notification.Action.Builder(null, label, pending).build()
    }

    private fun postQuietTest(test: QuietTest, now: Instant, quiet: Boolean) {
        notificationManager.notify(CLASS_LIVE, -1, test.event.liveNotification(context, now, ZoneId.systemDefault(),
            openApp(), quietAction(test.key, quiet), test.style, canPromote(test.style), isTest = true))
    }

    suspend fun clearLiveTest() = mutex.withLock {
        stopQuietTest()
        notificationManager.cancel(CLASS_LIVE, -1)
    }

    private suspend fun stopQuietTest() {
        quietTest = null
        quietTestRelease?.cancel()
        quietTestRelease = null
        if (preferences.contains(QUIET_TEST_UNTIL)) {
            preferences.edit { remove(QUIET_TEST_UNTIL) }
            reconcileTimeline(snapshot(), Instant.now())
        }
    }

    private fun classQuietControl() = ClassQuietControl.read(context.getSharedPreferences("appearance", Context.MODE_PRIVATE))

    private fun liveNotificationStyle() =
        LiveNotificationStyle.read(context.getSharedPreferences("appearance", Context.MODE_PRIVATE))

    private fun canPromote(style: LiveNotificationStyle) = style == LiveNotificationStyle.Native &&
        android.os.Build.VERSION.SDK_INT >= 36 && notificationManager.canPostPromotedNotifications()

    private fun scheduleSignal(lane: DeliveryLane, trigger: Long, operation: PendingIntent) {
        try {
            if (alarmManager.canScheduleExactAlarms()) {
                if (lane == DeliveryLane.Alarm) {
                    alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(trigger, openApp()), operation)
                } else {
                    alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, operation)
                }
                return
            }
        } catch (_: SecurityException) {
            // Permission can change between the check and the call.
        }
        if (lane != DeliveryLane.Alarm) alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, operation)
        else alarmManager.cancel(operation)
    }
    private fun notify(event: RuleEvent, zone: ZoneId) {
        if (!notificationsAllowed()) return
        createChannels()
        val (title, message) = event.notificationText(zone, strings)
        val isAlarm = event.lane() == DeliveryLane.Alarm
        if (isAlarm && ClassAlarmService.ring(context, title, message)) return
        val channel = if (isAlarm) CLASS_ALARM else CLASS_NOTICE
        val builder = Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_class_notification)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(Notification.BigTextStyle().bigText(message))
            .setContentIntent(openApp(event))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)

        if (isAlarm) builder.setCategory(Notification.CATEGORY_ALARM)
        val id = event.eventKey().hashCode()
        notificationManager.notify(id, builder.build())
    }

    private fun notificationsAllowed() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED && NotificationManagerCompat.from(context).areNotificationsEnabled()

    private fun createChannels() {
        val alarmChannel = NotificationChannel(CLASS_ALARM, strings.getString(R.string.class_alarm), NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
            enableVibration(true)
        }
        val reminders = NotificationChannel(CLASS_NOTICE, strings.getString(R.string.class_reminders_channel), NotificationManager.IMPORTANCE_DEFAULT)
        val live = NotificationChannel(CLASS_LIVE, strings.getString(R.string.live_notification), NotificationManager.IMPORTANCE_DEFAULT)
        notificationManager.createNotificationChannels(listOf(alarmChannel, reminders, live))
    }

    private fun pending(lane: DeliveryLane, timestamp: Long?): PendingIntent? {
        val action = when (lane) {
            DeliveryLane.Alarm -> ALARM_ACTION
            DeliveryLane.Notice -> NOTICE_ACTION
            DeliveryLane.Study -> STUDY_ACTION
            DeliveryLane.Timeline -> TIMELINE_ACTION
            DeliveryLane.ClockHandoff -> CLOCK_HANDOFF_ACTION
        }
        val intent = Intent(context, RuleAlarmReceiver::class.java).setAction(action)
        if (timestamp != null) intent.putExtra(EXPECTED_AT, timestamp)
        return PendingIntent.getBroadcast(
            context, lane.ordinal, intent,
            PendingIntent.FLAG_IMMUTABLE or
                if (timestamp == null) PendingIntent.FLAG_NO_CREATE else PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun openApp(event: RuleEvent? = null): PendingIntent = PendingIntent.getActivity(
        context, event?.eventKey()?.hashCode() ?: 0, Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP).apply {
                event?.courseSlot?.entry?.course?.id?.let {
                    action = "schedule.course"
                    putExtra("courseId", it)
                }
            },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun RuleEvent.lane(): DeliveryLane = when (rule.action) {
        RuleKind.Alarm -> DeliveryLane.Alarm
        RuleKind.Live, RuleKind.Quiet, RuleKind.DoNotDisturb -> DeliveryLane.Timeline
        else -> DeliveryLane.Notice
    }

    companion object {
        const val ALARM_ACTION = "cn.ianzb.njuschedulex.CLASS_ALARM"
        const val NOTICE_ACTION = "cn.ianzb.njuschedulex.CLASS_NOTICE"
        const val STUDY_ACTION = "cn.ianzb.njuschedulex.STUDY_ALERT"
        const val CLOCK_HANDOFF_ACTION = "cn.ianzb.njuschedulex.CLOCK_HANDOFF"
        private const val CLOCK_HANDOFF_CHANNEL = "system_clock_handoff"
        private const val CLOCK_HANDOFF_ID = 19272
        const val TIMELINE_ACTION = "cn.ianzb.njuschedulex.TIMELINE"
        const val QUIET_ACTION = "cn.ianzb.njuschedulex.QUIET_TOGGLE"
        private const val QUIET_TEST_UNTIL = "quiet_test_until"
        const val EXPECTED_AT = "expectedAt"
        private const val CLASS_NOTICE = "class_notice"
    }
}
