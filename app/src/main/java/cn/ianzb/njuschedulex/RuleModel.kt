// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import android.content.Context
import android.content.res.Resources
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.time.LocalTime
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

internal fun Context.ruleModelPreferences() = getSharedPreferences("rule_model", Context.MODE_PRIVATE)
private const val DefaultModelEndpoint = "https://api.deepseek.com"
private const val DefaultRuleModel = "deepseek-flash"
private val modelSecret = LocalSecret("rule_model_api_key")

internal data class RuleModelConfig(
    val address: String = DefaultModelEndpoint,
    val model: String = DefaultRuleModel,
    val enabled: Boolean = false,
) {
    fun encode() = JSONObject().put("address", address).put("model", model).put("enabled", enabled)

    companion object {
        fun decode(value: JSONObject) = RuleModelConfig(
            value.getString("address"), value.getString("model"), value.getBoolean("enabled"),
        ).also { if (it.enabled) it.target() }
    }

    fun target(): URI {
        require(model.isNotBlank() && model.length <= 160 && model.none(Char::isISOControl))
        return ruleModelEndpoint(address)
    }

    private fun sameEndpoint(stored: String?): Boolean = stored != null &&
        runCatching { ruleModelEndpoint(stored) == ruleModelEndpoint(address) }.getOrDefault(false)

    fun loadKey(context: Context): String {
        val prefs = context.ruleModelPreferences()
        if (!sameEndpoint(prefs.getString("address", null))) return ""
        val stored = prefs.getString("secret", null) ?: return ""
        return modelSecret.decrypt(stored, ruleModelEndpoint(address).toASCIIString(), "chat-completions")
    }

    // A null key leaves the current credential intact when the endpoint has not changed.
    fun save(context: Context, key: String? = null) {
        require(key == null || key.length <= 4096 && key.none { it.isWhitespace() || it.isISOControl() })
        val prefs = context.ruleModelPreferences()
        val editor = prefs.edit().putString("address", address).putString("model", model).putBoolean("enabled", enabled)
        if (key != null || !sameEndpoint(prefs.getString("address", null))) {
            val encoded = key?.takeIf(String::isNotBlank)?.let {
                modelSecret.encrypt(it, ruleModelEndpoint(address).toASCIIString(), "chat-completions")
            }
            editor.putString("secret", encoded)
        }
        check(editor.commit())
    }
}

internal fun Context.ruleModelConfig(): RuleModelConfig {
    val store = ruleModelPreferences()
    val address = store.getString("address", null) ?: DefaultModelEndpoint
    return RuleModelConfig(address,
        store.getString("model", null) ?: DefaultRuleModel.takeIf { address == DefaultModelEndpoint }.orEmpty(),
        store.getBoolean("enabled", false))
}

internal fun ruleModelEndpoint(raw: String): URI {
    val base = URI(raw.trim())
    require(base.scheme.equals("https", true) && base.host != null && base.userInfo == null &&
        base.rawQuery == null && base.rawFragment == null && base.port in -1..65535)
    val endpoint = base.toASCIIString().trimEnd('/')
    return URI(if (endpoint.endsWith("/chat/completions")) endpoint else "$endpoint/chat/completions")
}

internal class RuleModelHttpError(val status: Int) : IOException()
internal class RuleModelResponseError : IOException()
internal class RuleModelUnsupported : IOException()

internal class RuleModelClient(
    private val connect: (URI) -> HttpURLConnection = { it.toURL().openConnection() as HttpURLConnection },
) {
    fun generate(config: RuleModelConfig, key: String, sentence: String): JSONObject {
        require(sentence.isNotBlank() && sentence.length <= MaxRuleSentence)
        val request = JSONObject().put("model", config.model).put("stream", false).put("messages", JSONArray(listOf(
            JSONObject().put("role", "system").put("content", ruleModelInstructions),
            JSONObject().put("role", "user").put("content", sentence),
        ))).toString().toByteArray(Charsets.UTF_8)
        val response = connect(config.target())
        try {
            response.requestMethod = "POST"
            response.instanceFollowRedirects = false
            response.useCaches = false
            response.connectTimeout = 10_000
            response.readTimeout = 25_000
            response.doOutput = true
            response.setRequestProperty("Content-Type", "application/json")
            response.setRequestProperty("Accept", "application/json")
            if (key.isNotBlank()) response.setRequestProperty("Authorization", "Bearer $key")
            response.setFixedLengthStreamingMode(request.size)
            response.outputStream.use { it.write(request) }
            val status = response.responseCode
            if (status != 200) throw RuleModelHttpError(status)
            val body = response.inputStream.use { it.readNBytes(256 * 1024 + 1) }
            if (body.size > 256 * 1024) throw RuleModelResponseError()
            return try {
                val choice = JSONObject(body.toString(Charsets.UTF_8)).getJSONArray("choices").getJSONObject(0)
                if (choice.optString("finish_reason") in setOf("length", "content_filter", "tool_calls")) throw RuleModelResponseError()
                val raw = (choice.getJSONObject("message").get("content") as? String)?.trim()
                    ?: throw RuleModelResponseError()
                val json = if (raw.startsWith("```") && raw.endsWith("```") && '\n' in raw) {
                    raw.substringAfter('\n').dropLast(3).trim()
                } else raw
                val tokener = JSONTokener(json)
                val result = tokener.nextValue() as? JSONObject ?: throw RuleModelResponseError()
                if (tokener.nextClean() != '\u0000') throw RuleModelResponseError()
                result
            } catch (_: org.json.JSONException) {
                throw RuleModelResponseError()
            }
        } finally {
            response.disconnect()
        }
    }
}

private val availableModelActions = setOf(RuleKind.Alarm, RuleKind.Reminder, RuleKind.Live, RuleKind.Quiet)
private val modelFields = setOf("action", "trigger", "timing", "minutes", "clock", "days", "weeks", "periods",
    "classNumber", "classStartFrom", "classStartUntil", "afternoon", "ignoreHolidays", "fixedAlarm", "quietEnd",
    "quietEndMinutes", "quietEndClock", "summaryRange", "summaryDays", "summaryHours", "summaryFields",
    "course", "name", "message", "unsupported")

private val ruleModelInstructions = """
    Translate the user's description into one editable school timetable automation rule. Output exactly one JSON object.
    Never invent extra actions or execute anything. For unrelated, ambiguous, unsupported or multi-action requests return {"unsupported":true}.
    Use exact enum values. Required keys: action and trigger.
    action: ${availableModelActions.joinToString { it.name }}. Quiet means silent/Do Not Disturb.
    trigger: ${RuleTrigger.entries.joinToString { it.name }}. NthClass counts classes in a day, not timetable periods.
    Optional keys:
    timing: ${ClassTiming.entries.joinToString { it.name }}. minutes: 0..1440, used with BeforeStart, BeforeEnd or AfterEnd.
    clock: HH:mm, required by AtTime, AtTimeOnClassDay, AtTimeOnFreeDay or fixedAlarm=true. Only set fixedAlarm for an Alarm tied to one selected class.
    days: array of 1..7, Monday=1. weeks and periods: arrays of week and period numbers. Empty means any.
    classNumber: 1..30 for NthClass. classStartFrom, classStartUntil, afternoon: HH:mm. ignoreHolidays: boolean.
    course: the exact course name explicitly mentioned in the sentence. Omit for all courses. name: title only if requested.
    quietEnd: ${QuietEnd.entries.joinToString { it.name }}. quietEndMinutes: 1..1440. quietEndClock: HH:mm for quietEnd=AtTime.
    For a clock-triggered Quiet rule use an explicit duration or an explicit end time, if provided.
    message: plain notification or alarm text, without template syntax. Omit if no message was requested.
    summaryFields: array of requested field names, e.g. "物品" or "items". Use only with Reminder.
    summaryRange: ${SummaryRange.entries.joinToString { it.name }}. summaryDays: 1..14. summaryHours: 1..24.
    TriggerClass requires a class trigger. AfterNotification means courses starting in the hours following the notification.
    Do not include keys outside this schema or any explanation.
""".trimIndent()

internal fun modelRuleDraft(
    json: JSONObject, base: CourseRule, entries: List<CourseEntry>, fields: List<SummaryField>,
    totalWeeks: Int, periodCount: Int, strings: Resources? = null,
): CourseRule {
    try {
        require(json.keys().asSequence().all(modelFields::contains))
        if (json.has("unsupported") && json.get("unsupported") == true) throw RuleModelUnsupported()
        fun string(key: String, max: Int = 160): String? = if (json.isNull(key)) null else
            (json.get(key) as String).trim().also { require(it.length <= max) }
        fun number(key: String, range: IntRange, default: Int): Int = if (json.isNull(key)) default else
            (json.get(key) as Int).also { require(it in range) }
        fun boolean(key: String): Boolean = if (json.isNull(key)) false else json.get(key) as Boolean
        fun time(key: String): LocalTime? = string(key)?.let {
            require(Regex("[0-2][0-9]:[0-5][0-9]").matches(it))
            LocalTime.parse(it)
        }
        fun indexes(key: String, range: IntRange): Set<Int> = if (json.isNull(key)) emptySet() else
            json.getJSONArray(key).let { array ->
                require(array.length() <= range.count())
                List(array.length()) { (array.get(it) as Int).also { value -> require(value in range) } }.toSet()
            }
        val action = RuleKind.valueOf(requireNotNull(string("action"))).also { require(it in availableModelActions) }
        val trigger = RuleTrigger.valueOf(requireNotNull(string("trigger")))
        val time = time("clock")
        val timing = string("timing")?.let(ClassTiming::valueOf) ?: ClassTiming.AtStart
        val fixedAlarm = boolean("fixedAlarm")
        require(time != null || !trigger.usesClock && !fixedAlarm)
        val offset = number("minutes", 0..1440, 0)
        val end = string("quietEnd")?.let(QuietEnd::valueOf) ?: if (trigger.usesClock) QuietEnd.AfterActivation else QuietEnd.AtEnd
        val summary = string("summaryRange")?.let(SummaryRange::valueOf)
            ?: if (trigger.usesClock) SummaryRange.Today else SummaryRange.TriggerClass
        require(!trigger.usesClock || summary != SummaryRange.TriggerClass)
        require(!action.controlsQuiet || trigger != RuleTrigger.AtTimeOnFreeDay || !end.needsClass)
        val course = string("course")?.takeIf(String::isNotBlank)?.let { name ->
            entries.singleOrNull { it.course.name.trim().equals(name, ignoreCase = true) }?.course?.id
                ?: throw RuleModelUnsupported()
        }
        val chosenFields = if (json.isNull("summaryFields")) emptyList() else json.getJSONArray("summaryFields").let { rows ->
            require(action == RuleKind.Reminder && rows.length() <= 20)
            List(rows.length()) { i ->
                val label = (rows.get(i) as String).trim()
                if (label.lowercase() in setOf("物品", "携带物品", "items", "packing list", "supplies")) suppliesToken(strings)
                else (fields.singleOrNull { it.name.equals(label, true) || it.key == label } ?: throw RuleModelUnsupported())
                    .notificationToken(strings?.getString(R.string.summary_token_prefix) ?: "汇总")
            }.distinct()
        }
        val message = string("message", 500).orEmpty()
        require(message.summaryTokenKeys().isEmpty())
        val options = AutomationOptions(trigger = trigger, timing = timing, clock = time, useFixedAlarmTime = fixedAlarm,
            days = indexes("days", 1..7), weeks = indexes("weeks", 1..totalWeeks), periods = indexes("periods", 1..periodCount),
            classNumber = number("classNumber", 1..30, 2), afternoon = time("afternoon") ?: LocalTime.NOON,
            classStartFrom = time("classStartFrom"), classStartUntil = time("classStartUntil"), ignoreHolidays = boolean("ignoreHolidays"),
            quietEnd = end, quietEndClock = time("quietEndClock"), quietEndMinutes = number("quietEndMinutes", 1..1440, 15),
            summaryRange = summary, summaryDays = number("summaryDays", 1..14, 3), summaryHours = number("summaryHours", 1..24, 6))
        return base.copy(courseId = course, kind = action.name, name = string("name", 60) ?: base.name,
            leadMinutes = offset, prepMinutes = offset, walkMinutes = 0, bufferMinutes = 0,
            message = (listOf(message) + chosenFields).filter(String::isNotBlank).joinToString("\n"),
            automation = options.encode()).also { require(it.isValid()) }
    } catch (error: RuleModelUnsupported) {
        throw error
    } catch (_: Exception) {
        throw RuleModelResponseError()
    }
}
