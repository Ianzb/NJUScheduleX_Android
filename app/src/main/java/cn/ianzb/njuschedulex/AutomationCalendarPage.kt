// SPDX-License-Identifier: AGPL-3.0-only
package cn.ianzb.njuschedulex

import androidx.compose.ui.platform.LocalResources
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.net.URI
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.Add

@Composable
internal fun AutomationCalendarPage(table: Timetable, onSave: suspend (List<CalendarDay>) -> Unit) = PageList {
    val strings = LocalResources.current
    val days = remember(table.automationCalendar) { decodeCalendar(table.automationCalendar) }
    val termStart = LocalDate.parse(table.firstMonday)
    val termEnd = termStart.plusWeeks(table.totalWeeks.toLong()).minusDays(1)
    val years = termStart.year..termEnd.year
    var year by rememberSaveable { mutableIntStateOf(LocalDate.now().year.coerceIn(years)) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    fun update(operation: suspend () -> String) {
        if (busy) return
        busy = true
        feedback = ""
        scope.launch {
            try { feedback = operation() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { feedback = strings.getString(R.string.operation_failed) }
            finally { busy = false }
        }
    }

    Group(strings.getString(R.string.holidays_and_makeup)) {
        Description(strings.getString(R.string.calendar_help))
        NumberPreference(strings.getString(R.string.year), year, years, enabled = !busy) { year = it }
        ArrowPreference(title = strings.getString(R.string.import_public_holidays), summary = strings.getString(R.string.public_holidays_source, year), enabled = !busy, onClick = {
            update {
                val list = getHolidays(year).filter { it.date in termStart..termEnd }
                val manual = days.filter { !it.imported || it.date.year != year }
                val updated = (manual + list.filter { item -> manual.none { it.date == item.date } }).sortedBy { it.date }
                onSave(updated)
                strings.getString(R.string.imported_holiday_dates, list.size)
            }
        })
        if (days.any { it.imported && it.date.year == year }) {
            ArrowPreference(title = strings.getString(R.string.clear_imported_dates), enabled = !busy, onClick = {
                update {
                    onSave(days.filterNot { it.imported && it.date.year == year })
                    strings.getString(R.string.cleared_imported_dates)
                }
            })
        }
        if (feedback.isNotEmpty()) Description(feedback)
        if (busy) Description(strings.getString(R.string.processing))
    }
    PageAction(strings.getString(R.string.add_calendar_override), MiuixIcons.Glass.Add, enabled = !busy) { editing = "" }
    Group(strings.getString(R.string.calendar_overrides_in_year, year)) {
        val inYear = days.filter { it.date.year == year }
        if (inYear.isEmpty()) Description(strings.getString(R.string.no_calendar_overrides))
        inYear.forEach { item ->
            val status = when {
                item.requiresMapping -> strings.getString(R.string.makeup_day_without_schedule)
                item.isHoliday -> strings.getString(R.string.classes_canceled)
                else -> strings.getString(R.string.makeup_day_schedule, item.week, strings.weekday(item.day ?: 1))
            }
            ArrowPreference(title = displayDate(item.date), summary = listOf(item.label, status)
                .filter(String::isNotBlank).joinToString(" · "), enabled = !busy, onClick = { editing = item.date.toString() })
        }
    }
    val target = editing?.let { selected -> selected to days.firstOrNull { it.date.toString() == selected } }
    RetainedDialog(target) { (selected, original), show, finish ->
        key(selected) {
            CalendarDayEditor(
                table, original, termStart..termEnd, busy, show, finish,
                error = feedback.takeIf { it == strings.getString(R.string.operation_failed) }.orEmpty(),
                close = { if (!busy) { editing = null; feedback = "" } },
                save = { changed ->
                    update {
                        onSave(days.filterNot { it.date == changed.date || it.date == original?.date } + changed)
                        editing = null
                        year = changed.date.year
                        strings.getString(R.string.calendar_override_saved)
                    }
                },
                delete = {
                    update {
                        onSave(days.filterNot { it.date == original?.date })
                        editing = null
                        strings.getString(R.string.calendar_override_removed)
                    }
                },
            )
        }
    }
}

@Composable
private fun CalendarDayEditor(
    table: Timetable, original: CalendarDay?, dates: ClosedRange<LocalDate>, busy: Boolean, show: Boolean, finish: () -> Unit, error: String,
    close: () -> Unit, save: (CalendarDay) -> Unit, delete: () -> Unit,
) {
    val strings = LocalResources.current
    var iso by rememberSaveable { mutableStateOf((original?.date ?: LocalDate.now().coerceIn(dates.start, dates.endInclusive)).toString()) }
    val date = LocalDate.parse(iso)
    var label by rememberSaveable { mutableStateOf(original?.label.orEmpty()) }
    var holiday by rememberSaveable { mutableStateOf(original?.isHoliday ?: true) }
    var week by rememberSaveable { mutableIntStateOf(original?.week ?: table.currentWeek(date)) }
    var day by rememberSaveable { mutableIntStateOf(original?.day ?: date.dayOfWeek.value) }
    top.yukonga.miuix.kmp.glass.GlassDialog(show = show, onDismissFinished = finish, title = if (original == null) strings.getString(R.string.add_calendar_override) else strings.getString(R.string.edit_calendar_override),
        onDismissRequest = close, backdrop = LocalScheduleBackdrop.current) {
        DatePreference(strings.getString(R.string.date), date, dates) { iso = it.toString() }
        GlassDropdownPreference(title = strings.getString(R.string.date_schedule), items = listOf(strings.getString(R.string.classes_canceled), strings.getString(R.string.use_selected_timetable)),
            selectedIndex = if (holiday) 0 else 1, onSelectedIndexChange = { holiday = it == 0 }, backdrop = LocalScheduleBackdrop.current)
        ExpandableContent(!holiday) {
            NumberPreference(strings.getString(R.string.use_timetable_week), week, 1..table.totalWeeks, label = { strings.getString(R.string.week_number, it) }) { week = it }
            GlassDropdownPreference(title = strings.getString(R.string.use_timetable_weekday), items = strings.weekdays(), selectedIndex = day - 1,
                onSelectedIndexChange = { day = it + 1 }, backdrop = LocalScheduleBackdrop.current)
        }
        Input(strings.getString(R.string.optional_name), label) { label = it.take(100) }
        if (error.isNotBlank()) FieldError(error)
        DialogActions {
            DialogAction(strings.getString(R.string.cancel), close, Modifier.weight(1f), enabled = show && !busy)
            if (original != null) DialogAction(strings.getString(R.string.remove), delete, Modifier.weight(1f), enabled = show && !busy)
            DialogAction(strings.getString(R.string.save), {
                save(CalendarDay(date, label.trim(), week.takeUnless { holiday }, day.takeUnless { holiday }))
            }, Modifier.weight(1f), role = GlassDialogButtonRole.Primary, enabled = show && !busy)
        }
    }
}

private suspend fun getHolidays(year: Int): List<CalendarDay> = withContext(Dispatchers.IO) {
    val connection = URI("https://raw.githubusercontent.com/NateScarlet/holiday-cn/master/$year.json").toURL().openConnection()
    connection.connectTimeout = 8000
    connection.readTimeout = 8000
    connection.getInputStream().use { stream ->
        decodePublicHolidays(String(stream.readNBytes(128_000), Charsets.UTF_8), year)
    }
}

internal fun decodePublicHolidays(json: String, year: Int): List<CalendarDay> {
    val data = JSONObject(json)
    require(data.getInt("year") == year)
    val rows = data.getJSONArray("days")
    require(rows.length() in 1..366)
    return (0 until rows.length()).map { index ->
        val row = rows.getJSONObject(index)
        val date = LocalDate.parse(row.getString("date"))
        require(date.year == year)
        CalendarDay(date, row.getString("name").take(100), imported = true, requiresMapping = !row.getBoolean("isOffDay"))
    }.distinctBy(CalendarDay::date)
}

private val automationDateFormat = java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm")

internal fun formatAutomationTime(at: java.time.Instant): String =
    at.atZone(java.time.ZoneId.systemDefault()).format(automationDateFormat)

internal fun eventSummary(event: RuleEvent): String =
    listOfNotNull(formatAutomationTime(event.trigger), event.courseName)
        .joinToString(" · ")

internal fun ruleTimeSummary(rule: CourseRule, strings: android.content.res.Resources): String {
    val options = rule.options
    if (options.trigger.usesClock || options.useFixedAlarmTime) return options.clock.toString()
    val starts = when (options.timing) {
        ClassTiming.AtStart, ClassTiming.AtEnd -> strings.getString(options.timing.labelRes)
        else -> strings.getString(R.string.class_timing_offset, strings.getString(options.timing.labelRes), rule.minutesBefore())
    }
    if (!rule.action.controlsQuiet) return starts
    val ends = when (options.quietEnd) {
        QuietEnd.AtEnd -> strings.getString(R.string.quiet_end_at_class_end)
        QuietEnd.BeforeEnd -> strings.getString(R.string.quiet_end_before_class_end, options.quietEndMinutes)
        QuietEnd.AfterEnd -> strings.getString(R.string.quiet_end_after_class_end, options.quietEndMinutes)
        QuietEnd.AfterActivation -> strings.getString(R.string.quiet_duration_minutes, options.quietEndMinutes)
        QuietEnd.AtTime -> strings.getString(R.string.quiet_release_at, options.quietEndClock)
    }
    return "$starts · $ends"
}
