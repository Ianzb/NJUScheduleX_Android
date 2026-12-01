// SPDX-License-Identifier: Apache-2.0

package cn.ianzb.njuschedulex

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit

internal enum class RuleKind(val labelRes: Int) {
    Alarm(R.string.class_alarm),
    Reminder(R.string.standard_notification),
    Checklist(R.string.packing_checklist),
    Live(R.string.live_notification),
    Quiet(R.string.class_quiet_rules),
    DoNotDisturb(R.string.class_quiet_rules),
    Summary(R.string.course_field_summary);

    val controlsQuiet get() = this == Quiet || this == DoNotDisturb
}

@Entity(
    foreignKeys = [
        ForeignKey(Timetable::class, ["id"], ["tableId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(Course::class, ["id"], ["courseId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("tableId"), Index("courseId")],
)
data class CourseRule(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val tableId: Long,
    val courseId: Long?,
    val kind: String,
    val leadMinutes: Int = 15,
    val prepMinutes: Int = 40,
    val walkMinutes: Int = 15,
    val bufferMinutes: Int = 5,
    val message: String = "",
    val enabled: Boolean = true,
    @ColumnInfo(defaultValue = "''") val automation: String = "",
    @ColumnInfo(defaultValue = "''") val name: String = "",
    @ColumnInfo(defaultValue = "2147483647") val sortOrder: Int = Int.MAX_VALUE,
) {
    internal val action: RuleKind get() = RuleKind.valueOf(kind)
    internal fun title(strings: android.content.res.Resources): String = name.ifBlank { strings.getString(action.labelRes) }
    internal val options get() = AutomationOptions.decode(automation)
    fun minutesBefore(): Int =
        if (action == RuleKind.Alarm) prepMinutes + walkMinutes + bufferMinutes else leadMinutes

    fun isValid(): Boolean = kind in RuleKind.entries.map { it.name } && name.length <= 60 && sortOrder >= 0 &&
        leadMinutes in 0..1440 && prepMinutes in 0..1440 && walkMinutes in 0..1440 &&
        bufferMinutes in 0..1440 && prepMinutes + walkMinutes + bufferMinutes <= 1440 &&
        runCatching { options.validFor(action) }.getOrDefault(false)
}

@Entity(
    primaryKeys = ["meetingId", "originalWeek"],
    foreignKeys = [ForeignKey(Meeting::class, ["id"], ["meetingId"], onDelete = ForeignKey.CASCADE)],
)
data class ScheduleChange(
    val meetingId: Long,
    val originalWeek: Int,
    val newDate: String?,
    val start: Int,
    val end: Int,
    val place: String,
)

internal data class RuleSnapshot(
    val timetable: Timetable,
    val entries: List<CourseEntry>,
    val rules: List<CourseRule>,
    val changes: List<ScheduleChange>,
    val study: StudySnapshot = StudySnapshot(),
    val islandPresets: Map<LivePhase, LiveText> = emptyMap(),
)

internal data class CourseSlot(val entry: CourseEntry, val meeting: Meeting)
internal data class RuleEvent(
    val rule: CourseRule,
    val courseSlot: CourseSlot?,
    val starts: Instant,
    val ends: Instant,
    val trigger: Instant,
    val summary: String? = null,
    val checklistCourses: List<CourseEntry> = emptyList(),
    val summaryValues: Map<String, String> = emptyMap(),
) {
    val slot: CourseSlot get() = checkNotNull(courseSlot)
    val courseName get() = courseSlot?.entry?.course?.name
}

internal fun weekMonday(table: Timetable, week: Int): LocalDate =
    LocalDate.parse(table.firstMonday).plusWeeks(week - 1L)

internal fun academicWeek(table: Timetable, date: LocalDate): Int =
    (Math.floorDiv(ChronoUnit.DAYS.between(LocalDate.parse(table.firstMonday), date), 7L) + 1).toInt()

internal fun originalWeekSlots(
    table: Timetable,
    entries: List<CourseEntry>,
    changes: List<ScheduleChange>,
    week: Int,
): List<CourseSlot> {
    if (week !in 1..table.totalWeeks) return emptyList()
    val monday = weekMonday(table, week)
    val firstDay = table.firstDay()
    val patches = changes.groupBy(ScheduleChange::meetingId)
    return entries.flatMap { entry ->
        entry.meetings.flatMap { meeting ->
            val overrides = patches[meeting.id].orEmpty()
            buildList {
                if (meeting.occurs(week) && (meeting.day == 0 || monday.plusDays(meeting.day - 1L) >= firstDay) &&
                    overrides.none { it.originalWeek == week }) {
                    add(CourseSlot(entry, meeting))
                }
                overrides.forEach { patch ->
                    val newDate = patch.newDate?.let(LocalDate::parse) ?: return@forEach
                    if (newDate >= maxOf(monday, firstDay) && newDate < monday.plusDays(7) && meeting.occurs(patch.originalWeek)) {
                        add(CourseSlot(entry, meeting.copy(
                            day = newDate.dayOfWeek.value, start = patch.start, end = patch.end, place = patch.place,
                        )))
                    }
                }
            }
        }
    }.sortedWith(compareBy({ it.meeting.day }, { it.meeting.start }, { it.entry.course.name }))
}


internal fun visibleSlots(
    table: Timetable, entries: List<CourseEntry>, changes: List<ScheduleChange>, week: Int,
): List<CourseSlot> {
    val original = originalWeekSlots(table, entries, changes, week)
    if (table.automationCalendar.isBlank() || week !in 1..table.totalWeeks) return original
    val monday = weekMonday(table, week)
    val days = decodeCalendar(table.automationCalendar).filter { it.date in maxOf(monday, table.firstDay())..monday.plusDays(6) }
        .filterNot(CalendarDay::requiresMapping)
    if (days.isEmpty()) return original
    val replaced = days.map { it.date.dayOfWeek.value }.toSet()
    val weeks = mutableMapOf(week to original)
    return original.filter { it.meeting.day !in replaced } + days.flatMap { override ->
        val sourceWeek = override.week ?: return@flatMap emptyList()
        val source = weeks.getOrPut(sourceWeek) { originalWeekSlots(table, entries, changes, sourceWeek) }
        source.filter { it.meeting.day == override.day }.map { slot ->
            slot.copy(meeting = slot.meeting.copy(day = override.date.dayOfWeek.value))
        }
    }
}

internal fun packingItems(rule: CourseRule, entry: CourseEntry): List<String> =
    distinctItems(itemNames(rule.message) + entry.itemsToBring())

internal fun RuleEvent.packingItems(): List<String> =
    if (courseSlot != null) packingItems(rule, courseSlot.entry)
    else distinctItems(itemNames(rule.message) + checklistCourses.flatMap(CourseEntry::itemsToBring))

internal fun draftFromLanguage(text: String, base: CourseRule, courseNames: List<CourseEntry>): CourseRule? {
    val normalized = text.trim()
    if (normalized.isEmpty()) return null
    fun matches(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE).containsMatchIn(normalized)
    val kind = when {
        matches("""闹钟|叫醒|起床|\balarm\b|\bwake(?: me)?\b""") -> RuleKind.Alarm
        matches("""清单|打包|\b(?:checklist|pack|packing)\b""") -> RuleKind.Checklist
        matches("""倒计时|实况|\b(?:countdown|live notification)\b""") -> RuleKind.Live
        matches("""提醒|通知|\b(?:remind|reminder|notify|notification)\b""") -> RuleKind.Reminder
        else -> return null
    }
    fun minutes(key: String): Int? =
        Regex("$key\\s*(\\d{1,4})\\s*(?:分(?:钟)?)?")
            .find(normalized)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it <= 1440 }

    val matched = courseNames.filter { normalized.contains(it.course.name, ignoreCase = true) }.maxByOrNull { it.course.name.length }
    val requestedOffset = minutes("(?:提前|课前|上课前)") ?: Regex(
        """\b(\d{1,4})\s*(?:minutes?|mins?|m)\s+(?:early|before)\b""", RegexOption.IGNORE_CASE,
    ).find(normalized)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it <= 1440 }
    val offset = requestedOffset ?: base.leadMinutes
    val prep = minutes("准备") ?: englishRuleMinutes(normalized, "preparation|prep")
    val walk = minutes("(?:步行|走路|通勤)") ?: englishRuleMinutes(normalized, "travel|commute|walk")
    val buffer = minutes("(?:预留|缓冲)") ?: englishRuleMinutes(normalized, "buffer")
    val body = Regex("(?:提醒(?:我)?|清单[:：]?|包括)\\s*(.+)$").find(normalized)?.groupValues?.get(1)
        ?.trim(' ', '。', '：', ':').orEmpty().ifBlank {
            Regex("""\b(?:remind me to\s+|checklist:\s*|include\s+|pack\s+)(.+)$""", RegexOption.IGNORE_CASE)
                .find(normalized)?.groupValues?.get(1).orEmpty()
        }
    val explicitAlarmOffset = kind == RuleKind.Alarm && requestedOffset != null && prep == null && walk == null && buffer == null
    val firstClass = matches("""首节|第一节|首堂|\bfirst\b""")
    val revised = base.copy(
        courseId = matched?.course?.id ?: base.courseId,
        kind = kind.name,
        leadMinutes = offset,
        prepMinutes = prep ?: if (explicitAlarmOffset) offset else base.prepMinutes,
        walkMinutes = walk ?: if (explicitAlarmOffset) 0 else base.walkMinutes,
        bufferMinutes = buffer ?: if (explicitAlarmOffset) 0 else base.bufferMinutes,
        message = body.ifBlank { base.message },
        automation = base.options.copy(trigger = when {
            firstClass && matches("""上午|\bmorning\b""") -> RuleTrigger.FirstMorning
            firstClass && matches("""下午|\bafternoon\b""") -> RuleTrigger.FirstAfternoon
            firstClass -> RuleTrigger.FirstClass
            matches("""最后一节|\blast\s+class\b""") -> RuleTrigger.LastClass
            else -> base.options.trigger
        }).encode(),
    )
    return revised.takeIf(CourseRule::isValid)
}

private fun englishRuleMinutes(text: String, labels: String): Int? =
    Regex("""\b(?:$labels)\s*:?\s*(\d{1,4})\s*(?:minutes?|mins?|m)\b""", RegexOption.IGNORE_CASE)
        .find(text)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it <= 1440 }
