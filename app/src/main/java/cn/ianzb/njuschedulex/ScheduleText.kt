// SPDX-License-Identifier: Apache-2.0

package cn.ianzb.njuschedulex

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale
import org.json.JSONObject

internal const val DefaultManualTimetableName = "我的课表"

internal enum class SyncState(val labelRes: Int) {
    Empty(R.string.school_timetable_empty),
    EmptyTerm(R.string.school_term_empty),
    Incomplete(R.string.school_sync_incomplete),
    TermChanged(R.string.school_sync_term_changed),
    TimetableChanged(R.string.school_sync_timetable_changed),
    Completed(R.string.school_sync_completed),
    Review(R.string.school_sync_review_needed),
    Reviewed(R.string.school_sync_reviewed),
    SignInExpired(R.string.school_sync_signin_expired),
    Failed(R.string.school_sync_failed),
}

internal data class SyncStatus(
    val state: SyncState,
    val term: String = "",
    val courses: Int = 0,
    val pending: Int = 0,
    val needsReimport: Boolean = false,
) {
    fun display(strings: Resources): String {
        val message = when (state) {
            SyncState.EmptyTerm -> strings.getString(state.labelRes, term)
            SyncState.Completed -> strings.getString(state.labelRes, courses)
            SyncState.Review -> strings.getString(state.labelRes, courses, pending)
            else -> strings.getString(state.labelRes)
        }
        return if (needsReimport) strings.getString(R.string.app_school_reimport, message) else message
    }

    fun encode(): String = JSONObject().put("state", state.name).put("term", term)
        .put("courses", courses).put("pending", pending).put("reimport", needsReimport).toString()

    companion object {
        fun decode(raw: String): SyncStatus? = runCatching {
            val json = JSONObject(raw)
            SyncStatus(SyncState.valueOf(json.getString("state")), json.optString("term"),
                json.optInt("courses"), json.optInt("pending"), json.optBoolean("reimport"))
        }.getOrNull() ?: decodeLegacy(raw)

        private fun decodeLegacy(raw: String): SyncStatus? {
            val status = raw.removeSuffix(" 请重新导入以查看变更。")
            val reimport = status != raw
            val review = Regex("""已更新 (\d+) 门课程，另有 (\d+) 项待核对。""").matchEntire(status)
            if (review != null) return SyncStatus(SyncState.Review, courses = review.groupValues[1].toInt(),
                pending = review.groupValues[2].toInt(), needsReimport = reimport)
            val updated = Regex("""同步完成，更新 (\d+) 门课程。""").matchEntire(status)
            if (updated != null) return SyncStatus(SyncState.Completed, courses = updated.groupValues[1].toInt())
            val emptyTerm = Regex("""学校未返回「(.+)」的课程。""").matchEntire(status)
            if (emptyTerm != null) return SyncStatus(SyncState.EmptyTerm, term = emptyTerm.groupValues[1])
            val state = when (status) {
                "学校返回的课表为空。" -> SyncState.Empty
                "课表数据不完整，请重新导入后核对。" -> SyncState.Incomplete
                "学校课表学期已变化，请重新导入。" -> SyncState.TermChanged
                "课表已变化，请重新导入后核对。" -> SyncState.TimetableChanged
                "已核对同步变更" -> SyncState.Reviewed
                "登录已过期。请打开教务系统重新登录。" -> SyncState.SignInExpired
                "同步失败，原课表已保留。" -> SyncState.Failed
                else -> return null
            }
            return SyncStatus(state, needsReimport = reimport)
        }
    }
}

internal fun Context.scheduleResources(): Resources {
    val tag = getSharedPreferences("appearance", Context.MODE_PRIVATE).getString("language", "").orEmpty()
    if (tag.isBlank()) return resources
    val locale = Locale.forLanguageTag(tag)
    return if (resources.configuration.locales[0] == locale) resources
    else createConfigurationContext(Configuration(resources.configuration).apply { setLocale(locale) }).resources
}

internal fun Resources.weekday(day: Int, style: TextStyle = TextStyle.FULL): String =
    DayOfWeek.of(day).getDisplayName(style, configuration.locales[0])

internal fun Resources.weekdays(): List<String> = (1..7).map { weekday(it) }

internal fun Resources.periodLabel(meeting: Meeting): String =
    if (meeting.day == 0) getString(R.string.unscheduled) else periodLabel(meeting.start, meeting.end)

internal fun Resources.periodLabel(start: Int, end: Int): String =
    if (start == end) getString(R.string.period_number, start) else getString(R.string.period_range, start, end)

internal fun Resources.listSeparator(): String =
    if (configuration.locales[0].language == "zh") "、" else ", "
