// SPDX-License-Identifier: Apache-2.0

package cn.ianzb.njuschedulex

import androidx.compose.ui.platform.LocalResources
import android.Manifest
import android.app.AlarmManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.Add
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.CheckboxPreference

@Composable
internal fun RulesPage(
    table: Timetable?,
    entries: List<CourseEntry>,
    rules: List<CourseRule>,
    changes: List<ScheduleChange>,
    study: StudySnapshot,
    alarmMode: ClassAlarmMode,
    onAdd: (RulePreset) -> Unit,
    onEdit: (CourseRule) -> Unit,
    onToggle: (CourseRule, Boolean) -> Unit,
    onReorder: (List<Long>) -> Unit,
    onImport: () -> Unit,
) = PageList {
    val strings = LocalResources.current
    if (table == null) {
        Group(strings.getString(R.string.course_rules)) {
            ArrowPreference(title = strings.getString(R.string.import_timetable_first), onClick = onImport)
        }
        return@PageList
    }

    var choosing by rememberSaveable { mutableStateOf(false) }
    Group(strings.getString(R.string.new_rule)) {
        ActionPreference(strings.getString(R.string.custom_rule), MiuixIcons.Glass.Add) { onAdd(RulePreset.Custom) }
        ArrowPreference(title = strings.getString(R.string.new_rule_from_template), onClick = { choosing = true })
    }
    RetainedDialog(Unit.takeIf { choosing }) { _, show, finish ->
        val templates = RulePreset.entries.filter { it != RulePreset.Custom }
        ChoiceDialog(strings.getString(R.string.choose_rule_template), templates.map { strings.getString(it.titleRes) },
            { choosing = false }, show, finish) { onAdd(templates[it]) }
    }
    RulePermissions()
    RuleCards(rules, entries, onEdit, onToggle, onReorder)
    UpcomingAutomation(RuleSnapshot(table, entries, rules, changes, study), alarmMode, onEdit)
}

@Composable
private fun RuleCards(
    rules: List<CourseRule>, entries: List<CourseEntry>, onEdit: (CourseRule) -> Unit,
    onToggle: (CourseRule, Boolean) -> Unit, onReorder: (List<Long>) -> Unit,
) {
    val strings = LocalResources.current
    if (rules.isEmpty()) {
        Group(strings.getString(R.string.my_rules)) { Description(strings.getString(R.string.no_rules)) }
        return
    }
    val sourceOrder = rules.map(CourseRule::id)
    var ordered by remember(sourceOrder) { mutableStateOf(sourceOrder) }
    var dragged by remember { mutableStateOf<Long?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val heights = remember { mutableMapOf<Long, Int>() }
    val reorder by rememberUpdatedState(onReorder)
    val haptics = LocalHapticFeedback.current

    fun move(id: Long, direction: Int): Boolean {
        val from = ordered.indexOf(id)
        if (from == -1 || (from + direction) !in ordered.indices) return false
        ordered = ordered.toMutableList().apply { add(from + direction, removeAt(from)) }
        return true
    }

    Group(strings.getString(R.string.my_rules)) {
        val byId = rules.associateBy(CourseRule::id)
        ordered.forEach { id ->
            val rule = byId[id] ?: return@forEach
            key(id) {
                val course = entries.firstOrNull { it.course.id == rule.courseId }?.course?.name
                val title = rule.title(strings)
                val summary = listOfNotNull(strings.getString(rule.action.labelRes).takeIf { rule.name.isNotBlank() },
                    strings.getString(rule.options.trigger.labelRes), course, ruleTimeSummary(rule, strings)).joinToString(" · ")
                val moving = dragged == id
                val colors = MiuixTheme.colorScheme
                BasicComponent(
                    modifier = Modifier.fillMaxWidth().onSizeChanged { heights[id] = it.height }
                        .zIndex(if (moving) 1f else 0f)
                        .graphicsLayer { translationY = if (moving) offset else 0f }
                        .then(if (moving) Modifier.background(colors.surfaceContainer) else Modifier),
                    title = title, summary = summary, onClick = { onEdit(rule) },
                    onClickLabel = strings.getString(R.string.edit_rule),
                    startAction = {
                        if (rules.size > 1) {
                            Box(Modifier.size(40.dp).semantics {
                                contentDescription = strings.getString(R.string.rule_drag_accessibility, title)
                                customActions = buildList {
                                    if (ordered.firstOrNull() != id) add(CustomAccessibilityAction(strings.getString(R.string.move_up)) {
                                        move(id, -1).also { if (it) reorder(ordered) }
                                    })
                                    if (ordered.lastOrNull() != id) add(CustomAccessibilityAction(strings.getString(R.string.move_down)) {
                                        move(id, 1).also { if (it) reorder(ordered) }
                                    })
                                }
                            }.pointerInput(id, sourceOrder, haptics) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                    down.consume()
                                    val initialOrder = ordered
                                    if (dragged != null) return@awaitEachGesture
                                    dragged = id
                                    offset = 0f
                                    var completed = false
                                    try {
                                        completed = drag(down.id) { change ->
                                            change.consume()
                                            offset += change.position.y - change.previousPosition.y
                                            val direction = if (offset >= 0f) 1 else -1
                                            while (true) {
                                                val ownHeight = (heights[id] ?: size.height).coerceAtLeast(1)
                                                val neighbor = ordered.getOrNull(ordered.indexOf(id) + direction)
                                                val distance = (heights[neighbor] ?: ownHeight).coerceAtLeast(1)
                                                val threshold = distance * 0.55f
                                                if (offset * direction < threshold) break
                                                if (neighbor == null || !move(id, direction)) {
                                                    offset = threshold * direction
                                                    break
                                                }
                                                offset -= direction * distance
                                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                        }
                                    } finally {
                                        dragged = null
                                        offset = 0f
                                        if (!completed) ordered = initialOrder
                                        else if (ordered != initialOrder) reorder(ordered)
                                    }
                                }
                            }, contentAlignment = Alignment.Center) {
                                Canvas(Modifier.size(20.dp)) {
                                    val tint = if (moving) colors.primary else colors.onSurfaceVariantActions
                                    for (x in listOf(0.32f, 0.68f)) {
                                        for (y in listOf(0.25f, 0.5f, 0.75f)) {
                                            drawCircle(tint, 1.5.dp.toPx(), Offset(size.width * x, size.height * y))
                                        }
                                    }
                                }
                            }
                        }
                    },
                    endActions = {
                        Switch(checked = rule.enabled, onCheckedChange = { onToggle(rule, it) },
                            modifier = Modifier.semantics {
                                contentDescription = strings.getString(R.string.rule_enabled_accessibility, title)
                            })
                    },
                )
            }
        }
    }
}

@Composable
internal fun RulePermissions() {
    val strings = LocalResources.current
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var statusRefresh by remember { mutableIntStateOf(0) }
    val notifier = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { statusRefresh++ }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) statusRefresh++
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val notificationGranted = remember(statusRefresh) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }
    val exact = remember(statusRefresh) { context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms() }
    val quiet = rememberClassQuietAccess()
    if (!notificationGranted || !exact || !quiet) {
        Group(strings.getString(R.string.notification_permissions)) {
            if (!notificationGranted) {
                ArrowPreference(title = strings.getString(R.string.allow_notifications), summary = strings.getString(R.string.allow_notifications_summary), onClick = {
                    notifier.launch(Manifest.permission.POST_NOTIFICATIONS)
                })
            }
            if (!exact) ArrowPreference(title = strings.getString(R.string.allow_exact_alarms), summary = strings.getString(R.string.allow_exact_alarms_summary), onClick = {
                val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))
                runCatching { context.startActivity(intent) }
            })
            if (!quiet) ArrowPreference(title = strings.getString(R.string.allow_dnd), summary = strings.getString(R.string.allow_dnd_summary), onClick = {
                runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
            })
        }
    }
}

@Composable
private fun UpcomingAutomation(snapshot: RuleSnapshot, alarmMode: ClassAlarmMode, onEdit: (CourseRule) -> Unit) {
    val strings = LocalResources.current
    val zone = ZoneId.systemDefault()
    val now by produceState(Instant.now()) {
        while (true) {
            value = Instant.now()
            kotlinx.coroutines.delay(15_000)
        }
    }
    val day = now.atZone(zone).toLocalDate()
    val events by produceState<List<RuleEvent>?>(null, snapshot, day, strings, zone) {
        value = null
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val from = day.minusDays(2).atStartOfDay(zone).toInstant()
            val end = weekMonday(snapshot.timetable, snapshot.timetable.totalWeeks + 1)
                .plusDays(2).atStartOfDay(zone).toInstant()
            buildEvents(snapshot, from, end, zone, strings)
        }
    }
    val upcoming = remember(events, now) { events.orEmpty().filter { it.trigger > now } }
    val ongoingQuiet = remember(events, now) {
        events.orEmpty().filter { it.rule.action.controlsQuiet && it.trigger <= now && it.quietEnds(zone) > now }
            .sortedBy { it.quietEnds(zone) }
    }
    val nextAlarm = upcoming.firstOrNull { it.rule.action == RuleKind.Alarm }
    val app = LocalContext.current.applicationContext as ScheduleApplication
    val submitted by app.reminders.submittedAlarmTimes.collectAsStateWithLifecycle()
    var expanded by rememberSaveable(snapshot.timetable.id) { mutableStateOf(false) }
    var limit by rememberSaveable(snapshot.timetable.id) { mutableIntStateOf(12) }
    val nextRuns = remember(upcoming) { (upcoming.take(12) + upcoming.distinctBy { it.rule.id }).toSet() }
    val visible = remember(nextRuns, ongoingQuiet) {
        (nextRuns.map { it to it.trigger } + ongoingQuiet.map { it to it.quietEnds(zone) }).sortedBy { it.second }
    }
    val extra = remember(upcoming, nextRuns) { upcoming.filterNot { it in nextRuns } }

    @Composable
    fun RunRow(event: RuleEvent, scheduledAt: Instant) {
        if (scheduledAt != event.trigger) {
            ArrowPreference(
                title = strings.getString(R.string.automation_release_title, event.rule.title(strings)),
                summary = listOfNotNull(formatAutomationTime(scheduledAt), event.courseName).joinToString(" · "),
                onClick = { onEdit(event.rule) },
            )
            return
        }
        val action = event.rule.action
        val details = when {
            action.controlsQuiet -> strings.getString(R.string.quiet_release_at, formatAutomationTime(event.quietEnds(zone)))
            action == RuleKind.Checklist -> event.packingItems().joinToString(strings.listSeparator())
            action == RuleKind.Summary || action == RuleKind.Reminder -> event.summary ?: event.rule.message
            else -> null
        }
        val systemAlarm = action == RuleKind.Alarm && alarmMode == ClassAlarmMode.SystemClock
        val status = if (systemAlarm) systemAlarmSubmissionText(event.trigger, now, submitted) else null
        val summary = listOfNotNull(eventSummary(event), strings.getString(action.labelRes).takeIf { event.rule.name.isNotBlank() },
            details?.takeIf(String::isNotBlank), status).joinToString("\n")
        ArrowPreference(title = event.rule.title(strings), summary = summary, onClick = { onEdit(event.rule) })
        if (systemAlarm && event == nextAlarm) SystemAlarmTransferPreference()
    }
    Group(strings.getString(R.string.upcoming_automation)) {
        when {
            events == null -> Description(strings.getString(R.string.processing))
            upcoming.isEmpty() && ongoingQuiet.isEmpty() -> Description(strings.getString(R.string.no_upcoming_automation))
            else -> Description(strings.getString(R.string.upcoming_automation_summary))
        }
        visible.forEach { (event, scheduledAt) -> RunRow(event, scheduledAt) }
    }
    if (extra.isNotEmpty()) ExpandablePreference(strings.getString(R.string.more_automation_runs), expanded,
        toggle = { expanded = !expanded }, modifier = Modifier.padding(horizontal = SchedulePageMargin)) {
        extra.take(limit).forEach { RunRow(it, it.trigger) }
        if (extra.size > limit) ActionPreference(strings.getString(R.string.show_more_automation), MiuixIcons.Glass.Add) { limit += 12 }
    }
    val nextList = events.orEmpty().firstOrNull {
        maxOf(it.starts, it.trigger) > now && it.rule.action == RuleKind.Checklist && it.packingItems().isNotEmpty()
    }
    if (nextList != null) PackingChecklist(nextList)
}

@Composable
private fun PackingChecklist(event: RuleEvent) {
    val strings = LocalResources.current
    val zone = ZoneId.systemDefault()
    val date = event.starts.atZone(zone).toLocalDate()
    val context = LocalContext.current
    val preferences = remember { context.getSharedPreferences("packing", android.content.Context.MODE_PRIVATE) }
    val key = "$date/${event.rule.id}/${event.courseSlot?.entry?.course?.id ?: 0}/${event.starts.epochSecond}"
    var packed by remember(key) { mutableStateOf(preferences.getStringSet(key, emptySet()).orEmpty().toSet()) }
    LaunchedEffect(date) {
        val today = LocalDate.now()
        val staleKeys = preferences.all.keys.filter { item ->
            runCatching { LocalDate.parse(item.substringBefore('/')).isBefore(today.minusDays(7)) }.getOrDefault(false)
        }
        if (staleKeys.isNotEmpty()) preferences.edit { staleKeys.forEach(::remove) }
    }
    Group(strings.getString(R.string.next_class_checklist)) {
        Description(listOfNotNull(event.courseName, event.starts.atZone(zone).format(DateTimeFormatter.ofPattern("MM-dd HH:mm")))
            .joinToString(" · "))
        event.packingItems().forEach { item ->
            CheckboxPreference(checked = item in packed, onCheckedChange = { state ->
                packed = if (state) packed + item else packed - item
                preferences.edit { putStringSet(key, packed) }
            }, title = item)
        }
    }
}
