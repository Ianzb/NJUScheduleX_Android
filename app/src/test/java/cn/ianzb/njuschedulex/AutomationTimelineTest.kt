// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class AutomationTimelineTest {
    @Test fun simulationUsesExecutionDateForCrossMidnightRuns() {
        val earlyTable = table.copy(periods = "00:10-01:00")
        val notice = rule(1, RuleKind.Reminder, AutomationOptions(days = setOf(1)))
        val snapshot = RuleSnapshot(earlyTable, listOf(entry(1, "早课", 1, 1)), listOf(notice), emptyList())
        val run = eventsOnDate(snapshot, monday.minusDays(1), ZoneOffset.UTC).single()
        assertEquals(Instant.parse("2026-09-06T23:55:00Z"), run.trigger)
        assertTrue(eventsOnDate(snapshot, monday, ZoneOffset.UTC).isEmpty())

        val midnight = snapshot.copy(rules = listOf(notice.copy(leadMinutes = 10)))
        assertTrue(eventsOnDate(midnight, monday.minusDays(1), ZoneOffset.UTC).isEmpty())
        assertEquals(monday.atStartOfDay().toInstant(ZoneOffset.UTC), eventsOnDate(midnight, monday, ZoneOffset.UTC).single().trigger)
    }

    @Test fun skippingAnOccurrenceLeavesOtherOccurrencesAndRulesIntact() {
        val first = rule(1, RuleKind.Reminder, AutomationOptions())
        val second = rule(2, RuleKind.Quiet, AutomationOptions())
        val snapshot = RuleSnapshot(table, entries, listOf(first, second), emptyList())
        val runs = buildEvents(snapshot, beforeTerm, end, ZoneOffset.UTC)
        val skipped = runs.first { it.rule.id == first.id }
        assertEquals(runs - skipped, buildEvents(snapshot.copy(skippedRuns = setOf(skipped.runKey())),
            beforeTerm, end, ZoneOffset.UTC))
    }

    @Test fun placeholderInsertsAtCursorAndReplacesSelection() {
        val cursor = androidx.compose.foundation.text.input.TextFieldState("A B", androidx.compose.ui.text.TextRange(2))
        cursor.insertTemplateToken("{course}")
        assertEquals("A {course}B", cursor.text.toString())
        assertEquals(androidx.compose.ui.text.TextRange(10), cursor.selection)

        val selected = androidx.compose.foundation.text.input.TextFieldState("left ITEM right",
            androidx.compose.ui.text.TextRange(9, 5))
        selected.insertTemplateToken("{教室}")
        assertEquals("left {教室} right", selected.text.toString())
        assertEquals(androidx.compose.ui.text.TextRange(9), selected.selection)
    }

    @Test fun englishRuleExampleCreatesTheSameRuleAsChinese() {
        val base = RulePreset.Custom.newRule(1)
        val english = checkNotNull(draftFromLanguage("Wake me 45 minutes before my first morning class", base, emptyList()))
        val chinese = checkNotNull(draftFromLanguage("上午第一节课前 45 分钟叫醒我", base, emptyList()))
        assertEquals(RuleKind.Alarm, english.action)
        assertEquals(RuleTrigger.FirstMorning, english.options.trigger)
        assertEquals(45, english.minutesBefore())
        assertEquals(chinese, english)
    }

    private val table = Timetable(id = 1, source = "", term = "测试", firstMonday = "2026-09-07", totalWeeks = 2)
    private val monday = LocalDate.parse(table.firstMonday)
    private val beforeTerm = Instant.parse("2026-09-06T00:00:00Z")
    private val end = Instant.parse("2026-09-14T00:00:00Z")
    private val entries = listOf(
        entry(1, "早课", 1, 1),
        entry(2, "上午第二门", 1, 3),
        entry(3, "下午课", 1, 5),
        entry(4, "周二课", 2, 1),
    )

    private fun entry(id: Long, name: String, day: Int, period: Int) =
        CourseEntry(Course(id, table.id, name = name), listOf(
            Meeting(id, id, day, period, period, "1,2", "教室"),
        ), null)

    private fun rule(id: Long, kind: RuleKind, options: AutomationOptions, lead: Int = 15) =
        CourseRule(id, table.id, null, kind.name, leadMinutes = lead, automation = options.encode())

    @Test fun timetableCanBeginMidweekWithoutShiftingMeetingWeekdays() {
        val midweek = table.copy(firstDayOffset = 1)
        assertEquals(monday.plusDays(1), midweek.firstDay())
        assertEquals(monday, weekMonday(midweek, 1))
        assertEquals(listOf("周二课"), visibleSlots(midweek, entries, emptyList(), 1).map { it.entry.course.name })
        assertEquals(listOf("早课", "上午第二门", "下午课", "周二课"),
            visibleSlots(midweek, entries, emptyList(), 2).map { it.entry.course.name })
        val alarm = rule(1, RuleKind.Alarm, AutomationOptions(trigger = RuleTrigger.FirstClass))
        val events = buildEvents(RuleSnapshot(midweek, entries, listOf(alarm), emptyList()), beforeTerm, end, ZoneOffset.UTC)
        assertEquals("周二课", events.single().courseName)
    }

    @Test fun fixedClockMigratesChecklistAndRunsQuietAndLive() {
        val mondayOptions = AutomationOptions(trigger = RuleTrigger.AtTimeOnClassDay, clock = LocalTime.of(7, 0),
            days = setOf(1), quietEnd = QuietEnd.AfterActivation, quietEndMinutes = 30)
        val quiet = rule(1, RuleKind.Quiet, mondayOptions)
        val checklist = rule(2, RuleKind.Reminder, mondayOptions).copy(kind = "Checklist", message = encodeItems(listOf("水杯")))
        val live = rule(3, RuleKind.Live, mondayOptions.copy(trigger = RuleTrigger.AtTimeOnFreeDay,
            days = setOf(7)))
        val supplies = entries.map { entry -> entry.copy(personal = Personal(entry.course.id, supplies = "课本")) }
        val events = buildEvents(RuleSnapshot(table, supplies, listOf(quiet, checklist, live), emptyList()),
            beforeTerm, end, ZoneOffset.UTC)
        val quietEvent = events.single { it.rule.id == quiet.id }
        assertEquals(quietEvent.trigger.plusSeconds(1800), quietEvent.quietEnds(ZoneOffset.UTC))
        val migrated = events.single { it.rule.id == checklist.id }
        assertEquals(RuleKind.Reminder.name, migrated.rule.kind)
        assertEquals("水杯\n课本", migrated.summary)
        assertEquals("早课", events.single { it.rule.id == live.id }.courseName)
    }

    @Test fun notificationWindowIncludesOnlyClassesStartingWithinItsDuration() {
        val options = AutomationOptions(trigger = RuleTrigger.AtTime, clock = LocalTime.NOON, days = setOf(1),
            summaryRange = SummaryRange.AfterNotification, summaryHours = 3)
        assertEquals(options, AutomationOptions.decode(options.encode()))
        val token = summaryFieldChoices(table, entries).single { it.name == "课程名称" }.notificationToken()
        val notification = rule(1, RuleKind.Reminder, options).copy(message = token)
        val timedTable = table.copy(periods = "08:00-08:50\n09:00-09:50\n12:00-12:50\n13:00-13:50\n15:00-15:50")
        val matches = listOf(entry(1, "早课", 1, 1), entry(2, "刚开始", 1, 3), entry(3, "到期边界", 1, 5))
        val event = buildEvents(RuleSnapshot(timedTable, matches, listOf(notification), emptyList()),
            beforeTerm, end, ZoneOffset.UTC).single()
        assertEquals("刚开始", event.summary)
    }

    @Test fun classOrderAndLastAfternoonTriggersCanRunDifferentActions() {
        val second = rule(1, RuleKind.Alarm, AutomationOptions(trigger = RuleTrigger.NthClass, classNumber = 2))
        val lastAfternoon = rule(2, RuleKind.Quiet, AutomationOptions(trigger = RuleTrigger.LastAfternoon,
            classStartFrom = LocalTime.NOON, classStartUntil = LocalTime.of(18, 0)))
        val events = buildEvents(RuleSnapshot(table, entries, listOf(second, lastAfternoon), emptyList()), beforeTerm, end, ZoneOffset.UTC)
        assertEquals("上午第二门", events.single { it.rule.id == second.id }.courseName)
        assertEquals("下午课", events.single { it.rule.id == lastAfternoon.id }.courseName)
    }

    @Test fun courseTriggerCanSummarizeItemsAndRetainsTheSelectedTiming() {
        val summary = rule(4, RuleKind.Summary, AutomationOptions(trigger = RuleTrigger.FirstClass,
            timing = ClassTiming.AfterEnd, days = setOf(1), summaryFields = setOf("preset:$SuppliesField")), lead = 10)
        val supplied = entries.map { it.copy(personal = Personal(it.course.id, supplies = "教材")) }
        val event = buildEvents(RuleSnapshot(table, supplied, listOf(summary), emptyList()), beforeTerm, end, ZoneOffset.UTC).single()
        assertEquals(event.ends.plusSeconds(600), event.trigger)
        assertEquals("物品：教材", event.summary)
    }

    @Test fun firstClassUsesActualOrderAndDoesNotReplaceAFailedFilter() {
        val first = rule(1, RuleKind.Alarm, AutomationOptions(trigger = RuleTrigger.FirstClass))
        val afternoon = rule(2, RuleKind.Alarm, AutomationOptions(trigger = RuleTrigger.FirstAfternoon,
            useFixedAlarmTime = true, clock = LocalTime.of(13, 0)))
        val nonMatchingPeriod = rule(3, RuleKind.Alarm, AutomationOptions(trigger = RuleTrigger.FirstMorning, periods = setOf(3)))
        val events = buildEvents(RuleSnapshot(table, entries, listOf(first, afternoon, nonMatchingPeriod), emptyList()),
            beforeTerm, end, ZoneOffset.UTC)
        assertEquals(listOf("早课", "下午课", "周二课"), events.map(RuleEvent::courseName))
        assertEquals(listOf("2026-09-07T07:00:00Z", "2026-09-07T13:00:00Z", "2026-09-08T07:00:00Z"),
            events.map { it.trigger.toString() })

        val canceled = ScheduleChange(1, 1, null, 0, 0, "")
        val afterCancel = buildEvents(RuleSnapshot(table, entries, listOf(first), listOf(canceled)), beforeTerm, end, ZoneOffset.UTC)
        assertEquals("上午第二门", afterCancel.first().courseName)
    }

    @Test fun makeupUsesMappedWeekAndFixedClockCanRunOnAFreeDay() {
        val calendar = encodeCalendar(listOf(CalendarDay(monday), CalendarDay(monday.plusDays(5), week = 2, day = 1)))
        val adjusted = visibleSlots(table.copy(automationCalendar = calendar), entries, emptyList(), 1)
        assertFalse(adjusted.any { it.meeting.day == 1 })
        assertEquals(listOf("早课", "上午第二门", "下午课"),
            adjusted.filter { it.meeting.day == 6 }.map { it.entry.course.name })
        val reminder = rule(1, RuleKind.Reminder, AutomationOptions(trigger = RuleTrigger.FirstClass, weeks = setOf(2)))
        val clock = rule(2, RuleKind.Reminder, AutomationOptions(trigger = RuleTrigger.AtTimeOnFreeDay,
            days = setOf(1, 6, 7), clock = LocalTime.of(9, 30)))
        val events = buildEvents(RuleSnapshot(table.copy(automationCalendar = calendar), entries, listOf(reminder, clock), emptyList()),
            beforeTerm, end, ZoneOffset.UTC)
        assertEquals(listOf(null, "早课", null), events.map(RuleEvent::courseName))
        assertEquals(listOf("2026-09-07T09:30:00Z", "2026-09-12T07:45:00Z", "2026-09-13T09:30:00Z"),
            events.map { it.trigger.toString() })
    }

    @Test fun crossMidnightAlarmAndAfterClassRuleStayInOrder() {
        val alarm = rule(1, RuleKind.Alarm, AutomationOptions(trigger = RuleTrigger.FirstClass)).copy(
            prepMinutes = 600, walkMinutes = 0, bufferMinutes = 0)
        val after = rule(2, RuleKind.Reminder, AutomationOptions(timing = ClassTiming.AfterEnd), lead = 10)
        val events = buildEvents(RuleSnapshot(table, entries.take(1), listOf(after, alarm), emptyList()),
            beforeTerm, end, ZoneOffset.UTC)
        assertEquals(listOf("2026-09-06T22:00:00Z", "2026-09-07T09:00:00Z", "2026-09-13T22:00:00Z"), events.map { it.trigger.toString() })
    }

    @Test fun quietRulesResolveEveryReleaseOption() {
        val clock = ZoneOffset.UTC
        val settings = listOf(
            AutomationOptions(timing = ClassTiming.AtStart) to "2026-09-07T08:50:00Z",
            AutomationOptions(timing = ClassTiming.AtStart, quietEnd = QuietEnd.BeforeEnd, quietEndMinutes = 10) to "2026-09-07T08:40:00Z",
            AutomationOptions(timing = ClassTiming.AtStart, quietEnd = QuietEnd.AfterEnd, quietEndMinutes = 20) to "2026-09-07T09:10:00Z",
            AutomationOptions(timing = ClassTiming.AtStart, quietEnd = QuietEnd.AfterActivation, quietEndMinutes = 25) to "2026-09-07T08:25:00Z",
            AutomationOptions(timing = ClassTiming.AtStart, quietEnd = QuietEnd.AtTime, quietEndClock = LocalTime.of(9, 30)) to "2026-09-07T09:30:00Z",
        )
        for (kind in listOf(RuleKind.Quiet, RuleKind.DoNotDisturb)) {
            for ((options, expected) in settings) {
                val events = buildEvents(RuleSnapshot(table, entries.take(1), listOf(rule(1, kind, options)), emptyList()),
                    beforeTerm, end, clock)
                assertEquals(Instant.parse(expected), events.single().quietEnds(clock))
            }
        }
    }

    @Test fun expiringQuietRuleLeavesAnOverlappingRuleActive() {
        val zone = ZoneOffset.UTC
        val first = rule(1, RuleKind.Quiet, AutomationOptions(timing = ClassTiming.AtStart,
            quietEnd = QuietEnd.AfterActivation, quietEndMinutes = 25))
        val second = rule(2, RuleKind.DoNotDisturb, AutomationOptions(timing = ClassTiming.AtStart,
            quietEnd = QuietEnd.AfterEnd, quietEndMinutes = 20))
        val events = buildEvents(RuleSnapshot(table, entries.take(1), listOf(first, second), emptyList()),
            beforeTerm, end, zone)
        val firstRelease = Instant.parse("2026-09-07T08:25:00Z")
        val lastRelease = Instant.parse("2026-09-07T09:10:00Z")
        assertEquals(2, events.count { it.isTimelineActiveAt(firstRelease.minusSeconds(1), zone) })
        assertEquals(RuleKind.DoNotDisturb, events.single { it.isTimelineActiveAt(firstRelease, zone) }.rule.action)
        assertTrue(events.none { it.isTimelineActiveAt(lastRelease, zone) })
    }

    @Test fun quietRulesSkipOccurrencesWithReleaseAtOrBeforeActivation() {
        val options = AutomationOptions(timing = ClassTiming.AtStart, quietEnd = QuietEnd.AtTime, quietEndClock = LocalTime.of(8, 0))
        val elapsed = options.copy(quietEndClock = LocalTime.of(7, 30))
        val legacy = rule(3, RuleKind.Quiet, AutomationOptions())
        val events = buildEvents(RuleSnapshot(table, entries.take(1),
            listOf(rule(1, RuleKind.Quiet, options), rule(2, RuleKind.DoNotDisturb, elapsed), legacy), emptyList()),
            beforeTerm, end, ZoneOffset.UTC)
        assertEquals(legacy.id, events.single().rule.id)
        assertEquals(events.single().ends, events.single().quietEnds(ZoneOffset.UTC))
    }

    @Test fun liveStagesAreIndependentAndAdjacentClassesHaveDistinctKeys() {
        val live = rule(1, RuleKind.Live, AutomationOptions(liveTexts = mapOf(LivePhase.Before to LiveText(detail = "{课名}"))))
        val events = buildEvents(RuleSnapshot(table, entries.take(2), listOf(live), emptyList()), beforeTerm, end, ZoneOffset.UTC)
        val early = events.first()
        assertEquals(LivePhase.Before, early.phaseAt(early.trigger))
        assertEquals(LivePhase.InClass, early.phaseAt(early.starts))
        assertEquals(LivePhase.After, early.phaseAt(early.ends))
        assertEquals(early.ends.plusSeconds(300), early.liveEnd(LivePhase.After, 5))
        assertEquals("早课", early.renderLiveText("{课名}", early.trigger, ZoneOffset.UTC))
        assertNotEquals(early.eventKey(), events.last().eventKey())
    }

    @Test fun optionsAndCalendarFitTheExistingBackup() {
        val calendar = encodeCalendar(listOf(CalendarDay(monday, label = "停课"), CalendarDay(monday.plusDays(1), week = 2, day = 3)))
        val options = AutomationOptions(trigger = RuleTrigger.FirstAfternoon, useFixedAlarmTime = true,
            clock = LocalTime.of(13, 15), days = setOf(1, 6), periods = setOf(6),
            liveTexts = mapOf(LivePhase.After to LiveText(detail = "{正计时}")))
        val rule = rule(0, RuleKind.Alarm, options).copy(tableId = 0)
        val file = BackupFile(AppOptions(), listOf(BackupTable(table.copy(id = 0, automationCalendar = calendar),
            emptyList(), rules = listOf(BackupRule(null, rule)))), 0)
        val restored = BackupCodec.decode(BackupCodec.encode(file)).tables.single()
        assertEquals(options, restored.rules.single().rule.options)
        assertEquals(decodeCalendar(calendar), decodeCalendar(restored.table.automationCalendar))
    }

    @Test fun officialMakeupDatesWaitForAClassMapping() {
        val calendar = decodePublicHolidays(
            """{"year":2026,"days":[{"date":"2026-09-07","name":"假期","isOffDay":true},{"date":"2026-09-12","name":"调休","isOffDay":false}]}""",
            2026,
        )
        assertTrue(calendar.first().isHoliday)
        assertFalse(calendar[1].isHoliday)
        assertTrue(calendar[1].requiresMapping)
    }
}
