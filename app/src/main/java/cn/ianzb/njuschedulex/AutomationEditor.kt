// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.ui.text.TextRange
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.LocalTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.CheckboxPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal enum class RulePreset(val titleRes: Int, val kind: RuleKind, val trigger: RuleTrigger) {
    Wake(R.string.first_class_alarm, RuleKind.Alarm, RuleTrigger.FirstClass),
    Live(R.string.live_notification, RuleKind.Live, RuleTrigger.AllClasses),
    Quiet(R.string.class_quiet_rules, RuleKind.Quiet, RuleTrigger.AllClasses),
    Custom(R.string.custom_rule, RuleKind.Reminder, RuleTrigger.AllClasses);

    fun newRule(tableId: Long): CourseRule = CourseRule(tableId = tableId, courseId = null, kind = kind.name,
        prepMinutes = 60, walkMinutes = 0,
        bufferMinutes = 0, automation = AutomationOptions(trigger = trigger,
            timing = if (this == Quiet) ClassTiming.AtStart else ClassTiming.BeforeStart).encode())
}

@Composable
internal fun RuleEditor(
    table: Timetable, entries: List<CourseEntry>, scheduleChanges: List<ScheduleChange>,
    study: StudySnapshot,
    original: CourseRule?, preset: RulePreset, islandPresets: Map<LivePhase, LiveText>,
    onTemplate: (LivePhase, LiveText) -> Unit,
    takeTemplateResult: () -> Pair<LivePhase, LiveText>?, templateResultAvailable: Boolean,
    onSave: suspend (CourseRule) -> Unit, onDelete: suspend (CourseRule) -> Unit,
) = PageList {
    val strings = LocalResources.current
    val fields = remember(table, entries, strings) { summaryFieldChoices(table, entries, strings) }
    val prefix = strings.getString(R.string.summary_token_prefix)
    val initial = remember(original, preset, table.id, fields, prefix) {
        val rule = (original ?: preset.newRule(table.id)).withNotificationTemplate(strings)
        if (rule.action != RuleKind.Summary) rule else {
            val options = rule.options
            val tokens = options.summaryFields.map { key ->
                val field = fields.firstOrNull { it.key == key } ?: fields.firstOrNull { it.selected(setOf(key)) }
                    ?: SummaryField(key, key.substringAfter(':'), SummaryFieldGroup.Course)
                field.copy(key = key).notificationToken(prefix)
            }.distinct()
            rule.copy(kind = RuleKind.Reminder.name, message = tokens.joinToString("\n"),
                automation = options.copy(summaryFields = emptySet()).encode())
        }
    }
    var name by rememberSaveable { mutableStateOf(initial.name) }
    var courseId by rememberSaveable { mutableStateOf(initial.courseId) }
    var kind by rememberSaveable { mutableStateOf(initial.action) }
    val initialOffset = initial.minutesBefore()
    var offset by rememberSaveable { mutableIntStateOf(initialOffset) }
    val messageState = rememberTextFieldState(initialText = initial.message)
    val message = messageState.text.toString()
    var enabled by rememberSaveable { mutableStateOf(initial.enabled) }
    var encoded by rememberSaveable { mutableStateOf(initial.automation) }
    val options = remember(encoded) { AutomationOptions.decode(encoded) }
    fun change(value: AutomationOptions) { encoded = value.encode() }

    var error by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    var advanced by rememberSaveable { mutableStateOf(options.weeks.isNotEmpty() || options.periods.isNotEmpty() ||
        options.classStartFrom != null || options.classStartUntil != null || options.ignoreHolidays) }
    var natural by rememberSaveable { mutableStateOf(false) }
    val sentenceField = rememberTextFieldState()
    val sentence = sentenceField.text.toString()
    var appliedSentence by rememberSaveable { mutableStateOf("") }
    var generating by remember { mutableStateOf(false) }
    var generationStatus by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    val model = rememberRuleModelConfig()
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val backdrop = LocalScheduleBackdrop.current
    val choiceIds = listOf(null) + entries.map { it.course.id }
    val candidate = initial.copy(name = name.trim(), courseId = courseId, kind = kind.name,
        leadMinutes = if (kind == RuleKind.Alarm) initial.leadMinutes else offset,
        prepMinutes = if (kind == RuleKind.Alarm) offset else initial.prepMinutes,
        walkMinutes = if (kind == RuleKind.Alarm) 0 else initial.walkMinutes,
        bufferMinutes = if (kind == RuleKind.Alarm) 0 else initial.bufferMinutes,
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

    val currentCandidate by rememberUpdatedState(candidate)
    fun applyGenerated(draft: CourseRule) {
        name = draft.name
        kind = draft.action
        courseId = draft.courseId
        offset = draft.minutesBefore()
        messageState.edit {
            replace(0, length, draft.message)
            selection = TextRange(length)
        }
        val generatedOptions = draft.options
        change(generatedOptions)
        advanced = advanced || generatedOptions.weeks.isNotEmpty() || generatedOptions.periods.isNotEmpty() ||
            generatedOptions.classStartFrom != null || generatedOptions.classStartUntil != null || generatedOptions.ignoreHolidays
        appliedSentence = sentenceField.text.toString()
        error = ""
        generationStatus = R.string.rule_sentence_ready
    }

    fun parseSentence(online: Boolean) {
        val input = sentenceField.text.toString().trim()
        if (input.isBlank() || generating || saving) return
        focus.clearFocus()
        if (!online) {
            val draft = draftFromLanguage(input, candidate, entries, strings, table.totalWeeks, fields,
                periodCount = table.periodTimes().size)
            if (draft == null) generationStatus = R.string.invalid_rule_sentence else applyGenerated(draft)
            return
        }
        val before = candidate
        generating = true
        generationStatus = R.string.processing
        scope.launch {
            try {
                val draft = withContext(Dispatchers.IO) {
                    val json = RuleModelClient().generate(model, model.loadKey(context), input)
                    modelRuleDraft(json, before, entries, fields, table.totalWeeks, table.periodTimes().size, strings)
                }
                if (sentenceField.text.toString().trim() == input && currentCandidate == before) applyGenerated(draft)
                else generationStatus = R.string.rule_model_draft_changed
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                generationStatus = modelErrorMessage(failure)
            } finally {
                generating = false
            }
        }
    }

    LaunchedEffect(sentence) {
        if (sentence.isNotBlank() && !generating) generationStatus = 0
    }
    ExpandablePreference(strings.getString(R.string.rule_from_sentence), natural, {
        if (natural) focus.clearFocus()
        natural = !natural
    }, modifier = Modifier.padding(horizontal = SchedulePageMargin).padding(bottom = ControlSpacing)) {
        FormFields {
            TextField(state = sentenceField, label = strings.getString(R.string.write_rule_sentence),
                modifier = Modifier.fillMaxWidth(), enabled = !generating && !saving,
                lineLimits = TextFieldLineLimits.MultiLine(2, 5),
                inputTransformation = InputTransformation.maxLengthTrim(MaxRuleSentence))
            val statusModifier = Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }
            val hint = when (generationStatus) {
                0 -> R.string.example_rule_sentence
                R.string.processing, R.string.rule_sentence_ready -> generationStatus
                else -> null
            }
            if (hint != null) {
                Text(strings.getString(hint), statusModifier,
                    color = if (hint == R.string.rule_sentence_ready) MiuixTheme.colorScheme.primary
                        else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    style = MiuixTheme.textStyles.body2)
            } else {
                FieldError(strings.getString(generationStatus), statusModifier)
            }
            val canParse = sentence.isNotBlank() && !generating && !saving
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ControlSpacing)) {
                TextButton(strings.getString(R.string.apply_rule_sentence), onClick = { parseSentence(false) },
                    modifier = Modifier.weight(1f), enabled = canParse, minWidth = 0.dp,
                    insideMargin = PaddingValues(horizontal = 8.dp, vertical = 12.dp), colors = if (model.enabled) ButtonDefaults.textButtonColors() else ButtonDefaults.textButtonColorsPrimary())
                if (model.enabled) {
                    TextButton(strings.getString(R.string.rule_model_generate), onClick = { parseSentence(true) },
                        modifier = Modifier.weight(1f), enabled = canParse, minWidth = 0.dp,
                        insideMargin = PaddingValues(horizontal = 8.dp, vertical = 12.dp),
                        colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
            if (model.enabled) {
                val host = remember(model.address) { runCatching { ruleModelEndpoint(model.address).host }.getOrNull() }
                if (host != null) Text(strings.getString(R.string.rule_model_send_summary, host),
                    Modifier.padding(horizontal = 4.dp), color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    style = MiuixTheme.textStyles.body2)
            }
        }
    }

    if (error.isNotBlank()) FormFields { EditorError(error) }
    Group(strings.getString(R.string.rule_name)) {
        FormFields { Input(strings.getString(R.string.optional_name), name) { name = it.take(60) } }
    }

    Group(strings.getString(R.string.rule_trigger_conditions)) {
        val triggers = RuleTrigger.entries
        GlassDropdownPreference(title = strings.getString(R.string.rule_trigger), items = triggers.map { strings.getString(it.labelRes) },
            selectedIndex = triggers.indexOf(options.trigger).coerceAtLeast(0), onSelectedIndexChange = {
                val trigger = triggers[it]
                change(options.copy(trigger = trigger, useFixedAlarmTime = options.useFixedAlarmTime && trigger.selectsOneClass,
                    summaryRange = if (trigger.usesClock && options.summaryRange == SummaryRange.TriggerClass)
                        SummaryRange.Today else options.summaryRange,
                    clock = options.clock ?: if (trigger.usesClock) LocalTime.of(8, 0) else null))
            }, backdrop = backdrop)
        GlassDropdownPreference(title = strings.getString(R.string.filter_course), items = listOf(strings.getString(R.string.all_courses)) + entries.map { it.course.name },
            selectedIndex = choiceIds.indexOf(courseId).coerceAtLeast(0), onSelectedIndexChange = { courseId = choiceIds[it] },
            backdrop = backdrop)
        ExpandableContent(options.trigger.usesAfternoonCutoff) {
            TimePreference(strings.getString(R.string.afternoon_cutoff), options.afternoon) { change(options.copy(afternoon = it)) }
        }
        ExpandableContent(options.trigger == RuleTrigger.NthClass) {
            NumberPreference(strings.getString(R.string.trigger_class_number), options.classNumber, 1..30) {
                change(options.copy(classNumber = it))
            }
        }
        Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(listOfNotNull(strings.getString(R.string.weekday),
                strings.getString(R.string.any).takeIf { options.days.isEmpty() }).joinToString(" · "),
                style = MiuixTheme.textStyles.body2)
            ScheduleSelectionButtons(1..7, options.days,
                { strings.weekday(it, java.time.format.TextStyle.NARROW) }, { strings.weekday(it) }) { day ->
                change(options.copy(days = if (day in options.days) options.days - day else options.days + day))
            }
        }
    }
    ExpandablePreference(strings.getString(R.string.more_conditions), advanced, { advanced = !advanced },
        modifier = Modifier.padding(horizontal = SchedulePageMargin).padding(bottom = ControlSpacing)) {
        MultiChoicePreference(strings.getString(R.string.teaching_weeks), (1..table.totalWeeks).map { strings.getString(R.string.week_number, it) }, options.weeks, strings.getString(R.string.any)) { change(options.copy(weeks = it)) }
        MultiChoicePreference(strings.getString(R.string.start_period), table.periodTimes().indices.map { strings.getString(R.string.period_number, it + 1) },
            options.periods, strings.getString(R.string.any)) { change(options.copy(periods = it)) }
        val hasTimeWindow = options.classStartFrom != null || options.classStartUntil != null
        SwitchPreference(checked = hasTimeWindow, title = strings.getString(R.string.rule_class_time_window),
            onCheckedChange = { change(options.copy(classStartFrom = if (it) LocalTime.NOON else null,
                classStartUntil = if (it) LocalTime.of(18, 0) else null)) })
        ExpandableContent(hasTimeWindow) {
            TimePreference(strings.getString(R.string.start_time), options.classStartFrom) {
                change(options.copy(classStartFrom = it))
            }
            TimePreference(strings.getString(R.string.end_time), options.classStartUntil) {
                change(options.copy(classStartUntil = it))
            }
            if (options.classStartFrom != null && options.classStartUntil != null &&
                options.classStartFrom >= options.classStartUntil) {
                Description(strings.getString(R.string.rule_class_time_invalid))
            }
        }
        SwitchPreference(checked = !options.ignoreHolidays, onCheckedChange = { change(options.copy(ignoreHolidays = !it)) },
            title = strings.getString(R.string.follow_holidays_makeup), summary = strings.getString(R.string.follow_holidays_makeup_summary))
    }

    Group(strings.getString(R.string.rule_actions)) {
        val actions = RuleKind.entries.filter { it !in listOf(RuleKind.Live, RuleKind.Summary, RuleKind.DoNotDisturb) }
        val selectedAction = when (kind) {
            RuleKind.Live -> RuleKind.Reminder
            RuleKind.DoNotDisturb -> RuleKind.Quiet
            else -> kind
        }
        GlassDropdownPreference(title = strings.getString(R.string.rule_action), items = actions.map { if (it == RuleKind.Reminder) strings.getString(R.string.notification) else strings.getString(it.labelRes) },
            selectedIndex = actions.indexOf(selectedAction).coerceAtLeast(0), onSelectedIndexChange = { index ->
                val action = actions[index]
                if (action != selectedAction) kind = action
                change(options.copy(useFixedAlarmTime = kind == RuleKind.Alarm && options.useFixedAlarmTime))
            }, backdrop = backdrop)
        ExpandableContent(selectedAction == RuleKind.Reminder) {
            val types = listOf(RuleKind.Reminder, RuleKind.Live)
            GlassDropdownPreference(title = strings.getString(R.string.notification_type), items = types.map { strings.getString(it.labelRes) },
                selectedIndex = types.indexOf(kind).coerceAtLeast(0), onSelectedIndexChange = { index ->
                    kind = types[index]
                }, backdrop = backdrop)
        }
        ExpandableContent(kind == RuleKind.Alarm && options.trigger.selectsOneClass) {
            SwitchPreference(checked = options.useFixedAlarmTime, title = strings.getString(R.string.use_fixed_alarm_time),
                summary = strings.getString(R.string.fixed_alarm_summary),
                onCheckedChange = { change(options.copy(useFixedAlarmTime = it, clock = options.clock ?: LocalTime.of(7, 0))) })
        }
        val usesFixedTime = options.trigger.usesClock || options.useFixedAlarmTime
        ExpandableContent(usesFixedTime) {
            TimePreference(if (kind == RuleKind.Alarm) strings.getString(R.string.alarm_time) else strings.getString(R.string.automation_execution_time),
                options.clock) { change(options.copy(clock = it)) }
            if (kind == RuleKind.Live) Description(strings.getString(R.string.clock_live_explanation))
        }
        ExpandableContent(!usesFixedTime) {
            val timings = ClassTiming.entries
            GlassDropdownPreference(title = strings.getString(R.string.action_timing), items = timings.map { strings.getString(it.labelRes) },
                selectedIndex = timings.indexOf(options.timing).coerceAtLeast(0),
                onSelectedIndexChange = { change(options.copy(timing = timings[it])) }, backdrop = backdrop)
            ExpandableContent(options.timing in listOf(ClassTiming.BeforeStart, ClassTiming.BeforeEnd, ClassTiming.AfterEnd)) {
                val label = if (options.timing == ClassTiming.AfterEnd) R.string.minutes_after else R.string.minutes_before
                NumberPreference(strings.getString(label), offset, 0..1440,
                    label = { strings.getString(R.string.minute_count, it) }) { offset = it }
            }
        }
        ExpandableContent(kind == RuleKind.Alarm || kind == RuleKind.Reminder) {
            FormFields { TemplateInput(strings.getString(R.string.optional_notification_text), messageState, maxLength = null) }
            if (kind == RuleKind.Reminder) {
                SummaryTokenPicker(fields) { messageState.insertTemplateToken(it, maxLength = Int.MAX_VALUE) }
                ExpandableContent(message.summaryTokenKeys().isNotEmpty()) {
                    NotificationSummaryScope(options, ::change)
                }
            }
        }
        ExpandableContent(kind.controlsQuiet) {
            Description(strings.getString(R.string.quiet_mode_effects))
        }
    }
    ExpandableContent(kind.controlsQuiet) {
        Group(strings.getString(R.string.end_class_quiet)) {
            if (options.trigger.usesClock && options.quietEnd.needsClass) {
                Description(strings.getString(R.string.clock_quiet_explanation))
            }
            GlassDropdownPreference(title = strings.getString(R.string.quiet_end_trigger), items = QuietEnd.entries.map { strings.getString(it.labelRes) },
                selectedIndex = options.quietEnd.ordinal, onSelectedIndexChange = {
                    val end = QuietEnd.entries[it]
                    change(options.copy(quietEnd = end,
                        quietEndClock = options.quietEndClock ?: if (end == QuietEnd.AtTime) LocalTime.of(18, 0) else null))
                }, backdrop = backdrop)
            ExpandableContent(options.quietEnd in listOf(QuietEnd.BeforeEnd, QuietEnd.AfterEnd, QuietEnd.AfterActivation)) {
                val title = when (options.quietEnd) {
                    QuietEnd.BeforeEnd -> strings.getString(R.string.minutes_before)
                    QuietEnd.AfterEnd -> strings.getString(R.string.minutes_after)
                    else -> strings.getString(R.string.duration)
                }
                NumberPreference(title, options.quietEndMinutes, 1..1440, label = { strings.getString(R.string.minute_count, it) }) {
                    change(options.copy(quietEndMinutes = it))
                }
            }
            ExpandableContent(options.quietEnd == QuietEnd.AtTime) {
                TimePreference(strings.getString(R.string.quiet_end_time), options.quietEndClock) { change(options.copy(quietEndClock = it)) }
                if (!options.trigger.usesClock) Description(strings.getString(R.string.quiet_end_after_start))
            }
        }
    }
    LaunchedEffect(templateResultAvailable) {
        if (templateResultAvailable) takeTemplateResult()?.let { (phase, value) ->
            change(options.copy(liveTexts = options.liveTexts + (phase to value)))
        }
    }
    ExpandableContent(kind == RuleKind.Live) {
        LiveOptions(options, islandPresets, onTemplate, ::change)
        if ((islandPresets + options.liveTexts).values.any { text -> text.templateTexts().any { it.summaryTokenKeys().isNotEmpty() } }) {
            Group(strings.getString(R.string.summary_scope_fields)) { NotificationSummaryScope(options, ::change) }
        }
    }

    Group(strings.getString(R.string.rule_simulation)) {
        RuleSimulation(RuleSnapshot(table, entries, listOf(candidate), scheduleChanges, study, islandPresets))
        SwitchPreference(title = strings.getString(R.string.enable_rule), checked = enabled, onCheckedChange = { enabled = it })
    }
    val dirty = name != initial.name || courseId != initial.courseId || kind.name != initial.kind ||
        offset != initialOffset || message != initial.message || enabled != initial.enabled || encoded != initial.automation
    val hasUnappliedSentence = sentence.isNotBlank() && sentence != appliedSentence
    RegisterEditorActions(dirty = dirty || hasUnappliedSentence, busy = saving || generating,
        canSave = dirty || (original != null && original.kind != initial.kind) || (original == null && preset != RulePreset.Custom)) {
        if (!candidate.isValid()) error = strings.getString(R.string.invalid_rule_time)
        else commit(strings.getString(R.string.save_rule_failed)) { onSave(candidate) }
    }
    if (original != null) PageAction(strings.getString(R.string.delete_rule), ScheduleIcons.Delete, enabled = !saving && !generating) { confirming = true }
    if (original != null) ConfirmDialog(confirming, strings.getString(R.string.delete_rule_title), strings.getString(R.string.delete_rule_summary), { confirming = false }) {
        confirming = false
        commit(strings.getString(R.string.delete_rule_failed)) { onDelete(original) }
    }
}

@Composable
private fun NotificationSummaryScope(options: AutomationOptions, change: (AutomationOptions) -> Unit) {
    val strings = LocalResources.current
    val ranges = SummaryRange.entries.filter {
        it != SummaryRange.TriggerClass || !options.trigger.usesClock || it == options.summaryRange
    }
    GlassDropdownPreference(title = strings.getString(R.string.class_date_range),
        items = ranges.map { strings.getString(it.labelRes) }, selectedIndex = ranges.indexOf(options.summaryRange),
        onSelectedIndexChange = { change(options.copy(summaryRange = ranges[it])) },
        backdrop = LocalScheduleBackdrop.current)
    ExpandableContent(options.summaryRange == SummaryRange.AfterNotification) {
        NumberPreference(strings.getString(R.string.summary_hours), options.summaryHours, 1..24,
            label = { strings.getQuantityString(R.plurals.summary_hour_count, it, it) }) {
            change(options.copy(summaryHours = it))
        }
    }
    ExpandableContent(options.summaryRange == SummaryRange.NextDays) {
        NumberPreference(strings.getString(R.string.summary_days), options.summaryDays, 1..14,
            label = { strings.getQuantityString(R.plurals.day_count, it, it) }) {
            change(options.copy(summaryDays = it))
        }
    }
}

@Composable
internal fun SummaryTokenPicker(fields: List<SummaryField>, enabled: Boolean = true, insert: (String) -> Unit) {
    val strings = LocalResources.current
    var open by rememberSaveable { mutableStateOf(false) }
    ArrowPreference(title = strings.getString(R.string.insert_summary_field), enabled = enabled, onClick = { open = true })
    RetainedDialog(fields.takeIf { open }) { choices, show, finish ->
        ChoiceDialog(strings.getString(R.string.insert_summary_field), choices.map {
            listOf(it.name, strings.getString(it.group.label)).joinToString(" · ")
        }, { open = false }, show, finish) { index ->
            insert(choices[index].notificationToken(strings.getString(R.string.summary_token_prefix)))
        }
    }
}

@Composable
internal fun MultiChoicePreference(
    title: String, values: List<String>, selected: Set<Int>, emptyLabel: String,
    groupHeadings: Map<Int, String> = emptyMap(), maxSelected: Int = Int.MAX_VALUE, onSave: (Set<Int>) -> Unit,
) {
    val strings = LocalResources.current
    var open by rememberSaveable { mutableStateOf(false) }
    ArrowPreference(title = title, summary = if (selected.isEmpty()) emptyLabel else
        selected.sorted().joinToString(strings.listSeparator()) { values.getOrNull(it - 1) ?: strings.getString(R.string.item_number, it) },
        onClick = { open = true })
    RetainedDialog(Unit.takeIf { open }) { _, show, finish ->
        var draft by rememberSaveable { mutableStateOf(ArrayList(selected)) }
        GlassDialog(show = show, onDismissFinished = finish, title = title, onDismissRequest = { open = false }, backdrop = LocalScheduleBackdrop.current) {
            ActionPreference(strings.getString(R.string.clear_filters), ScheduleIcons.Refresh, enabled = draft.isNotEmpty()) {
                draft = arrayListOf()
            }
            DialogScrollColumn(Modifier.heightIn(max = 180.dp)) {
                top.yukonga.miuix.kmp.glass.GlassCard(Modifier.fillMaxWidth()) {
                    values.forEachIndexed { index, label ->
                        val number = index + 1
                        groupHeadings[index]?.let { SmallTitle(it) }
                        CheckboxPreference(title = label, checked = number in draft,
                            enabled = number in draft || draft.size < maxSelected, onCheckedChange = {
                                draft = ArrayList(if (it) draft + number else draft - number)
                            })
                    }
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
private fun LiveOptions(options: AutomationOptions, islandPresets: Map<LivePhase, LiveText>, onTemplate: (LivePhase, LiveText) -> Unit, change: (AutomationOptions) -> Unit) {
    val strings = LocalResources.current
    var phase by rememberSaveable { mutableStateOf(LivePhase.Before) }
    val backdrop = LocalScheduleBackdrop.current
    Group(strings.getString(R.string.live_notification_templates)) {
        GlassDropdownPreference(title = strings.getString(R.string.template_phase), items = LivePhase.entries.map { strings.getString(it.labelRes) },
            selectedIndex = phase.ordinal, onSelectedIndexChange = { phase = LivePhase.entries[it] }, backdrop = backdrop)
        ArrowPreference(title = strings.getString(R.string.edit_phase_template, strings.getString(phase.labelRes)), summary = strings.getString(R.string.template_summary), onClick = { onTemplate(phase, options.liveTexts[phase] ?: islandPresets[phase] ?: LiveText()) })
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
