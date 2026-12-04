// SPDX-License-Identifier: Apache-2.0

package cn.ianzb.njuschedulex

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import top.yukonga.miuix.kmp.basic.NumberPicker
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.ChevronBackward
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal fun firstMondayForWeek(today: LocalDate, currentWeek: Int): LocalDate {
    require(currentWeek in teachingWeeks)
    return currentMonday(today).minusWeeks((currentWeek - 1).toLong())
}

private enum class FirstWeekPicker { Calendar, Week }

@Composable
internal fun FirstWeekPreferences(firstDay: LocalDate?, enabled: Boolean, totalWeeks: Int, anyDay: Boolean = false, onChange: (LocalDate) -> Unit) {
    val today = LocalDate.now()
    val focusManager = LocalFocusManager.current
    val currentWeek = firstDay?.let { ChronoUnit.WEEKS.between(currentMonday(it), currentMonday(today)) + 1 }
        ?.takeIf { it in 1L..totalWeeks.toLong() }?.toInt()
    var picker by rememberSaveable { mutableStateOf<FirstWeekPicker?>(null) }

    ArrowPreference(
        title = stringResource(if (anyDay) R.string.timetable_first_day else R.string.first_monday),
        summary = firstDay?.let { displayDate(it) } ?: stringResource(R.string.choose_first_monday),
        enabled = enabled,
        onClick = { focusManager.clearFocus(); picker = FirstWeekPicker.Calendar },
    )
    ArrowPreference(
        title = stringResource(R.string.set_current_week),
        summary = currentWeek?.let { stringResource(R.string.teaching_week_number, it) },
        enabled = enabled,
        onClick = { focusManager.clearFocus(); picker = FirstWeekPicker.Week },
    )

    RetainedDialog(picker?.takeIf { it == FirstWeekPicker.Calendar }) { _, show, finish ->
        CalendarDateDialog(firstDay ?: currentMonday(today), mondaysOnly = !anyDay,
            titleRes = R.string.timetable_first_day.takeIf { anyDay },
            onClose = { picker = null }, show = show, finish = finish) {
            onChange(it)
            picker = null
        }
    }
    RetainedDialog(picker?.takeIf { it == FirstWeekPicker.Week }) { mode, show, finish ->
        var week by rememberSaveable(mode) { mutableIntStateOf(currentWeek ?: 1) }
        val choice = firstMondayForWeek(today, week).plusDays((firstDay?.dayOfWeek?.value?.minus(1) ?: 0).toLong())
        val compact = LocalConfiguration.current.screenHeightDp < 480
        GlassDialog(
            show = show, onDismissFinished = finish, backdrop = LocalScheduleBackdrop.current,
            title = stringResource(R.string.set_current_week),
            summary = stringResource(if (anyDay) R.string.timetable_first_day_result else R.string.first_monday_result, displayDate(choice)),
            onDismissRequest = { picker = null },
            largeScreen = true.takeIf { compact },
            insideMargin = DpSize(24.dp, if (compact) 12.dp else 24.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val weekFormat = LocalResources.current.getString(R.string.teaching_week_number)
                NumberPicker(
                    value = week, onValueChange = { week = it }, range = 1..totalWeeks,
                    label = { weekFormat.format(it) }, modifier = Modifier.fillMaxWidth(),
                    visibleItemCount = 3, itemHeight = if (compact) 32.dp else 45.dp,
                )
                DialogActions {
                    DialogAction(stringResource(R.string.cancel_first_week), { picker = null }, Modifier.weight(1f))
                    DialogAction(stringResource(R.string.confirm_first_week), {
                        onChange(choice)
                        picker = null
                    }, Modifier.weight(1f), GlassDialogButtonRole.Primary)
                }
            }
        }
    }
}

@Composable
internal fun CalendarDateDialog(
    initial: LocalDate,
    onClose: () -> Unit,
    mondaysOnly: Boolean = false,
    dates: ClosedRange<LocalDate>? = null,
    show: Boolean, finish: () -> Unit,
    titleRes: Int? = null,
    onSelect: (LocalDate) -> Unit,
) {
    var date by rememberSaveable { mutableLongStateOf(initial.toEpochDay()) }
    val choice = LocalDate.ofEpochDay(date)
    val height = LocalConfiguration.current.screenHeightDp
    val compact = height < 480
    val calendarSize = if (compact) Modifier.heightIn(max = (height * 2 / 3 - 150).coerceAtLeast(80).dp) else Modifier
    GlassDialog(
        show = show, onDismissFinished = finish,
        title = stringResource(titleRes ?: if (mondaysOnly) R.string.choose_first_monday else R.string.choose_calendar_date),
        summary = if (mondaysOnly) stringResource(R.string.only_mondays) else displayDate(choice),
        backdrop = LocalScheduleBackdrop.current,
        onDismissRequest = onClose,
        largeScreen = true.takeIf { compact },
        insideMargin = DpSize(24.dp, if (compact) 12.dp else 24.dp),
    ) {
        DialogScrollColumn(calendarSize) {
            GlassCard(Modifier.fillMaxWidth()) {
                CalendarMonth(choice, mondaysOnly, dates) { date = it.toEpochDay() }
            }
        }
        DialogActions {
            DialogAction(stringResource(R.string.cancel_first_week), onClose, Modifier.weight(1f), enabled = show)
            DialogAction(stringResource(R.string.confirm_first_week), { onSelect(choice) },
                Modifier.weight(1f), GlassDialogButtonRole.Primary, enabled = show)
        }
    }
}

@Composable
private fun CalendarMonth(selected: LocalDate, mondaysOnly: Boolean, dates: ClosedRange<LocalDate>?, onSelect: (LocalDate) -> Unit) {
    val locale = LocalResources.current.configuration.locales[0]
    var monthDate by rememberSaveable { mutableLongStateOf(selected.withDayOfMonth(1).toEpochDay()) }
    val month = YearMonth.from(LocalDate.ofEpochDay(monthDate))
    val first = month.atDay(1)
    val offset = first.dayOfWeek.value - 1

    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            MonthArrow(previous = true, label = stringResource(R.string.previous_month)) {
                monthDate = LocalDate.ofEpochDay(monthDate).minusMonths(1).toEpochDay()
            }
            Text(
                stringResource(R.string.calendar_month, month.month.getDisplayName(TextStyle.FULL, locale), month.year),
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                style = MiuixTheme.textStyles.body1,
            )
            MonthArrow(previous = false, label = stringResource(R.string.next_month)) {
                monthDate = LocalDate.ofEpochDay(monthDate).plusMonths(1).toEpochDay()
            }
        }
        Row(Modifier.fillMaxWidth()) {
            DayOfWeek.entries.forEach { day ->
                Box(Modifier.weight(1f).height(24.dp), contentAlignment = Alignment.Center) {
                    Text(day.getDisplayName(TextStyle.SHORT, locale), maxLines = 1, style = MiuixTheme.textStyles.body2)
                }
            }
        }
        // Keep the centered dialog and its month controls stationary across month lengths.
        repeat(6) { row ->
            Row(Modifier.fillMaxWidth()) {
                repeat(7) { column ->
                    val day = row * 7 + column - offset + 1
                    val date = if (day in 1..month.lengthOfMonth()) month.atDay(day) else null
                    Box(Modifier.weight(1f).height(36.dp), contentAlignment = Alignment.Center) {
                        if (date != null) {
                            val enabled = (!mondaysOnly || column == 0) && (dates == null || date in dates)
                            val chosen = date == selected
                            val label = displayDate(date)
                            val colors = MiuixTheme.colorScheme
                            if (enabled) {
                                TextButton(
                                    text = day.toString(), onClick = { onSelect(date) },
                                    modifier = Modifier.fillMaxWidth().semantics {
                                        contentDescription = label
                                        this.selected = chosen
                                    },
                                    minWidth = 0.dp, minHeight = 32.dp, insideMargin = PaddingValues(0.dp),
                                    cornerRadius = 16.dp, textStyle = MiuixTheme.textStyles.body2,
                                    colors = if (chosen) ButtonDefaults.textButtonColorsPrimary() else
                                        ButtonDefaults.textButtonColors(color = Color.Transparent, textColor = colors.primary),
                                )
                            } else {
                                Text(day.toString(), color = colors.onSurfaceVariantSummary, style = MiuixTheme.textStyles.body2)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthArrow(previous: Boolean, label: String, onClick: () -> Unit) {
    val pointsLeft = previous == (LocalLayoutDirection.current == LayoutDirection.Ltr)
    GlassIconButton(onClick = onClick, size = 44.dp, shadow = null,
        modifier = Modifier.semantics { contentDescription = label }) {
        Icon(MiuixIcons.Glass.ChevronBackward, contentDescription = null,
            modifier = Modifier.size(24.dp).graphicsLayer { scaleX = if (pointsLeft) 1f else -1f },
            tint = MiuixTheme.colorScheme.onSurface)
    }
}
@Composable
internal fun displayDate(date: LocalDate): String = date.format(
    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(LocalResources.current.configuration.locales[0]),
)
