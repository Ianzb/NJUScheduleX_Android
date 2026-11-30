// SPDX-License-Identifier: AGPL-3.0-only
package cn.ianzb.njuschedulex

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.net.Network
import android.webkit.CookieManager
import android.util.AtomicFile
import androidx.core.content.edit
import java.io.IOException
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

internal val SchoolSource.supportsNativeSync: Boolean
    get() = this != SchoolSource.UndergraduateSelection

internal class SchoolSessionExpired : IOException("School session expired")
internal class SchoolScheduleUnavailable : IOException("School returned no usable timetable data")

internal object NativeScheduleClient {
    private const val UNDERGRAD = "https://ehallapp.nju.edu.cn/jwapp/sys/wdkb"
    private const val GRAD = "https://ehallapp.nju.edu.cn/gsapp/sys/wdkbapp"
    private const val SELECTION =
        "https://yjsxk.nju.edu.cn/yjsxkapp/sys/xsxkapp/xsxkCourse/loadStdCourseInfo.do"

    suspend fun fetch(source: SchoolSource, network: Network? = null): IncomingSchedule = withContext(Dispatchers.IO) {
        when (source) {
            SchoolSource.UndergraduateOffice -> {
                val term = action(source, network, "$UNDERGRAD/modules/jshkcb", "dqxnxq").rows()
                    .optJSONObject(0) ?: throw SchoolScheduleUnavailable()
                val code = term.optString("DM").takeIf(String::isNotBlank) ?: throw SchoolScheduleUnavailable()
                val courses = JSONArray()
                var page = 1
                var expected = 0
                do {
                    val result = action(source, network, "$UNDERGRAD/modules/xskcb", "cxxskclb", mapOf(
                        "XNXQDM" to code, "pageNumber" to page.toString(), "pageSize" to "50",
                    ))
                    val rows = result.rows()
                    if (page == 1) expected = result.optInt("totalSize", rows.length())
                    for (index in 0 until rows.length()) courses.put(rows.getJSONObject(index))
                    if (rows.length() == 0 || ++page > 20) break
                } while (courses.length() < expected)
                if (courses.length() < expected) throw SchoolScheduleUnavailable()
                decodeRows(term.optString("MC").ifBlank { code }, courses)
            }
            SchoolSource.GraduateOffice -> {
                val terms = action(source, network, "$GRAD/modules/xskcb", "kfdxnxqcx").rows()
                val term = (0 until terms.length()).map { terms.getJSONObject(it) }
                    .filter { it.optString("XNXQDM").isNotBlank() }.minByOrNull { it.optInt("PX", Int.MAX_VALUE) }
                    ?: throw SchoolScheduleUnavailable()
                val code = term.getString("XNXQDM")
                val rows = action(source, network, "$GRAD/modules/xskcb", "xsjxrwcx", mapOf("XNXQDM" to code)).rows()
                decodeRows(term.optString("XNXQDM_DISPLAY").ifBlank { code }, rows)
            }
            SchoolSource.GraduateSelection -> {
                val list = request(source, network, SELECTION, null).getJSONArray("results")
                if (list.length() == 0) throw SchoolEmptyTerm("")
                val term = list.optJSONObject(list.length() - 1)?.optString("XNXQMC").orEmpty()
                if (term.isBlank()) throw SchoolScheduleUnavailable()
                val rows = JSONArray()
                for (index in 0 until list.length()) {
                    val row = list.getJSONObject(index)
                    if (row.optString("XNXQMC") == term) rows.put(row)
                }
                decodeRows(term, rows)
            }
            SchoolSource.UndergraduateSelection -> throw SchoolScheduleUnavailable()
        }
    }

    private fun action(source: SchoolSource, network: Network?, base: String, name: String, fields: Map<String, String> = emptyMap()): JSONObject {
        val envelope = request(source, network, "$base/$name.do", fields)
        return envelope.optJSONObject("datas")?.optJSONObject(name) ?: throw SchoolScheduleUnavailable()
    }

    private fun request(source: SchoolSource, network: Network?, target: String, fields: Map<String, String>?): JSONObject {
        require(source.allows(target))
        val session = CookieManager.getInstance().getCookie(target)
        if (session.isNullOrBlank()) throw SchoolSessionExpired()
        val url = URL(target)
        val connection = ((network?.openConnection(url) ?: url.openConnection()) as HttpURLConnection).apply {
            connectTimeout = 12_000
            readTimeout = 18_000
            instanceFollowRedirects = false
            setRequestProperty("Cookie", session)
            setRequestProperty("Accept", "application/json")
            setRequestProperty("X-Requested-With", "XMLHttpRequest")
            setRequestProperty("Referer", source.entryReferer())
            if (fields != null) {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            }
        }
        try {
            if (fields != null) connection.outputStream.use { out ->
                val encoded = fields.entries.joinToString("&") { (key, value) ->
                    URLEncoder.encode(key, "UTF-8") + "=" + URLEncoder.encode(value, "UTF-8")
                }
                out.write(encoded.toByteArray(Charsets.UTF_8))
            }
            val status = connection.responseCode
            if (status in 300..399 || status == 401 || status == 403) throw SchoolSessionExpired()
            if (status !in 200..299) throw SchoolScheduleUnavailable()
            connection.headerFields.entries.filter { it.key?.equals("Set-Cookie", true) == true }
                .flatMap { it.value }.forEach { CookieManager.getInstance().setCookie(target, it) }
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val buffer = CharArray(8192)
                buildString {
                    while (true) {
                        val count = reader.read(buffer)
                        if (count < 0) break
                        if (length + count > 2_000_000) throw SchoolScheduleUnavailable()
                        append(buffer, 0, count)
                    }
                }
            }.trimStart()
            if (body.startsWith("<")) {
                if (body.contains("authserver") || body.contains("统一身份认证")) throw SchoolSessionExpired()
                throw SchoolScheduleUnavailable()
            }
            return JSONObject(body)
        } finally {
            connection.disconnect()
        }
    }

    private fun SchoolSource.entryReferer() = when (this) {
        SchoolSource.UndergraduateOffice -> "$UNDERGRAD/*default/index.do"
        SchoolSource.GraduateOffice -> "$GRAD/*default/index.do"
        else -> "https://yjsxk.nju.edu.cn/yjsxkapp/sys/xsxkapp/course_nju.html"
    }

    private fun JSONObject.rows() = optJSONArray("rows") ?: throw SchoolScheduleUnavailable()

    internal fun decodeRows(term: String, rows: JSONArray): IncomingSchedule {
        fun JSONObject.first(vararg keys: String) = keys.firstNotNullOfOrNull { key ->
            optString(key).takeIf { it.isNotBlank() && it != "null" }
        }.orEmpty()
        val courses = JSONArray()
        for (index in 0 until rows.length()) {
            val row = rows.getJSONObject(index)
            courses.put(JSONObject()
                .put("name", row.first("KCM", "KCMC", "JXBMC", "BJMC"))
                .put("code", row.first("KCH", "KCDM"))
                .put("section", row.first("JXBID", "JXBH", "KXH", "JXBMC"))
                .put("teacher", row.first("SKJS_DISPLAY", "SKJS", "RKJS"))
                .put("schedule", row.first("ZCXQJCDD", "PKSJDD"))
                .put("notes", row.first("QTXX", "XKBZ", "SKSM"))
                .put("examTime", row.first("KSSJ", "QMKSXX"))
                .put("examPlace", row.first("KSDD")))
        }
        return SchoolImport.decode(JSONObject().put("term", term).put("courses", courses).toString())
    }
}

internal object SchoolSync {
    private const val JOB_ID = 47291
    private val mutex = kotlinx.coroutines.sync.Mutex()
    fun enabled(context: Context, id: Long) = prefs(context).getBoolean("enabled:$id", false)
    fun status(context: Context, id: Long): SyncStatus? = prefs(context).getString("status:$id", null)?.let(SyncStatus::decode)

    fun observeStatus(context: Context, id: Long, onChange: (SyncStatus?) -> Unit): () -> Unit {
        val preferences = prefs(context)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "status:$id") onChange(status(context, id))
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        return { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    fun setEnabled(context: Context, id: Long, value: Boolean) {
        prefs(context).edit { putBoolean("enabled:$id", value) }
        restoreSchedule(context)
    }

    fun restoreSchedule(context: Context) {
        val jobs = context.getSystemService(JobScheduler::class.java)
        if (prefs(context).all.any { (key, entry) -> key.startsWith("enabled:") && entry == true }) {
            if (jobs.getPendingJob(JOB_ID) == null) {
                jobs.schedule(JobInfo.Builder(JOB_ID, ComponentName(context, SchoolSyncJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(6 * 60 * 60 * 1000L).setPersisted(true).build())
            }
        } else jobs.cancel(JOB_ID)
    }

    suspend fun run(app: ScheduleApplication, table: Timetable, network: Network? = null) {
        mutex.lock()
        try {
            val result = try {
                val source = SchoolSource.valueOf(table.source)
                val incoming = NativeScheduleClient.fetch(source, network)
                val result = app.repository.applyAutomaticSync(table, incoming)
                if (result.needsReview) {
                    try {
                        savePending(app, table, incoming)
                        result.status
                    } catch (_: Exception) {
                        result.status.copy(needsReimport = true)
                    }
                } else {
                    if (result.completed) pendingFile(app, table.id).delete()
                    result.status
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (empty: SchoolEmptyTerm) {
                empty.syncStatus()
            } catch (_: SchoolSessionExpired) {
                SyncStatus(SyncState.SignInExpired)
            } catch (_: Exception) {
                SyncStatus(SyncState.Failed)
            }
            prefs(app).edit { putString("status:" + table.id, result.encode()) }
            app.reminders.refresh()
            StudyWidgets.refresh(app)
        } finally {
            mutex.unlock()
        }
    }

    fun hasPending(context: Context, id: Long): Boolean = pendingFile(context, id).baseFile.exists()

    suspend fun pending(context: Context, id: Long): IncomingSchedule? = withContext(Dispatchers.IO) {
        mutex.withLock { readPending(context, id) }
    }

    suspend fun clearPending(context: Context, id: Long, reviewed: IncomingSchedule) = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (readPending(context, id) == reviewed) {
                pendingFile(context, id).delete()
                prefs(context).edit { putString("status:$id", SyncStatus(SyncState.Reviewed).encode()) }
            }
        }
    }

    private fun pendingFile(context: Context, id: Long) = AtomicFile(File(context.filesDir, "school-review-$id.json"))

    private fun savePending(context: Context, table: Timetable, incoming: IncomingSchedule) {
        val backup = BackupTable(table, incoming.courses.map { CourseEntry(it.course, it.meetings, null) })
        val data = JSONObject().put("backup", BackupCodec.encode(BackupFile(AppOptions(), listOf(backup), 0)))
            .put("completeness", JSONArray(incoming.courses.map(PlannedCourse::scheduleComplete))).toString()
        val file = pendingFile(context, table.id)
        val stream = file.startWrite()
        try {
            stream.write(data.toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        } catch (problem: Exception) {
            file.failWrite(stream)
            throw problem
        }
    }

    private fun readPending(context: Context, id: Long): IncomingSchedule? = runCatching {
        val data = JSONObject(pendingFile(context, id).readFully().toString(Charsets.UTF_8))
        val table = BackupCodec.decode(data.getString("backup")).tables.single()
        val completeness = data.getJSONArray("completeness")
        IncomingSchedule(table.table.term, table.entries.mapIndexed { index, entry ->
            PlannedCourse(entry.course, entry.meetings, completeness.getBoolean(index))
        }, warnings = 0)
    }.getOrNull()

    private fun prefs(context: Context) = context.getSharedPreferences("school_sync", Context.MODE_PRIVATE)
}

class SchoolSyncJob : JobService() {
    private var running: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as ScheduleApplication
        running = app.background.launch {
            try {
                app.repository.dao.allTables().filter { SchoolSync.enabled(app, it.id) }.forEach {
                    if (SchoolSync.enabled(app, it.id)) SchoolSync.run(app, it, params.network)
                }
            } finally {
                if (isActive) jobFinished(params, false)
            }
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        return false
    }
}
