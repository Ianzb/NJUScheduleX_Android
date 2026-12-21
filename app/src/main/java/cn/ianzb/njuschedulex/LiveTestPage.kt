// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.core.*
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLengthReject
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import top.yukonga.miuix.kmp.blur.layerBackdrop
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun LiveTestPage(
    defaultStyle: LiveNotificationStyle, rules: List<CourseRule>, reminders: RuleNotifications,
    islandPresets: Map<LivePhase, LiveText>, quietControl: ClassQuietControl, onTemplate: (LivePhase, LiveText) -> Unit,
    takeTemplateResult: () -> Pair<LivePhase, LiveText>?, templateResultAvailable: Boolean,
) = PageList {
    val strings = LocalResources.current
    val context = LocalContext.current
    val backdrop = LocalScheduleBackdrop.current
    val templates = rules.filter { it.action == RuleKind.Live }
    var sourceId by rememberSaveable { mutableLongStateOf(0) }
    val source = templates.firstOrNull { it.id == sourceId }
    var phase by rememberSaveable { mutableStateOf(LivePhase.Before) }
    val styles = if (isXiaomiDevice()) LiveNotificationStyle.entries else listOf(LiveNotificationStyle.Native)
    var chosenStyle by rememberSaveable { mutableStateOf(defaultStyle) }
    val style = chosenStyle.takeIf { it in styles } ?: LiveNotificationStyle.Native
    var custom by rememberSaveable { mutableStateOf("") }
    val options = remember(source?.automation, custom, islandPresets, style) {
        val base = if (custom.isNotEmpty()) AutomationOptions.decode(custom) else source?.options ?: AutomationOptions()
        if (style == LiveNotificationStyle.XiaomiIsland) base.copy(liveTexts = islandPresets + base.liveTexts) else base
    }
    LaunchedEffect(templateResultAvailable) {
        if (templateResultAvailable) takeTemplateResult()?.let { (stage, value) ->
            custom = options.copy(liveTexts = options.liveTexts + (stage to value)).encode()
        }
    }
    var sent by rememberSaveable { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val previewTime = remember(phase) { Instant.now() }
    val zone = ZoneId.systemDefault()
    val sample = remember(phase, strings, options, previewTime) { liveTestEvent(phase, previewTime, strings, options) }
    val appearance = remember(sample, strings, previewTime, zone) { sample.liveAppearance(previewTime, zone, strings) }

    Group(stringResource(R.string.live_test_title)) {
        GlassDropdownPreference(title = stringResource(R.string.live_notification_style),
            items = styles.map { stringResource(if (it == LiveNotificationStyle.XiaomiIsland)
                R.string.live_notification_xiaomi else R.string.live_notification_native) },
            selectedIndex = styles.indexOf(style), onSelectedIndexChange = { chosenStyle = styles[it] }, backdrop = backdrop)
        GlassDropdownPreference(title = stringResource(R.string.template_phase),
            items = LivePhase.entries.map { strings.getString(it.labelRes) }, selectedIndex = phase.ordinal,
            onSelectedIndexChange = { phase = LivePhase.entries[it] }, backdrop = backdrop)
        if (templates.isNotEmpty()) GlassDropdownPreference(title = stringResource(R.string.live_template_source),
            items = listOf(stringResource(R.string.live_default_template)) + templates.map { it.title(strings) },
            selectedIndex = templates.indexOf(source) + 1, onSelectedIndexChange = { index ->
                sourceId = templates.getOrNull(index - 1)?.id ?: 0
                custom = ""
            }, backdrop = backdrop)
        if (templates.isNotEmpty()) Description(stringResource(R.string.live_template_source_summary))
        ArrowPreference(title = stringResource(R.string.edit_phase_template, strings.getString(phase.labelRes)),
            onClick = { onTemplate(phase, options.liveTexts[phase] ?: LiveText()) })
        if (custom.isNotEmpty()) ArrowPreference(title = stringResource(R.string.live_reset_test_template), onClick = { custom = "" })
    }

    val island = style == LiveNotificationStyle.XiaomiIsland
    if (island) Group(stringResource(R.string.live_island_preview)) {
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (appearance.icon) Icon(painterResource(R.drawable.ic_class_notification), contentDescription = null,
                modifier = Modifier.size(18.dp), tint = MiuixTheme.colorScheme.onSurfaceVariantActions)
            Text(appearance[IslandField.Left], Modifier.weight(1f),
                color = if (appearance.highlightLeft) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface)
            Text(appearance[IslandField.Right],
                color = if (appearance.highlightRight) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface)
        }
    }
    Group(stringResource(if (island) R.string.live_expanded_preview else R.string.live_android_preview)) {
        val glow = if (island && appearance.expandedGlow) Modifier.islandGlowPreview(
            appearance.expandedGlowArgb?.let(::Color) ?: MiuixTheme.colorScheme.primary,
        ) else Modifier
        Column(Modifier.fillMaxWidth().then(glow).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(ControlSpacing)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val title = if (island) appearance[IslandField.ExpandedTitle] else appearance.title
                    if (title.isNotBlank()) Text(title, fontWeight = FontWeight.SemiBold)
                    if (island) {
                        val secondary = appearance[IslandField.Secondary]
                        val location = appearance.islandLocationLine()
                        if (secondary.isNotBlank() || location.isNotBlank()) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ControlSpacing)) {
                                if (secondary.isNotBlank()) Text(secondary, style = MiuixTheme.textStyles.body2, maxLines = 1)
                                if (location.isNotBlank()) Text(location, style = MiuixTheme.textStyles.body2,
                                    modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        appearance.extraSecondary.forEach { Text(it, style = MiuixTheme.textStyles.body2) }
                    } else {
                        val body = appearance.detail
                        if (body.isNotBlank()) Text(body, style = MiuixTheme.textStyles.body2)
                    }
                }
                if (island) when (appearance.expandedIcon) {
                    ExpandedIslandIcon.None -> Unit
                    ExpandedIslandIcon.Course -> Box(Modifier.align(Alignment.Top).size(20.dp), contentAlignment = Alignment.TopEnd) {
                        Box(Modifier.size(10.dp).background(Color(appearance.courseAccentArgb), CircleShape))
                    }
                    ExpandedIslandIcon.App -> AppIcon(Modifier.size(24.dp))
                }
            }
            if (island) {
                val hint = appearance[IslandField.StatusLabel]
                val hintValue = appearance[IslandField.StatusValue]
                if (hint.isNotBlank() || hintValue.isNotBlank()) {
                    Column {
                        if (hint.isNotBlank()) Text(hint, style = MiuixTheme.textStyles.footnote1)
                        if (hintValue.isNotBlank()) Text(hintValue, fontWeight = FontWeight.SemiBold)
                    }
                }
                appearance.extraDetails.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ControlSpacing)) {
                        pair.forEach { detail ->
                            Column(Modifier.weight(1f)) {
                                if (detail.caption.isNotBlank()) Text(detail.caption, style = MiuixTheme.textStyles.footnote1)
                                if (detail.value.isNotBlank()) Text(detail.value, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                if (appearance.expandedQuietToggle && phase != LivePhase.After) {
                    TextButton(
                        text = stringResource(quietControl.actionLabel(false)),
                        onClick = {},
                        enabled = false,
                        modifier = Modifier.align(Alignment.End),
                    )
                }
            } else if (appearance.chip.isNotBlank()) Text(appearance.chip, style = MiuixTheme.textStyles.footnote1)
        }
    }
    Group(stringResource(R.string.lock_screen_aod)) { Description(appearance.publicText) }
    if (island && appearance.expandedQuietToggle) Description(stringResource(R.string.island_quiet_test_summary))
    Row(Modifier.fillMaxWidth().padding(horizontal = SchedulePageMargin, vertical = ControlSpacing),
        horizontalArrangement = Arrangement.spacedBy(ControlSpacing), verticalAlignment = Alignment.CenterVertically) {
        TextButton(stringResource(R.string.live_notification_test), onClick = {
            sending = true
            scope.launch {
                val message = try {
                    val shown = withContext(Dispatchers.IO) { reminders.testLive(phase, style, sample) }
                    sent = sent || shown != null
                    when {
                        shown == null -> R.string.live_notification_test_permission
                        shown != style -> R.string.live_notification_test_fallback
                        else -> R.string.live_notification_test_sent
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    R.string.live_test_failed
                } finally {
                    sending = false
                }
                Toast.makeText(context, strings.getString(message), Toast.LENGTH_LONG).show()
            }
        }, modifier = Modifier.weight(1f), enabled = !sending, colors = ButtonDefaults.textButtonColorsPrimary())
        if (sent) InlineIconAction(stringResource(R.string.live_stop_test), ScheduleIcons.Delete, enabled = !sending) {
            scope.launch {
                withContext(Dispatchers.IO) { reminders.clearLiveTest() }
                sent = false
            }
        }
    }
}

@Composable
internal fun LiveTemplateEditor(
    phase: LivePhase, original: LiveText, summaryFields: List<SummaryField>, islandOnly: Boolean = false, apply: (LiveText) -> Unit,
) {
    val strings = LocalResources.current
    var activeField by remember { mutableStateOf<TextFieldState?>(null) }
    var summaryTarget by remember { mutableStateOf<TextFieldState?>(null) }
    val defaults = IslandField.entries.associateWith { original.islandTemplate(it, phase, strings) }
    val fields = listOf(IslandField.Left, IslandField.Right, IslandField.ExpandedTitle,
        IslandField.StatusLabel, IslandField.StatusValue, IslandField.LocationLabel, IslandField.LocationValue)
        .associateWith { field ->
            key(field) { rememberTextFieldState(initialText = defaults.getValue(field)) }
        }
    val titleDefault = original.title.ifBlank { phase.title }
    val bodyDefault = original.detail.ifBlank { strings.getString(phase.detailRes) }
    val chipDefault = original.nativeChipTemplate(phase)
    val publicDefault = original.publicText.ifBlank {
        listOf(defaults.getValue(IslandField.Left), defaults.getValue(IslandField.Right))
            .filter(String::isNotBlank).joinToString(" · ")
    }
    val title = rememberTextFieldState(initialText = titleDefault)
    val detail = rememberTextFieldState(initialText = bodyDefault)
    val chip = rememberTextFieldState(initialText = chipDefault)
    val publicText = rememberTextFieldState(initialText = publicDefault)

    val nativeSecondary = listOf(IslandField.Secondary, IslandField.SecondaryExtra)
    val initialSecondary = nativeSecondary.map(defaults::getValue) + original.moreSecondary
    var secondaryIds by rememberSaveable { mutableStateOf(initialSecondary.indices.filter { initialSecondary[it].isNotBlank() }) }
    var nextSecondaryId by rememberSaveable { mutableIntStateOf(initialSecondary.size) }
    val secondaryFields = secondaryIds.associateWith { id ->
        key("secondary", id) {
            rememberTextFieldState(initialText = initialSecondary.getOrNull(id)?.takeIf(String::isNotBlank)
                ?: LivePlaceholder.Instructor.chineseToken)
        }
    }
    var islandIcon by rememberSaveable { mutableStateOf(original.islandIcon) }
    var highlightLeft by rememberSaveable { mutableStateOf(original.highlightLeft) }
    var highlightRight by rememberSaveable { mutableStateOf(original.highlightRight) }
    var expandedIcon by rememberSaveable { mutableStateOf(original.expandedIcon) }
    var expandedGlow by rememberSaveable { mutableStateOf(original.expandedGlow) }
    var expandedQuietToggle by rememberSaveable { mutableStateOf(original.expandedQuietToggle) }
    var glowArgb by rememberSaveable { mutableStateOf(original.expandedGlowArgb) }

    val initialDetails = original.moreDetails
    var detailIds by rememberSaveable {
        mutableStateOf(initialDetails.indices.filter { initialDetails[it].caption.isNotBlank() || initialDetails[it].value.isNotBlank() })
    }
    var nextDetailId by rememberSaveable { mutableIntStateOf(initialDetails.size) }
    val detailFields = detailIds.associateWith { id ->
        key("detail", id) {
            val existing = initialDetails.getOrNull(id)?.takeIf { it.caption.isNotBlank() || it.value.isNotBlank() }
                ?: IslandDetail(strings.getString(R.string.instructor), LivePlaceholder.Instructor.chineseToken)
            val caption = rememberTextFieldState(initialText = existing.caption)
            val value = rememberTextFieldState(initialText = existing.value)
            caption to value
        }
    }
    val focus: (TextFieldState, Boolean) -> Unit = { field, focused ->
        if (focused) {
            activeField = field
            summaryTarget = field
        } else if (activeField === field) activeField = null
    }

    val island = original.island.toMutableMap()
    fun update(field: IslandField, value: String) {
        if (value != defaults.getValue(field)) island[field] = value
    }
    fields.forEach { (field, input) -> update(field, input.text.toString()) }
    nativeSecondary.forEachIndexed { id, field -> update(field, secondaryFields[id]?.text?.toString().orEmpty()) }
    val draft = original.copy(
        title = title.text.toString().takeUnless { it == titleDefault } ?: original.title,
        detail = detail.text.toString().takeUnless { it == bodyDefault } ?: original.detail,
        chip = chip.text.toString().takeUnless { it == chipDefault } ?: original.chip,
        publicText = publicText.text.toString().takeUnless { it == publicDefault } ?: original.publicText,
        island = island, islandIcon = islandIcon, highlightLeft = highlightLeft, highlightRight = highlightRight,
        moreSecondary = secondaryIds.filter { it >= nativeSecondary.size }.map { secondaryFields.getValue(it).text.toString() }
            .filter(String::isNotBlank),
        moreDetails = detailIds.map { id ->
            val (caption, value) = detailFields.getValue(id)
            IslandDetail(caption.text.toString(), value.text.toString())
        }.filter { it.caption.isNotBlank() || it.value.isNotBlank() },
        expandedIcon = expandedIcon, expandedGlow = expandedGlow, expandedGlowArgb = glowArgb,
        expandedQuietToggle = expandedQuietToggle,
    )
    RegisterEditorActions(dirty = draft != original, busy = false) { apply(draft) }

    val bottomInset = LocalSchedulePagePadding.current.calculateBottomPadding()
    val backdrop = rememberScrollEdgeBackdrop()
    val density = LocalDensity.current
    var footerHeight by remember { mutableIntStateOf(0) }
    Box(Modifier.fillMaxSize()) {
        PageList(Modifier.then(if (backdrop == null) Modifier else Modifier.layerBackdrop(backdrop)),
            bottomOverlay = if (footerHeight == 0) 104.dp + bottomInset else with(density) { footerHeight.toDp() }) {
            Group(stringResource(R.string.live_island_preview)) {
                FormFields {
                    TemplateInput(strings.getString(IslandField.Left.label), fields.getValue(IslandField.Left), focus)
                    TemplateInput(strings.getString(IslandField.Right.label), fields.getValue(IslandField.Right), focus)
                }
                SwitchPreference(title = stringResource(R.string.island_icon), checked = islandIcon,
                    onCheckedChange = { islandIcon = it })
                SwitchPreference(title = stringResource(R.string.island_highlight_left), checked = highlightLeft,
                    onCheckedChange = { highlightLeft = it })
                SwitchPreference(title = stringResource(R.string.island_highlight_right), checked = highlightRight,
                    onCheckedChange = { highlightRight = it })
            }
            Group(stringResource(R.string.live_expanded_preview)) {
                FormFields {
                    TemplateInput(strings.getString(IslandField.ExpandedTitle.label), fields.getValue(IslandField.ExpandedTitle), focus)
                    secondaryIds.forEachIndexed { index, id ->
                        val input = secondaryFields.getValue(id)
                        InlineFieldAction(stringResource(R.string.remove_item), ScheduleIcons.Close, onClick = {
                            if (activeField === input) activeField = null
                            if (summaryTarget === input) summaryTarget = null
                            secondaryIds = secondaryIds - id
                        }) {
                            TemplateInput(stringResource(R.string.island_secondary_number, index + 1), input, focus, Modifier.weight(1f))
                        }
                    }
                }
            }
            if (secondaryIds.size < nativeSecondary.size + LiveText.MaxExtraSecondary) {
                PageAction(stringResource(R.string.island_add_secondary), ScheduleIcons.Add) {
                    val id = nativeSecondary.indices.firstOrNull { it !in secondaryIds } ?: nextSecondaryId++
                    secondaryIds = (secondaryIds + id).sorted()
                }
            }
            Group(stringResource(R.string.island_detail_number, 1)) {
                FormFields {
                    TemplateInput(strings.getString(IslandField.StatusLabel.label), fields.getValue(IslandField.StatusLabel), focus)
                    TemplateInput(strings.getString(IslandField.StatusValue.label), fields.getValue(IslandField.StatusValue), focus)
                }
            }
            Group(stringResource(R.string.island_detail_number, 2)) {
                FormFields {
                    TemplateInput(strings.getString(IslandField.LocationLabel.label), fields.getValue(IslandField.LocationLabel), focus)
                    TemplateInput(strings.getString(IslandField.LocationValue.label), fields.getValue(IslandField.LocationValue), focus)
                }
            }
            detailIds.forEachIndexed { index, id ->
                val (caption, value) = detailFields.getValue(id)
                Group(stringResource(R.string.island_detail_number, index + 3)) {
                    FormFields {
                        TemplateInput(stringResource(R.string.island_detail_caption), caption, focus)
                        TemplateInput(stringResource(R.string.island_detail_value), value, focus)
                    }
                    ActionPreference(stringResource(R.string.remove_item), ScheduleIcons.Delete) {
                        if (activeField === caption || activeField === value) activeField = null
                        if (summaryTarget === caption || summaryTarget === value) summaryTarget = null
                        detailIds = detailIds - id
                    }
                }
            }
            if (detailIds.size < LiveText.MaxExtraDetails) {
                PageAction(stringResource(R.string.island_add_detail), ScheduleIcons.Add) {
                    val id = nextDetailId++
                    detailIds = (detailIds + id).sorted()
                }
            }
            Group(stringResource(R.string.island_expanded_appearance)) {
                GlassDropdownPreference(title = stringResource(R.string.island_expanded_icon),
                    items = ExpandedIslandIcon.entries.map { strings.getString(it.label) }, selectedIndex = expandedIcon.ordinal,
                    onSelectedIndexChange = { expandedIcon = ExpandedIslandIcon.entries[it] }, backdrop = LocalScheduleBackdrop.current)
                SwitchPreference(title = stringResource(R.string.island_expanded_glow), checked = expandedGlow,
                    onCheckedChange = { expandedGlow = it })
                ExpandableContent(expandedGlow) {
                    CourseColorPreference(glowArgb, MiuixTheme.colorScheme.primary.toArgb(), titleRes = R.string.island_glow_color) {
                        glowArgb = it
                    }
                }
                SwitchPreference(title = stringResource(R.string.island_quiet_toggle),
                    summary = stringResource(R.string.island_quiet_toggle_summary),
                    checked = expandedQuietToggle, onCheckedChange = { expandedQuietToggle = it })
            }
            Group(stringResource(R.string.lock_screen_aod)) {
                FormFields { TemplateInput(stringResource(R.string.lock_screen_aod), publicText, focus) }
            }
            if (!islandOnly) Group(stringResource(R.string.live_android_preview)) {
                FormFields {
                    TemplateInput(stringResource(R.string.title), title, focus)
                    TemplateInput(stringResource(R.string.details), detail, focus)
                    TemplateInput(stringResource(R.string.status_bar), chip, focus)
                }
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { footerHeight = it.height }) {
            ScrollEdgeBand(backdrop, top = false,
                modifier = Modifier.fillMaxWidth().height(ScrollEdgeHeight), solidEnd = true)
            Card(Modifier.fillMaxWidth().background(MiuixTheme.colorScheme.surface)
                .padding(horizontal = SchedulePageMargin).padding(bottom = bottomInset + SchedulePageMargin)) {
                Text(stringResource(R.string.live_template_insert_hint), modifier = Modifier.padding(horizontal = 12.dp).padding(top = 10.dp),
                    style = MiuixTheme.textStyles.footnote1)
                Row(Modifier.fillMaxWidth().claimPagerSwipe().horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(ControlSpacing)) {
                    for (placeholder in LivePlaceholder.entries) {
                        val token = placeholder.token(strings)
                        TextButton(token, onClick = { activeField?.insertTemplateToken(token) },
                            modifier = Modifier.focusProperties { canFocus = false }, enabled = activeField != null,
                            minWidth = 0.dp, minHeight = 40.dp, insideMargin = PaddingValues(horizontal = 12.dp, vertical = 4.dp))
                    }
                }
                if (summaryFields.isNotEmpty()) SummaryTokenPicker(summaryFields, enabled = summaryTarget != null) {
                    summaryTarget?.insertTemplateToken(it)
                }
            }
        }
    }
}

@Composable
private fun Modifier.islandGlowPreview(color: Color): Modifier {
    val rotation = rememberInfiniteTransition(label = "island outline")
    val angle = rotation.animateFloat(0f, 360f, infiniteRepeatable(tween(1800, easing = LinearEasing)), label = "outline angle")
    return drawWithContent {
        drawContent()
        val radians = Math.toRadians(angle.value.toDouble())
        val radius = size.maxDimension / 2f
        val vector = Offset((cos(radians) * radius).toFloat(), (sin(radians) * radius).toFloat())
        val brush = Brush.linearGradient(listOf(color.copy(alpha = 0.18f), color, color.copy(alpha = 0.18f)),
            start = center - vector, end = center + vector)
        val width = 1.5.dp.toPx()
        drawRoundRect(brush, topLeft = Offset(width / 2, width / 2),
            size = androidx.compose.ui.geometry.Size((size.width - width).coerceAtLeast(0f), (size.height - width).coerceAtLeast(0f)),
            cornerRadius = CornerRadius(16.dp.toPx()), style = Stroke(width))
    }
}

@Composable
internal fun TemplateInput(label: String, state: TextFieldState, onFocus: (TextFieldState, Boolean) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier, maxLength: Int? = 180,
) {
    TextField(state = state, label = label,
        modifier = modifier.fillMaxWidth().onFocusChanged { onFocus(state, it.hasFocus) },
        inputTransformation = maxLength?.let { InputTransformation.maxLengthReject(it) },
        outputTransformation = summaryTokenDisplay)
}

private val summaryTokenDisplay = OutputTransformation {
    courseSummaryToken.findAll(asCharSequence().toString()).toList().asReversed().forEach { token ->
        val key = checkNotNull(token.groups[1])
        replace(key.range.first - 1, key.range.last + 1, "")
    }
}

internal fun TextFieldState.insertTemplateToken(token: String, maxLength: Int = 180) {
    edit {
        val from = selection.min
        val to = selection.max
        if (length - (to - from) + token.length <= maxLength) {
            replace(from, to, token)
            selection = TextRange(from + token.length)
        }
    }
}
