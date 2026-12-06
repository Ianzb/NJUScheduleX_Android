// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import androidx.room.*
import java.time.*

@Entity(foreignKeys = [
    ForeignKey(Timetable::class, ["id"], ["tableId"], onDelete = ForeignKey.CASCADE),
    ForeignKey(Course::class, ["id"], ["courseId"], onDelete = ForeignKey.SET_NULL),
], indices = [Index("tableId"), Index("courseId")])
data class Exam(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val tableId: Long,
    val courseId: Long? = null,
    val title: String,
    val date: String,
    val time: String? = null,
    val place: String = "",
    val notes: String = "",
    val reminderMinutes: Int? = null,
    val endTime: String? = null,
    val type: String? = null,
    val classSession: String? = null,
) {
    fun start(zone: ZoneId): Instant? = time?.let {
        LocalDate.parse(date).atTime(LocalTime.parse(it)).atZone(zone).toInstant()
    }
}

@Entity(foreignKeys = [
    ForeignKey(Timetable::class, ["id"], ["tableId"], onDelete = ForeignKey.CASCADE),
    ForeignKey(Course::class, ["id"], ["courseId"], onDelete = ForeignKey.SET_NULL),
    ForeignKey(Exam::class, ["id"], ["examId"], onDelete = ForeignKey.SET_NULL),
], indices = [Index("tableId"), Index("courseId"), Index(value = ["examId", "step"], unique = true)])
data class StudyTask(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val tableId: Long,
    val courseId: Long? = null,
    val title: String,
    val notes: String = "",
    val due: String? = null,
    val reminderMinutes: Int? = null,
    val completed: Boolean = false,
    val examId: Long? = null,
    val step: Int? = null,
    val classSession: String? = null,
) {
    fun deadline(zone: ZoneId): Instant? = due?.let { LocalDateTime.parse(it).atZone(zone).toInstant() }
}

internal enum class ExamType(val labelRes: Int) {
    Midterm(R.string.exam_midterm), Final(R.string.exam_final), Custom(R.string.exam_custom_type),
}

internal fun Exam.editorType(): ExamType? {
    return ExamType.entries.firstOrNull { it.name == type } ?: when (title) {
        "期中考试", "Midterm exam" -> ExamType.Midterm
        "期末考试", "Final exam" -> ExamType.Final
        else -> ExamType.Custom.takeIf { title.isNotBlank() }
    }
}

private val schoolExamDate = Regex("""(?<!\d)(\d{4})[-/.年](\d{1,2})[-/.月](\d{1,2})(?!\d)日?""")
private val schoolExamClock = Regex("""(?<!\d)(\d{1,2})[:：](\d{2})(?!\d)""")

internal fun Course.importedFinalExam(): Exam? {
    val dates = schoolExamDate.findAll(examTime).toList()
    val date = dates.firstOrNull() ?: return null
    return runCatching {
        fun parseDate(match: MatchResult): LocalDate {
            val (year, month, day) = match.destructured
            return LocalDate.of(year.toInt(), month.toInt(), day.toInt())
        }
        val examDate = parseDate(date)
        if (dates.any { parseDate(it) != examDate }) return null
        val times = schoolExamClock.findAll(examTime.substring(date.range.last + 1)).map {
            LocalTime.of(it.groupValues[1].toInt(), it.groupValues[2].toInt())
        }.toList()
        if (times.size > 2 || times.size == 2 && times[1] <= times[0]) return null
        Exam(tableId = tableId, courseId = id, title = "期末考试", date = examDate.toString(),
            time = times.firstOrNull()?.toString(), endTime = times.getOrNull(1)?.toString(),
            place = examPlace.trim(), type = ExamType.Final.name)
    }.getOrNull()
}

internal fun Exam.localizedTitle(strings: android.content.res.Resources): String =
    ExamType.entries.firstOrNull { it != ExamType.Custom && it.name == type }
        ?.let { strings.getString(it.labelRes) } ?: title

internal data class StudySnapshot(val tasks: List<StudyTask> = emptyList(), val exams: List<Exam> = emptyList())
internal data class StudyAlert(val id: Long, val exam: Boolean, val title: String, val starts: Instant, val at: Instant)

internal fun StudySnapshot.alerts(zone: ZoneId, strings: android.content.res.Resources? = null): List<StudyAlert> = buildList {
    tasks.filterNot { it.completed }.forEach { task ->
        val start = task.deadline(zone) ?: return@forEach
        val lead = task.reminderMinutes ?: return@forEach
        add(StudyAlert(task.id, false, task.title, start, start.minusSeconds(lead * 60L)))
    }
    exams.forEach { exam ->
        val start = exam.start(zone) ?: return@forEach
        val lead = exam.reminderMinutes ?: return@forEach
        add(StudyAlert(exam.id, true, strings?.let(exam::localizedTitle) ?: exam.title, start, start.minusSeconds(lead * 60L)))
    }
}.sortedBy(StudyAlert::at)

internal fun List<StudyTask>.byDeadline() = sortedWith(
    compareBy<StudyTask> { it.completed }.thenBy { it.due == null }.thenBy { it.due }.thenBy { it.id }
)

internal fun List<Exam>.upcoming(now: LocalDateTime = LocalDateTime.now()): List<Exam> =
    filter { it.date > now.toLocalDate().toString() ||
        (it.date == now.toLocalDate().toString() && ((it.endTime ?: it.time)?.timeOrNull()?.let { end -> end >= now.toLocalTime() } != false)) }
        .sortedWith(compareBy(Exam::date, { it.time ?: "24:00" }, Exam::id))

internal fun reviewDrafts(exam: Exam, tasks: List<StudyTask>, now: LocalDateTime, strings: android.content.res.Resources? = null): List<StudyTask> =
    listOf(7 to R.string.study_plan_outline, 3 to R.string.study_plan_practice, 1 to R.string.study_plan_check).mapNotNull { (step, label) ->
        val due = LocalDate.parse(exam.date).minusDays(step.toLong()).atTime(19, 0)
        if (due <= now || tasks.any { it.examId == exam.id && it.step == step }) null
        else StudyTask(tableId = exam.tableId, courseId = exam.courseId, title = if (strings == null) exam.title else exam.localizedTitle(strings) + " · " + strings.getString(label),
            due = due.toString(), examId = exam.id, step = step)
    }

internal fun StudyTask.shift(days: Long) = copy(due = due?.let { LocalDateTime.parse(it).plusDays(days).toString() })
internal fun String.dateTimeOrNull(): LocalDateTime? =
    runCatching { LocalDateTime.parse(trim().replace(' ', 'T')) }.getOrNull()
internal fun String.dateOrNull(): LocalDate? = runCatching { LocalDate.parse(trim()) }.getOrNull()
internal fun String.timeOrNull(): LocalTime? = runCatching { LocalTime.parse(trim()) }.getOrNull()
