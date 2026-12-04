// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import java.time.*
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

private data class CalendarProperty(val name: String, val value: String, val parameters: Map<String, String>)
private data class CalendarTime(val value: ZonedDateTime, val allDay: Boolean)
private data class CalendarOccurrence(
    val key: String, val title: String, val place: String, val notes: String,
    val start: LocalDateTime, val end: LocalDateTime?, val allDay: Boolean,
)
private val calendarDateTime = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss")
private val exportedClassDate = Regex("-\\d{4}-\\d{2}-\\d{2}@njuschedulex$")
private val calendarEscape = Regex("\\\\([nN,;\\\\])")

internal fun readCalendarFile(input: String, fallbackName: String, zone: ZoneId = ZoneId.systemDefault()): IncomingSchedule {
    val lines = mutableListOf<StringBuilder>()
    input.removePrefix("\uFEFF").lineSequence().forEach { line ->
        if (line.startsWith(' ') || line.startsWith('\t')) lines.lastOrNull()?.append(line.substring(1))
        else if (line.isNotBlank()) lines += StringBuilder(line)
    }
    require(lines.firstOrNull()?.toString().equals("BEGIN:VCALENDAR", true) &&
        lines.lastOrNull()?.toString().equals("END:VCALENDAR", true))
    var name = fallbackName
    val events = mutableListOf<List<CalendarProperty>>()
    val components = mutableListOf<String>()
    var event = mutableListOf<CalendarProperty>()
    for (folded in lines) {
        val line = folded.toString()
        val head = line.substringBefore(':').split(';')
        val field = head.first().uppercase()
        val value = line.substringAfter(':', "")
        when {
            field == "BEGIN" -> {
                components += value.uppercase()
                if (components == listOf("VCALENDAR", "VEVENT")) event = mutableListOf()
            }
            field == "END" -> {
                require(components.lastOrNull() == value.uppercase())
                if (components == listOf("VCALENDAR", "VEVENT")) events += event
                components.removeAt(components.lastIndex)
            }
            components == listOf("VCALENDAR") && field in setOf("NAME", "X-WR-CALNAME") ->
                name = calendarText(value).trim().ifBlank { name }
            components == listOf("VCALENDAR", "VEVENT") ->
                event += CalendarProperty(field, value, head.drop(1).associate { it.substringBefore('=').uppercase() to it.substringAfter('=').trim('"') })
        }
    }
    require(events.size in 1..10_000)
    val firstDate = events.mapNotNull { fields ->
        fields.firstOrNull { it.name == "DTSTART" }?.let {
            runCatching { calendarTime(it, zone).value.withZoneSameInstant(zone).toLocalDate() }.getOrNull()
        }
    }.minOrNull() ?: error("Calendar has no dates")
    val monday = firstDate.minusDays(firstDate.dayOfWeek.value - 1L)
    val until = monday.plusWeeks(teachingWeeks.last.toLong())
    val exceptions = events.filter { fields -> fields.any { it.name == "RECURRENCE-ID" } }.groupBy { fields ->
        fields.firstOrNull { it.name == "UID" }?.value
    }
    var warnings = 0
    val occurrences = mutableListOf<CalendarOccurrence>()
    for ((index, fields) in events.withIndex()) {
        if (fields.any { it.name == "STATUS" && it.value.equals("CANCELLED", true) }) continue
        fun field(name: String) = fields.firstOrNull { it.name == name }
        val parsed = runCatching {
            val beginning = calendarTime(checkNotNull(field("DTSTART")), zone)
            val end = field("DTEND")?.let { calendarTime(it, beginning.value.zone).value }
                ?: field("DURATION")?.let { beginning.value.plus(Duration.parse(it.value)) }
            require(end == null || end > beginning.value)
            val duration = end?.let { Duration.between(beginning.value, it) }
            val uid = field("UID")?.value
            val localStart = beginning.value.toLocalDate()
            val title = calendarText(checkNotNull(field("SUMMARY")).value).trim()
            require(title.isNotEmpty())
            val rule = field("RRULE")
            val dates = if (rule == null) listOf(beginning.value) else {
                val recurrence = runCatching { calendarRecurrence(rule.value, beginning, until) }.getOrNull()
                if (recurrence == null || recurrence.second) warnings++
                recurrence?.first ?: listOf(beginning.value)
            }
            fun datesFor(name: String) = fields.filter { it.name == name }.flatMap { property ->
                property.value.split(',').map { calendarTime(property.copy(value = it), beginning.value.zone).value }
            }
            val excluded = datesFor("EXDATE") + if (field("RECURRENCE-ID") == null && uid != null) {
                exceptions[uid].orEmpty().mapNotNull { override ->
                    override.firstOrNull { it.name == "RECURRENCE-ID" }?.let {
                        runCatching { calendarTime(it, beginning.value.zone).value }.getOrNull()
                    }
                }
            } else emptyList()
            val excludedInstants = excluded.mapTo(mutableSetOf(), ZonedDateTime::toInstant)
            val key = uid?.replace(exportedClassDate, "@njuschedulex")
                ?: "$title|$localStart|$index"
            val place = calendarText(field("LOCATION")?.value.orEmpty())
            val notes = calendarText(field("DESCRIPTION")?.value.orEmpty())
            (dates + datesFor("RDATE")).distinctBy(ZonedDateTime::toInstant).filterNot { it.toInstant() in excludedInstants }.mapNotNull { time ->
                val start = (if (beginning.allDay) time else time.withZoneSameInstant(zone)).toLocalDateTime()
                val finish = duration?.let { time.plus(it).let { endTime ->
                    (if (beginning.allDay) endTime else endTime.withZoneSameInstant(zone)).toLocalDateTime()
                } }
                if (start.toLocalDate() !in monday..<until) {
                    warnings++
                    null
                } else CalendarOccurrence("ics:$key", title, place, notes, start, finish, beginning.allDay)
            }
        }.getOrElse { warnings++; emptyList() }
        occurrences += parsed
        require(occurrences.size <= 10_000)
    }
    require(occurrences.isNotEmpty())
    fun CalendarOccurrence.fitsGrid(): Boolean = !allDay && end != null && start < end && start.toLocalDate() == end.toLocalDate() &&
        start.second == 0 && end.second == 0
    val boundaryChanges = sortedMapOf<LocalTime, Int>()
    occurrences.filter { it.fitsGrid() }.forEach { occurrence ->
        val start = occurrence.start.toLocalTime()
        val end = checkNotNull(occurrence.end).toLocalTime()
        boundaryChanges[start] = boundaryChanges.getOrDefault(start, 0) + 1
        boundaryChanges[end] = boundaryChanges.getOrDefault(end, 0) - 1
    }
    var active = 0
    val ranges = boundaryChanges.keys.zipWithNext().filter { (start, _) ->
        active += boundaryChanges.getValue(start)
        active > 0
    }
    if (ranges.size > 30) throw CalendarTooManyPeriods()
    val starts = ranges.mapIndexed { index, (start, _) -> start to index + 1 }.toMap()
    val ends = ranges.mapIndexed { index, (_, end) -> end to index + 1 }.toMap()
    val courses = occurrences.groupBy(CalendarOccurrence::key).map { (key, group) ->
        val first = group.first()
        val notes = group.flatMap { item ->
            val timing = if (item.fitsGrid()) "" else if (item.allDay) {
                val lastDay = item.end?.toLocalDate()?.minusDays(1)
                if (lastDay == null || lastDay == item.start.toLocalDate()) item.start.toLocalDate().toString()
                else "${item.start.toLocalDate()} – $lastDay"
            } else listOfNotNull(item.start, item.end).joinToString(" – ") { it.toString().replace('T', ' ') }
            listOf(item.notes, listOf(timing, item.place).filter(String::isNotBlank).joinToString(" · ").takeIf { timing.isNotBlank() }.orEmpty())
        }.filter(String::isNotBlank).distinct().joinToString("\n")
        val meetings = group.filter { it.fitsGrid() }.groupBy { item ->
            Meeting(day = item.start.dayOfWeek.value, start = starts.getValue(item.start.toLocalTime()),
                end = ends.getValue(checkNotNull(item.end).toLocalTime()), place = item.place, weeks = "")
        }.map { (meeting, sessions) ->
            val weeks = sessions.map { ChronoUnit.WEEKS.between(monday, it.start.toLocalDate()) + 1 }.distinct().sorted()
            meeting.copy(weeks = weeks.joinToString(","))
        }
        PlannedCourse(Course(tableId = 0, sourceKey = key, name = first.title, sourceNotes = notes), meetings)
    }
    val weeks = occurrences.maxOf { ChronoUnit.WEEKS.between(monday, it.start.toLocalDate()).toInt() + 1 }
    return IncomingSchedule(name.take(100), courses, warnings, monday.toString(), weeks,
        ranges.map { (start, end) -> "$start-$end" }.takeIf(List<String>::isNotEmpty))
}

internal class CalendarTooManyPeriods : IllegalArgumentException()

private fun calendarTime(property: CalendarProperty, zone: ZoneId): CalendarTime {
    val raw = property.value
    if (property.parameters["VALUE"] == "DATE" || raw.length == 8) {
        return CalendarTime(LocalDate.parse(raw, DateTimeFormatter.BASIC_ISO_DATE).atStartOfDay(zone), true)
    }
    val local = LocalDateTime.parse(raw.removeSuffix("Z"), calendarDateTime)
    val actualZone = if (raw.endsWith('Z')) ZoneOffset.UTC else property.parameters["TZID"]?.let(ZoneId::of) ?: zone
    return CalendarTime(local.atZone(actualZone), false)
}

private fun calendarRecurrence(value: String, start: CalendarTime, limit: LocalDate): Pair<List<ZonedDateTime>, Boolean> {
    val options = value.split(';').associate { it.substringBefore('=') to it.substringAfter('=') }
    require(options.keys.all { it in setOf("FREQ", "INTERVAL", "COUNT", "UNTIL", "BYDAY", "WKST") })
    val frequency = options.getValue("FREQ")
    require(frequency == "DAILY" || frequency == "WEEKLY")
    val days = DayOfWeek.entries.associateBy { it.name.take(2) }
    val first = start.value.toLocalDate()
    val weekStart = options["WKST"]?.let(days::getValue) ?: DayOfWeek.MONDAY
    val firstWeek = first.minusDays(Math.floorMod(first.dayOfWeek.value - weekStart.value, 7).toLong())
    val weekdays = options["BYDAY"]?.split(',')?.map(days::getValue)?.toSet()
        ?: if (frequency == "WEEKLY") setOf(first.dayOfWeek) else DayOfWeek.entries.toSet()
    val interval = (options["INTERVAL"]?.toInt() ?: 1).also { require(it > 0) }
    val count = options["COUNT"]?.toInt()?.also { require(it > 0) }
    val until = options["UNTIL"]?.let { calendarTime(CalendarProperty("UNTIL", it, emptyMap()), start.value.zone) }
    val end = until?.value
    fun beforeEnd(time: ZonedDateTime) = end == null || if (until.allDay) time.toLocalDate() <= end.toLocalDate() else !time.isAfter(end)
    val expanded = generateSequence(first) { it.plusDays(1) }.takeWhile { it < limit }
        .filter { date ->
            val offset = if (frequency == "DAILY") ChronoUnit.DAYS.between(first, date)
                else ChronoUnit.WEEKS.between(firstWeek, date)
            date == first || date.dayOfWeek in weekdays && offset % interval == 0L
        }.map { start.value.plusDays(ChronoUnit.DAYS.between(first, it)) }.takeWhile(::beforeEnd)
        .take(count ?: Int.MAX_VALUE).toList()
    val limited = (count == null || expanded.size < count) && beforeEnd(limit.atStartOfDay(start.value.zone))
    return expanded to limited
}

private fun calendarText(value: String): String = calendarEscape.replace(value) { match ->
    when (match.groupValues[1]) {
        "n", "N" -> "\n"
        else -> match.groupValues[1]
    }
}
