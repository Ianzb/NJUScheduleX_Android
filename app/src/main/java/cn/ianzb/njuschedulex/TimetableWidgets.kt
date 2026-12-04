// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.ColorUtils
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle

internal enum class TimetableWidgetRange(
    val titleRes: Int, val provider: Class<out StudyWidgetProvider>, private val length: Int,
) {
    Tomorrow(R.string.widget_tomorrow, TomorrowWidgetProvider::class.java, 1),
    TwoDays(R.string.widget_two_days, TwoDayWidgetProvider::class.java, 2),
    Week(R.string.widget_week, WeekWidgetProvider::class.java, 7);

    fun days(snapshot: RuleSnapshot?, today: LocalDate): List<TimetableWidgetDay> {
        val first = when (this) {
            Tomorrow -> today.plusDays(1)
            TwoDays -> today
            Week -> today.minusDays(today.dayOfWeek.value - 1L)
        }
        val weeks = mutableMapOf<Int, List<CourseSlot>>()
        val table = snapshot?.timetable
        val periods = table?.periodTimes().orEmpty()
        return List(length) { index ->
            val date = first.plusDays(index.toLong())
            val lessons = if (snapshot == null || table == null) emptyList() else {
                val week = academicWeek(table, date)
                weeks.getOrPut(week) { visibleSlots(table, snapshot.entries, snapshot.changes, week) }
                    .filter { it.meeting.day == date.dayOfWeek.value }
                    .sortedBy { it.meeting.start }
                    .map { it.withPeriodTimes(periods) }
            }
            TimetableWidgetDay(date, lessons)
        }
    }
}

internal data class TimetableWidgetDay(val date: LocalDate, val lessons: List<TodayCourse>)

internal fun timetableWidgetViews(
    app: Context, widget: Int, range: TimetableWidgetRange, days: List<TimetableWidgetDay>,
    now: LocalDateTime, font: Float, options: Bundle, timetable: PendingIntent?, courseList: PendingIntent?,
): RemoteViews {
    val strings = app.scheduleResources()
    val dateFormat = DateTimeFormatter.ofPattern("MM/dd")
    val today = now.toLocalDate()
    val compact = range == TimetableWidgetRange.Week
    val rowColor = strings.getColor(R.color.widget_row, null)
    val headerColor = strings.getColor(R.color.widget_chip, null)
    val titleColor = strings.getColor(R.color.widget_title, null)
    val detailColor = strings.getColor(R.color.widget_text, null)

    fun RemoteViews.text(view: Int, label: CharSequence, size: Float) {
        setTextViewText(view, label)
        setTextViewTextSize(view, TypedValue.COMPLEX_UNIT_SP, size)
    }

    fun layout(height: Float): RemoteViews = RemoteViews(app.packageName, R.layout.timetable_widget).apply {
        text(R.id.timetable_widget_title, strings.getString(range.titleRes), font + 2)
        val first = days.first().date.format(dateFormat)
        val last = days.last().date.format(dateFormat)
        text(R.id.timetable_widget_caption, if (first == last) first else "$first–$last", font - 2)
        setOnClickPendingIntent(R.id.timetable_widget_header, timetable)
        setOnClickPendingIntent(R.id.timetable_widget_background, courseList)
        removeAllViews(R.id.timetable_widget_columns)
        val empty = days.all { it.lessons.isEmpty() }
        setViewVisibility(R.id.timetable_widget_empty, if (empty) View.VISIBLE else View.GONE)
        setViewVisibility(R.id.timetable_widget_columns, if (empty) View.GONE else View.VISIBLE)
        if (empty) {
            text(R.id.timetable_widget_empty, strings.getString(
                if (compact) R.string.no_classes_this_week else R.string.widget_no_class), font)
            return@apply
        }
        val lineHeight = if (compact) font * 1.2f + 8 else font * 2.5f + 7
        val rows = ((height - (font * 2.65f + 34)) / lineHeight).toInt().coerceIn(1, 30)
        for (day in days) {
            val column = RemoteViews(app.packageName, R.layout.timetable_widget_day)
            val dayLabel = strings.weekday(day.date.dayOfWeek.value, if (compact) TextStyle.NARROW else TextStyle.SHORT)
            column.text(R.id.timetable_widget_day_title,
                if (compact) dayLabel else "$dayLabel ${day.date.format(dateFormat)}", font - 2)
            column.setContentDescription(R.id.timetable_widget_day_title,
                "${strings.weekday(day.date.dayOfWeek.value)} ${day.date.format(dateFormat)}")
            if (day.date == today) {
                column.setColorStateList(R.id.timetable_widget_day_title, "setBackgroundTintList", ColorStateList.valueOf(headerColor))
            }
            column.setOnClickPendingIntent(R.id.timetable_widget_day_title, timetable)
            val shown = if (day.lessons.size > rows && rows > 1) rows - 1 else rows
            for (lesson in day.lessons.take(shown)) {
                val entry = lesson.slot.entry
                val accent = (entry.personal?.colorArgb ?: entry.automaticAccentArgb()) or (0xFF shl 24)
                val active = day.date == today && lesson.isInProgressAt(now.toLocalTime())
                val background = ColorUtils.blendARGB(rowColor, accent, if (active) 0.72f else 0.35f)
                val foreground = if (ColorUtils.calculateContrast(titleColor, background) >= 4.5) titleColor
                    else if (ColorUtils.calculateContrast(Color.BLACK, background) >= 4.5) Color.BLACK else Color.WHITE
                val cell = RemoteViews(app.packageName, R.layout.timetable_widget_lesson)
                cell.setColorStateList(R.id.timetable_widget_card, "setBackgroundTintList", ColorStateList.valueOf(background))
                cell.text(R.id.timetable_widget_lesson_name, entry.course.name, font)
                cell.setTextColor(R.id.timetable_widget_lesson_name, foreground)
                cell.text(R.id.timetable_widget_lesson_detail, lesson.caption(strings), font - 2)
                cell.setTextColor(R.id.timetable_widget_lesson_detail, foreground)
                cell.setViewVisibility(R.id.timetable_widget_lesson_detail, if (compact) View.GONE else View.VISIBLE)
                cell.setContentDescription(R.id.timetable_widget_card,
                    listOfNotNull(entry.course.name, lesson.caption(strings),
                        strings.getString(R.string.in_class).takeIf { active }).joinToString(" · "))
                if (timetable != null) cell.setOnClickPendingIntent(R.id.timetable_widget_card, widgetCourse(app, widget, entry.course.id))
                column.addView(R.id.timetable_widget_lessons, cell)
            }
            val remaining = day.lessons.size - shown
            if (day.lessons.isEmpty() || remaining > 0 && rows > 1) {
                val cell = RemoteViews(app.packageName, R.layout.timetable_widget_lesson)
                val label = if (day.lessons.isEmpty()) strings.getString(R.string.widget_no_class)
                    else strings.getString(R.string.widget_more_classes, remaining)
                cell.text(R.id.timetable_widget_lesson_name, label, font - 2)
                cell.setTextColor(R.id.timetable_widget_lesson_name, detailColor)
                cell.setViewVisibility(R.id.timetable_widget_lesson_detail, View.GONE)
                cell.setOnClickPendingIntent(R.id.timetable_widget_card, timetable)
                column.addView(R.id.timetable_widget_lessons, cell)
            }
            addView(R.id.timetable_widget_columns, column)
        }
    }

    val sizes = options.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java)
    if (!sizes.isNullOrEmpty()) return RemoteViews(sizes.take(16).associateWith { layout(it.height) })
    val fallbackHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT).takeIf { it > 0 } ?: 170
    return layout(fallbackHeight.toFloat())
}

private fun widgetCourse(app: Context, widget: Int, courseId: Long): PendingIntent =
    PendingIntent.getActivity(app, widget, Intent(app, MainActivity::class.java).setAction("schedule.course")
        .setData(Uri.Builder().scheme("njuschedulex").authority("widget").appendPath(courseId.toString()).build())
        .putExtra("courseId", courseId).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
