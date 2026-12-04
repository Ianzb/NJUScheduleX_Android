// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.Base64
import kotlinx.coroutines.*
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.preference.ArrowPreference

internal fun settingsBackupUri(folder: String): URI {
    val uri = URI(folder.trim())
    require(uri.scheme.equals("https", true) && uri.host != null && uri.userInfo == null &&
        uri.rawQuery == null && uri.rawFragment == null)
    return URI(uri.toASCIIString().trimEnd('/') + "/NJUScheduleX_settings.json")
}

private class WebDavStatus(val code: Int) : IOException()

internal class WebDavSettingsClient(
    private val target: URI, private val username: String, private val password: String,
    private val open: (URI) -> HttpURLConnection = { it.toURL().openConnection() as HttpURLConnection },
) {
    private fun <T> request(method: String, data: ByteArray? = null, read: (HttpURLConnection) -> T): T {
        val connection = open(target)
        try {
            connection.requestMethod = method
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 12_000
            connection.readTimeout = 15_000
            connection.useCaches = false
            if (username.isNotEmpty()) connection.setRequestProperty("Authorization",
                "Basic " + Base64.getEncoder().encodeToString("$username:$password".toByteArray(Charsets.UTF_8)))
            if (data != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.setFixedLengthStreamingMode(data.size)
                connection.outputStream.use { it.write(data) }
            }
            val status = connection.responseCode
            if (status != 200 && (method != "PUT" || status !in listOf(201, 204))) throw WebDavStatus(status)
            return read(connection)
        } finally {
            connection.disconnect()
        }
    }

    fun backup(options: AppOptions) = request("PUT",
        BackupCodec.encode(BackupFile(options, emptyList(), null)).toByteArray(Charsets.UTF_8)) { }

    fun restore(): AppOptions = request("GET") { connection ->
        connection.inputStream.use(BackupCodec::read).also { require(it.tables.isEmpty()) }.options
    }
}

@Composable
internal fun WebDavSettingsBackup(options: AppOptions, onRestore: (AppOptions) -> Unit) {
    val context = LocalContext.current
    val strings = LocalResources.current
    val prefs = remember(context) { context.getSharedPreferences("webdav_settings", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    var showDialog by rememberSaveable { mutableStateOf(false) }
    var folder by rememberSaveable { mutableStateOf(prefs.getString("folder", "").orEmpty()) }
    var username by rememberSaveable { mutableStateOf(prefs.getString("username", "").orEmpty()) }
    var password by remember { mutableStateOf("") }
    var operation by remember { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableIntStateOf(0) }
    fun run(upload: Boolean) {
        val target = runCatching { settingsBackupUri(folder) }.getOrNull()
        if (target == null) {
            status = R.string.webdav_address_invalid
            return
        }
        val account = username.trim()
        val client = WebDavSettingsClient(target, account, password)
        busy = true
        status = 0
        scope.launch {
            try {
                val restored = withContext(Dispatchers.IO) {
                    if (upload) { client.backup(options); null } else client.restore()
                }
                prefs.edit { putString("folder", folder.trim()); putString("username", account) }
                status = if (upload) R.string.webdav_saved else R.string.webdav_restored
                if (restored != null) {
                    showDialog = false
                    password = ""
                    onRestore(restored)
                    android.widget.Toast.makeText(context, strings.getString(status), android.widget.Toast.LENGTH_SHORT).show()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: WebDavStatus) {
                status = when (error.code) {
                    401, 403 -> R.string.webdav_access_denied
                    404 -> if (upload) R.string.webdav_folder_missing else R.string.webdav_backup_missing
                    else -> R.string.webdav_failed
                }
            } catch (_: Exception) {
                status = R.string.webdav_failed
            } finally {
                busy = false
            }
        }
    }
    ArrowPreference(title = strings.getString(R.string.webdav_settings_backup), onClick = {
        status = 0
        showDialog = true
    })
    RetainedDialog(Unit.takeIf { showDialog }) { _, show, finish ->
        fun close() {
            if (!busy) { showDialog = false; password = ""; operation = null }
        }
        val confirm = operation
        GlassDialog(show = show, onDismissFinished = finish, title = strings.getString(R.string.webdav_settings_backup),
            backdrop = LocalScheduleBackdrop.current, onDismissRequest = ::close) {
            DialogScrollColumn(Modifier.heightIn(max = 260.dp), spacing = 8.dp) {
                if (confirm == null) {
                    Description(strings.getString(R.string.webdav_help))
                    GlassTextField(value = folder, onValueChange = { folder = it }, label = strings.getString(R.string.webdav_folder),
                        modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy)
                    GlassTextField(value = username, onValueChange = { username = it }, label = strings.getString(R.string.webdav_username),
                        modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy)
                    GlassTextField(value = password, onValueChange = { password = it }, label = strings.getString(R.string.webdav_password),
                        modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy,
                        visualTransformation = PasswordVisualTransformation())
                } else Description(strings.getString(if (confirm) R.string.webdav_confirm_upload else R.string.webdav_confirm_restore))
                if (busy) Description(strings.getString(R.string.processing))
                if (status != 0) Description(strings.getString(status))
            }
            DialogActions {
                DialogAction(strings.getString(R.string.cancel), { if (confirm == null) close() else operation = null },
                    Modifier.weight(1f), enabled = show && !busy)
                if (confirm == null) {
                    DialogAction(strings.getString(R.string.webdav_restore), { operation = false; status = 0 },
                        Modifier.weight(1f), enabled = show && !busy)
                    DialogAction(strings.getString(R.string.webdav_upload), { operation = true; status = 0 },
                        Modifier.weight(1f), GlassDialogButtonRole.Primary, enabled = show && !busy)
                } else DialogAction(strings.getString(R.string.ok), { operation = null; run(confirm) },
                    Modifier.weight(1f), GlassDialogButtonRole.Primary, enabled = show && !busy)
            }
        }
    }
}
