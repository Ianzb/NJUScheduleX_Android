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
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

private data class BackgroundOptions(val uri: String?, val opacity: Int, val blur: Int, val panelOpacity: Int)
private fun SharedPreferences.backgroundOptions() = BackgroundOptions(
    getString("image", null), getInt("opacity", 45).coerceIn(0, 100), getInt("blur", 8).coerceIn(0, 24),
    getInt("panelOpacity", 60).coerceIn(35, 100),
)

internal val LocalBackgroundPanelAlpha = compositionLocalOf { 1f }
internal val LocalBackgroundImageBackdrop = compositionLocalOf<LayerBackdrop?> { null }

@Composable
internal fun backgroundPanelColor(color: Color): Color =
    color.copy(alpha = color.alpha * LocalBackgroundPanelAlpha.current)

@Composable
internal fun backgroundCardColors() = CardDefaults.defaultColors(
    color = backgroundPanelColor(MiuixTheme.colorScheme.surfaceContainer),
)

@Composable
private fun backgroundPreferences(): Pair<SharedPreferences, BackgroundOptions> {
    val context = LocalContext.current.applicationContext
    val prefs = remember(context) { context.getSharedPreferences("app_background", Context.MODE_PRIVATE) }
    var options by remember(prefs) { mutableStateOf(prefs.backgroundOptions()) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { store, _ -> options = store.backgroundOptions() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return prefs to options
}

@Composable
internal fun AppBackground(backdrop: LayerBackdrop?, content: @Composable (Boolean, Float) -> Unit) {
    val context = LocalContext.current.applicationContext
    val (_, options) = backgroundPreferences()
    val image by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, options.uri, context) {
        value = null
        val uri = options.uri ?: return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, Uri.parse(uri))) { decoder, info, _ ->
                    val size = info.size
                    val scale = (maxOf(size.width, size.height) / 1440f).coerceAtLeast(1f)
                    decoder.setTargetSize((size.width / scale).toInt().coerceAtLeast(1), (size.height / scale).toInt().coerceAtLeast(1))
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }.asImageBitmap()
            }.getOrNull()
        }
    }
    val bitmap = image
    Box(Modifier.fillMaxSize()) {
        if (bitmap != null) Image(bitmap, contentDescription = null, contentScale = ContentScale.Crop,
            alpha = options.opacity / 100f,
            modifier = Modifier.matchParentSize()
                .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)
                .blur(options.blur.dp))
        content(bitmap != null && options.opacity > 0, options.panelOpacity / 100f)
    }
}

@Composable
internal fun BackgroundPreference() {
    val context = LocalContext.current
    val strings = LocalResources.current
    val (prefs, options) = backgroundPreferences()
    var open by rememberSaveable { mutableStateOf(false) }
    fun release(old: String?) {
        if (old != null) runCatching {
            context.contentResolver.releasePersistableUriPermission(Uri.parse(old), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && uri.toString() != options.uri) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                .onSuccess {
                    prefs.edit { putString("image", uri.toString()) }
                    release(options.uri)
                }.onFailure {
                    android.widget.Toast.makeText(context, strings.getString(R.string.background_open_failed),
                        android.widget.Toast.LENGTH_SHORT).show()
                }
        }
    }
    ArrowPreference(title = strings.getString(R.string.custom_background), onClick = { open = true })
    RetainedDialog(Unit.takeIf { open }) { _, show, finish ->
        GlassDialog(show = show, title = strings.getString(R.string.custom_background),
            backdrop = LocalScheduleBackdrop.current, onDismissRequest = { open = false }, onDismissFinished = finish) {
            DialogScrollColumn(Modifier.heightIn(max = 260.dp)) {
                ArrowPreference(title = strings.getString(R.string.background_select), onClick = { picker.launch(arrayOf("image/*")) })
                FormFields {
                    val percentFormat = java.text.NumberFormat.getPercentInstance(strings.configuration.locales[0])
                    val opacity = percentFormat.format(options.opacity / 100.0)
                    Description("${strings.getString(R.string.background_opacity)} · $opacity")
                    Slider(value = options.opacity.toFloat(), valueRange = 0f..100f,
                        onValueChange = { value -> prefs.edit { putInt("opacity", value.roundToInt()) } })
                    val panelOpacity = percentFormat.format(options.panelOpacity / 100.0)
                    Description("${strings.getString(R.string.background_panel_opacity)} · $panelOpacity")
                    Slider(value = options.panelOpacity.toFloat(), valueRange = 35f..100f,
                        onValueChange = { value -> prefs.edit { putInt("panelOpacity", value.roundToInt()) } })
                    Description("${strings.getString(R.string.background_blur)} · ${options.blur}")
                    Slider(value = options.blur.toFloat(), valueRange = 0f..24f,
                        onValueChange = { value -> prefs.edit { putInt("blur", value.roundToInt()) } })
                }
                if (options.uri != null) ArrowPreference(title = strings.getString(R.string.background_remove), onClick = {
                    prefs.edit { remove("image") }
                    release(options.uri)
                })
            }
            DialogActions { DialogAction(strings.getString(R.string.ok), { open = false }, Modifier.weight(1f), enabled = show) }
        }
    }
}
