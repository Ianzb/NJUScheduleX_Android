// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.DayOfWeek
import java.time.temporal.TemporalAdjusters

private data class TimedSlot(val slot: CourseSlot, val time: LocalTime, val starts: Instant, val ends: Instant)

internal fun eventsOnDate(schedule: RuleSnapshot, date: LocalDate, zone: ZoneId,
    strings: android.content.res.Resources? = null,
): List<RuleEvent> {
    val start = date.atStartOfDay(zone).toInstant()
    val nextDay = date.plusDays(1).atStartOfDay(zone).toInstant()
    return buildEvents(schedule, start.minusNanos(1), nextDay.minusNanos(1), zone, strings)
}

internal fun buildEvents(schedule: RuleSnapshot, after: Instant, before: Instant, zone: ZoneId,
    strings: android.content.res.Resources? = null,
): List<RuleEvent> {
    if (before < after) return emptyList()
    val rules = schedule.rules.filter { it.enabled && it.isValid() }.map { original ->
        val rule = original.withNotificationTemplate(strings)
        val options = rule.options
        val effective = if (rule.action == RuleKind.Live && schedule.islandPresets.isNotEmpty()) {
            options.copy(liveTexts = schedule.islandPresets + options.liveTexts)
        } else options
        val keys = when (rule.action) {
            RuleKind.Summary -> effective.summaryFields
            RuleKind.Reminder -> rule.message.summaryTokenKeys()
            RuleKind.Live -> effective.liveTexts.values.flatMap(LiveText::templateTexts)
                .flatMap(String::summaryTokenKeys).toSet()
            else -> emptySet()
        }
        Triple(if (options == effective) rule else rule.copy(automation = effective.encode()), effective, keys)
    }
    if (rules.isEmpty()) return emptyList()
    val table = schedule.timetable
    val termStart = table.firstDay()
    val termEnd = weekMonday(table, table.totalWeeks + 1).minusDays(1)
    val first = maxOf(termStart, after.atZone(zone).toLocalDate().minusDays(2))
    val last = minOf(termEnd, before.atZone(zone).toLocalDate().plusDays(2))
    if (last < first) return emptyList()
    val calendar = decodeCalendar(table.automationCalendar).associateBy(CalendarDay::date)
    val periods = table.periodTimes().map { it.takeIf(::validPeriod) }
    val weeks = mutableMapOf<Int, List<CourseSlot>>()

    fun slots(week: Int, day: Int, date: LocalDate): List<TimedSlot> =
        weeks.getOrPut(week) { originalWeekSlots(table, schedule.entries, schedule.changes, week) }.mapNotNull { slot ->
            if (slot.meeting.day != day) return@mapNotNull null
            val start = periods.getOrNull(slot.meeting.start - 1) ?: return@mapNotNull null
            val end = periods.getOrNull(slot.meeting.end - 1) ?: return@mapNotNull null
            val time = LocalTime.parse(start.substringBefore('-'))
            val starts = date.atTime(time).atZone(zone).toInstant()
            val ends = date.atTime(LocalTime.parse(end.substringAfter('-'))).atZone(zone).toInstant()
            if (starts < ends) TimedSlot(slot, time, starts, ends) else null
        }.sortedWith(compareBy(TimedSlot::starts, TimedSlot::ends, { it.slot.entry.course.id }, { it.slot.meeting.id }))

    fun matches(slot: CourseSlot, rule: CourseRule, options: AutomationOptions): Boolean =
        (rule.courseId == null || rule.courseId == slot.entry.course.id) &&
            (options.periods.isEmpty() || slot.meeting.start in options.periods)

    fun inTimeWindow(slot: TimedSlot, options: AutomationOptions): Boolean =
        (options.classStartFrom?.let { slot.time >= it } ?: true) &&
            (options.classStartUntil?.let { slot.time < it } ?: true)

    fun nextMatchingSlot(date: LocalDate, rule: CourseRule, options: AutomationOptions): TimedSlot? =
        generateSequence(date.plusDays(1)) { it.plusDays(1) }.takeWhile { it <= termEnd }
            .firstNotNullOfOrNull { future ->
                val override = calendar[future]?.takeUnless { options.ignoreHolidays }
                if (override?.isHoliday == true) null
                else slots(override?.week ?: academicWeek(table, future), override?.day ?: future.dayOfWeek.value, future)
                    .firstOrNull { inTimeWindow(it, options) && matches(it.slot, rule, options) }
            }

    fun summaryClasses(
        date: LocalDate, rule: CourseRule, options: AutomationOptions, trigger: Instant, slot: CourseSlot?,
    ): List<Pair<LocalDate, CourseSlot>> {
        if (options.summaryRange == SummaryRange.TriggerClass) return listOfNotNull(slot?.let { date to it })
        if (options.summaryRange == SummaryRange.AfterNotification) {
            val end = trigger.plusSeconds(options.summaryHours * 3600L)
            val startDate = trigger.atZone(zone).toLocalDate()
            val endDate = end.atZone(zone).toLocalDate()
            return generateSequence(startDate) { it.plusDays(1).takeIf { next -> next <= endDate } }
                .filter { it in termStart..termEnd }
                .flatMap { actual ->
                    val adjustment = calendar[actual]?.takeUnless { options.ignoreHolidays }
                    if (adjustment?.isHoliday == true) emptySequence()
                    else slots(adjustment?.week ?: academicWeek(table, actual),
                        adjustment?.day ?: actual.dayOfWeek.value, actual).asSequence()
                        .filter { it.starts >= trigger && it.starts < end && inTimeWindow(it, options) && matches(it.slot, rule, options) }
                        .map { actual to it.slot }
                }.toList()
        }
        val start = when (options.summaryRange) {
            SummaryRange.Tomorrow -> date.plusDays(1)
            SummaryRange.ThisWeek -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            else -> date
        }
        val days = when (options.summaryRange) {
            SummaryRange.ThisWeek -> 7
            SummaryRange.NextDays -> options.summaryDays.coerceIn(1, 14)
            else -> 1
        }
        return (0 until days).flatMap { offset ->
            val actual = start.plusDays(offset.toLong())
            val adjustment = calendar[actual]?.takeUnless { options.ignoreHolidays }
            if (actual !in termStart..termEnd || adjustment?.isHoliday == true) emptyList() else {
                val lessonWeek = adjustment?.week ?: academicWeek(table, actual)
                val day = adjustment?.day ?: actual.dayOfWeek.value
                weeks.getOrPut(lessonWeek) { originalWeekSlots(table, schedule.entries, schedule.changes, lessonWeek) }
                    .filter { slot ->
                        val time = periods.getOrNull(slot.meeting.start - 1)?.substringBefore('-')?.let(LocalTime::parse)
                        slot.meeting.day == day && matches(slot, rule, options) &&
                            (options.classStartFrom?.let { time != null && time >= it } ?: true) &&
                            (options.classStartUntil?.let { time != null && time < it } ?: true)
                    }.map { actual to it }
            }
        }
    }

    fun summary(classes: List<Pair<LocalDate, CourseSlot>>, keys: Set<String>): Map<String, String> {
        if (keys.isEmpty()) return emptyMap()
        val values = courseFieldSummaryValues(table, classes.map { it.second.entry }, keys, strings, schedule.study, classes)
        return keys.mapNotNull { key ->
            values.entries.firstOrNull { it.key.key == key }?.value
                ?.let { key to it }
                ?: values.entries.firstOrNull { it.key.selected(setOf(key)) }?.let { key to it.value }
        }.toMap()
    }

    fun makeEvent(date: LocalDate, rule: CourseRule, options: AutomationOptions, keys: Set<String>,
        slot: TimedSlot?, trigger: Instant, triggerCourseIds: Set<Long> = emptySet(),
    ): RuleEvent? {
        val classes = if (keys.isEmpty()) emptyList() else summaryClasses(date, rule, options, trigger, slot?.slot)
        val values = if (rule.action == RuleKind.Summary) emptyMap() else summary(classes, keys)
        val text = when (rule.action) {
            RuleKind.Summary -> {
                summarizeCourseFields(table, classes.map { it.second.entry }, options.summaryFields, strings, schedule.study, classes)
            }
            RuleKind.Reminder -> rule.message.takeIf { keys.isNotEmpty() }
                ?.renderSummaryTokens(values)?.trim()?.take(3500)
            else -> null
        }
        if (keys.isNotEmpty() && text?.isBlank() == true) return null
        return RuleEvent(rule, slot?.slot, slot?.starts ?: trigger, slot?.ends ?: trigger, trigger, summary = text,
            summaryValues = values, summaryCourses = classes.map { it.second.entry.course.name }.distinct(),
            summaryCourseIds = classes.mapTo(mutableSetOf()) { it.second.entry.course.id },
            triggerCourseIds = triggerCourseIds)
    }

    val events = buildList {
        for (date in generateSequence(first) { it.plusDays(1).takeIf { next -> next <= last } }) {
            val week = academicWeek(table, date)
            val exception = calendar[date]
            val classes by lazy {
                if (exception?.isHoliday == true) emptyList()
                else slots(exception?.week ?: week, exception?.day ?: date.dayOfWeek.value, date)
            }
            val original by lazy { slots(week, date.dayOfWeek.value, date) }
            for ((rule, options, summaryKeys) in rules) {
                val useOriginal = options.ignoreHolidays
                if (!useOriginal && exception?.isHoliday == true && options.trigger != RuleTrigger.AtTimeOnFreeDay && rule.action != RuleKind.Summary && !(rule.action == RuleKind.Reminder && summaryKeys.isNotEmpty())) continue
                val effectiveWeek = if (useOriginal) week else exception?.week ?: week
                if (options.days.isNotEmpty() && date.dayOfWeek.value !in options.days) continue
                if (options.weeks.isNotEmpty() && effectiveWeek !in options.weeks) continue

                val dayClasses = if (useOriginal) original else classes
                val candidates = dayClasses.filter { inTimeWindow(it, options) }
                if (options.trigger.usesClock) {
                    val matching = candidates.filter { matches(it.slot, rule, options) }
                    if (options.trigger == RuleTrigger.AtTimeOnClassDay && matching.isEmpty()) continue
                    if (options.trigger == RuleTrigger.AtTimeOnFreeDay && dayClasses.isNotEmpty()) continue
                    val time = date.atTime(checkNotNull(options.clock)).atZone(zone).toInstant()
                    if (time <= after || time > before) continue
                    val anchor = matching.firstOrNull { it.ends > time }
                    val liveSlot = if (rule.action == RuleKind.Live) {
                        anchor ?: nextMatchingSlot(date, rule, options) ?: continue
                    } else null
                    val quietSlot = if (rule.action.controlsQuiet && options.quietEnd.needsClass) anchor ?: continue else null
                    val triggerCourses = if (options.trigger == RuleTrigger.AtTimeOnClassDay)
                        matching.mapTo(mutableSetOf()) { it.slot.entry.course.id } else emptySet()
                    val event = makeEvent(date, rule, options, summaryKeys, liveSlot ?: quietSlot, time, triggerCourses) ?: continue
                    if (!rule.action.controlsQuiet || event.quietEnds(zone, options) > time) add(event)
                    continue
                }
                val selected = when (options.trigger) {
                    RuleTrigger.FirstClass -> listOfNotNull(candidates.firstOrNull())
                    RuleTrigger.FirstMorning -> listOfNotNull(candidates.firstOrNull { it.time < options.afternoon })
                    RuleTrigger.FirstAfternoon -> listOfNotNull(candidates.firstOrNull { it.time >= options.afternoon })
                    RuleTrigger.LastMorning -> listOfNotNull(candidates.filter { it.time < options.afternoon }.maxByOrNull(TimedSlot::ends))
                    RuleTrigger.LastAfternoon -> listOfNotNull(candidates.filter { it.time >= options.afternoon }.maxByOrNull(TimedSlot::ends))
                    RuleTrigger.LastClass -> listOfNotNull(candidates.maxByOrNull(TimedSlot::ends))
                    RuleTrigger.NthClass -> listOfNotNull(candidates.getOrNull(options.classNumber - 1))
                    else -> candidates
                }
                // Match filters after finding the real first/last class so a later class cannot take its place.
                for (timedSlot in selected) {
                    val (slot, _, starts, ends) = timedSlot
                    if (!matches(slot, rule, options)) continue
                    val offset = rule.minutesBefore() * 60L
                    val trigger = if (options.useFixedAlarmTime) {
                        date.atTime(checkNotNull(options.clock)).atZone(zone).toInstant().takeIf { it <= starts } ?: continue
                    } else when (options.timing) {
                        ClassTiming.BeforeStart -> starts.minusSeconds(offset)
                        ClassTiming.AtStart -> starts
                        ClassTiming.BeforeEnd -> ends.minusSeconds(offset)
                        ClassTiming.AtEnd -> ends
                        ClassTiming.AfterEnd -> ends.plusSeconds(offset)
                    }
                    if (trigger > after && trigger <= before) {
                        val event = makeEvent(date, rule, options, summaryKeys, timedSlot, trigger) ?: continue
                        if (!rule.action.controlsQuiet || event.quietEnds(zone, options) > trigger) add(event)
                    }
                }
            }
        }
    }
    return events.filterNot { it.runKey() in schedule.skippedRuns }
        .sortedWith(compareBy(RuleEvent::trigger, { it.rule.id }, RuleEvent::starts))
}

internal fun RuleEvent.quietEnds(zone: ZoneId, options: AutomationOptions = rule.options): Instant {
    val seconds = options.quietEndMinutes * 60L
    return when (options.quietEnd) {
        QuietEnd.AtEnd -> ends
        QuietEnd.BeforeEnd -> ends.minusSeconds(seconds)
        QuietEnd.AfterEnd -> ends.plusSeconds(seconds)
        QuietEnd.AfterActivation -> trigger.plusSeconds(seconds)
        QuietEnd.AtTime -> {
            val origin = if (options.trigger.usesClock) trigger else starts
            val end = origin.atZone(zone).toLocalDate().atTime(checkNotNull(options.quietEndClock)).atZone(zone)
            if (options.trigger.usesClock && end.toInstant() <= trigger) end.plusDays(1).toInstant() else end.toInstant()
        }
    }
}

internal fun RuleEvent.isTimelineActiveAt(now: Instant, zone: ZoneId): Boolean {
    val release = if (rule.action.controlsQuiet) quietEnds(zone) else ends
    return now >= trigger && now < release
}

internal fun RuleEvent.liveEnd(phase: LivePhase, minutes: Int): Instant = when (phase) {
    LivePhase.Before -> trigger.plusSeconds(minutes * 60L).coerceAtMost(starts)
    LivePhase.InClass -> starts.plusSeconds(minutes * 60L).coerceAtMost(ends)
    LivePhase.After -> ends.plusSeconds(minutes * 60L)
}

internal fun RuleEvent.phaseAt(now: Instant): LivePhase = when {
    now < starts -> LivePhase.Before
    now < ends -> LivePhase.InClass
    else -> LivePhase.After
}

internal fun RuleEvent.eventKey(): String =
    "${rule.tableId}/${rule.id}/${courseSlot?.entry?.course?.id ?: 0}/${courseSlot?.meeting?.id ?: 0}/${starts.toEpochMilli()}"

internal fun RuleEvent.runKey(): String = "${trigger.toEpochMilli()}:${eventKey()}"
