// SPDX-License-Identifier: Apache-2.0

package cn.ianzb.njuschedulex

import androidx.compose.ui.platform.LocalResources
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

@Composable
internal fun BackupPage(
    repository: ScheduleRepository,
    options: AppOptions,
    activeId: Long?,
    onWorking: (Boolean) -> Unit,
    onRestored: (RestoreResult, AppOptions?) -> Unit,
) {
    val strings = LocalResources.current
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<BackupFile?>(null) }
    var useSettings by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }

    fun runOperation(onError: String, operation: suspend () -> Unit) {
        if (busy) return
        busy = true
        onWorking(true)
        failed = false
        status = ""
        scope.launch {
            try {
                operation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
                status = onError
            } finally {
                busy = false
                onWorking(false)
            }
        }
    }

    BackHandler(enabled = busy) { }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { file ->
        if (file != null) runOperation(strings.getString(R.string.backup_write_error)) {
            val snapshot = repository.exportBackup(options, activeId)
            withContext(Dispatchers.IO) {
                val encoded = BackupCodec.encode(snapshot)
                val output = resolver.openOutputStream(file, "wt") ?: throw IOException("Backup not writable")
                output.bufferedWriter(Charsets.UTF_8).use { it.write(encoded) }
            }
            status = strings.getString(R.string.backup_exported, snapshot.tables.size)
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file ->
        if (file != null) runOperation(strings.getString(R.string.backup_read_error)) {
            pending = withContext(Dispatchers.IO) {
                val input = resolver.openInputStream(file) ?: throw IOException("Backup not readable")
                input.use(BackupCodec::read)
            }
            useSettings = true
        }
    }

    PageList {
        Group(strings.getString(R.string.local_backup)) {
            ArrowPreference(
                title = strings.getString(R.string.export_backup), summary = strings.getString(R.string.export_backup_summary),
                enabled = !busy,
                onClick = { create.launch("NJUScheduleX-${LocalDate.now()}.json") },
            )
            ArrowPreference(
                title = strings.getString(R.string.restore_from_backup), summary = strings.getString(R.string.restore_from_backup_summary),
                enabled = !busy,
                onClick = { open.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
            )
        }
        Group(strings.getString(R.string.backup_contents)) {
            Description(strings.getString(R.string.backup_contents_summary))
            Description(strings.getString(R.string.backup_duplicates))
        }
        if (busy) Description(strings.getString(R.string.processing))
        if (status.isNotEmpty()) {
            if (failed) Box(Modifier.padding(horizontal = 16.dp)) { FieldError(status) }
            else Description(status)
        }
    }

    RetainedDialog(pending) { archive, show, finish ->
        GlassDialog(
            show = show, onDismissFinished = finish,
            backdrop = LocalScheduleBackdrop.current,
            title = strings.getString(R.string.restore_backup),
            summary = strings.getString(R.string.backup_counts, archive.tables.size, archive.tables.sumOf { it.entries.size }),
            onDismissRequest = { if (!busy) pending = null },
        ) {
            Description(strings.getString(R.string.backup_save_copy))
            top.yukonga.miuix.kmp.glass.GlassCard(Modifier.fillMaxWidth()) {
                SwitchPreference(
                    checked = useSettings, onCheckedChange = { useSettings = it }, title = strings.getString(R.string.restore_app_settings),
                    enabled = show && !busy,
                )
            }
            DialogActions {
                DialogAction(strings.getString(R.string.cancel), { if (!busy) pending = null }, Modifier.weight(1f))
                DialogAction(strings.getString(R.string.restore), {
                    val restoreOptions = archive.options.takeIf { useSettings }
                    pending = null
                    runOperation(strings.getString(R.string.backup_restore_error)) {
                        val result = repository.restoreBackup(archive)
                        onRestored(result, restoreOptions)
                        status = strings.getString(R.string.backup_restored, result.added, result.matched)
                    }
                }, Modifier.weight(1f), GlassDialogButtonRole.Primary, enabled = show && !busy)
            }
        }
    }
}
