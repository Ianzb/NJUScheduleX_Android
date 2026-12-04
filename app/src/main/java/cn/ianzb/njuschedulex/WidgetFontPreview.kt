// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import android.appwidget.AppWidgetManager
import android.widget.FrameLayout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.time.LocalDateTime

@Composable
internal fun WidgetFontPreview(font: Int) {
    val context = LocalContext.current
    val strings = LocalResources.current
    val name = strings.getString(R.string.week_example_course)
    val room = strings.getString(R.string.week_example_location)
    val example = remember(name, room) {
        val now = LocalDateTime.now().withHour(7).withMinute(0)
        val course = Course(id = 1, tableId = 0, name = name)
        val meeting = Meeting(day = now.dayOfWeek.value, start = 1, end = 1, weeks = "1", place = room)
        val lesson = CourseSlot(CourseEntry(course, listOf(meeting), null), meeting).withPeriodTimes(njuPeriods)
        now to listOf(TimetableWidgetDay(now.toLocalDate(), listOf(lesson)),
            TimetableWidgetDay(now.toLocalDate().plusDays(1), emptyList()))
    }
    val views = remember(context, example, font) {
        val options = android.os.Bundle().apply { putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 156) }
        timetableWidgetViews(context, 0, TimetableWidgetRange.TwoDays, example.second, example.first,
            font.toFloat(), options, null, null)
    }
    AndroidView(factory = ::FrameLayout, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), update = { host ->
        val preview = host.getChildAt(0)
        if (preview == null) host.addView(views.apply(context, host))
        else views.reapply(context, preview)
    })
}
