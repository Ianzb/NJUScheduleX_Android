// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import org.json.JSONArray
import org.json.JSONObject

enum class CourseSyncField(val labelRes: Int, val extraId: String? = null) {
    Name(R.string.course_name),
    Teacher(R.string.instructor),
    Code(R.string.course_code),
    FinalExam(R.string.final_exam_time, FinalExamField),
    ExamPlace(R.string.exam_location, ExamPlaceField),
    Notes(R.string.school_notes, SchoolNotesField),
    Meetings(R.string.class_sessions);

    internal val optional get() = extraId != null
}

data class CourseSyncChange(
    val field: CourseSyncField,
    val previous: String?,
    val school: String,
    val local: String,
    val conflict: Boolean,
)

internal class CourseSourceSync(
    private val incoming: PlannedCourse,
    private val local: CourseEntry?,
    protectedMeetings: Set<Long> = emptySet(),
) {
    private val original = local?.course
    private val saved = original?.sourceSnapshot?.takeIf(String::isNotBlank)?.let(::JSONObject)
    private val previous = saved?.let { json -> CourseSyncField.entries.associateWith { json.getString(it.name) } }
    private val incomingFields = schoolValues(incoming.course, incoming.meetings)
    private val originalFields = local?.let { schoolValues(it.course, it.meetings) }
    private val localExtras = decodeFieldValues(local?.personal?.courseFieldValues.orEmpty()).associateBy { it.field.id }
    private val current = originalFields?.mapValues { (field, value) ->
        field.extraId?.let(localExtras::get)?.takeUnless {
            (field == CourseSyncField.FinalExam || field == CourseSyncField.ExamPlace) && it.fromSchool
        }
            ?.values?.joinToString("\n") ?: value
    }.orEmpty()
    private val source = incomingFields.mapValues { (field, value) ->
        val last = previous?.get(field) ?: originalFields?.get(field)
        when {
            field == CourseSyncField.Meetings && !incoming.scheduleComplete -> last ?: value
            field.optional && value.isBlank() -> last.orEmpty()
            else -> value
        }
    }
    val changes: List<CourseSyncChange> = if (local == null) {
        CourseSyncField.entries.filter { it.optional && source.getValue(it).isNotBlank() }
            .map { CourseSyncChange(it, null, source.getValue(it), "", false) }
    } else CourseSyncField.entries.mapNotNull { field ->
        val fresh = source.getValue(field)
        val old = previous?.get(field)
        val value = current.getValue(field)
        val protected = field == CourseSyncField.Meetings &&
            local.meetings.any { it.id in protectedMeetings && it.withoutIds() !in incoming.meetings }
        if ((old ?: value) == fresh || (!incoming.scheduleComplete && field == CourseSyncField.Meetings)) return@mapNotNull null
        val conflict = fresh != value && (protected || if (old != null) value != old else value.isNotBlank())
        CourseSyncChange(field, old, fresh, value, conflict)
    }

    internal fun apply(overwrite: Set<CourseSyncField> = emptySet()): Triple<Course, List<Meeting>, Personal?> {
        val chosen = changes.filter { !it.conflict || it.field in overwrite }.mapTo(mutableSetOf()) { it.field }
        val base = original ?: incoming.course
        fun core(field: CourseSyncField, fallback: String) =
            if (original == null || field in chosen) source.getValue(field) else fallback
        val result = base.copy(
            sourceKey = incoming.course.sourceKey,
            name = core(CourseSyncField.Name, base.name),
            teacher = core(CourseSyncField.Teacher, base.teacher),
            code = core(CourseSyncField.Code, base.code),
            examTime = core(CourseSyncField.FinalExam, base.examTime),
            examPlace = core(CourseSyncField.ExamPlace, base.examPlace),
            sourceNotes = core(CourseSyncField.Notes, base.sourceNotes),
            sourceSnapshot = JSONObject().apply { source.forEach { (field, value) -> put(field.name, value) } }.toString(),
        )
        val meetings = if (original == null || CourseSyncField.Meetings in chosen) incoming.meetings else local?.meetings.orEmpty()
        val replaced = chosen.mapNotNullTo(mutableSetOf()) { it.extraId }
        val incomingExtras = importedCourseFields(result).filter { item ->
            item.field.id in replaced || item.values.joinToString("\n") == current[CourseSyncField.entries.first { it.extraId == item.field.id }]
        }
        val priorPersonal = local?.personal?.let { personal ->
            val oldPlace = localExtras[ExamPlaceField]
            if (oldPlace != null && (oldPlace.fromSchool || ExamPlaceField in replaced)) {
                personal.copy(courseFieldValues = encodeFieldValues(localExtras.values.filterNot { it.field.id == ExamPlaceField }))
            } else personal
        }
        val personal = mergeImportedValues(incomingExtras, priorPersonal, replaced)
        return Triple(result, meetings, personal)
    }

    private fun schoolValues(course: Course, meetings: List<Meeting>): Map<CourseSyncField, String> {
        val extras = importedCourseFields(course).associate { it.field.id to it.values.joinToString("\n") }
        return CourseSyncField.entries.associateWith {
            when (it) {
                CourseSyncField.Name -> course.name
                CourseSyncField.Teacher -> course.teacher
                CourseSyncField.Code -> course.code
                CourseSyncField.FinalExam -> course.examTime.trim()
                CourseSyncField.ExamPlace -> course.examPlace.trim()
                CourseSyncField.Meetings -> scheduleValue(meetings)
                else -> extras[it.extraId].orEmpty()
            }
        }
    }

    private fun scheduleValue(meetings: List<Meeting>): String =
        JSONArray(meetings.map { meeting ->
            val row = JSONArray().put(meeting.day).put(meeting.start).put(meeting.end)
                .put(meeting.weeks).put(meeting.place)
            row.toString()
        }.distinct().sorted()).toString()

}

internal fun CourseSyncField.displayValue(value: String, strings: android.content.res.Resources): String {
    if (this != CourseSyncField.Meetings || value.isBlank()) return value
    val schedule = JSONArray(value)
    return (0 until schedule.length()).joinToString("\n") { index ->
        val row = JSONArray(schedule.getString(index))
        val meeting = Meeting(day = row.getInt(0), start = row.getInt(1), end = row.getInt(2),
            weeks = row.getString(3), place = row.getString(4))
        if (meeting.day == 0) strings.getString(R.string.unscheduled)
        else listOf(strings.weekday(meeting.day), strings.periodLabel(meeting),
            formatWeekRanges(meeting.weeks).takeIf(String::isNotBlank)?.let { strings.getString(R.string.labeled_weeks, it) }.orEmpty(),
            meeting.place).filter(String::isNotBlank).joinToString(" · ")
    }
}
