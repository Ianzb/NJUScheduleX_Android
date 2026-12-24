// SPDX-License-Identifier: Apache-2.0

package cn.ianzb.njuschedulex

import android.content.SharedPreferences
import androidx.core.content.edit
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject
import top.yukonga.miuix.kmp.theme.ColorSchemeMode

internal enum class Appearance(val label: String, val mode: ColorSchemeMode) {
    System("跟随系统", ColorSchemeMode.System),
    Light("浅色", ColorSchemeMode.Light),
    Dark("深色", ColorSchemeMode.Dark),
    Dynamic("动态取色", ColorSchemeMode.MonetSystem),
    DynamicLight("动态浅色", ColorSchemeMode.MonetLight),
    DynamicDark("动态深色", ColorSchemeMode.MonetDark),
}

internal enum class LiveNotificationStyle {
    Native, XiaomiIsland;

    companion object {
        private const val KEY = "liveNotificationStyle"

        fun fromName(value: String?) = entries.firstOrNull { it.name == value } ?: Native
        fun read(prefs: SharedPreferences) = fromName(prefs.getString(KEY, null))
    }
}

internal const val DefaultWidgetFontSize = 13
internal val widgetFontSizes = 10..20

internal data class AppOptions(
    val startup: Int = 0,
    val blur: Boolean = true,
    val appearance: Appearance = Appearance.System,
    val wideRail: Boolean = true,
    val railTop: Boolean = false,
    val liquidDock: Boolean = false,
    val autoUpdate: Boolean = true,
    val language: String = "",
    val liveNotificationStyle: LiveNotificationStyle = LiveNotificationStyle.Native,
    val weekDisplay: WeekDisplay = WeekDisplay(),
    val classAlarmMode: ClassAlarmMode = ClassAlarmMode.InApp,
    val classQuietControl: ClassQuietControl = ClassQuietControl.Silent,
    val widgetFontSize: Int = DefaultWidgetFontSize,
    val islandPresets: Map<LivePhase, LiveText> = emptyMap(),
    val monetColor: Int? = null,
    val timetableSort: TimetableSort = TimetableSort.Newest,
) {
    fun save(prefs: SharedPreferences) = prefs.edit {
        if (monetColor == null) remove("monetColor") else putInt("monetColor", monetColor)
        putInt("startup", startup)
        putBoolean("blur", blur)
        putString("theme", appearance.name)
        putBoolean("wideRail", wideRail)
        putBoolean("railTop", railTop)
        putBoolean("liquidDock", liquidDock)
        putBoolean("autoUpdate", autoUpdate)
        putString("language", language)
        putString("liveNotificationStyle", liveNotificationStyle.name)
        putString("islandPresets", islandPresets.encodeLiveTexts().toString())
        putString("weekDisplay", weekDisplay.encode().toString())
        putString("classAlarmMode", classAlarmMode.name)
        putString(ClassQuietControl.KEY, classQuietControl.name)
        putInt("widgetFontSize", widgetFontSize)
        putString("timetableSort", timetableSort.name)
    }

    companion object {
        fun read(prefs: SharedPreferences) = AppOptions(
            monetColor = prefs.getInt("monetColor", 0).takeIf { prefs.contains("monetColor") },
            startup = prefs.getInt("startup", 0).coerceIn(0, 4),
            blur = prefs.getBoolean("blur", true),
            appearance = Appearance.entries.firstOrNull { it.name == prefs.getString("theme", null) }
                ?: Appearance.System,
            wideRail = prefs.getBoolean("wideRail", true),
            railTop = prefs.getBoolean("railTop", false),
            liquidDock = prefs.getBoolean("liquidDock", false),
            autoUpdate = prefs.getBoolean("autoUpdate", true),
            language = prefs.getString("language", "").orEmpty(),
            liveNotificationStyle = LiveNotificationStyle.read(prefs),
            islandPresets = readIslandPresets(prefs),
            classAlarmMode = ClassAlarmMode.fromName(prefs.getString("classAlarmMode", null)),
            classQuietControl = ClassQuietControl.read(prefs),
            widgetFontSize = prefs.getInt("widgetFontSize", DefaultWidgetFontSize).coerceIn(widgetFontSizes),
            timetableSort = TimetableSort.read(prefs.getString("timetableSort", null)),
            weekDisplay = WeekDisplay.decode(prefs.getString("weekDisplay", null)?.let { raw ->
                runCatching { JSONObject(raw) }.getOrNull()
            }),
        )
    }
}

internal fun readIslandPresets(prefs: SharedPreferences): Map<LivePhase, LiveText> =
    runCatching { decodeLiveTexts(prefs.getString("islandPresets", null)?.let(::JSONObject)) }.getOrDefault(emptyMap())

internal data class BackupRule(val courseIndex: Int?, val rule: CourseRule)
internal data class BackupChange(val courseIndex: Int, val meetingIndex: Int, val change: ScheduleChange)
internal data class BackupTable(
    val table: Timetable,
    val entries: List<CourseEntry>,
    val rules: List<BackupRule> = emptyList(),
    val changes: List<BackupChange> = emptyList(),
    val exams: List<BackupExam> = emptyList(),
    val tasks: List<BackupTask> = emptyList(),
    val autoSync: Boolean? = null,
)
internal data class BackupFile(
    val options: AppOptions,
    val tables: List<BackupTable>,
    val activeIndex: Int?,
    val preferences: BackupPreferences? = null,
)
internal data class RestoreResult(val activeId: Long?, val added: Int, val matched: Int, val syncedTables: Map<Long, Boolean> = emptyMap())

internal fun BackupTable.portable(): BackupTable = copy(
    table = table.copy(id = 0),
    entries = entries.map { entry ->
        CourseEntry(
            entry.course.copy(id = 0, tableId = 0),
            entry.meetings.map(Meeting::withoutIds),
            entry.personal?.copy(courseId = 0),
        )
    },
)

internal object BackupCodec {
    private const val FILE_TYPE = "cn.ianzb.njuschedulex.backup"
    private const val VERSION = 4
    private const val MAX_BYTES = 16 * 1024 * 1024
    private const val MAX_NESTING_DEPTH = 16

    fun encode(file: BackupFile): String = JSONObject().apply {
        put("format", FILE_TYPE)
        put("version", VERSION)
        put("activeIndex", file.activeIndex ?: JSONObject.NULL)
        put("settings", JSONObject().apply {
            put("startup", file.options.startup)
            put("blur", file.options.blur)
            put("theme", file.options.appearance.name)
            put("wideRail", file.options.wideRail)
            put("railTop", file.options.railTop)
            put("liquidDock", file.options.liquidDock)
            put("autoUpdate", file.options.autoUpdate)
            put("language", file.options.language)
            put("liveNotificationStyle", file.options.liveNotificationStyle.name)
            put("islandPresets", file.options.islandPresets.encodeLiveTexts())
            put("weekDisplay", file.options.weekDisplay.encode())
            put("classAlarmMode", file.options.classAlarmMode.name)
            put(ClassQuietControl.KEY, file.options.classQuietControl.name)
            put("widgetFontSize", file.options.widgetFontSize)
            put("timetableSort", file.options.timetableSort.name)
            file.options.monetColor?.let { put("monetColor", it) }
        })
        file.preferences?.let { put("preferences", it.encode()) }
        put("timetables", JSONArray(file.tables.map { item ->
            JSONObject().apply {
                put("source", item.table.source)
                put("term", item.table.term)
                put("firstMonday", item.table.firstMonday)
                if (item.table.firstDayOffset != 0) put("firstDayOffset", item.table.firstDayOffset)
                if (item.table.customName.isNotBlank()) put("customName", item.table.customName)
                put("periods", item.table.periods)
                put("totalWeeks", item.table.totalWeeks)
                if (item.table.courseFields.isNotBlank()) put("courseFields", JSONArray(item.table.courseFields))
                if (item.table.automationCalendar.isNotBlank()) put("automationCalendar", JSONArray(item.table.automationCalendar))
                item.autoSync?.let { put("autoSync", it) }
                put("courses", JSONArray(item.entries.map(::encodeCourse)))
                put("exams", LearningBackup.encodeExams(item.exams))
                put("tasks", LearningBackup.encodeTasks(item.tasks))
                put("rules", JSONArray(item.rules.map(::encodeRule)))
                put("changes", JSONArray(item.changes.map { itemChange ->
                    val change = itemChange.change
                    JSONObject().apply {
                        put("courseIndex", itemChange.courseIndex)
                        put("meetingIndex", itemChange.meetingIndex)
                        put("originalWeek", change.originalWeek)
                        put("newDate", change.newDate ?: JSONObject.NULL)
                        put("start", change.start)
                        put("end", change.end)
                        put("place", change.place)
                    }
                }))
            }
        }))
    }.toString(2).also { encoded ->
        require(encoded.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "备份文件超过 16 MB" }
    }

    fun read(input: InputStream): BackupFile {
        val collected = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val length = input.read(buffer)
            if (length == -1) break
            require(collected.size() + length <= MAX_BYTES) { "备份文件超过 16 MB" }
            collected.write(buffer, 0, length)
        }
        return decode(collected.toString(Charsets.UTF_8.name()))
    }

    fun decode(text: String): BackupFile {
        require(text.length <= MAX_BYTES) { "备份文件超过 16 MB" }
        require(!exceedsNestingDepth(text)) { "备份文件嵌套层级过深" }
        val root = JSONObject(text.trimStart('\uFEFF'))
        require(root.string("format") == FILE_TYPE) { "请选择 NJUScheduleX 备份文件" }
        val version = root.integer("version")
        require(version in 1..VERSION) { "此备份版本暂不受支持" }
        val settings = root.getJSONObject("settings")
        val options = AppOptions(
            monetColor = if (settings.isNull("monetColor")) null else settings.getInt("monetColor"),
            startup = settings.integer("startup").also { require(it in 0..4) },
            blur = settings.get("blur") as Boolean,
            appearance = Appearance.valueOf(settings.string("theme")),
            wideRail = settings.get("wideRail") as Boolean,
            railTop = settings.optBoolean("railTop"),
            liquidDock = settings.optBoolean("liquidDock"),
            autoUpdate = settings.optBoolean("autoUpdate", true),
            language = settings.optString("language").takeIf { it in listOf("zh", "en") }.orEmpty(),
            liveNotificationStyle = LiveNotificationStyle.fromName(settings.optString("liveNotificationStyle")),
            islandPresets = decodeLiveTexts(settings.optJSONObject("islandPresets")),
            weekDisplay = WeekDisplay.decode(settings.optJSONObject("weekDisplay")),
            classAlarmMode = ClassAlarmMode.fromName(settings.optString("classAlarmMode")),
            classQuietControl = ClassQuietControl.fromName(settings.optString(ClassQuietControl.KEY)),
            widgetFontSize = settings.optInt("widgetFontSize", DefaultWidgetFontSize).coerceIn(widgetFontSizes),
            timetableSort = TimetableSort.read(settings.optString("timetableSort")),
        )
        val tables = root.getJSONArray("timetables").mapObjects { objectTable ->
            val source = objectTable.string("source")
            require(source.isEmpty() || SchoolSource.entries.any { it.name == source } || CourseFileSource.entries.any { it.name == source })
            val firstMonday = requireNotNull(parseMonday(objectTable.string("firstMonday")))
            val periods = objectTable.string("periods")
            require(periods.isEmpty() || periods.lines().let { lines -> lines.size <= 30 && lines.all(::validPeriod) })
            var table = Timetable(
                source = source,
                term = objectTable.string("term").also { require(it.isNotBlank()) },
                firstMonday = firstMonday.toString(),
                firstDayOffset = objectTable.optInt("firstDayOffset").also { require(it in 0..6) },
                customName = objectTable.optString("customName").trim().also { require(it.length <= 60) },
                periods = periods,
                totalWeeks = if (objectTable.has("totalWeeks")) objectTable.integer("totalWeeks").also {
                    require(it in teachingWeeks)
                } else DefaultTermWeeks,
                automationCalendar = objectTable.optJSONArray("automationCalendar")?.toString().orEmpty(),
                courseFields = objectTable.optJSONArray("courseFields")?.toString().orEmpty().also { decodeCourseFields(it) },
            )
            val courses = objectTable.getJSONArray("courses").mapObjects(::decodeCourse)
            val rules = if (version >= 2) objectTable.getJSONArray("rules").mapObjects {
                decodeRule(it, courses.indices)
            } else emptyList()
            val changes = if (version >= 2) objectTable.getJSONArray("changes").mapObjects { item ->
                val courseIndex = item.integer("courseIndex").also { require(it in courses.indices) }
                val meetings = courses[courseIndex].meetings
                val meetingIndex = item.integer("meetingIndex").also { require(it in meetings.indices) }
                val originalWeek = item.integer("originalWeek").also {
                    require(it in 1..53 && meetings[meetingIndex].day != 0 && meetings[meetingIndex].occurs(it))
                }
                val newDate = if (item.isNull("newDate")) null else LocalDate.parse(item.string("newDate")).also {
                    require(academicWeek(table, it) in 1..53)
                }.toString()
                val start = item.integer("start").also { require(it in 1..30) }
                val end = item.integer("end").also { require(it in start..30) }
                BackupChange(courseIndex, meetingIndex,
                    ScheduleChange(0, originalWeek, newDate, start, end, item.string("place")))
            } else emptyList()
            require(changes.distinctBy { Triple(it.courseIndex, it.meetingIndex, it.change.originalWeek) }.size ==
                changes.size)
            val exams = if (version >= 3) LearningBackup.decodeExams(objectTable.getJSONArray("exams"), courses.indices) else emptyList()
            val tasks = if (version >= 3) LearningBackup.decodeTasks(objectTable.getJSONArray("tasks"), courses.indices, exams.indices) else emptyList()
            val minimum = table.minimumWeeks(courses, changes.map { it.change })
            require(decodeCalendar(table.automationCalendar).all { it.week == null || it.week <= table.totalWeeks })
            if (objectTable.has("totalWeeks")) require(table.totalWeeks >= minimum)
            else table = table.copy(totalWeeks = maxOf(DefaultTermWeeks, minimum))
            BackupTable(table, courses, rules, changes, exams, tasks,
                objectTable.opt("autoSync") as? Boolean)
        }
        require(tables.distinctBy { it.table.source to it.table.term }.size == tables.size)
        val active = if (root.isNull("activeIndex")) null else root.integer("activeIndex").also {
            require(it in tables.indices)
        }
        return BackupFile(options, tables, active, root.optJSONObject("preferences")?.let(BackupPreferences::decode))
    }

    private fun exceedsNestingDepth(json: String): Boolean {
        var depth = 0
        var inString = false
        var escaped = false
        for (ch in json) {
            if (inString) {
                when {
                    escaped -> escaped = false
                    ch == '\\' -> escaped = true
                    ch == '"' -> inString = false
                }
                continue
            }
            when (ch) {
                '"' -> inString = true
                '{', '[' -> {
                    depth++
                    if (depth > MAX_NESTING_DEPTH) return true
                }
                '}', ']' -> if (depth > 0) depth--
            }
        }
        return false
    }

    private fun encodeRule(item: BackupRule): JSONObject = JSONObject().apply {
        put("courseIndex", item.courseIndex ?: JSONObject.NULL)
        put("kind", item.rule.kind)
        put("lead", item.rule.leadMinutes)
        put("prepare", item.rule.prepMinutes)
        put("walk", item.rule.walkMinutes)
        put("buffer", item.rule.bufferMinutes)
        put("message", item.rule.message)
        put("enabled", item.rule.enabled)
        put("name", item.rule.name)
        put("sortOrder", item.rule.sortOrder)
        if (item.rule.automation.isNotBlank()) put("automation", JSONObject(item.rule.automation))
    }

    private fun decodeRule(row: JSONObject, courses: IntRange): BackupRule {
        val owner = if (row.isNull("courseIndex")) null else row.integer("courseIndex").also { require(it in courses) }
        val rule = CourseRule(
            tableId = 0, courseId = null,
            kind = row.string("kind"),
            leadMinutes = row.integer("lead"),
            prepMinutes = row.integer("prepare"),
            walkMinutes = row.integer("walk"),
            bufferMinutes = row.integer("buffer"),
            message = row.string("message"),
            enabled = row.get("enabled") as Boolean,
            automation = row.optJSONObject("automation")?.toString().orEmpty(),
            name = row.optString("name"),
            sortOrder = row.optInt("sortOrder", Int.MAX_VALUE),
        )
        require(rule.isValid())
        return BackupRule(owner, rule)
    }

    private fun encodeCourse(entry: CourseEntry): JSONObject = JSONObject().apply {
        val course = entry.course
        put("sourceKey", course.sourceKey ?: JSONObject.NULL)
        put("name", course.name)
        put("teacher", course.teacher)
        put("code", course.code)
        put("examTime", course.examTime)
        put("examPlace", course.examPlace)
        put("sourceNotes", course.sourceNotes)
        if (course.sourceSnapshot.isNotBlank()) put("sourceSnapshot", JSONObject(course.sourceSnapshot))
        put("meetings", JSONArray(entry.meetings.map { meeting ->
            JSONObject().apply {
                put("day", meeting.day)
                put("start", meeting.start)
                put("end", meeting.end)
                put("weeks", meeting.weeks)
                put("place", meeting.place)
            }
        }))
        put("personal", entry.personal?.let {
            JSONObject().put("textbooks", it.textbooks).put("supplies", it.supplies).put("notes", it.notes)
                .put("colorArgb", it.colorArgb).apply {
                    if (it.courseFieldValues.isNotBlank()) put("courseFields", JSONArray(it.courseFieldValues))
                }
        } ?: JSONObject.NULL)
    }

    private fun decodeCourse(row: JSONObject): CourseEntry {
        val course = Course(
            tableId = 0,
            sourceKey = if (row.isNull("sourceKey")) null else row.string("sourceKey").also { require(it.isNotBlank()) },
            name = row.string("name").also { require(it.isNotBlank()) },
            teacher = row.string("teacher"),
            code = row.string("code"),
            examTime = row.string("examTime"),
            examPlace = row.string("examPlace"),
            sourceNotes = row.string("sourceNotes"),
            sourceSnapshot = row.optJSONObject("sourceSnapshot")?.also { snapshot ->
                CourseSyncField.entries.forEach { snapshot.getString(it.name) }
            }?.toString().orEmpty(),
        )
        val scheduled = row.getJSONArray("meetings").mapObjects { item ->
            val day = item.integer("day")
            val start = item.integer("start")
            val end = item.integer("end")
            val weeks = item.string("weeks")
            require(day in 0..7)
            if (day == 0) require(start == 0 && end == 0) else require(start in 1..30 && end in start..30)
            val weekNumbers = requireNotNull(SchoolImport.parseWeeks(weeks))
            require(day == 0 || weekNumbers.isNotEmpty())
            Meeting(day = day, start = start, end = end, weeks = weekNumbers.joinToString(","), place = item.string("place"))
        }
        val personal = row.optJSONObject("personal")?.let {
            Personal(
                textbooks = it.string("textbooks"),
                supplies = it.string("supplies"),
                notes = it.string("notes"),
                colorArgb = it.optionalOpaqueColor("colorArgb"),
                courseFieldValues = it.optJSONArray("courseFields")?.toString().orEmpty().also { raw -> decodeFieldValues(raw) },
            )
        }
        require(row.isNull("personal") || personal != null)
        return CourseEntry(course, scheduled, personal)
    }

    private fun JSONObject.string(key: String): String =
        get(key) as? String ?: throw IllegalArgumentException("无效的备份字段")

    private fun JSONObject.optionalOpaqueColor(key: String): Int? =
        if (isNull(key)) null else integer(key).also { require(it ushr 24 == 0xFF) }

    private fun JSONObject.integer(key: String): Int =
        get(key) as? Int ?: throw IllegalArgumentException("无效的备份字段")

    private inline fun <T> JSONArray.mapObjects(transform: (JSONObject) -> T): List<T> =
        List(length()) { transform(getJSONObject(it)) }
}

