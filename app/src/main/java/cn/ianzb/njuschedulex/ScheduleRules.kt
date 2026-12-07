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
    Live(R.string.live_notification),
    Quiet(R.string.class_quiet_rules),
    DoNotDisturb(R.string.class_quiet_rules),
    Summary(R.string.course_field_summary);

    val controlsQuiet get() = this == Quiet || this == DoNotDisturb
}

private const val LegacyChecklist = "Checklist"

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
    internal val action: RuleKind get() = if (kind == LegacyChecklist) RuleKind.Reminder else RuleKind.valueOf(kind)
    internal fun title(strings: android.content.res.Resources): String = name.ifBlank { strings.getString(action.labelRes) }
    internal val options get() = AutomationOptions.decode(automation)
    fun minutesBefore(): Int =
        if (action == RuleKind.Alarm) prepMinutes + walkMinutes + bufferMinutes else leadMinutes

    fun isValid(): Boolean = (kind == LegacyChecklist || RuleKind.entries.any { it.name == kind }) &&
        name.length <= 60 && sortOrder >= 0 &&
        leadMinutes in 0..1440 && prepMinutes in 0..1440 && walkMinutes in 0..1440 &&
        bufferMinutes in 0..1440 && prepMinutes + walkMinutes + bufferMinutes <= 1440 &&
        runCatching { options.validFor(action) }.getOrDefault(false)

    internal fun withNotificationTemplate(strings: android.content.res.Resources? = null): CourseRule {
        if (kind != LegacyChecklist) return this
        val options = options
        return copy(kind = RuleKind.Reminder.name,
            message = (itemNames(message) + suppliesToken(strings)).joinToString("\n"),
            automation = options.copy(
                summaryRange = if (options.trigger.usesClock) SummaryRange.Today else SummaryRange.TriggerClass,
            ).encode())
    }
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
    val skippedRuns: Set<String> = emptySet(),
)

internal data class CourseSlot(val entry: CourseEntry, val meeting: Meeting)
internal data class RuleEvent(
    val rule: CourseRule,
    val courseSlot: CourseSlot?,
    val starts: Instant,
    val ends: Instant,
    val trigger: Instant,
    val summary: String? = null,
    val summaryValues: Map<String, String> = emptyMap(),
    val summaryCourses: List<String> = emptyList(),
    val summaryCourseIds: Set<Long> = emptySet(),
    val triggerCourseIds: Set<Long> = emptySet(),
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

internal fun suppliesToken(strings: android.content.res.Resources? = null): String =
    SummaryField("preset:$SuppliesField", strings?.getString(R.string.items) ?: "物品", SummaryFieldGroup.Timetable)
        .notificationToken(if (strings?.configuration?.locales?.get(0)?.language == "en") "summary" else "汇总")
