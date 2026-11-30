// SPDX-License-Identifier: AGPL-3.0-only
package cn.ianzb.njuschedulex

import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal const val FinalExamField = "final-exam"
internal const val SuppliesField = "supplies"
internal const val ExamPlaceField = "exam-place"
internal const val SchoolNotesField = "school-notes"

internal data class CourseField(val id: String = UUID.randomUUID().toString(), val name: String, val list: Boolean)
internal data class CourseFieldValue(
    val field: CourseField, val values: List<String> = emptyList(), val fromSchool: Boolean = false,
)

internal val defaultCourseFields = listOf(
    CourseField(FinalExamField, "期末考试时间", false),
    CourseField(ExamPlaceField, "考试地点", false),
    CourseField(SuppliesField, "需要携带物品", true),
)

private val schoolNotes = CourseField(SchoolNotesField, "教务备注", true)

internal fun CourseField.displayName(strings: android.content.res.Resources): String {
    val builtIn = (defaultCourseFields + schoolNotes).firstOrNull { it.id == id && it.name == name } ?: return name
    val label = when (builtIn.id) {
        FinalExamField -> R.string.final_exam_time
        ExamPlaceField -> R.string.exam_location
        SuppliesField -> R.string.items_to_bring
        SchoolNotesField -> R.string.school_notes
        else -> return name
    }
    return strings.getString(label)
}

internal fun importedCourseFields(course: Course): List<CourseFieldValue> =
    listOf(
        CourseFieldValue(defaultCourseFields.first { it.id == FinalExamField },
            listOf(course.examTime.trim().take(500)), fromSchool = true),
        CourseFieldValue(defaultCourseFields.first { it.id == ExamPlaceField },
            listOf(course.examPlace.trim().take(500)), fromSchool = true),
        CourseFieldValue(schoolNotes, course.sourceNotes.lineSequence().map(String::trim)
            .filter(String::isNotBlank).flatMap { it.chunked(500).asSequence() }.distinct().take(50).toList(),
            fromSchool = true),
    ).filter { it.values.any(String::isNotBlank) }

internal fun mergeImportedValues(
    incoming: List<CourseFieldValue>, personal: Personal?, overwrite: Set<String> = emptySet(),
): Personal? {
    if (incoming.isEmpty()) return personal
    val old = personal ?: Personal()
    val fields = decodeFieldValues(old.courseFieldValues).associateByTo(linkedMapOf()) { it.field.id }
    for (item in incoming) {
        val current = fields[item.field.id]
        if (current == null || current.fromSchool || item.field.id in overwrite) fields[item.field.id] = item
    }
    return old.copy(courseFieldValues = encodeFieldValues(fields.values.toList()))
}

private fun CourseField.json() = JSONObject().put("id", id).put("name", name).put("list", list)
private fun JSONObject.field() = CourseField(getString("id"), getString("name"), getBoolean("list")).also {
    require(it.id.length in 1..50 && it.name.isNotBlank() && it.name.length <= 60)
}

private fun String.rows(): List<JSONObject> {
    val array = JSONArray(this)
    require(array.length() <= 100)
    return (0 until array.length()).map(array::getJSONObject)
}

internal fun encodeCourseFields(fields: List<CourseField>): String =
    JSONArray(fields.map(CourseField::json)).toString()

internal fun decodeCourseFields(raw: String): List<CourseField> =
    if (raw.isBlank()) defaultCourseFields else raw.rows().map(JSONObject::field).also { fields ->
        require(fields.distinctBy(CourseField::id).size == fields.size)
    }

internal fun encodeFieldValues(fields: List<CourseFieldValue>): String =
    if (fields.isEmpty()) "" else JSONArray(fields.map { value ->
        value.field.json().put("values", JSONArray(value.values)).apply {
            if (value.fromSchool) put("fromSchool", true)
        }
    }).toString()

internal fun decodeFieldValues(raw: String): List<CourseFieldValue> = if (raw.isBlank()) emptyList() else raw.rows().map { row ->
    val field = row.field()
    val values = row.getJSONArray("values")
    require(values.length() <= 50 && (field.list || values.length() <= 1))
    CourseFieldValue(field, (0 until values.length()).map(values::getString).onEach { require(it.length <= 500) },
        row.optBoolean("fromSchool"))
}.also { fields -> require(fields.distinctBy { it.field.id }.size == fields.size) }

internal fun courseFields(table: Timetable?, entry: CourseEntry?): List<CourseFieldValue> {
    val presets = decodeCourseFields(table?.courseFields.orEmpty())
    val saved = decodeFieldValues(entry?.personal?.courseFieldValues.orEmpty()).associateBy { it.field.id }
    val incoming = entry?.course?.let(::importedCourseFields).orEmpty().associateBy { it.field.id }
    val builtIns = incoming.mapValues { it.value.values } +
        (SuppliesField to itemNames(entry?.personal?.supplies.orEmpty()))
    val legacy = (defaultCourseFields + schoolNotes).filter { field ->
        field.id !in saved && presets.none { it.id == field.id } && builtIns[field.id].orEmpty().isNotEmpty()
    }
    return (presets + legacy).map { field ->
        val value = saved[field.id] ?: incoming[field.id]
        value?.copy(field = field) ?: CourseFieldValue(field, builtIns[field.id].orEmpty())
    } + saved.values.filter { value -> presets.none { it.id == value.field.id } }
}

internal data class SummaryField(val key: String, val name: String)

private fun CourseField.summaryKey(presetIds: Set<String>) =
    if (id in presetIds) "preset:$id" else "name:${name.trim().lowercase()}"

internal fun summaryFieldChoices(table: Timetable, entries: List<CourseEntry>, strings: android.content.res.Resources? = null): List<SummaryField> {
    val presets = decodeCourseFields(table.courseFields)
    val ids = presets.mapTo(mutableSetOf(), CourseField::id)
    val customs = entries.flatMap { entry -> courseFields(table, entry).map { it.field } }
    return (presets + customs).map { SummaryField(it.summaryKey(ids), strings?.let(it::displayName) ?: it.name) }.distinctBy(SummaryField::key)
}

internal fun summarizeCourseFields(table: Timetable, entries: List<CourseEntry>, keys: Set<String>, strings: android.content.res.Resources? = null): String {
    val ids = decodeCourseFields(table.courseFields).mapTo(mutableSetOf(), CourseField::id)
    val selected = entries.distinctBy { it.course.id }.flatMap { entry ->
        courseFields(table, entry).filter { it.field.summaryKey(ids) in keys && it.values.isNotEmpty() }
    }
    return selected.groupBy { it.field.summaryKey(ids) }.values.joinToString("\n") { group ->
        val values = group.flatMap(CourseFieldValue::values).filter(String::isNotBlank).distinct()
        if (values.isEmpty()) "" else {
            val field = group.first().field
            val name = strings?.let(field::displayName) ?: field.name
            val joined = values.joinToString(strings?.listSeparator() ?: "、")
            strings?.getString(R.string.course_field_summary_line, name, joined) ?: "$name：$joined"
        }
    }.lineSequence().filter(String::isNotBlank).joinToString("\n").take(3500)
}
