// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalResources
import java.time.LocalDate
import top.yukonga.miuix.kmp.preference.ArrowPreference

internal data class StudyClassSession(val date: LocalDate, val startPeriod: Int, val endPeriod: Int) {
    fun encode() = "$date/$startPeriod/$endPeriod"

    companion object {
        fun decode(value: String): StudyClassSession? {
            val parts = value.split('/')
            if (parts.size != 3) return null
            val date = parts[0].dateOrNull() ?: return null
            val start = parts[1].toIntOrNull()?.takeIf { it in 1..30 } ?: return null
            val end = parts[2].toIntOrNull()?.takeIf { it in start..30 } ?: return null
            return StudyClassSession(date, start, end)
        }
    }
}

internal fun DatedClass.studySession(): StudyClassSession =
    StudyClassSession(date, lesson.slot.meeting.start, lesson.slot.meeting.end)

@Composable
internal fun LinkedClassSession(
    table: Timetable?, entry: CourseEntry?, changes: List<ScheduleChange>, selected: String?,
    onChange: (DatedClass?) -> Unit,
) {
    if (entry == null) return
    val strings = LocalResources.current
    val choices = remember(table, entry, changes) {
        table?.let { semesterClasses(it, listOf(entry), changes) }.orEmpty()
            .filter { item -> item.lesson.start?.let { start -> item.lesson.end?.isAfter(start) } == true }
            .distinctBy(DatedClass::studySession)
    }
    val selectedSession = selected?.let(StudyClassSession::decode)
    var open by rememberSaveable(entry.course.id) { mutableStateOf(false) }

    @Composable
    fun label(session: StudyClassSession): String {
        val periods = strings.periodLabel(session.startPeriod, session.endPeriod)
        return "${displayDate(session.date)} · $periods"
    }

    ArrowPreference(
        title = strings.getString(R.string.study_linked_class),
        summary = if (selectedSession != null) label(selectedSession) else strings.getString(
            if (choices.isEmpty()) R.string.study_no_available_class else R.string.study_choose_class),
        enabled = choices.isNotEmpty() || selectedSession != null,
        onClick = { open = true },
    )
    RetainedDialog(choices.takeIf { open }) { sessions, show, finish ->
        val labels = sessions.map { item -> "${label(item.studySession())} · ${item.lesson.caption(strings)}" }
        ChoiceDialog(strings.getString(R.string.study_choose_class),
            listOf(strings.getString(R.string.study_no_linked_class)) + labels, { open = false }, show, finish) { index ->
            onChange(sessions.getOrNull(index - 1))
        }
    }
}
