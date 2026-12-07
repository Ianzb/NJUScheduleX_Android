// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal const val CAMPUS_PROFILE_PREFS = "campus_profile"
internal const val CAMPUS_DISPLAY_NAME = "display_name"
internal const val CAMPUS_AVATAR = "avatar"
internal const val CAMPUS_SIGNED_IN = "signed_in"

internal data class CampusProfile(val signedIn: Boolean, val name: String, val avatar: String)

@Composable
internal fun rememberCampusProfile(): CampusProfile {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences(CAMPUS_PROFILE_PREFS, Context.MODE_PRIVATE) }
    fun read() = CampusProfile(prefs.getBoolean(CAMPUS_SIGNED_IN, false), prefs.getString(CAMPUS_DISPLAY_NAME, "").orEmpty(),
        prefs.getString(CAMPUS_AVATAR, "").orEmpty())
    var profile by remember(prefs) { mutableStateOf(read()) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> profile = read() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return profile
}

@Composable
private fun CampusAvatar(profile: CampusProfile, modifier: Modifier, photo: ImageBitmap?) {
    val label = profile.name.firstOrNull()?.toString() ?: stringResource(R.string.campus_avatar_initial)
    val colors = MiuixTheme.colorScheme
    Box(modifier.clip(CircleShape).background(colors.primaryContainer), contentAlignment = Alignment.Center) {
        if (photo != null) Image(photo, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(label, color = colors.onPrimaryContainer)
    }
}

@Composable
internal fun rememberCampusAvatar(avatar: String): ImageBitmap? {
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(null, context, avatar) {
        value = withContext(Dispatchers.IO) {
            if (avatar.isBlank()) null else runCatching {
                ImageDecoder.decodeBitmap(context.imageSource(Uri.parse(avatar))) { decoder, info, _ ->
                    decoder.setTargetSampleSize((maxOf(info.size.width, info.size.height) / 144).coerceAtLeast(1))
                }.asImageBitmap()
            }.getOrNull()
        }
    }
    return bitmap
}

@Composable
internal fun CampusAccountButton(profile: CampusProfile, avatar: ImageBitmap?, open: () -> Unit) {
    val label = profile.name.takeIf { profile.signedIn && it.isNotBlank() } ?: stringResource(R.string.campus_account)
    val content: @Composable () -> Unit = {
        Box(Modifier.size(28.dp).semantics { contentDescription = label }) {
            CampusAvatar(profile.copy(name = profile.name.takeIf { profile.signedIn }.orEmpty()),
                Modifier.fillMaxSize(), avatar.takeIf { profile.signedIn })
        }
    }
    if (isRuntimeShaderSupported()) GlassIconButton(onClick = open, content = content)
    else IconButton(onClick = open, minWidth = 48.dp, minHeight = 48.dp, content = content)
}

@Composable
internal fun CampusAccountPage(profile: CampusProfile, avatar: ImageBitmap?, signIn: () -> Unit) = PageList {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences(CAMPUS_PROFILE_PREFS, Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    var draft by rememberSaveable(profile.name) { mutableStateOf(profile.name) }
    var confirmingSignOut by rememberSaveable { mutableStateOf(false) }
    var signingOut by remember { mutableStateOf(false) }
    fun releaseAvatar(uri: String) {
        if (uri.isNotBlank()) runCatching {
            context.contentResolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
    val pickAvatar = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }.isSuccess) {
            prefs.edit { putString(CAMPUS_AVATAR, uri.toString()) }
            if (profile.avatar != uri.toString()) releaseAvatar(profile.avatar)
        }
    }
    Group(stringResource(R.string.campus_session)) {
        Description(stringResource(if (profile.signedIn) R.string.campus_signed_in else R.string.campus_signed_out))
        ArrowPreference(title = stringResource(if (profile.signedIn) R.string.campus_check_session else R.string.open_signin),
            enabled = !signingOut, onClick = signIn)
        if (profile.signedIn) ArrowPreference(title = stringResource(R.string.campus_sign_out),
            enabled = !signingOut, onClick = { confirmingSignOut = true })
    }
    if (profile.signedIn) Group(stringResource(R.string.campus_profile)) {
        FormFields {
            CampusAvatar(profile, Modifier.size(64.dp).align(Alignment.CenterHorizontally), avatar)
            Input(stringResource(R.string.campus_display_name), draft) { draft = it.take(40) }
        }
        ArrowPreference(title = stringResource(R.string.save), enabled = draft.trim() != profile.name,
            onClick = { prefs.edit { putString(CAMPUS_DISPLAY_NAME, draft.trim()) } })
        ArrowPreference(title = stringResource(R.string.campus_pick_avatar), onClick = { pickAvatar.launch(arrayOf("image/*")) })
        if (profile.avatar.isNotBlank()) ArrowPreference(title = stringResource(R.string.campus_remove_avatar), onClick = {
            prefs.edit { remove(CAMPUS_AVATAR) }
            releaseAvatar(profile.avatar)
        })
    }
    ConfirmDialog(
        confirmingSignOut, stringResource(R.string.campus_sign_out), stringResource(R.string.campus_sign_out_summary),
        close = { confirmingSignOut = false },
    ) {
        signingOut = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    MobileSchoolSession(context).signOut()
                    prefs.edit { remove(CAMPUS_DISPLAY_NAME); remove(CAMPUS_AVATAR) }
                    releaseAvatar(profile.avatar)
                }
            } finally {
                signingOut = false
            }
        }
    }
}
