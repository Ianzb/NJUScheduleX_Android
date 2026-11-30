// SPDX-License-Identifier: AGPL-3.0-only
package cn.ianzb.njuschedulex

import androidx.compose.ui.platform.LocalResources
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.*
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.CheckboxPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

internal enum class RulePreset(val titleRes: Int, val kind: RuleKind, val trigger: RuleTrigger) {
    Wake(R.string.first_class_alarm, RuleKind.Alarm, RuleTrigger.FirstClass),
    Morning(R.string.morning_alarm, RuleKind.Alarm, RuleTrigger.FirstMorning),
    Afternoon(R.string.afternoon_alarm, RuleKind.Alarm, RuleTrigger.FirstAfternoon),
    Live(R.string.live_notification, RuleKind.Live, RuleTrigger.AllClasses),
    Quiet(R.string.class_quiet_rules, RuleKind.Quiet, RuleTrigger.AllClasses),
    Summary(R.string.course_field_summary, RuleKind.Summary, RuleTrigger.AtTime),
    Custom(R.string.custom_rule, RuleKind.Reminder, RuleTrigger.AllClasses);

    fun newRule(tableId: Long): CourseRule = CourseRule(tableId = tableId, courseId = null, kind = kind.name,
        prepMinutes = if (this == Afternoon) 15 else 40, walkMinutes = if (this == Afternoon) 5 else 15,
        bufferMinutes = 5, automation = AutomationOptions(trigger = trigger,
            timing = if (this == Quiet) ClassTiming.AtStart else ClassTiming.BeforeStart,
            clock = if (this == Summary) LocalTime.of(7, 0) else null,
            summaryFields = if (this == Summary) setOf("preset:$SuppliesField") else emptySet()).encode())
}

@Composable
internal fun RuleEditor(
    table: Timetable, entries: List<CourseEntry>, scheduleChanges: List<ScheduleChange>,
    original: CourseRule?, preset: RulePreset,
    onTemplate: (LivePhase, LiveText) -> Unit,
    takeTemplateResult: () -> Pair<LivePhase, LiveText>?, templateResultAvailable: Boolean,
    onSave: suspend (CourseRule) -> Unit, onDelete: suspend (CourseRule) -> Unit,
) = PageList {
    val strings = LocalResources.current
    val initial = original ?: preset.newRule(table.id)
    var name by rememberSaveable { mutableStateOf(initial.name) }
    var courseId by rememberSaveable { mutableStateOf(initial.courseId) }
    var kind by rememberSaveable { mutableStateOf(initial.action) }
    var lead by rememberSaveable { mutableIntStateOf(initial.leadMinutes) }
    var prepare by rememberSaveable { mutableIntStateOf(initial.prepMinutes) }
    var walk by rememberSaveable { mutableIntStateOf(initial.walkMinutes) }
    var buffer by rememberSaveable { mutableIntStateOf(initial.bufferMinutes) }
    var message by rememberSaveable { mutableStateOf(initial.message) }
    var enabled by rememberSaveable { mutableStateOf(initial.enabled) }
    var encoded by rememberSaveable { mutableStateOf(initial.automation) }
    val options = remember(encoded) { AutomationOptions.decode(encoded) }
    fun change(value: AutomationOptions) { encoded = value.encode() }

    var error by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    var advanced by rememberSaveable { mutableStateOf(options.weeks.isNotEmpty() || options.periods.isNotEmpty() || options.ignoreHolidays) }
    var natural by rememberSaveable { mutableStateOf(false) }
    var sentence by rememberSaveable { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val backdrop = LocalScheduleBackdrop.current
    val choiceIds = listOf(null) + entries.map { it.course.id }
    val candidate = initial.copy(name = name.trim(), courseId = courseId.takeUnless { options.trigger.usesClock && kind != RuleKind.Summary }, kind = kind.name,
        leadMinutes = lead, prepMinutes = prepare, walkMinutes = walk, bufferMinutes = buffer,
        message = message.trim(), enabled = enabled, automation = encoded)

    fun commit(problem: String, operation: suspend () -> Unit) {
        if (saving) return
        saving = true
        error = ""
        scope.launch {
            try { operation() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { error = problem }
            finally { saving = false }
        }
    }

    if (error.isNotBlank()) FormFields { EditorError(error) }
    Group(strings.getString(R.string.rule_name)) {
        FormFields { Input(strings.getString(R.string.optional_name), name) { name = it.take(60) } }
    }

    Group(strings.getString(R.string.rule_trigger_conditions)) {
        val triggers = RuleTrigger.entries.filter { kind != RuleKind.Summary || it.usesClock }
        GlassDropdownPreference(title = strings.getString(R.string.rule_trigger), items = triggers.map { strings.getString(it.labelRes) },
            selectedIndex = triggers.indexOf(options.trigger).coerceAtLeast(0), onSelectedIndexChange = {
                val trigger = triggers[it]
                if (trigger.usesClock && kind !in listOf(RuleKind.Reminder, RuleKind.Alarm, RuleKind.Summary)) kind = RuleKind.Reminder
                change(options.copy(trigger = trigger, useFixedAlarmTime = options.useFixedAlarmTime && trigger.selectsOneClass,
                    clock = options.clock ?: if (trigger.usesClock) LocalTime.of(8, 0) else null))
            }, backdrop = backdrop)
        if (!options.trigger.usesClock || kind == RuleKind.Summary) {
            GlassDropdownPreference(title = strings.getString(R.string.filter_course), items = listOf(strings.getString(R.string.all_courses)) + entries.map { it.course.name },
                selectedIndex = choiceIds.indexOf(courseId).coerceAtLeast(0), onSelectedIndexChange = { courseId = choiceIds[it] },
                backdrop = backdrop)
        }
        if (options.trigger == RuleTrigger.FirstMorning || options.trigger == RuleTrigger.FirstAfternoon) {
            TimePreference(strings.getString(R.string.afternoon_cutoff), options.afternoon) { change(options.copy(afternoon = it)) }
        }
        val weekdays = strings.weekdays()
        MultiChoicePreference(strings.getString(R.string.weekday), weekdays, options.days, strings.getString(R.string.any)) { change(options.copy(days = it)) }
    }
    ExpandablePreference(strings.getString(R.string.more_conditions), advanced, { advanced = !advanced },
        modifier = Modifier.padding(horizontal = SchedulePageMargin).padding(bottom = ControlSpacing)) {
        MultiChoicePreference(strings.getString(R.string.teaching_weeks), (1..table.totalWeeks).map { strings.getString(R.string.week_number, it) }, options.weeks, strings.getString(R.string.any)) { change(options.copy(weeks = it)) }
        if (!options.trigger.usesClock || kind == RuleKind.Summary) MultiChoicePreference(strings.getString(R.string.start_period), table.periodTimes().indices.map { strings.getString(R.string.period_number, it + 1) },
            options.periods, strings.getString(R.string.any)) { change(options.copy(periods = it)) }
        SwitchPreference(checked = !options.ignoreHolidays, onCheckedChange = { change(options.copy(ignoreHolidays = !it)) },
            title = strings.getString(R.string.follow_holidays_makeup), summary = strings.getString(R.string.follow_holidays_makeup_summary))
    }

    Group(strings.getString(R.string.rule_actions)) {
        val actions = RuleKind.entries.filter { it != RuleKind.Live &&
            (!options.trigger.usesClock || it in listOf(RuleKind.Alarm, RuleKind.Reminder, RuleKind.Summary)) }
        val selectedAction = if (kind == RuleKind.Live) RuleKind.Reminder else kind
        GlassDropdownPreference(title = strings.getString(R.string.rule_action), items = actions.map { if (it == RuleKind.Reminder) strings.getString(R.string.notification) else strings.getString(it.labelRes) },
            selectedIndex = actions.indexOf(selectedAction).coerceAtLeast(0), onSelectedIndexChange = { index ->
                val action = actions[index]
                if (action != selectedAction) kind = action
                val timing = when (kind) {
                    RuleKind.Quiet, RuleKind.DoNotDisturb -> ClassTiming.AtStart
                    else -> options.timing
                }
                val trigger = if (kind == RuleKind.Summary && !options.trigger.usesClock) RuleTrigger.AtTime else options.trigger
                change(options.copy(timing = timing, trigger = trigger,
                    clock = options.clock ?: if (kind == RuleKind.Summary) LocalTime.of(7, 0) else null,
                    useFixedAlarmTime = kind == RuleKind.Alarm && options.useFixedAlarmTime))
            }, backdrop = backdrop)
        if (selectedAction == RuleKind.Reminder) {
            val types = if (options.trigger.usesClock) listOf(RuleKind.Reminder) else listOf(RuleKind.Reminder, RuleKind.Live)
            GlassDropdownPreference(title = strings.getString(R.string.notification_type), items = types.map { strings.getString(it.labelRes) },
                selectedIndex = types.indexOf(kind).coerceAtLeast(0), onSelectedIndexChange = { index ->
                    kind = types[index]
                    if (kind == RuleKind.Live && options.timing !in listOf(ClassTiming.BeforeStart, ClassTiming.AtStart)) {
                        change(options.copy(timing = ClassTiming.BeforeStart))
                    }
                }, backdrop = backdrop)
        }
        if (kind == RuleKind.Alarm && options.trigger.selectsOneClass) {
            SwitchPreference(checked = options.useFixedAlarmTime, title = strings.getString(R.string.use_fixed_alarm_time),
                summary = strings.getString(R.string.fixed_alarm_summary),
                onCheckedChange = { change(options.copy(useFixedAlarmTime = it, clock = options.clock ?: LocalTime.of(7, 0))) })
        }
        if (options.trigger.usesClock || options.useFixedAlarmTime) {
            TimePreference(if (kind == RuleKind.Alarm) strings.getString(R.string.alarm_time) else strings.getString(R.string.notification_time), options.clock) { change(options.copy(clock = it)) }
        } else {
            val timings = when (kind) {
                RuleKind.Live, RuleKind.Quiet, RuleKind.DoNotDisturb -> listOf(ClassTiming.BeforeStart, ClassTiming.AtStart)
                else -> ClassTiming.entries
            }
            GlassDropdownPreference(title = strings.getString(R.string.action_timing), items = timings.map { strings.getString(it.labelRes) },
                selectedIndex = timings.indexOf(options.timing).coerceAtLeast(0),
                onSelectedIndexChange = { change(options.copy(timing = timings[it])) }, backdrop = backdrop)
            if (options.timing in listOf(ClassTiming.BeforeStart, ClassTiming.BeforeEnd, ClassTiming.AfterEnd)) {
                if (kind == RuleKind.Alarm) {
                    NumberPreference(strings.getString(R.string.prep_time), prepare, 0..1440, label = { strings.getString(R.string.minute_count, it) }) { prepare = it }
                    NumberPreference(strings.getString(R.string.travel_time), walk, 0..1440, label = { strings.getString(R.string.minute_count, it) }) { walk = it }
                    NumberPreference(strings.getString(R.string.buffer_time), buffer, 0..1440, label = { strings.getString(R.string.minute_count, it) }) { buffer = it }
                    Description(strings.getString(R.string.total_minutes, candidate.minutesBefore()))
                } else NumberPreference(if (options.timing == ClassTiming.AfterEnd) strings.getString(R.string.minutes_after) else strings.getString(R.string.minutes_before),
                    lead, 0..1440, label = { strings.getString(R.string.minute_count, it) }) { lead = it }
            }
        }
        if (kind == RuleKind.Checklist) ItemsPreference(strings.getString(R.string.items), message,
            entries.flatMap { itemNames(it.personal?.supplies.orEmpty()) }) { message = it }
        if (kind in listOf(RuleKind.Alarm, RuleKind.Reminder)) FormFields { Input(strings.getString(R.string.optional_notification_text), message) { message = it } }
        if (kind.controlsQuiet) {
            Description(strings.getString(R.string.quiet_mode_effects))
        }
    }
    if (kind == RuleKind.Summary) {
        Group(strings.getString(R.string.summary_scope_fields)) {
            GlassDropdownPreference(title = strings.getString(R.string.class_date_range), items = SummaryRange.entries.map { strings.getString(it.labelRes) },
                selectedIndex = options.summaryRange.ordinal,
                onSelectedIndexChange = { change(options.copy(summaryRange = SummaryRange.entries[it])) }, backdrop = backdrop)
            if (options.summaryRange == SummaryRange.NextDays) {
                NumberPreference(strings.getString(R.string.summary_days), options.summaryDays, 1..14, label = { strings.getQuantityString(R.plurals.day_count, it, it) }) {
                    change(options.copy(summaryDays = it))
                }
            }
            val choices = remember(table, entries, strings) { summaryFieldChoices(table, entries, strings) }
            if (choices.isEmpty()) Description(strings.getString(R.string.summary_no_fields))
            else MultiChoicePreference(strings.getString(R.string.summary_fields), choices.map(SummaryField::name), choices.indices
                .filter { choices[it].key in options.summaryFields }.map { it + 1 }.toSet(), strings.getString(R.string.select_course_fields)) { selected ->
                change(options.copy(summaryFields = selected.mapTo(mutableSetOf()) { choices[it - 1].key }))
            }
            Description(strings.getString(R.string.summary_deduplicate))
        }
    }
    if (kind.controlsQuiet) {
        Group(if (kind == RuleKind.Quiet) strings.getString(R.string.end_silent_mode) else strings.getString(R.string.end_dnd)) {
            GlassDropdownPreference(title = strings.getString(R.string.quiet_end_trigger), items = QuietEnd.entries.map { strings.getString(it.labelRes) },
                selectedIndex = options.quietEnd.ordinal, onSelectedIndexChange = {
                    val end = QuietEnd.entries[it]
                    change(options.copy(quietEnd = end,
                        quietEndClock = options.quietEndClock ?: if (end == QuietEnd.AtTime) LocalTime.of(18, 0) else null))
                }, backdrop = backdrop)
            when (options.quietEnd) {
                QuietEnd.AtEnd -> Unit
                QuietEnd.BeforeEnd, QuietEnd.AfterEnd, QuietEnd.AfterActivation -> {
                    val title = when (options.quietEnd) {
                        QuietEnd.BeforeEnd -> strings.getString(R.string.minutes_before_end)
                        QuietEnd.AfterEnd -> strings.getString(R.string.minutes_after_end)
                        else -> strings.getString(R.string.duration)
                    }
                    NumberPreference(title, options.quietEndMinutes, 1..1440, label = { strings.getString(R.string.minute_count, it) }) {
                        change(options.copy(quietEndMinutes = it))
                    }
                }
                QuietEnd.AtTime -> {
                    TimePreference(strings.getString(R.string.quiet_end_time), options.quietEndClock) { change(options.copy(quietEndClock = it)) }
                    Description(strings.getString(R.string.quiet_end_after_start))
                }
            }
        }
    }
    LaunchedEffect(templateResultAvailable) {
        if (templateResultAvailable) takeTemplateResult()?.let { (phase, value) ->
            change(options.copy(liveTexts = options.liveTexts + (phase to value)))
        }
    }
    if (kind == RuleKind.Live) LiveOptions(options, onTemplate, ::change)

    val now = Instant.now()
    val preview = remember(candidate, table, entries, scheduleChanges, strings) {
        if (!candidate.isValid()) null else buildEvents(
            RuleSnapshot(table, entries, listOf(candidate.copy(enabled = true)), scheduleChanges),
            now, now.plus(380, ChronoUnit.DAYS), ZoneId.systemDefault(), strings,
        ).firstOrNull()
    }

    Group(strings.getString(R.string.next_run)) {
        Description(when {
            !enabled -> strings.getString(R.string.rule_paused)
            preview == null -> strings.getString(R.string.no_rule_matches)
            else -> eventSummary(preview)
        })
        if (enabled && preview?.summary != null) Description(preview.summary)
        if (enabled && preview != null && kind.controlsQuiet) {
            val release = formatAutomationTime(preview.quietEnds(ZoneId.systemDefault()))
            Description(strings.getString(R.string.quiet_release_at, release))
        }
        SwitchPreference(title = strings.getString(R.string.enable_rule), checked = enabled, onCheckedChange = { enabled = it })
    }
    ExpandablePreference(strings.getString(R.string.rule_from_sentence), natural, { natural = !natural },
        modifier = Modifier.padding(horizontal = SchedulePageMargin)) {
        FormFields { Input(strings.getString(R.string.example_rule_sentence), sentence) { sentence = it } }
        ActionPreference(strings.getString(R.string.apply_rule_sentence), MiuixIcons.Glass.Ok, enabled = sentence.isNotBlank()) {
            val draft = draftFromLanguage(sentence, initial, entries)
            if (draft == null) error = strings.getString(R.string.invalid_rule_sentence)
            else {
                kind = draft.action
                courseId = draft.courseId
                lead = draft.leadMinutes
                prepare = draft.prepMinutes
                walk = draft.walkMinutes
                buffer = draft.bufferMinutes
                message = draft.message
                encoded = draft.automation
                error = ""
            }
        }
    }

    val dirty = name != initial.name || courseId != initial.courseId || kind.name != initial.kind ||
        lead != initial.leadMinutes || prepare != initial.prepMinutes || walk != initial.walkMinutes ||
        buffer != initial.bufferMinutes || message != initial.message || enabled != initial.enabled || encoded != initial.automation
    RegisterEditorActions(dirty = dirty || sentence.isNotBlank(), busy = saving,
        canSave = dirty || (original == null && preset != RulePreset.Custom)) {
        if (kind == RuleKind.Summary && options.summaryFields.none { key ->
            summaryFieldChoices(table, entries).any { it.key == key }
        }) error = strings.getString(R.string.select_summary_field)
        else if (!candidate.isValid()) error = strings.getString(R.string.invalid_rule_time)
        else commit(strings.getString(R.string.save_rule_failed)) { onSave(candidate) }
    }
    if (original != null) PageAction(strings.getString(R.string.delete_rule), MiuixIcons.Glass.Delete, enabled = !saving) { confirming = true }
    if (original != null) ConfirmDialog(confirming, strings.getString(R.string.delete_rule_title), strings.getString(R.string.delete_rule_summary), { confirming = false }) {
        confirming = false
        commit(strings.getString(R.string.delete_rule_failed)) { onDelete(original) }
    }
}

@Composable
internal fun MultiChoicePreference(
    title: String, values: List<String>, selected: Set<Int>, emptyLabel: String, onSave: (Set<Int>) -> Unit,
) {
    val strings = LocalResources.current
    var open by rememberSaveable { mutableStateOf(false) }
    ArrowPreference(title = title, summary = if (selected.isEmpty()) emptyLabel else
        selected.sorted().joinToString(strings.listSeparator()) { values.getOrNull(it - 1) ?: strings.getString(R.string.item_number, it) },
        onClick = { open = true })
    RetainedDialog(Unit.takeIf { open }) { _, show, finish ->
        var draft by rememberSaveable { mutableStateOf(ArrayList(selected)) }
        GlassDialog(show = show, onDismissFinished = finish, title = title, onDismissRequest = { open = false }, backdrop = LocalScheduleBackdrop.current) {
            ActionPreference(strings.getString(R.string.clear_filters), MiuixIcons.Glass.Refresh, enabled = draft.isNotEmpty()) {
                draft = arrayListOf()
            }
            DialogScrollColumn(Modifier.heightIn(max = 180.dp)) {
                values.forEachIndexed { index, label ->
                    val number = index + 1
                    CheckboxPreference(title = label, checked = number in draft, onCheckedChange = {
                        draft = ArrayList(if (it) draft + number else draft - number)
                    })
                }
            }
            DialogActions {
                DialogAction(strings.getString(R.string.cancel), { open = false }, Modifier.weight(1f))
                DialogAction(strings.getString(R.string.ok), { open = false; onSave(draft.toSet()) }, Modifier.weight(1f), GlassDialogButtonRole.Primary)
            }
        }
    }
}

@Composable
private fun LiveOptions(options: AutomationOptions, onTemplate: (LivePhase, LiveText) -> Unit, change: (AutomationOptions) -> Unit) {
    val strings = LocalResources.current
    var phase by rememberSaveable { mutableStateOf(LivePhase.Before) }
    val backdrop = LocalScheduleBackdrop.current
    Group(strings.getString(R.string.live_notification_templates)) {
        GlassDropdownPreference(title = strings.getString(R.string.template_phase), items = LivePhase.entries.map { strings.getString(it.labelRes) },
            selectedIndex = phase.ordinal, onSelectedIndexChange = { phase = LivePhase.entries[it] }, backdrop = backdrop)
        ArrowPreference(title = strings.getString(R.string.edit_phase_template, strings.getString(phase.labelRes)), summary = strings.getString(R.string.template_summary), onClick = { onTemplate(phase, options.liveTexts[phase] ?: LiveText()) })
        GlassDropdownPreference(title = strings.getString(R.string.status_bar_end_phase), items = LivePhase.entries.map { strings.getString(it.labelRes) },
            selectedIndex = options.liveChipUntil.ordinal, onSelectedIndexChange = {
                change(options.copy(liveChipUntil = LivePhase.entries[it]))
            }, backdrop = backdrop)
        NumberPreference(strings.getString(R.string.status_bar_duration), options.liveChipMinutes, 0..1440, label = { strings.getString(R.string.minute_count, it) }) {
            change(options.copy(liveChipMinutes = it))
        }
        GlassDropdownPreference(title = strings.getString(R.string.notification_end_phase), items = LivePhase.entries.map { strings.getString(it.labelRes) },
            selectedIndex = options.liveUntil.ordinal, onSelectedIndexChange = {
                change(options.copy(liveUntil = LivePhase.entries[it]))
            }, backdrop = backdrop)
        NumberPreference(strings.getString(R.string.notification_duration), options.liveAfterMinutes, 0..1440, label = { strings.getString(R.string.minute_count, it) }) {
            change(options.copy(liveAfterMinutes = it))
        }
    }
}
