// SPDX-License-Identifier: AGPL-3.0-only

package cn.ianzb.njuschedulex

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.flow.Flow

@Entity(indices = [Index(value = ["source", "term"], unique = true)])
data class Timetable(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val source: String,
    val term: String,
    val firstMonday: String,
    val periods: String = njuPeriodText,
    @ColumnInfo(defaultValue = "18") val totalWeeks: Int = DefaultTermWeeks,
    @ColumnInfo(defaultValue = "''") val automationCalendar: String = "",
    @ColumnInfo(defaultValue = "''") val courseFields: String = "",
) {
    fun currentWeek(today: LocalDate = LocalDate.now()): Int =
        (Math.floorDiv(ChronoUnit.DAYS.between(LocalDate.parse(firstMonday), today), 7L) + 1)
            .coerceIn(1L, totalWeeks.toLong()).toInt()
}

@Entity(
    foreignKeys = [ForeignKey(Timetable::class, ["id"], ["tableId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("tableId")],
)
data class Course(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val tableId: Long,
    val sourceKey: String? = null,
    val name: String,
    val teacher: String = "",
    val code: String = "",
    val examTime: String = "",
    val examPlace: String = "",
    val sourceNotes: String = "",
    @ColumnInfo(defaultValue = "''") val sourceSnapshot: String = "",
)

@Entity(
    foreignKeys = [ForeignKey(Course::class, ["id"], ["courseId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("courseId")],
)
data class Meeting(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val courseId: Long = 0,
    val day: Int,
    val start: Int,
    val end: Int,
    val weeks: String,
    val place: String,
) {
    fun occurs(week: Int) = weeks.isBlank() || week.toString() in weeks.split(",")
    fun withoutIds() = copy(id = 0, courseId = 0)
}

@Entity(
    foreignKeys = [ForeignKey(Course::class, ["id"], ["courseId"], onDelete = ForeignKey.CASCADE)],
)
data class Personal(
    @PrimaryKey val courseId: Long = 0,
    val textbooks: String = "",
    val supplies: String = "",
    val notes: String = "",
    val colorArgb: Int? = null,
    @ColumnInfo(defaultValue = "''") val courseFieldValues: String = "",
)

data class CourseEntry(
    @Embedded val course: Course,
    @Relation(parentColumn = "id", entityColumn = "courseId") val meetings: List<Meeting>,
    @Relation(parentColumn = "id", entityColumn = "courseId") val personal: Personal?,
)

@Dao
abstract class ScheduleDao {
    @Query("SELECT * FROM Timetable ORDER BY id DESC")
    abstract fun tables(): Flow<List<Timetable>>

    @Query("SELECT * FROM Timetable ORDER BY id DESC")
    abstract suspend fun allTables(): List<Timetable>

    @Transaction
    @Query("SELECT * FROM Course WHERE tableId = :tableId ORDER BY name, id")
    abstract fun courses(tableId: Long): Flow<List<CourseEntry>>

    @Transaction
    @Query("SELECT * FROM Course WHERE tableId = :tableId ORDER BY name, id")
    abstract suspend fun snapshot(tableId: Long): List<CourseEntry>

    @Query("SELECT * FROM Timetable WHERE source = :source AND term = :term")
    abstract suspend fun findTable(source: String, term: String): Timetable?

    @Query("SELECT sourceSnapshot FROM Course WHERE id = :id")
    abstract suspend fun courseSourceSnapshot(id: Long): String?

    @Insert
    abstract suspend fun insertTable(table: Timetable): Long

    @Update
    abstract suspend fun updateTable(table: Timetable)

    @Insert
    abstract suspend fun insertCourse(course: Course): Long

    @Update
    abstract suspend fun updateCourse(course: Course)

    @Insert
    abstract suspend fun insertMeetings(meetings: List<Meeting>)

    @Query("SELECT * FROM Meeting WHERE courseId = :courseId ORDER BY id")
    abstract suspend fun courseMeetings(courseId: Long): List<Meeting>

    @Update
    abstract suspend fun updateMeetings(meetings: List<Meeting>)

    @Delete
    abstract suspend fun removeMeetings(meetings: List<Meeting>)

    @Query("SELECT * FROM CourseRule WHERE tableId = :tableId ORDER BY sortOrder, id")
    abstract fun observeRules(tableId: Long): Flow<List<CourseRule>>

    @Query("SELECT * FROM CourseRule WHERE tableId = :tableId ORDER BY sortOrder, id")
    abstract suspend fun rules(tableId: Long): List<CourseRule>

    @Upsert
    abstract suspend fun saveRule(rule: CourseRule)

    @Query("UPDATE CourseRule SET sortOrder = :position WHERE id = :id AND tableId = :tableId")
    abstract suspend fun updateRuleOrder(tableId: Long, id: Long, position: Int)

    @Query("UPDATE CourseRule SET enabled = :enabled WHERE id = :id AND tableId = :tableId")
    abstract suspend fun setRuleEnabled(tableId: Long, id: Long, enabled: Boolean)

    @Delete
    abstract suspend fun deleteRule(rule: CourseRule)

    @Query("SELECT ScheduleChange.* FROM ScheduleChange JOIN Meeting ON Meeting.id = ScheduleChange.meetingId JOIN Course ON Course.id = Meeting.courseId WHERE Course.tableId = :tableId ORDER BY meetingId, originalWeek")
    abstract fun observeChanges(tableId: Long): Flow<List<ScheduleChange>>

    @Query("SELECT ScheduleChange.* FROM ScheduleChange JOIN Meeting ON Meeting.id = ScheduleChange.meetingId JOIN Course ON Course.id = Meeting.courseId WHERE Course.tableId = :tableId ORDER BY meetingId, originalWeek")
    abstract suspend fun changes(tableId: Long): List<ScheduleChange>

    @Upsert
    abstract suspend fun saveChange(change: ScheduleChange)

    @Delete
    abstract suspend fun deleteChange(change: ScheduleChange)

    @Query("DELETE FROM Course WHERE id = :id")
    abstract suspend fun deleteCourse(id: Long)

    @Upsert
    abstract suspend fun savePersonal(personal: Personal)

    @Query("SELECT * FROM Personal WHERE courseId = :courseId")
    abstract suspend fun personal(courseId: Long): Personal?

    @Query("SELECT * FROM StudyTask WHERE tableId = :tableId ORDER BY id")
    abstract fun observeTasks(tableId: Long): Flow<List<StudyTask>>
    @Query("SELECT * FROM Exam WHERE tableId = :tableId ORDER BY id")
    abstract fun observeExams(tableId: Long): Flow<List<Exam>>
    @Query("SELECT * FROM StudyTask WHERE tableId = :tableId ORDER BY id")
    abstract suspend fun tasks(tableId: Long): List<StudyTask>
    @Query("SELECT * FROM Exam WHERE tableId = :tableId ORDER BY id")
    abstract suspend fun exams(tableId: Long): List<Exam>
    @Upsert
    abstract suspend fun saveTask(task: StudyTask)
    @Upsert
    abstract suspend fun saveExam(exam: Exam): Long
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertReview(tasks: List<StudyTask>)
    @Insert
    abstract suspend fun insertExam(exam: Exam): Long
    @Delete
    abstract suspend fun deleteTask(task: StudyTask)
    @Delete
    abstract suspend fun deleteExam(exam: Exam)
}

@Database(
    entities = [Timetable::class, Course::class, Meeting::class, Personal::class, CourseRule::class, ScheduleChange::class, Exam::class, StudyTask::class],
    version = 8,
    autoMigrations = [AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4)],
)
abstract class ScheduleDatabase : RoomDatabase() {
    abstract fun schedule(): ScheduleDao

    companion object {
        val FROM_7_TO_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE Course ADD COLUMN sourceSnapshot TEXT NOT NULL DEFAULT ''")
            }
        }

        val FROM_6_TO_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE Timetable ADD COLUMN courseFields TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE Personal ADD COLUMN courseFieldValues TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE CourseRule ADD COLUMN name TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE CourseRule ADD COLUMN sortOrder INTEGER NOT NULL DEFAULT 2147483647")
            }
        }

        val FROM_5_TO_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE CourseRule ADD COLUMN automation TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE Timetable ADD COLUMN automationCalendar TEXT NOT NULL DEFAULT ''")
            }
        }

        val FROM_4_TO_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE Timetable ADD COLUMN totalWeeks INTEGER NOT NULL DEFAULT 18")
                db.execSQL("UPDATE Timetable SET periods = ? WHERE trim(periods) = ''", arrayOf(njuPeriodText))
                db.query("SELECT id, firstMonday FROM Timetable").use { tables ->
                    while (tables.moveToNext()) {
                        val id = tables.getLong(0)
                        val monday = LocalDate.parse(tables.getString(1))
                        var weeks = DefaultTermWeeks
                        db.query(
                            "SELECT Meeting.weeks FROM Meeting JOIN Course ON Course.id = Meeting.courseId WHERE Course.tableId = ?",
                            arrayOf(id),
                        ).use { meetings ->
                            while (meetings.moveToNext()) {
                                weeks = maxOf(weeks, SchoolImport.parseWeeks(meetings.getString(0))?.lastOrNull() ?: 1)
                            }
                        }
                        db.query(
                            "SELECT originalWeek, newDate FROM ScheduleChange JOIN Meeting ON Meeting.id = ScheduleChange.meetingId " +
                                "JOIN Course ON Course.id = Meeting.courseId WHERE Course.tableId = ?",
                            arrayOf(id),
                        ).use { changes ->
                            while (changes.moveToNext()) {
                                val destination = changes.getString(1)?.dateOrNull()
                                val destinationWeek = destination?.let {
                                    (Math.floorDiv(ChronoUnit.DAYS.between(monday, it), 7L) + 1).coerceIn(1, 53).toInt()
                                } ?: 1
                                weeks = maxOf(weeks, changes.getInt(0).coerceIn(teachingWeeks), destinationWeek)
                            }
                        }
                        db.execSQL("UPDATE Timetable SET totalWeeks = ? WHERE id = ?", arrayOf<Any>(weeks, id))
                    }
                }
            }
        }

        val FROM_1_TO_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS CourseRule (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        tableId INTEGER NOT NULL,
                        courseId INTEGER,
                        kind TEXT NOT NULL,
                        leadMinutes INTEGER NOT NULL,
                        prepMinutes INTEGER NOT NULL,
                        walkMinutes INTEGER NOT NULL,
                        bufferMinutes INTEGER NOT NULL,
                        message TEXT NOT NULL,
                        enabled INTEGER NOT NULL,
                        FOREIGN KEY(tableId) REFERENCES Timetable(id) ON DELETE CASCADE,
                        FOREIGN KEY(courseId) REFERENCES Course(id) ON DELETE CASCADE
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_CourseRule_tableId ON CourseRule(tableId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_CourseRule_courseId ON CourseRule(courseId)")
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS ScheduleChange (
                        meetingId INTEGER NOT NULL,
                        originalWeek INTEGER NOT NULL,
                        newDate TEXT,
                        start INTEGER NOT NULL,
                        end INTEGER NOT NULL,
                        place TEXT NOT NULL,
                        PRIMARY KEY(meetingId, originalWeek),
                        FOREIGN KEY(meetingId) REFERENCES Meeting(id) ON DELETE CASCADE
                    )
                """.trimIndent())
            }
        }
    }
}

data class PlannedCourse(
    val course: Course,
    val meetings: List<Meeting>,
    val scheduleComplete: Boolean = true,
)
enum class Change { New, Changed, Same, Missing }
internal data class AutomaticSyncResult(val status: SyncStatus, val needsReview: Boolean = false, val completed: Boolean = false)
data class ImportChange(
    val type: Change,
    val incoming: PlannedCourse? = null,
    val local: CourseEntry? = null,
    val fieldChanges: List<CourseSyncChange> = emptyList(),
)

fun changesFor(
    existing: List<CourseEntry>, incoming: List<PlannedCourse>, protectedMeetings: Set<Long> = emptySet(),
): List<ImportChange> {
    val previous = existing.filter { it.course.sourceKey != null }.groupBy { it.course.sourceKey }
    val matched = mutableSetOf<Long>()
    val changes = incoming.map { item ->
        val old = previous[item.course.sourceKey]?.singleOrNull()
        val review = CourseSourceSync(item, old, protectedMeetings)
        if (old == null) {
            ImportChange(Change.New, item, fieldChanges = review.changes)
        } else {
            matched += old.course.id
            val (_, _, merged) = review.apply()
            val hasNewFields = merged?.copy(courseId = old.course.id) != old.personal
            val kind = if (review.changes.isNotEmpty() || hasNewFields) Change.Changed else Change.Same
            ImportChange(kind, item, old, review.changes)
        }
    }
    return changes + previous.values.flatten().filterNot { it.course.id in matched }
        .map { ImportChange(Change.Missing, local = it) }
}

class ScheduleRepository(private val db: ScheduleDatabase) {
    val dao = db.schedule()

    suspend fun saveEdit(table: Timetable?, draft: PlannedCourse, personal: Personal): Long =
        db.withTransaction {
            val tableId = table?.id ?: existingOrNewManual()
            val baseline = if (draft.course.id == 0L) "" else dao.courseSourceSnapshot(draft.course.id).orEmpty()
            val course = draft.course.copy(tableId = tableId, sourceSnapshot = baseline)
            val courseId = writeCourse(course, draft.meetings)
            dao.savePersonal(personal.copy(courseId = courseId))
            tableId
        }

    suspend fun setCourseColor(courseId: Long, colorArgb: Int?) = db.withTransaction {
        val personal = dao.personal(courseId) ?: Personal(courseId = courseId)
        dao.savePersonal(personal.copy(colorArgb = colorArgb))
    }

    internal suspend fun saveEditedRule(rule: CourseRule) = db.withTransaction {
        if (rule.id == 0L) dao.saveRule(rule)
        else {
            val current = checkNotNull(dao.rules(rule.tableId).find { it.id == rule.id })
            dao.saveRule(rule.copy(sortOrder = current.sortOrder))
        }
    }

    internal suspend fun reorderRules(tableId: Long, ids: List<Long>) = db.withTransaction {
        val current = dao.rules(tableId).map(CourseRule::id)
        val existing = current.toSet()
        val ordered = ids.distinct().filter { it in existing }
        val revised = ordered + current.filterNot { it in ordered }
        revised.forEachIndexed { index, id -> dao.updateRuleOrder(tableId, id, index) }
    }

    internal suspend fun saveCourseFields(table: Timetable, fields: List<CourseField>) = db.withTransaction {
        val current = checkNotNull(dao.findTable(table.source, table.term))
        check(current.id == table.id && current.courseFields == table.courseFields)
        val encoded = encodeCourseFields(fields)
        decodeCourseFields(encoded)
        dao.updateTable(current.copy(courseFields = encoded))
    }

    internal suspend fun saveAutomationDays(table: Timetable, days: List<CalendarDay>) = db.withTransaction {
        require(days.all { it.week == null || it.week in 1..table.totalWeeks })
        val current = checkNotNull(dao.findTable(table.source, table.term))
        check(current.id == table.id && current.automationCalendar == table.automationCalendar)
        dao.updateTable(current.copy(automationCalendar = encodeCalendar(days)))
    }

    internal suspend fun updateTerm(original: Timetable, table: Timetable, draft: List<PeriodDraft>) = db.withTransaction {
        require(table.totalWeeks in teachingWeeks)
        val stored = checkNotNull(dao.findTable(table.source, table.term))
        require(stored.id == table.id)
        if (stored.firstMonday != original.firstMonday || stored.totalWeeks != original.totalWeeks ||
            stored.periodTimes() != original.periodTimes()) throw TermValidation(R.string.term_settings_changed)
        val periods = table.periodTimes()
        if (periods.size !in 1..30 || !periods.all(::validPeriod) || periods != draft.map(PeriodDraft::time)) {
            throw TermValidation(R.string.term_invalid_period_times)
        }
        val originalNumbers = draft.mapNotNull(PeriodDraft::originalNumber)
        require(originalNumbers.distinct().size == originalNumbers.size &&
            originalNumbers.all { it in 1..original.periodTimes().size })
        val remapped = draft.mapIndexedNotNull { index, row -> row.originalNumber?.let { it to index + 1 } }.toMap()
        val renumbered = (1..original.periodTimes().size).any { it != remapped[it] }
        val entries = dao.snapshot(table.id)
        if (renumbered && SchoolSource.entries.any { it.name == table.source }) {
            val importedMax = entries.asSequence().filter { it.course.sourceKey != null }
                .flatMap { it.meetings.asSequence() }.maxOfOrNull(Meeting::end) ?: 0
            val schoolPeriods = maxOf(njuPeriods.size, importedMax).coerceAtMost(original.periodTimes().size)
            if ((1..schoolPeriods).any { it != remapped[it] }) throw TermValidation(R.string.term_school_period_numbers)
        }
        val changes = dao.changes(table.id)
        if (changes.any { change -> change.newDate?.dateOrNull()?.let { academicWeek(table, it) < 1 } == true }) {
            throw TermValidation(R.string.term_changed_date_before_start)
        }
        val minimum = table.minimumWeeks(entries, changes)
        if (table.totalWeeks < minimum) throw TermValidation(R.string.term_week_in_use, minimum)
        if (decodeCalendar(stored.automationCalendar).any { it.week != null && it.week > table.totalWeeks }) {
            throw TermValidation(R.string.term_makeup_outside_range)
        }
        if (renumbered) {
            val meetings = entries.flatMap(CourseEntry::meetings).filter { it.day != 0 }
            val byId = meetings.associate { meeting ->
                val range = remapped.remapPeriodRange(meeting.start, meeting.end)
                meeting.id to meeting.copy(start = range.first, end = range.last)
            }
            val moved = meetings.mapNotNull { previous -> byId.getValue(previous.id).takeIf { it != previous } }
            if (moved.isNotEmpty()) dao.updateMeetings(moved)
            changes.forEach { change ->
                val range = if (change.newDate != null) remapped.remapPeriodRange(change.start, change.end)
                else byId[change.meetingId]?.let { it.start..it.end } ?: return@forEach
                val revised = change.copy(start = range.first, end = range.last)
                if (revised != change) dao.saveChange(revised)
            }
            dao.rules(table.id).forEach { rule ->
                val options = rule.options
                val updated = options.periods.mapTo(mutableSetOf()) {
                    remapped[it] ?: throw TermValidation(R.string.term_period_in_use, it)
                }
                if (updated != options.periods) dao.saveRule(rule.copy(automation = options.copy(periods = updated).encode()))
            }
        }
        dao.updateTable(table.copy(automationCalendar = stored.automationCalendar, courseFields = stored.courseFields))
    }

    suspend fun preview(source: String, term: String, incoming: List<PlannedCourse>): Pair<Timetable?, List<ImportChange>> =
        db.withTransaction {
            val existing = dao.findTable(source, term)
            val locked = existing?.let { dao.changes(it.id).mapTo(mutableSetOf(), ScheduleChange::meetingId) }.orEmpty()
            existing to changesFor(existing?.let { dao.snapshot(it.id) }.orEmpty(), incoming, locked)
        }

    suspend fun applyImport(
        table: Timetable,
        reviewed: List<ImportChange>,
        selected: Set<Int>,
        overwrite: Map<Int, Set<CourseSyncField>> = emptyMap(),
    ): Long = db.withTransaction {
        require(selected.any { reviewed[it].type in setOf(Change.New, Change.Changed, Change.Missing) } ||
            reviewed.any { it.type == Change.Same })
        val current = dao.findTable(table.source, table.term)
        val incoming = reviewed.mapNotNull { it.incoming }
        val locked = current?.let { dao.changes(it.id).mapTo(mutableSetOf(), ScheduleChange::meetingId) }.orEmpty()
        check(changesFor(current?.let { dao.snapshot(it.id) }.orEmpty(), incoming, locked) == reviewed) {
            "课表已变化，请重新预览"
        }
        val selectedMeetings = selected.flatMap { reviewed[it].incoming?.meetings.orEmpty() }
        val localMinimum = if (current == null) 1 else table.minimumWeeks(dao.snapshot(current.id), dao.changes(current.id))
        val calendar = current?.automationCalendar ?: table.automationCalendar
        val calendarMinimum = decodeCalendar(calendar).maxOfOrNull { it.week ?: 1 } ?: 1
        val resolved = table.copy(
            totalWeeks = maxOf(table.totalWeeks, selectedMeetings.lastScheduledWeek(), localMinimum, calendarMinimum),
            automationCalendar = calendar,
            courseFields = current?.courseFields ?: table.courseFields,
        )
        val tableId = current?.id ?: dao.insertTable(resolved.copy(id = 0))
        if (current != null && resolved.copy(id = tableId) != current) {
            dao.updateTable(resolved.copy(id = tableId))
        }
        for ((index, item) in reviewed.withIndex()) {
            if (index !in selected && item.type != Change.Same) continue
            when (item.type) {
                Change.New, Change.Changed, Change.Same -> {
                    val imported = requireNotNull(item.incoming)
                    val (course, meetings, personal) = CourseSourceSync(imported, item.local, locked).apply(overwrite[index].orEmpty())
                    val revised = course.copy(tableId = tableId)
                    val existingCourse = item.local?.course
                    val id = if (revised != existingCourse ||
                        meetings.map(Meeting::withoutIds).toSet() != item.local?.meetings.orEmpty().map(Meeting::withoutIds).toSet()) {
                        writeCourse(revised, meetings)
                    } else revised.id
                    val merged = personal?.copy(courseId = id)
                    if (merged != null && merged != item.local?.personal) dao.savePersonal(merged)
                }
                Change.Missing -> dao.deleteCourse(requireNotNull(item.local).course.id)
            }
        }
        tableId
    }

    internal suspend fun applyAutomaticSync(table: Timetable, incoming: IncomingSchedule): AutomaticSyncResult = db.withTransaction {
        if (incoming.warnings != 0 || incoming.courses.isEmpty()) return@withTransaction AutomaticSyncResult(SyncStatus(SyncState.Incomplete))
        fun normalizedTerm(term: String) = term.replace(Regex("[\\s第学年期]"), "")
            .replace("一", "1").replace("二", "2").replace("--", "-").replace("-", "")
        if (normalizedTerm(table.term) != normalizedTerm(incoming.term)) return@withTransaction AutomaticSyncResult(SyncStatus(SyncState.TermChanged))
        val stored = dao.findTable(table.source, table.term)
        if (stored == null || stored.id != table.id) return@withTransaction AutomaticSyncResult(SyncStatus(SyncState.TimetableChanged))
        val current = dao.snapshot(table.id)
        val locallyAdjusted = dao.changes(table.id).mapTo(mutableSetOf(), ScheduleChange::meetingId)
        val matchedIds = mutableSetOf<Long>()
        var changed = 0
        var unmatched = 0
        val duplicateKeys = incoming.courses.mapNotNull { it.course.sourceKey }.groupingBy { it }.eachCount()
        for (row in incoming.courses) {
            if ((duplicateKeys[row.course.sourceKey] ?: 0) > 1) {
                unmatched++
                continue
            }
            val exact = current.filter { it.course.sourceKey != null && it.course.sourceKey == row.course.sourceKey }
            val legacy = current.filter {
                it.course.sourceKey != null && it.course.code.isNotBlank() &&
                    it.course.code == row.course.code && it.course.name == row.course.name
            }
            val old = exact.singleOrNull() ?: legacy.singleOrNull()?.takeIf {
                incoming.courses.count { item -> item.course.code == row.course.code } == 1
            }
            if (old == null || !matchedIds.add(old.course.id)) {
                unmatched++
                continue
            }
            if (row.meetings.lastScheduledWeek() > stored.totalWeeks) {
                unmatched++
                continue
            }
            val review = CourseSourceSync(row, old, locallyAdjusted)
            if (review.changes.any(CourseSyncChange::conflict)) {
                unmatched++
                continue
            }
            val (updated, meetings, personal) = review.apply()
            val merged = personal?.copy(courseId = old.course.id)
            val fieldsChanged = merged != old.personal
            val scheduleChanged = old.meetings.map(Meeting::withoutIds).toSet() != meetings.map(Meeting::withoutIds).toSet()
            val courseChanged = updated.copy(sourceSnapshot = old.course.sourceSnapshot) != old.course || scheduleChanged
            if (courseChanged || updated.sourceSnapshot != old.course.sourceSnapshot) writeCourse(updated, meetings)
            if (merged != null && fieldsChanged) dao.savePersonal(merged)
            if (courseChanged || fieldsChanged) changed++
        }
        val missing = current.count { it.course.sourceKey != null && it.course.id !in matchedIds }
        val pending = unmatched + missing
        if (pending == 0) AutomaticSyncResult(SyncStatus(SyncState.Completed, courses = changed), completed = true)
        else AutomaticSyncResult(SyncStatus(SyncState.Review, courses = changed, pending = pending), needsReview = true, completed = true)
    }

    internal suspend fun learning(tableId: Long): StudySnapshot = db.withTransaction {
        StudySnapshot(dao.tasks(tableId), dao.exams(tableId))
    }

    internal suspend fun saveLearningTask(task: StudyTask) = db.withTransaction {
        dao.saveTask(if (task.tableId != 0L) task else task.copy(tableId = existingOrNewManual()))
    }

    internal suspend fun saveLearningExam(exam: Exam, shiftDays: Long? = null) = db.withTransaction {
        val item = if (exam.tableId != 0L) exam else exam.copy(tableId = existingOrNewManual())
        dao.saveExam(item)
        if (shiftDays != null && item.id != 0L) {
            dao.tasks(item.tableId).filter { it.examId == item.id && !it.completed }.forEach {
                dao.saveTask(it.shift(shiftDays))
            }
        }
    }

    internal suspend fun reminderSnapshot(activeId: Long): RuleSnapshot? = db.withTransaction {
        val tables = dao.allTables()
        val table = tables.firstOrNull { it.id == activeId } ?: tables.firstOrNull() ?: return@withTransaction null
        RuleSnapshot(table, dao.snapshot(table.id), dao.rules(table.id), dao.changes(table.id))
    }

    internal suspend fun exportBackup(options: AppOptions, activeId: Long?): BackupFile = db.withTransaction {
        val tables = dao.allTables()
        val activeIndex = tables.indexOfFirst { it.id == activeId }.takeIf { it >= 0 }
        BackupFile(
            options = options,
            tables = tables.map { backupTable(it) },
            activeIndex = activeIndex,
        )
    }

    internal suspend fun restoreBackup(file: BackupFile): RestoreResult = db.withTransaction {
        val existing = dao.allTables().associateByTo(mutableMapOf()) { it.source to it.term }
        // Reserve original names for every entry before allocating any conflict copies.
        val namesInBackup = file.tables.mapTo(mutableSetOf()) { it.table.source to it.table.term }
        var added = 0
        val restoredIds = file.tables.map { item ->
            val base = item.table.term
            val source = item.table.source
            var candidate = base
            var suffix = 1
            var target: Timetable?
            while (true) {
                target = existing[source to candidate]
                if (target == null) {
                    if (candidate == base || source to candidate !in namesInBackup) break
                } else if ((candidate == base || source to candidate !in namesInBackup) &&
                    backupTable(target) ==
                    item.copy(table = item.table.copy(term = candidate))) {
                    break
                }
                candidate = if (suffix == 1) "$base（备份）" else "$base（备份 $suffix）"
                suffix++
            }
            target?.id ?: run {
                val table = item.table.copy(id = 0, term = candidate)
                val id = dao.insertTable(table)
                val entries = item.entries.map { entry ->
                    val savedId = writeCourse(entry.course.copy(id = 0, tableId = id), entry.meetings)
                    entry.personal?.let { dao.savePersonal(it.copy(courseId = savedId)) }
                    savedId to dao.courseMeetings(savedId)
                }
                for (rule in item.rules) {
                    val courseId = rule.courseIndex?.let { entries[it].first }
                    dao.saveRule(rule.rule.copy(id = 0, tableId = id, courseId = courseId))
                }
                for (patch in item.changes) {
                    val original = item.entries[patch.courseIndex].meetings[patch.meetingIndex].withoutIds()
                    val restored = entries[patch.courseIndex].second.first { it.withoutIds() == original }
                    dao.saveChange(patch.change.copy(meetingId = restored.id))
                }
                val exams = item.exams.map { backup ->
                    dao.insertExam(backup.exam.copy(tableId = id, courseId = backup.course?.let { entries[it].first }))
                }
                for (backup in item.tasks) {
                    dao.saveTask(backup.task.copy(tableId = id, courseId = backup.course?.let { entries[it].first },
                        examId = backup.exam?.let { exams[it] }))
                }
                existing[source to candidate] = table.copy(id = id)
                added++
                id
            }
        }
        RestoreResult(file.activeIndex?.let { restoredIds[it] }, added, restoredIds.size - added)
    }

    private suspend fun backupTable(table: Timetable): BackupTable {
        val entries = dao.snapshot(table.id).map { entry -> entry.copy(meetings = entry.meetings.sortedBy(Meeting::id)) }
        val courses = entries.mapIndexed { index, entry -> entry.course.id to index }.toMap()
        val meetings = entries.flatMapIndexed { courseIndex, entry ->
            entry.meetings.mapIndexed { index, meeting -> meeting.id to (courseIndex to index) }
        }.toMap()
        val rules = dao.rules(table.id).map {
            BackupRule(it.courseId?.let(courses::getValue), it.copy(id = 0, tableId = 0, courseId = null))
        }
        val changes = dao.changes(table.id).map { change ->
            val (courseIndex, meetingIndex) = meetings.getValue(change.meetingId)
            BackupChange(courseIndex, meetingIndex, change.copy(meetingId = 0))
        }.sortedWith(compareBy({ it.courseIndex }, { it.meetingIndex }, { it.change.originalWeek }))
        val exams = dao.exams(table.id)
        val examIndexes = exams.mapIndexed { index, exam -> exam.id to index }.toMap()
        val archivedExams = exams.map {
            BackupExam(it.courseId?.let(courses::getValue), it.copy(id = 0, tableId = 0, courseId = null))
        }
        val archivedTasks = dao.tasks(table.id).map {
            BackupTask(it.courseId?.let(courses::getValue), it.examId?.let(examIndexes::getValue),
                it.copy(id = 0, tableId = 0, courseId = null, examId = null))
        }
        return BackupTable(table, entries, rules, changes, archivedExams, archivedTasks).portable()
    }

    private suspend fun existingOrNewManual(): Long {
        val name = DefaultManualTimetableName
        return dao.findTable("", name)?.id ?: dao.insertTable(
            Timetable(source = "", term = name, firstMonday = currentMonday().toString()),
        )
    }

    private suspend fun writeCourse(course: Course, meetings: List<Meeting>): Long {
        val id = if (course.id == 0L) dao.insertCourse(course) else {
            dao.updateCourse(course)
            course.id
        }
        val current = dao.courseMeetings(id)
        val remaining = meetings.map(Meeting::withoutIds).distinct().toMutableList()
        val removed = current.filter { !remaining.remove(it.withoutIds()) }
        if (removed.isNotEmpty()) dao.removeMeetings(removed)
        if (remaining.isNotEmpty()) dao.insertMeetings(remaining.map { it.copy(courseId = id) })
        return id
    }
}

fun currentMonday(date: LocalDate = LocalDate.now()): LocalDate =
    date.minusDays((date.dayOfWeek.value - 1).toLong())
