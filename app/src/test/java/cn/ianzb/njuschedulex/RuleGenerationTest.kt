// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import com.sun.net.httpserver.HttpServer
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URI
import java.time.LocalTime
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RuleGenerationTest {
    private val base = RulePreset.Custom.newRule(3)
    private fun local(sentence: String) = checkNotNull(draftFromLanguage(sentence, base, emptyList(), totalWeeks = 10))

    @Test fun localUnderstandsWeekdaysWeekRangesAndRelativeTimes() {
        val draft = local("第2到6周的周一到周五，上午最后一节课下课后十分钟提醒我提交笔记")
        assertEquals(RuleTrigger.LastMorning, draft.options.trigger)
        assertEquals(ClassTiming.AfterEnd, draft.options.timing)
        assertEquals((1..5).toSet(), draft.options.days)
        assertEquals((2..6).toSet(), draft.options.weeks)
        assertEquals(10, draft.minutesBefore())
        assertEquals("提交笔记", draft.message)

        val alarm = local("双周周二、四，第一节课提前半小时叫醒我")
        assertEquals(RuleKind.Alarm, alarm.action)
        assertEquals(setOf(2, 4), alarm.options.days)
        assertEquals(setOf(2, 4, 6, 8, 10), alarm.options.weeks)
        assertEquals(30, alarm.minutesBefore())
    }

    @Test fun localUnderstandsClockWindowsQuietReleaseAndSummary() {
        val quiet = local("周一、三每节课开始时开启静音，直到下课后五分钟")
        assertEquals(ClassTiming.AtStart, quiet.options.timing)
        assertEquals(QuietEnd.AfterEnd, quiet.options.quietEnd)
        assertEquals(5, quiet.options.quietEndMinutes)

        val summary = local("有课的日子中午十二点半汇总接下来6小时的物品清单")
        assertEquals(RuleTrigger.AtTimeOnClassDay, summary.options.trigger)
        assertEquals(LocalTime.of(12, 30), summary.options.clock)
        assertEquals(SummaryRange.AfterNotification, summary.options.summaryRange)
        assertEquals(6, summary.options.summaryHours)
        assertEquals(setOf("preset:$SuppliesField"), summary.message.summaryTokenKeys())

        val window = local("只匹配12:00到18:00开课的课程，每节课上课前10分钟通知")
        assertEquals(LocalTime.NOON, window.options.classStartFrom)
        assertEquals(LocalTime.of(18, 0), window.options.classStartUntil)
        assertEquals(10, window.minutesBefore())

        val english = local("On days without classes, set an alarm at 7 a.m.")
        assertEquals(RuleTrigger.AtTimeOnFreeDay, english.options.trigger)
        assertEquals(LocalTime.of(7, 0), english.options.clock)
        assertNull(draftFromLanguage("提前 40 小时通知", base, emptyList()))
    }

    @Test fun compatibleClientSendsOnlyTheSentenceAndRejectsRedirects() {
        val sentence = "工作日七点半设闹钟"
        val config = RuleModelConfig("https://example.test/v1/", "custom-model", true)
        val target = URI("https://example.test/v1/chat/completions")
        assertEquals(target, config.target())
        assertEquals(target, ruleModelEndpoint(target.toString()))
        assertThrows(IllegalArgumentException::class.java) { ruleModelEndpoint("http://example.test/v1") }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val request = AtomicReference<Pair<String, String>>()
        val answer = JSONObject().put("action", "Alarm").put("trigger", "AtTime").put("clock", "07:30")
            .put("days", JSONArray(listOf(1, 2, 3, 4, 5)))
        server.createContext(target.path) { exchange ->
            exchange.use {
                request.set(it.requestHeaders.getFirst("Authorization") to it.requestBody.readBytes().decodeToString())
                val response = JSONObject().put("choices", JSONArray(listOf(JSONObject()
                    .put("message", JSONObject().put("content", answer.toString()))))).toString().encodeToByteArray()
                it.sendResponseHeaders(200, response.size.toLong())
                it.responseBody.write(response)
            }
        }
        server.createContext("/redirect") { exchange ->
            exchange.use {
                it.responseHeaders.set("Location", target.path)
                it.sendResponseHeaders(302, -1)
            }
        }
        server.start()
        try {
            fun client(path: String) = RuleModelClient {
                URI("http://127.0.0.1:${server.address.port}$path").toURL().openConnection() as HttpURLConnection
            }
            val returned = client(target.path).generate(config, "fake-test-key", sentence)
            val body = JSONObject(request.get().second)
            assertEquals("Bearer fake-test-key", request.get().first)
            assertEquals(config.model, body.getString("model"))
            val user = body.getJSONArray("messages").getJSONObject(1)
            assertEquals("user", user.getString("role"))
            assertEquals(sentence, user.getString("content"))
            val result = modelRuleDraft(returned, base, emptyList(), emptyList(), 18, 12)
            assertEquals(LocalTime.of(7, 30), result.options.clock)
            assertEquals((1..5).toSet(), result.options.days)
            assertEquals(302, assertThrows(RuleModelHttpError::class.java) {
                client("/redirect").generate(config, "fake-test-key", sentence)
            }.status)
        } finally {
            server.stop(0)
        }
    }

    @Test fun deepSeekAnthropicConfigurationAndModelDiscovery() {
        val config = RuleModelConfig(RuleProvider.DeepSeek.address(RuleApiFormat.Anthropic), "", true,
            RuleApiFormat.Anthropic, RuleThinking.On, RuleEffort.Low)
        assertEquals("https://api.deepseek.com/anthropic/v1/messages", config.target().toString())
        assertEquals(config, RuleModelConfig.decode(config.encode()))
        val legacy = JSONObject().put("address", "https://example.test/v1").put("model", "custom").put("enabled", true)
        assertEquals(RuleApiFormat.OpenAi, RuleModelConfig.decode(legacy).format)
        val response = """{"stop_reason":"end_turn","content":[{"type":"thinking","thinking":"ignored"},{"type":"text","text":"{\"action\":\"Alarm\",\"trigger\":\"AtTime\",\"clock\":\"07:30\"}"}]}"""
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val captured = AtomicReference<Triple<String, String, JSONObject>>()
        val discovery = AtomicReference<Pair<String, String>>()
        server.createContext("/anthropic/v1/messages") { exchange ->
            exchange.use {
                captured.set(Triple(it.requestHeaders.getFirst("x-api-key"),
                    it.requestHeaders.getFirst("anthropic-version"), JSONObject(it.requestBody.readBytes().decodeToString())))
                val bytes = response.encodeToByteArray()
                it.sendResponseHeaders(200, bytes.size.toLong())
                it.responseBody.write(bytes)
            }
        }
        server.createContext("/models") { exchange ->
            exchange.use {
                discovery.set(it.requestMethod to it.requestHeaders.getFirst("Authorization"))
                val bytes = """{"data":[{"id":"deepseek-flash"},{"id":"deepseek-v4-pro"}]}""".encodeToByteArray()
                it.sendResponseHeaders(200, bytes.size.toLong())
                it.responseBody.write(bytes)
            }
        }
        server.start()
        try {
            val client = RuleModelClient { target ->
                URI("http://127.0.0.1:${server.address.port}${target.path}").toURL().openConnection() as HttpURLConnection
            }
            val rule = client.generate(config, "test-key", "Set an alarm at 7:30.")
            val (key, version, body) = captured.get()
            assertEquals("test-key", key)
            assertEquals("2023-06-01", version)
            assertEquals("deepseek-flash", body.getString("model"))
            assertEquals("enabled", body.getJSONObject("thinking").getString("type"))
            assertEquals("low", body.getJSONObject("output_config").getString("effort"))
            assertEquals(1, body.getJSONArray("messages").length())
            assertEquals("07:30", rule.getString("clock"))
            assertEquals(listOf("deepseek-flash", "deepseek-v4-pro"), client.models(config, "test-key"))
            assertEquals("GET" to "Bearer test-key", discovery.get())
        } finally {
            server.stop(0)
        }
    }

    @Test fun invalidModelOutputCannotChangeTheDraft() {
        fun decode(json: String) = modelRuleDraft(JSONObject(json), base, emptyList(), emptyList(), 18, 12)
        assertThrows(RuleModelResponseError::class.java) { decode("""{"action":"Alarm","trigger":"AtTime"}""") }
        assertThrows(RuleModelResponseError::class.java) { decode("""{"action":"Alarm","trigger":"AtTime","clock":"08:30","days":[0]}""") }
        assertThrows(RuleModelUnsupported::class.java) { decode("""{"unsupported":true}""") }
        assertThrows(RuleModelUnsupported::class.java) {
            decode("""{"action":"Reminder","trigger":"AllClasses","course":"Unknown"}""")
        }
    }
}
