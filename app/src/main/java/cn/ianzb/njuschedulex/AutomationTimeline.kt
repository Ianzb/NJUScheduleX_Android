// SPDX-License-Identifier: AGPL-3.0-only
package cn.ianzb.njuschedulex

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.DayOfWeek
import java.time.temporal.TemporalAdjusters

private data class TimedSlot(val slot: CourseSlot, val time: LocalTime, val starts: Instant, val ends: Instant)

internal fun buildEvents(schedule: RuleSnapshot, after: Instant, before: Instant, zone: ZoneId,
    strings: android.content.res.Resources? = null,
): List<RuleEvent> {
    if (before < after) return emptyList()
    val rules = schedule.rules.filter { it.enabled && it.isValid() }.map { it to it.options }
    if (rules.isEmpty()) return emptyList()
    val table = schedule.timetable
    val termStart = LocalDate.parse(table.firstMonday)
    val termEnd = termStart.plusWeeks(table.totalWeeks.toLong()).minusDays(1)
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

    fun summary(date: LocalDate, rule: CourseRule, options: AutomationOptions): String {
        val start = when (options.summaryRange) {
            SummaryRange.Tomorrow -> date.plusDays(1)
            SummaryRange.ThisWeek -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            else -> date
        }
        val days = when (options.summaryRange) {
            SummaryRange.ThisWeek -> 7
            SummaryRange.NextDays -> options.summaryDays
            else -> 1
        }
        val classes = (0 until days).flatMap { offset ->
            val actual = start.plusDays(offset.toLong())
            val adjustment = calendar[actual]?.takeUnless { options.ignoreHolidays }
            if (adjustment?.isHoliday == true) emptyList() else {
                val lessonWeek = adjustment?.week ?: academicWeek(table, actual)
                val day = adjustment?.day ?: actual.dayOfWeek.value
                weeks.getOrPut(lessonWeek) { originalWeekSlots(table, schedule.entries, schedule.changes, lessonWeek) }
                    .filter { it.meeting.day == day && (rule.courseId == null || rule.courseId == it.entry.course.id) &&
                        (options.periods.isEmpty() || it.meeting.start in options.periods) }.map(CourseSlot::entry)
            }
        }
        return summarizeCourseFields(table, classes, options.summaryFields, strings)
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
            for ((rule, options) in rules) {
                val useOriginal = options.ignoreHolidays
                if (!useOriginal && exception?.isHoliday == true && options.trigger != RuleTrigger.AtTimeOnFreeDay && rule.action != RuleKind.Summary) continue
                val effectiveWeek = if (useOriginal) week else exception?.week ?: week
                if (options.days.isNotEmpty() && date.dayOfWeek.value !in options.days) continue
                if (options.weeks.isNotEmpty() && effectiveWeek !in options.weeks) continue

                val candidates = if (useOriginal) original else classes
                if (options.trigger.usesClock) {
                    if (options.trigger == RuleTrigger.AtTimeOnClassDay && candidates.isEmpty()) continue
                    if (options.trigger == RuleTrigger.AtTimeOnFreeDay && candidates.isNotEmpty()) continue
                    val time = date.atTime(checkNotNull(options.clock)).atZone(zone).toInstant()
                    if (time > after && time <= before) {
                        val text = if (rule.action == RuleKind.Summary) summary(date, rule, options) else null
                        if (text == null || text.isNotBlank()) add(RuleEvent(rule, null, time, time, time, summary = text))
                    }
                    continue
                }
                val selected = when (options.trigger) {
                    RuleTrigger.FirstClass -> listOfNotNull(candidates.firstOrNull())
                    RuleTrigger.FirstMorning -> listOfNotNull(candidates.firstOrNull { it.time < options.afternoon })
                    RuleTrigger.FirstAfternoon -> listOfNotNull(candidates.firstOrNull { it.time >= options.afternoon })
                    RuleTrigger.LastClass -> listOfNotNull(candidates.maxByOrNull(TimedSlot::ends))
                    else -> candidates
                }
                // Match filters after finding the real first/last class so a later class cannot take its place.
                for ((slot, _, starts, ends) in selected) {
                    if (rule.courseId != null && rule.courseId != slot.entry.course.id) continue
                    if (options.periods.isNotEmpty() && slot.meeting.start !in options.periods) continue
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
                        val event = RuleEvent(rule, slot, starts, ends, trigger)
                        if (!rule.action.controlsQuiet || event.quietEnds(zone, options) > trigger) add(event)
                    }
                }
            }
        }
    }
    return events.sortedWith(compareBy(RuleEvent::trigger, { it.rule.id }, RuleEvent::starts))
}

internal fun RuleEvent.quietEnds(zone: ZoneId, options: AutomationOptions = rule.options): Instant {
    val seconds = options.quietEndMinutes * 60L
    return when (options.quietEnd) {
        QuietEnd.AtEnd -> ends
        QuietEnd.BeforeEnd -> ends.minusSeconds(seconds)
        QuietEnd.AfterEnd -> ends.plusSeconds(seconds)
        QuietEnd.AfterActivation -> trigger.plusSeconds(seconds)
        QuietEnd.AtTime -> starts.atZone(zone).toLocalDate().atTime(checkNotNull(options.quietEndClock))
            .atZone(zone).toInstant()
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
