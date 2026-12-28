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
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

private data class BackgroundOptions(val uri: String?, val opacity: Int, val blur: Int, val panelOpacity: Int, val cardOpacity: Int)
private fun SharedPreferences.backgroundOptions() = BackgroundOptions(
    getString("image", null), getInt("opacity", 45).coerceIn(0, 100), getInt("blur", 8).coerceIn(0, 24),
    getInt("panelOpacity", 60).coerceIn(35, 100),
    getInt("cardOpacity", getInt("panelOpacity", 60)).coerceIn(0, 100),
)

internal val LocalBackgroundPanelAlpha = compositionLocalOf { 1f }
internal val LocalBackgroundCardAlpha = compositionLocalOf { 1f }
internal val LocalBackgroundImagePresent = compositionLocalOf { false }
internal val LocalBackgroundImageBackdrop = compositionLocalOf<LayerBackdrop?> { null }

@Composable
internal fun backgroundPanelColor(color: Color): Color =
    color.copy(alpha = color.alpha * LocalBackgroundPanelAlpha.current)

@Composable
internal fun backgroundCardColors() = CardDefaults.defaultColors(
    color = MiuixTheme.colorScheme.surfaceContainer.let { it.copy(alpha = it.alpha * LocalBackgroundCardAlpha.current) },
)

@Composable
private fun backgroundPreferences(): Pair<SharedPreferences, BackgroundOptions> {
    val context = LocalContext.current.applicationContext
    val prefs = remember(context) { context.getSharedPreferences(BACKGROUND_PREFS, Context.MODE_PRIVATE) }
    var options by remember(prefs) { mutableStateOf(prefs.backgroundOptions()) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { store, _ -> options = store.backgroundOptions() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return prefs to options
}

@Composable
internal fun AppBackground(backdrop: LayerBackdrop?, content: @Composable (Boolean, Float, Float) -> Unit) {
    val context = LocalContext.current.applicationContext
    val (_, options) = backgroundPreferences()
    val image by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, options.uri, context) {
        value = null
        val uri = options.uri ?: return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching {
                ImageDecoder.decodeBitmap(context.imageSource(Uri.parse(uri))) { decoder, info, _ ->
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
        if (bitmap != null && options.opacity > 0) Box(
            Modifier.matchParentSize()
                .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)
                .background(MiuixTheme.colorScheme.surface),
        ) {
            Image(bitmap, contentDescription = null, contentScale = ContentScale.Crop,
                alpha = options.opacity / 100f, modifier = Modifier.matchParentSize().blur(options.blur.dp))
        }
        content(bitmap != null && options.opacity > 0, options.panelOpacity / 100f, options.cardOpacity / 100f)
    }
}

@Composable
internal fun BackgroundPreference() {
    val context = LocalContext.current
    val strings = LocalResources.current
    val (prefs, options) = backgroundPreferences()
    var open by rememberSaveable { mutableStateOf(false) }
    var originalUri by rememberSaveable { mutableStateOf<String?>(null) }
    var draftUri by rememberSaveable { mutableStateOf<String?>(null) }
    var opacity by rememberSaveable { mutableIntStateOf(options.opacity) }
    var blur by rememberSaveable { mutableIntStateOf(options.blur) }
    var panelOpacity by rememberSaveable { mutableIntStateOf(options.panelOpacity) }
    var cardOpacity by rememberSaveable { mutableIntStateOf(options.cardOpacity) }
    fun release(old: String?) {
        if (old != null) runCatching {
            context.contentResolver.releasePersistableUriPermission(Uri.parse(old), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
    fun changeDraftImage(next: String?) {
        if (draftUri != originalUri && draftUri != next) release(draftUri)
        draftUri = next
    }
    fun cancel() {
        changeDraftImage(originalUri)
        open = false
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (open && uri != null && uri.toString() != draftUri) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                .onSuccess {
                    changeDraftImage(uri.toString())
                }.onFailure {
                    android.widget.Toast.makeText(context, strings.getString(R.string.background_open_failed),
                        android.widget.Toast.LENGTH_SHORT).show()
                }
        }
    }
    ArrowPreference(title = strings.getString(R.string.custom_background), onClick = {
        originalUri = options.uri
        draftUri = options.uri
        opacity = options.opacity
        blur = options.blur
        panelOpacity = options.panelOpacity
        cardOpacity = options.cardOpacity
        open = true
    })
    RetainedDialog(Unit.takeIf { open }) { _, show, finish ->
        GlassDialog(show = show, title = strings.getString(R.string.custom_background),
            backdrop = LocalScheduleBackdrop.current, onDismissRequest = ::cancel, onDismissFinished = finish) {
            DialogScrollColumn(Modifier.heightIn(max = 260.dp), spacing = ControlSpacing) {
                GlassCard(Modifier.fillMaxWidth()) {
                    ArrowPreference(title = strings.getString(R.string.background_select), onClick = { picker.launch(arrayOf("image/*")) })
                    if (draftUri != null) ArrowPreference(title = strings.getString(R.string.background_remove),
                        onClick = { changeDraftImage(null) })
                }
                GlassCard(Modifier.fillMaxWidth()) {
                    FormFields {
                        val percentFormat = java.text.NumberFormat.getPercentInstance(strings.configuration.locales[0])
                        Description("${strings.getString(R.string.background_opacity)} · ${percentFormat.format(opacity / 100.0)}")
                        Slider(value = opacity.toFloat(), valueRange = 0f..100f,
                            onValueChange = { opacity = it.roundToInt() })
                        Description("${strings.getString(R.string.background_panel_opacity)} · ${percentFormat.format(panelOpacity / 100.0)}")
                        Slider(value = panelOpacity.toFloat(), valueRange = 35f..100f,
                            onValueChange = { panelOpacity = it.roundToInt() })
                        Description("${strings.getString(R.string.background_card_opacity)} · ${percentFormat.format(cardOpacity / 100.0)}")
                        Slider(value = cardOpacity.toFloat(), valueRange = 0f..100f,
                            onValueChange = { cardOpacity = it.roundToInt() })
                        Description("${strings.getString(R.string.background_blur)} · $blur")
                        Slider(value = blur.toFloat(), valueRange = 0f..24f,
                            onValueChange = { blur = it.roundToInt() })
                    }
                }
            }
            DialogActions {
                DialogAction(strings.getString(R.string.cancel), ::cancel, Modifier.weight(1f), enabled = show)
                DialogAction(strings.getString(R.string.save), {
                    prefs.edit {
                        putString("image", draftUri)
                        putInt("opacity", opacity)
                        putInt("blur", blur)
                        putInt("panelOpacity", panelOpacity)
                        putInt("cardOpacity", cardOpacity)
                    }
                    if (originalUri != draftUri) release(originalUri)
                    originalUri = draftUri
                    open = false
                }, Modifier.weight(1f), GlassDialogButtonRole.Primary, enabled = show)
            }
        }
    }
}
