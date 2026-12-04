// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun ReleaseUpdateDialog(release: ReleaseCheck.Release, show: Boolean, finish: () -> Unit, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Int?>(null) }
    var ready by rememberSaveable(release.tag) { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }

    fun install() {
        val apk = ReleaseCheck.cachedApk(context)
        if (!ready || !apk.isFile) {
            ready = false
            error = R.string.update_download_failure
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
            context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }.onSuccess { close() }.onFailure { error = R.string.update_install_failure }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (context.packageManager.canRequestPackageInstalls()) install()
        else error = R.string.update_install_permission
    }
    fun requestInstall() {
        if (context.packageManager.canRequestPackageInstalls()) install()
        else runCatching {
            permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.fromParts("package", context.packageName, null)))
        }.onFailure { error = R.string.update_install_failure }
    }

    GlassDialog(show = show, onDismissFinished = finish, backdrop = LocalScheduleBackdrop.current,
        title = stringResource(R.string.update_available_title),
        summary = stringResource(R.string.update_available_summary, BuildConfig.VERSION_NAME, release.tag),
        onDismissRequest = { if (!downloading) close() }, renderInRootScaffold = true,
    ) {
        if (release.notes.isNotBlank()) UpdateMarkdown(release.notes)
        if (downloading || ready) {
            val percent = if (ready) 100 else progress
            BasicText(
                text = if (percent == null) stringResource(R.string.update_downloading)
                    else stringResource(R.string.update_download_progress, percent),
                style = MiuixTheme.textStyles.body2.copy(color = MiuixTheme.colorScheme.onSurface),
            )
            LinearProgressIndicator(progress = percent?.div(100f),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        }
        (error ?: R.string.update_apk_unavailable.takeIf { release.apk == null })?.let { message ->
            BasicText(text = stringResource(message), style = MiuixTheme.textStyles.body2.copy(color = MiuixTheme.colorScheme.error))
        }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            DialogAction(stringResource(R.string.update_later), close, Modifier.weight(1f), enabled = show && !downloading)
            DialogAction(stringResource(if (ready) R.string.update_install else R.string.update_download_install), {
                error = null
                if (ready) requestInstall()
                else if (!downloading && release.apk != null) {
                    downloading = true
                    progress = null
                    scope.launch {
                        try {
                            ReleaseCheck.download(context, release) { progress = it }
                            ready = true
                            requestInstall()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            error = R.string.update_download_failure
                        } finally {
                            downloading = false
                        }
                    }
                }
            }, Modifier.weight(1f), GlassDialogButtonRole.Primary, enabled = show && !downloading && release.apk != null)
        }
    }
}
