// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlin.random.Random
import top.yukonga.miuix.kmp.basic.HsvHueSlider
import top.yukonga.miuix.kmp.basic.HsvSaturationSlider
import top.yukonga.miuix.kmp.basic.HsvValueSlider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val coursePalette = intArrayOf(
    0xFF537CE0.toInt(), 0xFF147D91.toInt(), 0xFF2D956B.toInt(), 0xFFB26A2A.toInt(),
    0xFFCA5970.toInt(), 0xFF9259BC.toInt(), 0xFF8C7B28.toInt(), 0xFF468BC2.toInt(),
    0xFFB64E96.toInt(), 0xFF627852.toInt(), 0xFF4766BA.toInt(), 0xFFB85543.toInt(),
)

internal fun automaticCourseColor(id: Long): Int = coursePalette[Random(id).nextInt(coursePalette.size)]

internal fun CourseEntry.automaticAccentArgb(): Int = automaticCourseColor(course.id)

internal fun CourseEntry.courseAccent(): Color = Color(personal?.colorArgb ?: automaticAccentArgb())

@Composable
internal fun CourseColorDot(accent: Color) {
    Box(Modifier.size(13.dp).background(accent, CircleShape)
        .border(1.dp, MiuixTheme.colorScheme.outline.copy(alpha = 0.5f), CircleShape))
}

@Composable
internal fun CourseColorPreference(
    colorArgb: Int?,
    automaticArgb: Int,
    enabled: Boolean = true,
    showAutomaticSwatch: Boolean = true,
    titleRes: Int = R.string.course_color,
    previewColor: (@Composable (Int?) -> Color)? = null,
    onChange: (Int?) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val current = Color(colorArgb ?: automaticArgb)
    val currentPreview = previewColor?.invoke(colorArgb) ?: current
    ArrowPreference(
        title = stringResource(titleRes),
        summary = if (colorArgb == null) stringResource(R.string.course_color_automatic) else currentPreview.toHexRgb(),
        startAction = if (showAutomaticSwatch || colorArgb != null) ({ CourseColorDot(currentPreview) }) else null,
        enabled = enabled,
        onClick = { focus.clearFocus(); open = true },
    )
    RetainedDialog(Unit.takeIf { open }) { _, show, finish ->
        var draftArgb by rememberSaveable { mutableIntStateOf(current.toArgb()) }
        var automatic by rememberSaveable { mutableStateOf(colorArgb == null) }
        val draft = Color(draftArgb)
        val draftPreview = previewColor?.invoke(draftArgb.takeUnless { automatic }) ?: draft
        val hsv = remember(draftArgb) {
            FloatArray(3).also { android.graphics.Color.colorToHSV(draftArgb, it) }
        }
        // Preserve the selected hue when saturation or brightness reaches zero.
        var hue by rememberSaveable { mutableFloatStateOf(hsv[0]) }
        var saturation by rememberSaveable { mutableFloatStateOf(hsv[1]) }
        var value by rememberSaveable { mutableFloatStateOf(hsv[2]) }
        fun updateColor() {
            automatic = false
            draftArgb = Color.hsv(hue, saturation, value).toArgb()
        }
        GlassDialog(
            show = show, onDismissFinished = finish, title = stringResource(titleRes),
            backdrop = LocalScheduleBackdrop.current, onDismissRequest = { open = false },
        ) {
            DialogScrollColumn(Modifier.heightIn(max = 220.dp)) {
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    CourseColorDot(draftPreview)
                    Text(
                        if (automatic) stringResource(R.string.course_color_automatic) else draftPreview.toHexRgb(),
                        style = MiuixTheme.textStyles.body2,
                    )
                }
                Text(stringResource(R.string.course_color_hue), style = MiuixTheme.textStyles.body2)
                HsvHueSlider(hue, { hue = it * 360f; updateColor() })
                Text(stringResource(R.string.course_color_saturation), style = MiuixTheme.textStyles.body2)
                HsvSaturationSlider(hue, saturation, { saturation = it; updateColor() })
                Text(stringResource(R.string.course_color_brightness), style = MiuixTheme.textStyles.body2)
                HsvValueSlider(hue, saturation, value, { value = it; updateColor() })
            }
            DialogAction(
                stringResource(R.string.course_color_reset),
                onClick = {
                    draftArgb = automaticArgb
                    android.graphics.Color.colorToHSV(automaticArgb, hsv)
                    hue = hsv[0]
                    saturation = hsv[1]
                    value = hsv[2]
                    automatic = true
                },
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                enabled = show && !automatic,
            )
            DialogActions {
                DialogAction(stringResource(R.string.cancel_first_week), { open = false }, Modifier.weight(1f))
                DialogAction(stringResource(R.string.confirm_first_week), {
                    onChange(draftArgb.takeUnless { automatic })
                    open = false
                }, Modifier.weight(1f), GlassDialogButtonRole.Primary)
            }
        }
    }
}

@Composable
internal fun courseTileBackground(accent: Color): Color = lerp(MiuixTheme.colorScheme.surface, accent, 0.30f)

internal fun courseTileForeground(background: Color): Color =
    if (background.luminance() >= 0.179f) Color.Black else Color.White

internal fun Modifier.drawCourseStripe(accent: Color, thickness: androidx.compose.ui.unit.Dp): Modifier = drawBehind {
    val width = thickness.toPx().coerceAtMost(size.width)
    val left = if (layoutDirection == LayoutDirection.Ltr) 0f else size.width - width
    drawRect(accent, topLeft = Offset(left, 0f), size = Size(width, size.height))
}

private fun Color.toHexRgb(): String = "#" + (toArgb() and 0xFFFFFF).toString(16).padStart(6, '0').uppercase()
