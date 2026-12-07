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
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.Base64
import kotlinx.coroutines.*
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.preference.ArrowPreference

internal fun settingsBackupUri(address: String, directory: String = ""): URI {
    val uri = URI(address.trim())
    require(uri.scheme.equals("https", true) && uri.host != null && uri.userInfo == null &&
        uri.rawQuery == null && uri.rawFragment == null)
    val segments = directory.trim().trim('/').split('/').filter(String::isNotEmpty)
    require(segments.none { it == "." || it == ".." || '\\' in it || it.any(Char::isISOControl) })
    val path = (segments + "NJUScheduleX_settings.json").joinToString("/", prefix = "/")
    return URI(uri.toASCIIString().trimEnd('/') + URI(null, null, path, null).toASCIIString())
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

    fun backup(archive: BackupFile) = request("PUT",
        BackupCodec.encode(archive).toByteArray(Charsets.UTF_8)) { }

    fun restore(): BackupFile = request("GET") { connection ->
        connection.inputStream.use(BackupCodec::read)
    }
}

@Composable
internal fun rememberWebDavBackup(
    repository: ScheduleRepository, options: AppOptions, activeId: Long?,
    onWorking: (Boolean) -> Unit, onPreview: (BackupFile) -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val strings = LocalResources.current
    val prefs = remember(context) { context.getSharedPreferences(WEBDAV_PREFS, Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    var showDialog by rememberSaveable { mutableStateOf(false) }
    var address by rememberSaveable { mutableStateOf(prefs.getString("folder", "").orEmpty()) }
    var directory by rememberSaveable { mutableStateOf(prefs.getString("directory", "").orEmpty()) }
    var username by rememberSaveable { mutableStateOf(prefs.getString("username", "").orEmpty()) }
    var password by remember { mutableStateOf("") }
    var passwordEdited by remember { mutableStateOf(false) }
    var uploadTarget by remember { mutableStateOf<URI?>(null) }
    var pendingRestore by remember { mutableStateOf<BackupFile?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableIntStateOf(0) }
    val savedAddress = prefs.getString("folder", "").orEmpty()
    val savedUsername = prefs.getString("username", "").orEmpty()
    val savedPassword = prefs.getString("encrypted_password", null)
    val matchesSavedAccount = address.trim() == savedAddress && username.trim() == savedUsername
    var passwordLoaded by remember(showDialog, savedPassword, matchesSavedAccount) { mutableStateOf(false) }
    val canProceed = !busy && (savedPassword == null || !matchesSavedAccount || passwordLoaded || passwordEdited)
    LaunchedEffect(showDialog, savedPassword, matchesSavedAccount, passwordEdited) {
        if (!showDialog || passwordEdited) return@LaunchedEffect
        password = ""
        if (savedPassword != null && matchesSavedAccount) {
            password = withContext(Dispatchers.IO) {
                runCatching { WebDavPassword.decrypt(savedPassword, savedAddress, savedUsername) }.getOrDefault("")
            }
            if (password.isEmpty()) status = R.string.webdav_password_unavailable
        }
        passwordLoaded = true
    }
    fun selectedTarget(): URI? {
        if (runCatching { settingsBackupUri(address) }.isFailure) {
            status = R.string.webdav_address_invalid
            return null
        }
        val target = runCatching { settingsBackupUri(address, directory) }.getOrNull()
        if (target == null) {
            status = R.string.webdav_directory_invalid
            return null
        }
        status = 0
        return target
    }
    fun run(upload: Boolean?, target: URI) {
        val endpoint = address.trim()
        val folder = directory.trim()
        val account = username.trim()
        val secret = password
        val client = WebDavSettingsClient(target, account, secret)
        busy = true
        onWorking(true)
        status = 0
        scope.launch {
            try {
                val restored = withContext(Dispatchers.IO) {
                    when (upload) {
                        true -> {
                            val archive = repository.fullBackup(context, options, activeId)
                            client.backup(archive.copy(preferences = archive.preferences?.copy(
                                webDavAddress = endpoint, webDavDirectory = folder, webDavUsername = account,
                            )))
                            null
                        }
                        false -> client.restore()
                        null -> null
                    }
                }
                if (restored != null) {
                    pendingRestore = restored
                    showDialog = false
                    password = ""
                    passwordEdited = false
                    return@launch
                }
                val saved = withContext(Dispatchers.IO) {
                    runCatching {
                        val encrypted = if (secret.isEmpty()) null else WebDavPassword.encrypt(secret, endpoint, account)
                        prefs.edit().putString("folder", endpoint).putString("directory", folder)
                            .putString("username", account).putString("encrypted_password", encrypted).commit()
                    }.getOrDefault(false)
                }
                status = when {
                    !saved && upload != null -> R.string.webdav_operation_password_not_saved
                    !saved -> R.string.webdav_connection_save_failed
                    upload == true -> R.string.webdav_saved
                    else -> R.string.webdav_connection_saved
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: WebDavStatus) {
                status = when (error.code) {
                    401, 403 -> R.string.webdav_access_denied
                    404 -> if (upload == true) R.string.webdav_folder_missing else R.string.webdav_backup_missing
                    409 -> if (upload == true) R.string.webdav_folder_missing else R.string.webdav_failed
                    else -> R.string.webdav_failed
                }
            } catch (_: Exception) {
                status = R.string.webdav_failed
            } finally {
                busy = false
                onWorking(false)
            }
        }
    }
    RetainedDialog(Unit.takeIf { showDialog }) { _, show, finish ->
        fun close() {
            if (!busy) { showDialog = false; password = ""; passwordEdited = false; uploadTarget = null }
        }
        val confirm = uploadTarget
        GlassDialog(show = show, onDismissFinished = {
            finish()
            val archive = pendingRestore
            pendingRestore = null
            archive?.let(onPreview)
        }, title = strings.getString(R.string.webdav_settings_backup),
            backdrop = LocalScheduleBackdrop.current, onDismissRequest = ::close) {
            Column {
                DialogScrollColumn(Modifier.weight(1f, fill = false), spacing = 8.dp) {
                    if (confirm == null) {
                        Description(strings.getString(R.string.webdav_help))
                        GlassTextField(value = address, onValueChange = {
                            if (!passwordEdited && it.trim() != address.trim()) password = ""
                            address = it
                            status = 0
                        }, label = strings.getString(R.string.webdav_folder),
                            modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy)
                        GlassTextField(value = directory, onValueChange = { directory = it; status = 0 },
                            label = strings.getString(R.string.webdav_directory),
                            modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy)
                        GlassTextField(value = username, onValueChange = {
                            if (!passwordEdited && it.trim() != username.trim()) password = ""
                            username = it
                        }, label = strings.getString(R.string.webdav_username),
                            modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy)
                        GlassTextField(value = password, onValueChange = {
                            password = it
                            passwordEdited = true
                            status = 0
                        }, label = strings.getString(R.string.webdav_password),
                            modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy,
                            visualTransformation = PasswordVisualTransformation())
                        ArrowPreference(title = strings.getString(R.string.webdav_save_connection), enabled = canProceed,
                            onClick = { selectedTarget()?.let { run(null, it) } })
                    } else {
                        Description(strings.getString(R.string.webdav_confirm_upload))
                        Description(confirm.path)
                    }
                    if (busy) Description(strings.getString(R.string.processing))
                    if (status != 0) Description(strings.getString(status))
                }
                DialogActions {
                    DialogAction(strings.getString(R.string.cancel), { if (confirm == null) close() else uploadTarget = null },
                        Modifier.weight(1f), enabled = show && !busy)
                    if (confirm == null) {
                        DialogAction(strings.getString(R.string.webdav_restore), { selectedTarget()?.let { run(false, it) } },
                            Modifier.weight(1f), enabled = show && canProceed)
                        DialogAction(strings.getString(R.string.webdav_upload), { selectedTarget()?.let { uploadTarget = it } },
                            Modifier.weight(1f), GlassDialogButtonRole.Primary, enabled = show && canProceed)
                    } else DialogAction(strings.getString(R.string.ok), { uploadTarget = null; run(true, confirm) },
                        Modifier.weight(1f), GlassDialogButtonRole.Primary, enabled = show && !busy)
                }
            }
        }
    }
    return {
        address = prefs.getString("folder", "").orEmpty()
        directory = prefs.getString("directory", "").orEmpty()
        username = prefs.getString("username", "").orEmpty()
        status = 0
        showDialog = true
    }
}
