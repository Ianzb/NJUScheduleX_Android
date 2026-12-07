// SPDX-License-Identifier: Apache-2.0

package cn.ianzb.njuschedulex

import android.widget.Toast
import androidx.compose.ui.platform.LocalResources
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.preference.SwitchPreference

internal data class LocalBackupActions(
    val busy: Boolean, val export: () -> Unit, val import: () -> Unit, val preview: (BackupFile) -> Unit,
)

@Composable
internal fun rememberLocalBackupActions(
    repository: ScheduleRepository,
    options: AppOptions,
    activeId: Long?,
    onWorking: (Boolean) -> Unit,
    onRestored: (RestoreResult?, AppOptions?) -> Unit,
): LocalBackupActions {
    val strings = LocalResources.current
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<BackupFile?>(null) }
    var useSettings by remember { mutableStateOf(true) }
    var useTimetables by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var showExport by rememberSaveable { mutableStateOf(false) }
    var chooseFile by remember { mutableStateOf(false) }

    fun runOperation(onError: Int, operation: suspend () -> String?) {
        if (busy) return
        busy = true
        onWorking(true)
        scope.launch {
            val message = try {
                operation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                strings.getString(onError)
            } finally {
                busy = false
                onWorking(false)
            }
            if (message != null) Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    BackHandler(enabled = busy) { }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { file ->
        if (file != null) runOperation(R.string.backup_write_error) {
            val snapshot = repository.fullBackup(context, options, activeId)
            withContext(Dispatchers.IO) {
                val encoded = BackupCodec.encode(snapshot)
                val output = resolver.openOutputStream(file, "wt") ?: throw IOException("Backup not writable")
                output.bufferedWriter(Charsets.UTF_8).use { it.write(encoded) }
            }
            if (snapshot.tables.isEmpty()) strings.getString(R.string.file_export_ok)
            else strings.getString(R.string.backup_exported, snapshot.tables.size)
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file ->
        if (file != null) runOperation(R.string.backup_read_error) {
            pending = withContext(Dispatchers.IO) {
                val input = resolver.openInputStream(file) ?: throw IOException("Backup not readable")
                input.use(BackupCodec::read)
            }
            useSettings = true
            useTimetables = true
            null
        }
    }

    RetainedDialog(Unit.takeIf { showExport }) { _, show, finish ->
        GlassDialog(show = show, onDismissFinished = {
            finish()
            if (chooseFile) {
                chooseFile = false
                create.launch("NJUScheduleX-${LocalDate.now()}.json")
            }
        }, backdrop = LocalScheduleBackdrop.current, title = strings.getString(R.string.export_settings),
            summary = strings.getString(R.string.backup_contents_summary),
            onDismissRequest = { showExport = false }) {
            DialogActions {
                DialogAction(strings.getString(R.string.cancel), { showExport = false }, Modifier.weight(1f), enabled = show)
                DialogAction(strings.getString(R.string.export_settings), {
                    chooseFile = true
                    showExport = false
                }, Modifier.weight(1f), GlassDialogButtonRole.Primary, enabled = show)
            }
        }
    }

    RetainedDialog(pending) { archive, show, finish ->
        val hasTimetables = archive.tables.isNotEmpty()
        GlassDialog(
            show = show, onDismissFinished = finish,
            backdrop = LocalScheduleBackdrop.current,
            title = strings.getString(R.string.import_settings),
            summary = if (hasTimetables) strings.getString(R.string.backup_counts, archive.tables.size, archive.tables.sumOf { it.entries.size })
                else strings.getString(R.string.backup_settings_confirm),
            onDismissRequest = { if (!busy) pending = null },
        ) {
            if (hasTimetables) {
                if (useTimetables) {
                    Description(strings.getString(R.string.backup_duplicates))
                    if (archive.tables.any { it.autoSync != null }) {
                        Description(strings.getString(R.string.backup_sync_confirm))
                    }
                }
                if (useSettings) Description(strings.getString(R.string.backup_settings_confirm))
                if (useTimetables && archive.activeIndex != null) {
                    Description(strings.getString(R.string.backup_active_timetable))
                }
                top.yukonga.miuix.kmp.glass.GlassCard(Modifier.fillMaxWidth()) {
                    SwitchPreference(
                        checked = useTimetables, onCheckedChange = { useTimetables = it },
                        title = strings.getString(R.string.backup_restore_timetables), enabled = show && !busy,
                    )
                    SwitchPreference(
                        checked = useSettings, onCheckedChange = { useSettings = it }, title = strings.getString(R.string.restore_app_settings),
                        enabled = show && !busy,
                    )
                }
            }
            DialogActions {
                DialogAction(strings.getString(R.string.cancel), { if (!busy) pending = null }, Modifier.weight(1f))
                DialogAction(strings.getString(R.string.restore), {
                    val restoreSettings = useSettings
                    val restoreOptions = archive.options.takeIf { restoreSettings }
                    val restoreTimetables = hasTimetables && useTimetables
                    pending = null
                    runOperation(R.string.backup_restore_error) {
                        val result = repository.applyBackup(context, archive, restoreSettings, restoreTimetables)
                        onRestored(result, restoreOptions)
                        if (result == null) strings.getString(R.string.file_import_ok)
                        else strings.getString(R.string.backup_restored, result.added, result.matched)
                    }
                }, Modifier.weight(1f), GlassDialogButtonRole.Primary,
                    enabled = show && !busy && (useSettings || hasTimetables && useTimetables))
            }
        }
    }
    return LocalBackupActions(busy, export = { showExport = true },
        import = { open.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
        preview = { archive ->
            useSettings = true
            useTimetables = true
            pending = archive
        },
    )
}
