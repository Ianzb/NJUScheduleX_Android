// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import org.json.JSONArray
import org.json.JSONObject

internal data class BackupExam(val course: Int?, val exam: Exam)
internal data class BackupTask(val course: Int?, val exam: Int?, val task: StudyTask)

internal object LearningBackup {
    fun encodeExams(rows: List<BackupExam>) = JSONArray(rows.map { (course, item) ->
        JSONObject().put("course", course ?: JSONObject.NULL).put("title", item.title)
            .put("date", item.date).put("time", item.time ?: JSONObject.NULL).put("endTime", item.endTime).put("type", item.type).put("place", item.place)
            .put("notes", item.notes).put("reminder", item.reminderMinutes ?: JSONObject.NULL)
            .put("classSession", item.classSession.takeIf { course != null })
    })

    fun encodeTasks(rows: List<BackupTask>) = JSONArray(rows.map { (course, exam, item) ->
        JSONObject().put("course", course ?: JSONObject.NULL).put("exam", exam ?: JSONObject.NULL)
            .put("title", item.title).put("notes", item.notes).put("due", item.due ?: JSONObject.NULL)
            .put("reminder", item.reminderMinutes ?: JSONObject.NULL).put("completed", item.completed)
            .put("step", item.step ?: JSONObject.NULL)
            .put("classSession", item.classSession.takeIf { course != null })
    })

    fun decodeExams(rows: JSONArray, courses: IntRange): List<BackupExam> = List(rows.length()) { index ->
        val row = rows.getJSONObject(index)
        val time = row.optionalText("time")?.let { requireNotNull(it.timeOrNull()).toString() }
        val endTime = row.optionalText("endTime")?.let { requireNotNull(it.timeOrNull()) }
        require(endTime == null || (time != null && endTime > requireNotNull(time.timeOrNull())))
        val reminder = row.index("reminder", 0..10080)
        require(reminder == null || time != null)
        BackupExam(row.index("course", courses), Exam(
            tableId = 0, title = row.text("title").also { require(it.isNotBlank()) },
            date = requireNotNull(row.text("date").dateOrNull()).toString(), time = time, endTime = endTime?.toString(),
            place = row.text("place"), notes = row.text("notes"), reminderMinutes = reminder,
            type = row.optionalText("type")?.also { require(ExamType.entries.any { type -> type.name == it }) },
            classSession = row.classSession(),
        ))
    }

    fun decodeTasks(rows: JSONArray, courses: IntRange, exams: IntRange): List<BackupTask> {
        val items = List(rows.length()) { index ->
            val row = rows.getJSONObject(index)
            val exam = row.index("exam", exams)
            val due = row.optionalText("due")?.let { requireNotNull(it.dateTimeOrNull()).toString() }
            val reminder = row.index("reminder", 0..10080)
            require(reminder == null || due != null)
            val step = row.index("step", 1..7)?.also { require(it in setOf(1, 3, 7)) }
            BackupTask(row.index("course", courses), exam, StudyTask(
                tableId = 0, title = row.text("title").also { require(it.isNotBlank()) },
                notes = row.text("notes"), due = due, reminderMinutes = reminder,
                completed = row.get("completed") as Boolean, step = step,
                classSession = row.classSession(),
            ))
        }
        val templateItems = items.filter { it.exam != null && it.task.step != null }
        require(templateItems.distinctBy { it.exam to it.task.step }.size == templateItems.size)
        return items
    }

    private fun JSONObject.text(key: String) = get(key) as? String ?: error("无效的备份字段")
    private fun JSONObject.optionalText(key: String) = if (isNull(key)) null else text(key)
    private fun JSONObject.classSession() = optionalText("classSession")?.also { require(StudyClassSession.decode(it) != null) }
    private fun JSONObject.index(key: String, range: IntRange): Int? =
        if (isNull(key)) null else (get(key) as Int).also { require(it in range) }
}

