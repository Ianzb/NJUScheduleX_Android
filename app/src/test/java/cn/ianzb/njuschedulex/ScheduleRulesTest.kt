package cn.ianzb.njuschedulex

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class ScheduleRulesTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val table = Timetable(id = 1, source = "", term = "2026秋", firstMonday = "2026-09-07",
        periods = "08:00-08:50\n09:00-09:50")
    private val course = Course(id = 4, tableId = 1, name = "微积分")
    private val meeting = Meeting(id = 7, courseId = 4, day = 1, start = 1, end = 2, weeks = "1,2", place = "A")
    private val entry = CourseEntry(course, listOf(meeting), Personal(4, supplies = "教材、校园卡"))
    private val alarm = CourseRule(id = 9, tableId = 1, courseId = 4, kind = RuleKind.Alarm.name)

    @Test fun periodEditsSortByTimeWithoutLosingOriginalReferences() {
        val first = PeriodDraft(1, "08:00-08:50")
        val second = PeriodDraft(2, "09:00-09:50")
        val inserted = PeriodDraft(null, "07:00-07:45")
        assertEquals(listOf(inserted, first, second), listOf(first, second, inserted).chronologicalPeriods())
        assertEquals(2..3, mapOf(1 to 2, 2 to 3).remapPeriodRange(1, 2))
        assertThrows(TermValidation::class.java) { mapOf(1 to 1, 2 to 3).remapPeriodRange(1, 2) }
        assertThrows(TermValidation::class.java) { mapOf(2 to 1).remapPeriodRange(1, 2) }
        assertFalse(periodsOverlap(first.time, "08:50-09:00"))
        assertTrue(periodsOverlap(first.time, "08:49-09:00"))
    }

    @Test fun wakeUpTimeSubtractsPreparationWalkAndBuffer() {
        val schedule = RuleSnapshot(table, listOf(entry), listOf(alarm), emptyList())
        val trigger = buildEvents(schedule, Instant.parse("2026-09-06T00:00:00Z"),
            Instant.parse("2026-09-07T17:00:00Z"), zone).single()
        assertEquals("2026-09-06T23:00:00Z", trigger.trigger.toString())
        assertEquals("2026-09-07T00:00:00Z", trigger.starts.toString())
    }

    @Test fun movedOccurrenceFollowsNewTimeAndDoesNotAffectOtherWeeks() {
        val moved = ScheduleChange(meeting.id, 1, "2026-09-08", 2, 2, "B")
        val schedule = RuleSnapshot(table, listOf(entry), listOf(alarm), listOf(moved))
        val trigger = buildEvents(schedule, Instant.parse("2026-09-06T00:00:00Z"),
            Instant.parse("2026-09-08T17:00:00Z"), zone).single()
        assertEquals("2026-09-08T00:00:00Z", trigger.trigger.toString())
        assertEquals("B", trigger.slot.meeting.place)
        assertEquals(1, visibleSlots(table, listOf(entry), listOf(moved), 2).single().meeting.day)
        assertEquals("A", visibleSlots(table, listOf(entry), listOf(moved), 2).single().meeting.place)
    }

    @Test fun cancelAndDisabledRuleProduceNoEvents() {
        val cancel = ScheduleChange(meeting.id, 1, null, 1, 2, "")
        val from = Instant.parse("2026-09-06T00:00:00Z")
        val through = Instant.parse("2026-09-08T17:00:00Z")
        assertTrue(buildEvents(RuleSnapshot(table, listOf(entry), listOf(alarm), listOf(cancel)),
            from, through, zone).isEmpty())
        assertTrue(buildEvents(RuleSnapshot(table, listOf(entry), listOf(alarm.copy(enabled = false)), emptyList()),
            from, through, zone).isEmpty())
    }

    @Test fun localDraftKeepsCourseAndTimeAndListMergesPersonalSupplies() {
        val draft = requireNotNull(draftFromLanguage("微积分上课前 30 分钟提醒我带教材", alarm, listOf(entry)))
        assertEquals(RuleKind.Reminder, draft.action)
        assertEquals(4L, draft.courseId)
        assertEquals(30, draft.minutesBefore())
        assertEquals("带教材", draft.message)
        assertEquals(listOf("教材", "水杯", "校园卡"), packingItems(alarm.copy(message = "教材,水杯"), entry))
    }

    @Test fun manuallyEnteredPackingItemsPreservePunctuationAndMergeWithLegacyItems() {
        val custom = "实验记录（A, B）"
        val encoded = encodeItems(listOf(custom, " 教材 ", custom, " "))
        assertEquals(listOf(custom, "教材"), itemNames(encoded))
        assertEquals(listOf(custom, "教材", "校园卡"), packingItems(alarm.copy(message = encoded), entry))
        assertEquals("", encodeItems(emptyList()))
    }
}
