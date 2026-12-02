// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import java.time.LocalDate
import java.time.LocalTime
import org.json.JSONArray
import org.json.JSONObject

internal enum class RuleTrigger(val labelRes: Int) {
    AllClasses(R.string.trigger_every_class), FirstClass(R.string.trigger_first_class), FirstMorning(R.string.trigger_first_morning),
    FirstAfternoon(R.string.trigger_first_afternoon), LastClass(R.string.trigger_last_class),
    AtTime(R.string.trigger_at_time), AtTimeOnClassDay(R.string.trigger_on_class_days), AtTimeOnFreeDay(R.string.trigger_on_free_days),
    LastMorning(R.string.trigger_last_morning), LastAfternoon(R.string.trigger_last_afternoon), NthClass(R.string.trigger_nth_class);

    val usesClock get() = this == AtTime || this == AtTimeOnClassDay || this == AtTimeOnFreeDay
    val selectsOneClass get() = !usesClock && this != AllClasses
    val usesAfternoonCutoff get() = this == FirstMorning || this == FirstAfternoon || this == LastMorning || this == LastAfternoon
}

internal enum class ClassTiming(val labelRes: Int) {
    BeforeStart(R.string.before_class), AtStart(R.string.at_class_start), BeforeEnd(R.string.before_class_ends), AtEnd(R.string.at_class_end), AfterEnd(R.string.after_class)
}

internal enum class SummaryRange(val labelRes: Int) {
    Today(R.string.same_day), Tomorrow(R.string.next_day), ThisWeek(R.string.this_week), NextDays(R.string.next_days),
    AfterNotification(R.string.summary_after_notification), TriggerClass(R.string.summary_trigger_class),
}

internal enum class QuietEnd(val labelRes: Int) {
    AtEnd(R.string.at_class_end), BeforeEnd(R.string.before_class_ends), AfterEnd(R.string.after_class), AfterActivation(R.string.after_activation), AtTime(R.string.fixed_time_on_class_day);

    val needsClass get() = this == AtEnd || this == BeforeEnd || this == AfterEnd
}

internal enum class LivePhase(val labelRes: Int, val detailRes: Int) {
    Before(R.string.before_class, R.string.before_class_notification_default),
    InClass(R.string.in_class, R.string.during_class_notification_default),
    After(R.string.after_class, R.string.class_has_ended);

    val title: String get() = LivePlaceholder.Course.chineseToken
}

internal enum class IslandField(val label: Int) {
    Left(R.string.island_left), Right(R.string.island_right),
    ExpandedTitle(R.string.island_expanded_title), Secondary(R.string.island_secondary),
    SecondaryExtra(R.string.island_secondary_extra), StatusLabel(R.string.island_status_label),
    StatusValue(R.string.island_status_value), LocationLabel(R.string.island_location_label),
    LocationValue(R.string.island_location_value),
}

internal data class IslandDetail(val caption: String, val value: String)

internal enum class ExpandedIslandIcon(val label: Int) {
    None(R.string.week_field_none),
    Course(R.string.island_icon_course),
    App(R.string.island_icon_app),
}

internal data class LiveText(
    val title: String = "",
    val detail: String = "",
    val chip: String = "",
    val publicText: String = "",
    val island: Map<IslandField, String> = emptyMap(),
    val islandIcon: Boolean = true,
    val highlightLeft: Boolean = false,
    val highlightRight: Boolean = true,
    val moreSecondary: List<String> = emptyList(),
    val moreDetails: List<IslandDetail> = emptyList(),
    val expandedIcon: ExpandedIslandIcon = ExpandedIslandIcon.Course,
    val expandedGlow: Boolean = true,
    val expandedGlowArgb: Int? = null,
    val expandedQuietToggle: Boolean = true,
) {
    fun templateTexts(): List<String> =
        listOf(title, detail, chip, publicText) + island.values + moreSecondary +
            moreDetails.flatMap { listOf(it.caption, it.value) }

    fun encode(): JSONObject = JSONObject().put("title", title).put("detail", detail)
        .put("chip", chip).put("public", publicText)
        .put("island", JSONObject().apply {
            IslandField.entries.forEach { field -> island[field]?.let { put(field.name, it) } }
        }).put("islandIcon", islandIcon).put("highlightLeft", highlightLeft).put("highlightRight", highlightRight)
        .put("moreSecondary", JSONArray(moreSecondary))
        .put("moreDetails", JSONArray(moreDetails.map { JSONObject().put("caption", it.caption).put("value", it.value) }))
        .put("expandedIcon", expandedIcon.name).put("expandedGlow", expandedGlow)
        .put("expandedGlowArgb", expandedGlowArgb ?: JSONObject.NULL)
        .put("expandedQuietToggle", expandedQuietToggle)

    companion object {
        const val MaxExtraSecondary = 4
        const val MaxExtraDetails = 4

        fun decode(json: JSONObject): LiveText {
            val fields = json.optJSONObject("island")
            return LiveText(json.optString("title"), json.optString("detail"), json.optString("chip"),
                json.optString("public"), IslandField.entries.mapNotNull { field ->
                    fields?.takeIf { it.has(field.name) }?.optString(field.name)?.let { field to it }
                }.toMap(), json.optBoolean("islandIcon", true), json.optBoolean("highlightLeft", false),
                json.optBoolean("highlightRight", true), json.optJSONArray("moreSecondary")?.let { array ->
                    (0 until array.length()).map(array::getString)
                }.orEmpty(), json.optJSONArray("moreDetails")?.let { array ->
                    (0 until array.length()).map { index ->
                        val detail = array.getJSONObject(index)
                        IslandDetail(detail.optString("caption"), detail.optString("value"))
                    }
                }.orEmpty(), ExpandedIslandIcon.entries.firstOrNull { it.name == json.optString("expandedIcon") }
                    ?: ExpandedIslandIcon.Course, json.optBoolean("expandedGlow", true),
                json.optInt("expandedGlowArgb").takeUnless { json.isNull("expandedGlowArgb") },
                json.optBoolean("expandedQuietToggle", true))
        }
    }
}

internal data class AutomationOptions(
    val trigger: RuleTrigger = RuleTrigger.AllClasses,
    val timing: ClassTiming = ClassTiming.BeforeStart,
    val clock: LocalTime? = null,
    val days: Set<Int> = emptySet(),
    val weeks: Set<Int> = emptySet(),
    val periods: Set<Int> = emptySet(),
    val ignoreHolidays: Boolean = false,
    val useFixedAlarmTime: Boolean = false,
    val afternoon: LocalTime = LocalTime.NOON,
    val classNumber: Int = 2,
    val classStartFrom: LocalTime? = null,
    val classStartUntil: LocalTime? = null,
    val summaryRange: SummaryRange = SummaryRange.Today,
    val summaryDays: Int = 3,
    val summaryHours: Int = 6,
    val summaryFields: Set<String> = emptySet(),
    val quietEnd: QuietEnd = QuietEnd.AtEnd,
    val quietEndMinutes: Int = 15,
    val quietEndClock: LocalTime? = null,
    val liveAfterMinutes: Int = 5,
    val liveChipUntil: LivePhase = LivePhase.After,
    val liveChipMinutes: Int = 5,
    val liveUntil: LivePhase = LivePhase.After,
    val liveTexts: Map<LivePhase, LiveText> = emptyMap(),
) {
    fun encode(): String = if (this == AutomationOptions()) "" else JSONObject().apply {
        put("trigger", trigger.name)
        put("timing", timing.name)
        put("clock", clock?.toString() ?: JSONObject.NULL)
        put("days", JSONArray(days.sorted()))
        put("weeks", JSONArray(weeks.sorted()))
        put("periods", JSONArray(periods.sorted()))
        put("ignoreHolidays", ignoreHolidays)
        put("fixedAlarm", useFixedAlarmTime)
        put("afternoon", afternoon.toString())
        if (classNumber != 2) put("classNumber", classNumber)
        classStartFrom?.let { put("classStartFrom", it.toString()) }
        classStartUntil?.let { put("classStartUntil", it.toString()) }
        put("summaryRange", summaryRange.name)
        put("summaryDays", summaryDays)
        if (summaryHours != 6) put("summaryHours", summaryHours)
        put("summaryFields", JSONArray(summaryFields.sorted()))
        put("quietEnd", quietEnd.name)
        put("quietEndMinutes", quietEndMinutes)
        put("quietEndClock", quietEndClock?.toString() ?: JSONObject.NULL)
        put("liveAfter", liveAfterMinutes)
        put("chipUntil", liveChipUntil.name)
        put("chipMinutes", liveChipMinutes)
        put("liveUntil", liveUntil.name)
        put("liveTexts", liveTexts.encodeLiveTexts())
    }.toString()

    fun validFor(kind: RuleKind): Boolean =
        days.all { it in 1..7 } && weeks.all { it in teachingWeeks } && periods.all { it in 1..30 } &&
            classNumber in 1..30 && (summaryRange != SummaryRange.AfterNotification || summaryHours in 1..24) &&
            (classStartFrom == null || classStartUntil == null || classStartFrom < classStartUntil) &&
            liveAfterMinutes in 0..1440 && liveChipMinutes in 0..1440 &&
            (!kind.controlsQuiet || (quietEndMinutes in 1..1440 && (quietEnd != QuietEnd.AtTime || quietEndClock != null))) &&
            ((!trigger.usesClock && !useFixedAlarmTime) || clock != null) &&
            (kind != RuleKind.Summary || (summaryDays in 1..14 &&
                summaryFields.size in 1..50 && summaryFields.all { it.length in 1..80 })) &&
            (!useFixedAlarmTime || (kind == RuleKind.Alarm && trigger.selectsOneClass)) &&
            liveTexts.values.all {
                it.moreSecondary.size <= LiveText.MaxExtraSecondary && it.moreDetails.size <= LiveText.MaxExtraDetails &&
                    (listOf(it.title, it.detail, it.chip, it.publicText) + it.island.values + it.moreSecondary +
                        it.moreDetails.flatMap { detail -> listOf(detail.caption, detail.value) }).all { text -> text.length <= 180 }
            }

    companion object {
        fun decode(encoded: String): AutomationOptions = if (encoded.isBlank()) AutomationOptions() else {
            val json = JSONObject(encoded)
            fun numbers(key: String) = json.optJSONArray(key)?.let { array ->
                (0 until array.length()).map { array.getInt(it) }.toSet()
            }.orEmpty()
            AutomationOptions(
                trigger = RuleTrigger.valueOf(json.optString("trigger", RuleTrigger.AllClasses.name)),
                timing = ClassTiming.valueOf(json.optString("timing", ClassTiming.BeforeStart.name)),
                clock = if (json.isNull("clock")) null else LocalTime.parse(json.getString("clock")),
                days = numbers("days"), weeks = numbers("weeks"), periods = numbers("periods"),
                ignoreHolidays = json.optBoolean("ignoreHolidays"), useFixedAlarmTime = json.optBoolean("fixedAlarm"),
                afternoon = LocalTime.parse(json.optString("afternoon", "12:00")),
                classNumber = json.optInt("classNumber", 2),
                classStartFrom = json.optString("classStartFrom").takeIf(String::isNotBlank)?.let(LocalTime::parse),
                classStartUntil = json.optString("classStartUntil").takeIf(String::isNotBlank)?.let(LocalTime::parse),
                summaryRange = SummaryRange.valueOf(json.optString("summaryRange", SummaryRange.Today.name)),
                summaryDays = json.optInt("summaryDays", 3),
                summaryHours = json.optInt("summaryHours", 6),
                summaryFields = json.optJSONArray("summaryFields")?.let { array ->
                    (0 until array.length()).map(array::getString).toSet()
                }.orEmpty(),
                quietEnd = QuietEnd.valueOf(json.optString("quietEnd", QuietEnd.AtEnd.name)),
                quietEndMinutes = json.optInt("quietEndMinutes", 15),
                quietEndClock = if (json.isNull("quietEndClock")) null else LocalTime.parse(json.getString("quietEndClock")),
                liveAfterMinutes = json.optInt("liveAfter", 5),
                liveChipUntil = LivePhase.valueOf(json.optString("chipUntil", LivePhase.After.name)),
                liveChipMinutes = json.optInt("chipMinutes", 5),
                liveUntil = LivePhase.valueOf(json.optString("liveUntil", LivePhase.After.name)),
                liveTexts = decodeLiveTexts(json.optJSONObject("liveTexts")),
            )
        }
    }
}

internal fun Map<LivePhase, LiveText>.encodeLiveTexts(): JSONObject = JSONObject().apply {
    forEach { (phase, text) -> put(phase.name, text.encode()) }
}

internal fun decodeLiveTexts(json: JSONObject?): Map<LivePhase, LiveText> =
    LivePhase.entries.mapNotNull { phase ->
        json?.optJSONObject(phase.name)?.let { phase to LiveText.decode(it) }
    }.toMap()

internal data class CalendarDay(
    val date: LocalDate,
    val label: String = "",
    val week: Int? = null,
    val day: Int? = null,
    val imported: Boolean = false,
    val requiresMapping: Boolean = false,
) {
    val isHoliday get() = week == null && !requiresMapping
}

internal fun encodeCalendar(days: List<CalendarDay>): String = if (days.isEmpty()) "" else JSONArray(days.sortedBy { it.date }.map {
    JSONObject().put("date", it.date.toString()).put("label", it.label)
        .put("week", it.week ?: JSONObject.NULL).put("day", it.day ?: JSONObject.NULL).put("imported", it.imported)
        .put("requiresMapping", it.requiresMapping)
}).toString()

internal fun decodeCalendar(value: String): List<CalendarDay> {
    if (value.isBlank()) return emptyList()
    val data = JSONArray(value)
    require(data.length() <= 4000)
    val days = (0 until data.length()).map { index ->
        val row = data.getJSONObject(index)
        val week = if (row.isNull("week")) null else row.getInt("week").also { require(it in teachingWeeks) }
        val day = if (row.isNull("day")) null else row.getInt("day").also { require(it in 1..7) }
        require((week == null) == (day == null))
        val requiresMapping = row.optBoolean("requiresMapping")
        require(!requiresMapping || week == null)
        CalendarDay(LocalDate.parse(row.getString("date")), row.optString("label").take(100), week, day,
            row.optBoolean("imported"), requiresMapping)
    }
    require(days.distinctBy { it.date }.size == days.size)
    return days
}
