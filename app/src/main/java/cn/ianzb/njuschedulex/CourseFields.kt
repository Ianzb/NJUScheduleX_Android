// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal const val FinalExamField = "final-exam"
internal const val SuppliesField = "supplies"
internal const val ExamPlaceField = "exam-place"
internal const val SchoolNotesField = "school-notes"
internal const val TextbooksField = "textbooks"
internal const val PersonalNotesField = "personal-notes"

internal data class CourseField(val id: String = UUID.randomUUID().toString(), val name: String, val list: Boolean)
internal data class CourseFieldValue(
    val field: CourseField, val values: List<String> = emptyList(), val fromSchool: Boolean = false,
)

private val studyFields = listOf(
    CourseField(FinalExamField, "期末考试时间", false),
    CourseField(ExamPlaceField, "考试地点", false),
    CourseField(SuppliesField, "物品", true),
)
private val studyIds = studyFields.mapTo(mutableSetOf(), CourseField::id)
private val legacyPersonalFields = listOf(
    CourseField(TextbooksField, "教材", false),
    CourseField(PersonalNotesField, "个人笔记", false),
)

private val schoolNotes = CourseField(SchoolNotesField, "教务备注", true)
internal val standardTimetableFields = listOf(schoolNotes) + legacyPersonalFields + studyFields.filter { it.id == SuppliesField }
private val standardTimetableFieldIds = standardTimetableFields.mapTo(mutableSetOf(), CourseField::id)

internal fun CourseField.displayName(strings: android.content.res.Resources): String {
    val label = when (id) {
        FinalExamField -> R.string.final_exam_time
        ExamPlaceField -> R.string.exam_location
        SuppliesField -> R.string.items
        SchoolNotesField -> R.string.school_notes
        TextbooksField -> R.string.textbooks
        PersonalNotesField -> R.string.personal_notes
        else -> return name
    }
    return strings.getString(label)
}

internal fun importedCourseFields(course: Course): List<CourseFieldValue> =
    listOf(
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
    if (raw.isBlank()) emptyList() else raw.rows().map(JSONObject::field).also { fields ->
        require(fields.distinctBy(CourseField::id).size == fields.size)
    }

internal fun CourseField.isStandardTimetableField(): Boolean = id in standardTimetableFieldIds

internal fun configuredCourseFields(raw: String): List<CourseField> =
    decodeCourseFields(raw).filterNot { it.id == FinalExamField || it.id == ExamPlaceField }
        .map { field -> standardTimetableFields.firstOrNull { it.id == field.id } ?: field }

internal fun importedTimetableFields(raw: String): String =
    if (raw.isBlank()) encodeCourseFields(standardTimetableFields) else raw

internal fun CourseEntry.itemsToBring(): List<String> =
    decodeFieldValues(personal?.courseFieldValues.orEmpty()).firstOrNull { it.field.id == SuppliesField }?.values
        ?.let(::distinctItems)
        ?: itemNames(personal?.supplies.orEmpty())

internal fun Personal.withEditedItems(encodedItems: String): Personal {
    val fields = decodeFieldValues(courseFieldValues)
    val remaining = fields.filterNot { it.field.id == SuppliesField }
    // Older records may contain a structured copy that takes precedence when reading.
    return copy(supplies = encodedItems,
        courseFieldValues = if (remaining.size == fields.size) courseFieldValues else encodeFieldValues(remaining))
}

internal fun Personal.withCourseFieldEdits(initial: List<CourseFieldValue>, edited: List<CourseFieldValue>): Personal {
    if (initial == edited) return this
    val stored = decodeFieldValues(courseFieldValues)
    val storedIds = stored.mapTo(mutableSetOf()) { it.field.id }
    val initialById = initial.associateBy { it.field.id }
    val visible = edited.filter { item ->
        item.field.id != SuppliesField &&
            (item.values.isNotEmpty() || item.field.id in storedIds || item != initialById[item.field.id])
    }
    val hidden = stored.filter { it.field.id == SuppliesField || (it.field.id == ExamPlaceField && !it.fromSchool) }
    val draft = copy(textbooks = "", notes = "", courseFieldValues = encodeFieldValues(visible + hidden))
    val items = edited.firstOrNull { it.field.id == SuppliesField }
    return if (initialById[SuppliesField] == items) draft else draft.withEditedItems(encodeItems(items?.values.orEmpty()))
}

internal fun CourseEntry.effectiveExamInfo(): Course {
    val fields = decodeFieldValues(personal?.courseFieldValues.orEmpty()).associateBy { it.field.id }
    return course.copy(
        examTime = fields[FinalExamField]?.takeUnless { it.fromSchool }?.let { it.values.firstOrNull().orEmpty() } ?: course.examTime,
        examPlace = fields[ExamPlaceField]?.takeUnless { it.fromSchool }?.let { it.values.firstOrNull().orEmpty() } ?: course.examPlace,
    )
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
    val presets = configuredCourseFields(table?.courseFields.orEmpty()).filterNot { it.id in studyIds }
    val saved = decodeFieldValues(entry?.personal?.courseFieldValues.orEmpty()).associateBy { it.field.id }
    val incoming = entry?.course?.let(::importedCourseFields).orEmpty().filterNot { it.field.id in studyIds }.associateBy { it.field.id }
    val builtIns = incoming.mapValues { it.value.values } + mapOf(
        TextbooksField to listOfNotNull(entry?.personal?.textbooks?.takeIf(String::isNotBlank)),
        PersonalNotesField to listOfNotNull(entry?.personal?.notes?.takeIf(String::isNotBlank)),
    )
    val legacy = (legacyPersonalFields + schoolNotes).filter { field ->
        field.id !in saved && presets.none { it.id == field.id } && builtIns[field.id].orEmpty().isNotEmpty()
    }
    return (presets + legacy).map { field ->
        val value = saved[field.id] ?: incoming[field.id]
        value?.copy(field = field) ?: CourseFieldValue(field, builtIns[field.id].orEmpty())
    } + saved.values.filter { value -> value.field.id !in studyIds && presets.none { it.id == value.field.id } }
}

internal fun courseEditorFields(table: Timetable?, entry: CourseEntry?): List<CourseFieldValue> {
    val saved = decodeFieldValues(entry?.personal?.courseFieldValues.orEmpty()).associateBy { it.field.id }
    val legacyTime = saved[FinalExamField]?.takeIf { !it.fromSchool && it.values.isNotEmpty() }
    return courseFields(table, entry) + listOfNotNull(legacyTime)
}

internal enum class SummaryFieldGroup(val label: Int) {
    Information(R.string.course_information_items),
    Timetable(R.string.preset_course_fields),
    Course(R.string.custom_course_fields),
}

internal data class SummaryField(
    val key: String, val name: String, val group: SummaryFieldGroup,
    val oldKeys: Set<String> = emptySet(),
) {
    fun selected(keys: Set<String>): Boolean = key in keys || oldKeys.any { it in keys }
}

private enum class InformationItem(val label: Int, val defaultName: String, val key: String, val legacyKey: String? = null) {
    Name(R.string.course_name, "课程名称", "course-name"),
    Teacher(R.string.instructor, "教师", "teacher"),
    Code(R.string.course_code, "课程编号", "course-code"),
    Color(R.string.course_color, "课程颜色", "course-color"),
    Sessions(R.string.class_sessions, "上课安排", "class-sessions"),
    Tasks(R.string.linked_tasks, "关联待办", "study-tasks", "preset:study-tasks"),
    Exams(R.string.rules_exams, "考试安排", "study-exams", "preset:study-exams"),
    ;
    val summaryKey get() = "info:$key"
}

private fun CourseField.nameKey() = "name:${name.trim().lowercase()}"

private fun CourseField.summaryKey(presetIds: Set<String>) =
    if (id in presetIds || isStandardTimetableField()) "preset:$id" else nameKey()

internal fun summaryFieldChoices(
    table: Timetable, entries: List<CourseEntry>, strings: android.content.res.Resources? = null,
): List<SummaryField> = summaryCatalog(table, entries.map { summaryExtras(table, it) }, strings)

private fun summaryExtras(table: Timetable, entry: CourseEntry): List<CourseFieldValue> {
    val presetIds = configuredCourseFields(table.courseFields).mapTo(mutableSetOf(), CourseField::id)
    val items = entry.itemsToBring()
    val supplies = studyFields.first { it.id == SuppliesField }
    return courseEditorFields(table, entry) +
        listOfNotNull(CourseFieldValue(supplies, items).takeIf { items.isNotEmpty() || SuppliesField in presetIds })
}

private fun summaryCatalog(
    table: Timetable, fields: List<List<CourseFieldValue>>, strings: android.content.res.Resources?,
): List<SummaryField> {
    val presets = configuredCourseFields(table.courseFields)
    val presetIds = presets.mapTo(mutableSetOf(), CourseField::id)
    val courseFields = fields.flatten().map(CourseFieldValue::field)
    val information = InformationItem.entries.map { item ->
        SummaryField(item.summaryKey, strings?.getString(item.label) ?: item.defaultName,
            SummaryFieldGroup.Information, setOfNotNull(item.legacyKey) +
                if (item == InformationItem.Exams) setOf("preset:$ExamPlaceField", "name:考试地点") else emptySet())
    }
    fun option(field: CourseField, group: SummaryFieldGroup, instances: List<CourseField>): SummaryField {
        val aliases = instances.mapTo(mutableSetOf()) { "preset:${it.id}" }
        if (field.isStandardTimetableField()) {
            aliases += field.nameKey()
            aliases += decodeCourseFields(table.courseFields).filter { it.id == field.id }.map(CourseField::nameKey)
            if (field.id == SuppliesField) aliases += setOf("name:携带物品", "name:需要携带物品")
        }
        return SummaryField(field.summaryKey(presetIds), strings?.let(field::displayName) ?: field.name, group, aliases)
    }
    val custom = courseFields.filterNot { it.id in presetIds }.groupBy { it.summaryKey(presetIds) }
        .map { (_, instances) -> option(instances.first(), SummaryFieldGroup.Course, instances) }
    return information + presets.map { option(it, SummaryFieldGroup.Timetable, listOf(it)) } + custom
}

internal fun summarizeCourseFields(
    table: Timetable, entries: List<CourseEntry>, keys: Set<String>, strings: android.content.res.Resources? = null,
    study: StudySnapshot = StudySnapshot(),
    scheduledSessions: List<Pair<java.time.LocalDate, CourseSlot>>? = null,
): String = courseFieldSummaryValues(table, entries, keys, strings, study, scheduledSessions)
    .entries.joinToString("\n") { (choice, value) ->
        strings?.getString(R.string.course_field_summary_line, choice.name, value) ?: "${choice.name}：$value"
    }.take(3500)

internal fun courseFieldSummaryValues(
    table: Timetable, entries: List<CourseEntry>, keys: Set<String>, strings: android.content.res.Resources? = null,
    study: StudySnapshot = StudySnapshot(),
    scheduledSessions: List<Pair<java.time.LocalDate, CourseSlot>>? = null,
): Map<SummaryField, String> {
    val courses = entries.distinctBy { it.course.id }
    val fields = courses.map { summaryExtras(table, it) }
    val choices = summaryCatalog(table, fields, strings).filter { it.selected(keys) }
    val presetIds = configuredCourseFields(table.courseFields).mapTo(mutableSetOf(), CourseField::id)
    val values = mutableMapOf<String, MutableList<String>>()
    val chosenKeys = choices.mapTo(mutableSetOf(), SummaryField::key)
    fun add(key: String, items: List<String>) {
        if (key in chosenKeys && items.isNotEmpty()) values.getOrPut(key) { mutableListOf() }.addAll(items)
    }
    courses.zip(fields).forEach { (course, extras) ->
        add(InformationItem.Name.summaryKey, listOf(course.course.name))
        add(InformationItem.Teacher.summaryKey, listOf(course.course.teacher))
        add(InformationItem.Code.summaryKey, listOf(course.course.code))
        if (InformationItem.Color.summaryKey in chosenKeys) {
            val rgb = (course.personal?.colorArgb ?: course.automaticAccentArgb()) and 0xFFFFFF
            add(InformationItem.Color.summaryKey, listOf("#%06X".format(java.util.Locale.ROOT, rgb)))
        }
        extras.forEach { item ->
            val field = item.field
            val items = if (field.id == SchoolNotesField && item.fromSchool && course.course.sourceNotes.isNotBlank())
                course.course.sourceNotes.lines() else item.values
            add(field.summaryKey(presetIds), items)
        }
    }
    if (InformationItem.Sessions.summaryKey in chosenKeys) {
        val sessions = scheduledSessions ?: courses.flatMap { course ->
            course.meetings.map { null to CourseSlot(course, it) }
        }
        add(InformationItem.Sessions.summaryKey, sessions.mapNotNull { (date, slot) ->
            val meeting = slot.meeting
            if (meeting.day !in 1..7) return@mapNotNull null
            val day = date?.toString() ?: (strings?.weekday(meeting.day) ?: "${meeting.day}")
            val period = strings?.periodLabel(meeting) ?: "${meeting.start}-${meeting.end}"
            listOfNotNull(slot.entry.course.name, day, period, meeting.place.takeIf(String::isNotBlank)).joinToString(" · ")
        })
    }
    val courseIds = courses.mapTo(mutableSetOf()) { it.course.id }
    add(InformationItem.Tasks.summaryKey, study.tasks.filter { it.courseId in courseIds }.byDeadline().map { task ->
        listOfNotNull(task.title, task.due?.replace('T', ' ')).joinToString(" · ")
    })
    add(InformationItem.Exams.summaryKey, study.exams.filter { it.courseId in courseIds }.sortedBy(Exam::date).map { exam ->
        "${strings?.let(exam::localizedTitle) ?: exam.title} · ${exam.caption()}"
    })
    return choices.mapNotNull { choice ->
        distinctItems(values[choice.key].orEmpty()).takeIf(List<String>::isNotEmpty)?.let { items ->
            choice to items.joinToString(strings?.listSeparator() ?: "、")
        }
    }.toMap()
}

internal val courseSummaryToken = Regex("\\{(?:汇总|summary):[^{}|]+\\|([^{}|]+)\\}")

internal fun SummaryField.notificationToken(prefix: String = "汇总"): String {
    val label = name.replace(Regex("[{}|]"), " ").trim().ifBlank { key }
    val encodedKey = key.replace("%", "%25").replace("+", "%2B").replace("|", "%7C")
        .replace("{", "%7B").replace("}", "%7D")
    return "{$prefix:$label|$encodedKey}"
}

private fun MatchResult.summaryKey(): String? =
    runCatching { java.net.URLDecoder.decode(groupValues[1], "UTF-8") }.getOrNull()

internal fun String.summaryTokenKeys(): Set<String> =
    courseSummaryToken.findAll(this).mapNotNull { it.summaryKey() }.toSet()

internal fun String.renderSummaryTokens(values: Map<String, String>): String =
    courseSummaryToken.replace(this) { it.summaryKey()?.let(values::get).orEmpty() }
