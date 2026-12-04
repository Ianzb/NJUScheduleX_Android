// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import java.time.*
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal data class DatedClass(val date: LocalDate, val week: Int, val lesson: TodayCourse)

internal fun semesterClasses(table: Timetable, entries: List<CourseEntry>, changes: List<ScheduleChange>): List<DatedClass> {
    val periods = table.periodTimes()
    return (1..table.totalWeeks).flatMap { week ->
        val monday = weekMonday(table, week)
        visibleSlots(table, entries, changes, week).filter { it.meeting.day in 1..7 }.map {
            DatedClass(monday.plusDays(it.meeting.day - 1L), week, it.withPeriodTimes(periods))
        }
    }.sortedWith(compareBy({ it.date }, { it.lesson.slot.meeting.start }, { it.lesson.slot.meeting.id }))
}

@Composable
internal fun SemesterProgress(
    table: Timetable, entries: List<CourseEntry>, changes: List<ScheduleChange>, exams: List<Exam>,
    now: LocalDateTime, onWeek: (Int) -> Unit,
) {
    val strings = LocalResources.current
    val classes = remember(table, entries, changes) { semesterClasses(table, entries, changes) }
    val today = now.toLocalDate()
    val nextWeek = today.minusDays(today.dayOfWeek.value - 1L).plusWeeks(1)
    val thisWeek = nextWeek.minusWeeks(1)
    val finishing = remember(classes, thisWeek, nextWeek) {
        classes.groupBy { it.lesson.slot.entry.course.id }.values.count { sessions ->
            sessions.last().date >= thisWeek && sessions.last().date < nextWeek
        }
    }
    Group(strings.getString(R.string.semester_progress)) {
        if (classes.isEmpty()) Description(strings.getString(R.string.semester_no_classes))
        else Box(Modifier.fillMaxWidth().padding(vertical = 18.dp), contentAlignment = Alignment.Center) {
            SemesterProgressRing(classes, now, 112.dp)
        }
        if (finishing > 0) Description(strings.getString(R.string.semester_finishing_courses, finishing))
        if (exams.isNotEmpty()) Description(strings.getString(R.string.semester_next_week_exams,
            exams.count { it.date.dateOrNull()?.let { day -> day >= nextWeek && day < nextWeek.plusWeeks(1) } == true }))
        val next = classes.firstOrNull { it.date > today || it.date == today &&
            it.lesson.start?.let { start -> start > now.toLocalTime() } == true }
        if (next != null) ArrowPreference(title = strings.getString(R.string.semester_next_class),
            summary = listOf(next.lesson.slot.entry.course.name, next.date.toString(), next.lesson.caption(strings)).joinToString(" · "),
            onClick = { onWeek(next.week) })
    }
}

@Composable
internal fun SemesterProgressRing(classes: List<DatedClass>, now: LocalDateTime, size: androidx.compose.ui.unit.Dp) {
    val strings = LocalResources.current
    val progress = remember(classes, now) {
        val completed = classes.count { (date, _, lesson) ->
            date < now.toLocalDate() || date == now.toLocalDate() && lesson.end?.let { it <= now.toLocalTime() } == true
        }
        if (classes.isEmpty()) 0f else completed.toFloat() / classes.size
    }
    val percent = java.text.NumberFormat.getPercentInstance(strings.configuration.locales[0])
        .format((progress * 100).toInt() / 100.0)
    Box(contentAlignment = Alignment.Center) {
        CircularProgressIndicator(progress = { progress }, size = size, strokeWidth = size / 14)
        Text(percent, style = MiuixTheme.textStyles.title2)
    }
}

@Composable
internal fun CalendarExport(table: Timetable, entries: List<CourseEntry>, changes: List<ScheduleChange>, exams: List<Exam>) {
    val context = LocalContext.current
    val strings = LocalResources.current
    val scope = rememberCoroutineScope()
    var includePlace by rememberSaveable { mutableStateOf(true) }
    var includeTeacher by rememberSaveable { mutableStateOf(false) }
    var includeNotes by rememberSaveable { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/calendar")) { uri ->
        if (uri != null) {
            val place = includePlace
            val teacher = includeTeacher
            val notes = includeNotes
            scope.launch {
                val message = try {
                    withContext(Dispatchers.IO) {
                        val content = calendarIcs(table, entries, changes, exams, strings, place, teacher, notes)
                        checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter(Charsets.UTF_8)
                            .use { it.write(content) }
                    }
                    R.string.file_export_ok
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    R.string.file_export_error
                }
                Toast.makeText(context, strings.getString(message), Toast.LENGTH_SHORT).show()
            }
        }
    }
    var showOptions by rememberSaveable { mutableStateOf(false) }
    var pendingFilename by remember { mutableStateOf<String?>(null) }
    val title = strings.getString(R.string.calendar_export)
    ArrowPreference(title = title, onClick = { showOptions = true })
    RetainedDialog(Unit.takeIf { showOptions }) { _, show, finish ->
        GlassDialog(show = show, title = title, backdrop = LocalScheduleBackdrop.current,
            onDismissRequest = { showOptions = false }, onDismissFinished = {
                val filename = pendingFilename
                pendingFilename = null
                finish()
                if (filename != null) export.launch(filename)
            }) {
            DialogScrollColumn(Modifier.heightIn(max = 240.dp)) {
                GlassCard(Modifier.fillMaxWidth()) {
                    SwitchPreference(title = strings.getString(R.string.calendar_include_place), checked = includePlace,
                        onCheckedChange = { includePlace = it })
                    SwitchPreference(title = strings.getString(R.string.calendar_include_teacher), checked = includeTeacher,
                        onCheckedChange = { includeTeacher = it })
                    SwitchPreference(title = strings.getString(R.string.calendar_include_notes), checked = includeNotes,
                        onCheckedChange = { includeNotes = it })
                }
            }
            DialogActions {
                DialogAction(strings.getString(R.string.cancel), { showOptions = false }, Modifier.weight(1f), enabled = show)
                DialogAction(strings.getString(R.string.calendar_save_ics), {
                    val name = table.term.replace(Regex("[^\\p{L}\\p{N}._-]"), "_").take(70).ifBlank { "NJUScheduleX" }
                    pendingFilename = "$name.ics"
                    showOptions = false
                }, Modifier.weight(1f), GlassDialogButtonRole.Primary, enabled = show)
            }
        }
    }
}

internal fun calendarIcs(table: Timetable, entries: List<CourseEntry>, changes: List<ScheduleChange>, exams: List<Exam>,
    strings: android.content.res.Resources, place: Boolean, teacher: Boolean, notes: Boolean,
): String {
    val utc = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss'Z'", java.util.Locale.ROOT).withZone(ZoneOffset.UTC)
    val zone = ZoneId.systemDefault()
    val stamp = utc.format(Instant.now())
    fun dateTime(date: LocalDate, time: LocalTime) = utc.format(date.atTime(time).atZone(zone))
    return buildString {
        fun line(value: String) {
            var bytes = 0
            var index = 0
            while (index < value.length) {
                val point = value.codePointAt(index)
                val text = String(Character.toChars(point))
                val size = text.toByteArray(Charsets.UTF_8).size
                if (bytes + size > 75) {
                    append("\r\n ")
                    bytes = 1
                }
                append(text)
                bytes += size
                index += text.length
            }
            append("\r\n")
        }
        fun event(id: String, title: String, date: LocalDate, start: LocalTime?, end: LocalTime?, room: String, detail: String) {
            line("BEGIN:VEVENT")
            line("UID:${table.id}-$id@njuschedulex")
            line("DTSTAMP:$stamp")
            if (start == null) {
                line("DTSTART;VALUE=DATE:${date.format(DateTimeFormatter.BASIC_ISO_DATE)}")
                line("DTEND;VALUE=DATE:${date.plusDays(1).format(DateTimeFormatter.BASIC_ISO_DATE)}")
            } else {
                line("DTSTART:${dateTime(date, start)}")
                if (end != null && end > start) line("DTEND:${dateTime(date, end)}")
            }
            line("SUMMARY:${icsText(title)}")
            if (place && room.isNotBlank()) line("LOCATION:${icsText(room)}")
            if (detail.isNotBlank()) line("DESCRIPTION:${icsText(detail)}")
            line("END:VEVENT")
        }
        line("BEGIN:VCALENDAR")
        line("VERSION:2.0")
        line("PRODID:-//NJUScheduleX//Semester Calendar//EN")
        line("CALSCALE:GREGORIAN")
        for ((date, _, lesson) in semesterClasses(table, entries, changes)) {
            val start = lesson.start ?: continue
            val entry = lesson.slot.entry
            val detail = listOf(entry.course.teacher.takeIf { teacher }, entry.personal?.notes.takeIf { notes })
                .filterNotNull().filter(String::isNotBlank).joinToString("\n")
            event("class-${entry.course.id}-${lesson.slot.meeting.id}-$date", entry.course.name, date, start,
                lesson.end, lesson.slot.meeting.place, detail)
        }
        for (exam in exams) {
            val date = exam.date.dateOrNull() ?: continue
            event("exam-${exam.id}", exam.displayTitle(entries, strings), date, exam.time?.timeOrNull(),
                exam.endTime?.timeOrNull(), exam.place, if (notes) exam.notes else "")
        }
        line("END:VCALENDAR")
    }
}

internal fun icsText(value: String): String = value.replace("\\", "\\\\").replace("\r\n", "\n").replace('\r', '\n')
    .replace("\n", "\\n").replace(",", "\\,").replace(";", "\\;")
