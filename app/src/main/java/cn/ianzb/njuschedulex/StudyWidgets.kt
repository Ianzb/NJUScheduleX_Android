// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.*
import android.net.Uri
import android.view.View
import android.util.TypedValue
import java.time.format.DateTimeFormatter
import android.widget.RemoteViews
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

abstract class StudyWidgetProvider : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val app = context.applicationContext as ScheduleApplication
        val pending = goAsync()
        app.background.launch {
            try { StudyWidgets.refresh(app) } finally { pending.finish() }
        }
    }
}

class TodayWidgetProvider : StudyWidgetProvider()
class TomorrowWidgetProvider : StudyWidgetProvider()
class TwoDayWidgetProvider : StudyWidgetProvider()
class WeekWidgetProvider : StudyWidgetProvider()
class TasksWidgetProvider : StudyWidgetProvider()
class ExamWidgetProvider : StudyWidgetProvider()

internal object StudyWidgets {
    private const val COURSE_LIST = "course_list"
    const val COURSE_LIST_ACTION = "study." + COURSE_LIST
    const val TIMETABLE_ACTION = "study.timetable"
    const val TIMETABLE_DATE = "timetableDate"

    private data class Type(val titleRes: Int, val action: String, val provider: Class<out StudyWidgetProvider>)
    private val today = Type(R.string.widget_today, "today", TodayWidgetProvider::class.java)
    private val tasks = Type(R.string.widget_tasks, "tasks", TasksWidgetProvider::class.java)
    private val exam = Type(R.string.widget_exam, "exams", ExamWidgetProvider::class.java)
    private val clock = DateTimeFormatter.ofPattern("HH:mm")
    private val dueFormat = DateTimeFormatter.ofPattern("MM/dd HH:mm")
    private val mutex = Mutex()
    private data class Line(
        val title: String, val action: String, val id: Long = 0, val badge: String = "", val detail: String = "",
        val accentArgb: Int? = null,
    )

    suspend fun refresh(app: ScheduleApplication) = mutex.withLock {
        val strings = app.scheduleResources()
        val manager = AppWidgetManager.getInstance(app)
        val widgets = listOf(today, tasks, exam).associateWith { manager.getAppWidgetIds(ComponentName(app, it.provider)) }
        val timetables = TimetableWidgetRange.entries.associateWith {
            manager.getAppWidgetIds(ComponentName(app, it.provider))
        }
        val alarm = app.getSystemService(AlarmManager::class.java)
        val refresh = PendingIntent.getBroadcast(app, 9184,
            Intent(app, TodayWidgetProvider::class.java).setAction("cn.ianzb.njuschedulex.WIDGET_REFRESH"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (widgets.values.all { it.isEmpty() } && timetables.values.all { it.isEmpty() }) {
            alarm.cancel(refresh)
            return@withLock
        }
        val now = LocalDateTime.now()
        val preferences = app.getSharedPreferences("appearance", Context.MODE_PRIVATE)
        val selected = preferences.getLong("table", 0)
        val font = preferences.getInt("widgetFontSize", DefaultWidgetFontSize).coerceIn(widgetFontSizes).toFloat()
        val state = app.repository.reminderSnapshot(selected)
        val learning = state?.let { app.repository.learning(it.timetable.id) } ?: StudySnapshot()
        val lessons = state?.let { todayCourses(it.timetable, it.entries, it.changes, now) }.orEmpty()
        val nextExam = learning.exams.upcoming(now).firstOrNull()
        val items = learning.tasks.byDeadline().filterNot { it.completed }
        for ((range, ids) in timetables) {
            if (ids.isEmpty()) continue
            val days = range.days(state, now.toLocalDate())
            for (id in ids) {
                val options = manager.getAppWidgetOptions(id)
                val views = timetableWidgetViews(app, id, range, days, now, font, options,
                    open(app, id, 0, Line("", "timetable"), days.first().date.toEpochDay()),
                    open(app, id, 4, Line("", COURSE_LIST)))
                manager.updateAppWidget(id, views)
            }
        }
        for ((type, ids) in widgets) {
            if (ids.isEmpty()) continue
            val entries = when (type) {
                today -> lessons.map { lesson ->
                    val ongoing = lesson.isInProgressAt(now.toLocalTime())
                    val course = lesson.slot.entry
                    Line(course.course.name, "today",
                        badge = if (ongoing) strings.getString(R.string.in_class) else lesson.start?.format(clock).orEmpty().ifBlank { strings.getString(R.string.period_number, lesson.slot.meeting.start) },
                        detail = listOfNotNull(lesson.end?.let { strings.getString(R.string.widget_class_ends_at, it.format(clock)) },
                            lesson.slot.meeting.place.takeIf(String::isNotBlank)).joinToString(" · "),
                        accentArgb = course.personal?.colorArgb ?: course.automaticAccentArgb())
                }
                tasks -> items.map {
                    val due = it.due?.dateTimeOrNull()
                    val badge = when {
                        due == null -> strings.getString(R.string.task)
                        due < now -> strings.getString(R.string.overdue)
                        due.toLocalDate() == now.toLocalDate() -> strings.getString(R.string.today)
                        else -> due.format(DateTimeFormatter.ofPattern("MM/dd"))
                    }
                    Line(it.title, "task", it.id, badge, due?.format(dueFormat) ?: strings.getString(R.string.no_due_date))
                }
                else -> listOfNotNull(nextExam?.let {
                    val days = ChronoUnit.DAYS.between(now.toLocalDate(), it.date.dateOrNull())
                    val countdown = if (days == 0L) strings.getString(R.string.today) else strings.getQuantityString(R.plurals.day_count, days.toInt(), days)
                    Line(it.localizedTitle(strings), "exam", it.id, countdown, it.caption())
                })
            }
            val empty = when (type) {
                today -> strings.getString(R.string.no_remaining_classes)
                tasks -> strings.getString(R.string.no_incomplete_tasks)
                else -> strings.getString(R.string.no_upcoming_exams)
            }
            for (id in ids) {
                val options = manager.getAppWidgetOptions(id)
                val metrics = strings.displayMetrics
                val titleHeight = widgetTextHeight(metrics, font + 2)
                val rowHeight = widgetTextHeight(metrics, font)
                val detailHeight = widgetTextHeight(metrics, font - 2)
                val lines = entries.ifEmpty { listOf(Line(empty, if (type == today) COURSE_LIST else type.action)) }
                val views = sizedWidget(options, 140f) { height ->
                    RemoteViews(app.packageName, R.layout.study_widget).apply {
                        setTextViewText(R.id.widget_title, strings.getString(type.titleRes))
                        setTextViewTextSize(R.id.widget_title, TypedValue.COMPLEX_UNIT_SP, font + 2)
                        val header = when (type) {
                            today -> now.format(DateTimeFormatter.ofPattern("MM/dd"))
                            tasks -> strings.getString(R.string.task_count, items.size)
                            else -> ""
                        }
                        setTextViewText(R.id.widget_header_details, header)
                        setTextViewTextSize(R.id.widget_header_details, TypedValue.COMPLEX_UNIT_SP, font - 2)
                        setOnClickPendingIntent(R.id.widget_title, open(app, id, 0, Line("", type.action)))
                        if (type == today) {
                            setOnClickPendingIntent(R.id.widget_background, open(app, id, -1, Line("", COURSE_LIST)))
                        }
                        removeAllViews(R.id.widget_rows)
                        val policy = widgetRowCapacity(height - 20 - titleHeight, rowHeight + 10, detailHeight,
                            lines.size, lines.any { it.detail.isNotBlank() })
                        lines.take(policy.count).forEachIndexed { index, line ->
                            val row = RemoteViews(app.packageName, R.layout.study_widget_line)
                            row.setTextViewText(R.id.widget_line_title, line.title)
                            row.setTextViewText(R.id.widget_badge, line.badge)
                            row.setTextViewText(R.id.widget_detail, line.detail)
                            row.setViewVisibility(R.id.widget_badge, if (line.badge.isBlank()) View.GONE else View.VISIBLE)
                            row.setViewVisibility(R.id.widget_detail,
                                if (line.detail.isBlank() || !policy.details) View.GONE else View.VISIBLE)
                            row.setViewVisibility(R.id.widget_accent, if (line.accentArgb == null) View.GONE else View.VISIBLE)
                            line.accentArgb?.let { row.setInt(R.id.widget_accent, "setBackgroundColor", it) }
                            row.setTextViewTextSize(R.id.widget_line_title, TypedValue.COMPLEX_UNIT_SP, font)
                            row.setTextViewTextSize(R.id.widget_badge, TypedValue.COMPLEX_UNIT_SP, font - 2)
                            row.setTextViewTextSize(R.id.widget_detail, TypedValue.COMPLEX_UNIT_SP, font - 2)
                            val destination = open(app, id, index + 1, line)
                            row.setOnClickPendingIntent(R.id.widget_row, destination)
                            row.setOnClickPendingIntent(R.id.widget_line_title, destination)
                            addView(R.id.widget_rows, row)
                        }
                    }
                }
                manager.updateAppWidget(id, views)
            }
        }
        val midnight = now.toLocalDate().plusDays(1).atStartOfDay()
        val boundaries = listOf(midnight) + lessons.flatMap { listOfNotNull(it.start, it.end).map(now.toLocalDate()::atTime) } +
            items.mapNotNull { it.due?.dateTimeOrNull()?.plusSeconds(1) } +
            listOfNotNull(nextExam?.start(ZoneId.systemDefault())?.atZone(ZoneId.systemDefault())
                ?.toLocalDateTime()?.plusSeconds(1))
        val next = boundaries.filter { it > now }.min().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        alarm.set(AlarmManager.RTC, next, refresh)
    }

    private fun open(app: Context, widget: Int, row: Int, line: Line, timetableDate: Long? = null): PendingIntent =
        PendingIntent.getActivity(app, widget, Intent(app, MainActivity::class.java)
            .setAction("study." + line.action)
            .setData(Uri.Builder().scheme("njuschedulex").authority("study-widget").appendPath(row.toString()).build())
            .putExtra("studyId", line.id)
            .apply { timetableDate?.let { putExtra(TIMETABLE_DATE, it) } }
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
}
