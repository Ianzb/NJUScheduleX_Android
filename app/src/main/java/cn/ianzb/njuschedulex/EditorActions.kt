// SPDX-License-Identifier: AGPL-3.0-only
package cn.ianzb.njuschedulex

import androidx.compose.ui.platform.LocalResources
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole

internal class EditorActions {
    var controls by mutableStateOf<EditorControls?>(null)
    var pendingExit by mutableStateOf<(() -> Unit)?>(null)
        private set

    fun requestExit(exit: () -> Unit) {
        val current = controls
        if (current?.busy == true || pendingExit != null) return
        if (current?.dirty == true) pendingExit = exit else exit()
    }

    fun keepEditing() { pendingExit = null }

    fun discard(): (() -> Unit)? = pendingExit.also { pendingExit = null }
}

internal data class EditorControls(
    val save: () -> Unit,
    val dirty: Boolean,
    val busy: Boolean,
    val canSave: Boolean,
)

@Composable
internal fun EditorError(message: String, reveal: Boolean = true) {
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(message, reveal) {
        if (reveal) {
            withFrameNanos { }
            requester.bringIntoView()
        }
    }
    FieldError(message, Modifier.bringIntoViewRequester(requester).semantics { liveRegion = LiveRegionMode.Polite })
}

internal val LocalEditorActions = staticCompositionLocalOf<EditorActions?> { null }

@Composable
internal fun RegisterEditorActions(dirty: Boolean, busy: Boolean, canSave: Boolean = dirty, onSave: () -> Unit) {
    val actions = LocalEditorActions.current ?: return
    val latestSave by rememberUpdatedState(onSave)
    val save = remember { { latestSave() } }
    DisposableEffect(actions, save) {
        onDispose { if (actions.controls?.save === save) actions.controls = null }
    }
    SideEffect { actions.controls = EditorControls(save, dirty, busy, canSave) }
}

@Composable
internal fun UnsavedEditorDialog(actions: EditorActions) {
    val strings = LocalResources.current
    var exitAfterDismiss by remember { mutableStateOf<(() -> Unit)?>(null) }
    val show = actions.pendingExit != null
    GlassDialog(
        show = show, backdrop = LocalScheduleBackdrop.current, onDismissFinished = {
            val exit = exitAfterDismiss
            exitAfterDismiss = null
            exit?.invoke()
        },
        title = strings.getString(R.string.unsaved_changes), summary = strings.getString(R.string.discard_summary),
        onDismissRequest = actions::keepEditing,
    ) {
        DialogActions {
            DialogAction(strings.getString(R.string.keep_editing), actions::keepEditing, Modifier.weight(1f), GlassDialogButtonRole.Primary, enabled = show)
            DialogAction(strings.getString(R.string.discard_changes), { exitAfterDismiss = actions.discard() }, Modifier.weight(1f), enabled = show)
        }
    }
}
