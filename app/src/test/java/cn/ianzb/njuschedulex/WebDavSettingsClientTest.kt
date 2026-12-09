package cn.ianzb.njuschedulex

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URI
import org.junit.Assert.*
import org.junit.Test

class WebDavSettingsClientTest {
    @Test fun resolvesFolderRelativeToWebDavEndpoint() {
        val address = "https://example.com/remote.php/dav/files/My%20Account/"
        val root = settingsBackupUri(address)
        assertEquals("/remote.php/dav/files/My%20Account/NJUScheduleX_settings.json", root.rawPath)
        assertEquals(root, settingsBackupUri(address, "/"))
        val custom = settingsBackupUri(address, "/课表/Backup #1/")
        assertEquals("/remote.php/dav/files/My%20Account/%E8%AF%BE%E8%A1%A8/Backup%20%231/NJUScheduleX_settings.json", custom.rawPath)
        assertThrows(IllegalArgumentException::class.java) { settingsBackupUri(address, "../Backups") }
    }

    @Test fun roundTripWithBasicAuthAndRejectRedirect() {
        val target = settingsBackupUri("https://example.com/dav/", "Backups/Timetable")
        assertEquals("/dav/Backups/Timetable/NJUScheduleX_settings.json", target.path)
        assertThrows(IllegalArgumentException::class.java) { settingsBackupUri("http://example.com/dav") }
        assertThrows(IllegalArgumentException::class.java) { settingsBackupUri("https://user:pass@example.com/dav") }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val content = java.util.concurrent.atomic.AtomicReference(ByteArray(0))
        server.createContext(target.path) { exchange ->
            exchange.use {
                when {
                    it.requestHeaders.getFirst("Authorization") != "Basic dXNlcjpwYXNz" -> it.sendResponseHeaders(401, -1)
                    it.requestMethod == "PUT" -> {
                        content.set(it.requestBody.readBytes())
                        it.sendResponseHeaders(201, -1)
                    }
                    else -> {
                        val bytes = content.get()
                        it.sendResponseHeaders(200, bytes.size.toLong())
                        it.responseBody.write(bytes)
                    }
                }
            }
        }
        server.createContext("/redirect") {
            it.use {
                it.responseHeaders.add("Location", target.path)
                it.sendResponseHeaders(302, -1)
            }
        }
        server.start()
        try {
            fun client(path: String, password: String = "pass") = WebDavSettingsClient(target, "user", password) {
                URI("http://127.0.0.1:${server.address.port}$path").toURL().openConnection() as HttpURLConnection
            }
            val settings = AppOptions(blur = false, monetColor = -6737152, widgetFontSize = 18)
            val table = Timetable(source = "", term = "Fall", firstMonday = "2026-09-07")
            val course = CourseEntry(Course(tableId = 0, name = "Calculus"), emptyList(), null)
            val preferences = BackupPreferences(BackupBackground(null, 45, 8, 60, 55),
                "", null, AdvancedBackend.None, false, false,
                "https://example.com/dav", "Backups/Timetable", "user",
                ruleModel = RuleModelConfig("https://api.deepseek.com/anthropic", "deepseek-flash", true,
                    RuleApiFormat.Anthropic, RuleThinking.On, RuleEffort.High))
            val generated = requireNotNull(draftFromLanguage("Set an alarm every weekday at 7:30 a.m.",
                RulePreset.Custom.newRule(0), emptyList()))
            val archive = BackupFile(settings, listOf(BackupTable(table, listOf(course),
                rules = listOf(BackupRule(null, generated)), autoSync = false)), 0, preferences)
            assertThrows(IOException::class.java) { client(target.path, "wrong").backup(archive) }
            client(target.path).backup(archive)
            assertEquals(archive, client(target.path).restore())
            val wireArchive = org.json.JSONObject(content.get().decodeToString())
            val modelKeys = wireArchive.getJSONObject("preferences").getJSONObject("ruleModel").keys().asSequence().toSet()
            assertEquals(setOf("address", "model", "enabled", "format", "thinking", "effort"), modelKeys)

            val legacy = org.json.JSONObject(BackupCodec.encode(BackupFile(settings, emptyList(), null)))
                .put("version", 3)
            content.set(legacy.toString().toByteArray())
            assertEquals(BackupFile(settings, emptyList(), null), client(target.path).restore())
            assertThrows(IOException::class.java) { client("/redirect").restore() }
        } finally {
            server.stop(0)
        }
    }
}
