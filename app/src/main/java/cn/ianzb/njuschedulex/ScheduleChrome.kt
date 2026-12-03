// SPDX-License-Identifier: Apache-2.0

package cn.ianzb.njuschedulex

import androidx.compose.animation.CapturedAnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.animateFloatAsState
import top.yukonga.miuix.kmp.anim.folmeSpring
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import top.yukonga.miuix.kmp.icon.glass.ExpandMore
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalDensity
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.ProgressiveBlur
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.progressiveTextureBlur
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.res.stringResource
import top.yukonga.miuix.kmp.preference.ArrowPreference
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import cn.ianzb.njuschedulex.liquid.IosLiquidGlassNavigationBar
import cn.ianzb.njuschedulex.liquid.rememberCombinedBackdrop
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.*
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.Search
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val SchedulePageMargin = 12.dp
internal val ControlSpacing = 8.dp
internal val ScrollEdgeHeight = 24.dp

@Composable
internal fun ScrollEdgeBand(
    backdrop: Backdrop?,
    top: Boolean,
    modifier: Modifier = Modifier,
    color: Color = MiuixTheme.colorScheme.surface,
    solidEnd: Boolean = false,
) {
    val direction = if (top) ProgressiveBlur.Top else ProgressiveBlur.Bottom
    val strength = if (solidEnd) 1f else if (backdrop != null) 0.68f else 0.95f
    val tint = color.copy(alpha = color.alpha * strength)
    val brush = remember(top, tint) {
        if (top) Brush.verticalGradient(0f to tint, 1f to Color.Transparent)
        else Brush.verticalGradient(0f to Color.Transparent, 0.7f to tint, 1f to tint)
    }
    Box(modifier
        .then(if (backdrop == null) Modifier else Modifier.progressiveTextureBlur(
            backdrop = backdrop, shape = RectangleShape, gradient = direction,
            blurRadius = 20f, noiseCoefficient = 0f,
        ))
        .background(brush))
}

@Composable
internal fun rememberScrollEdgeBackdrop(backgroundColor: Color = MiuixTheme.colorScheme.surface): LayerBackdrop? {
    val enabled = LocalScheduleBackdrop.current != null
    return if (enabled) rememberLayerBackdrop(backgroundColor = backgroundColor) else null
}

@Composable
internal fun ScrollEdgeViewport(
    modifier: Modifier = Modifier,
    scrollOffset: () -> Float,
    captureContent: Boolean = true,
    content: @Composable (Modifier) -> Unit,
) {
    val imageBackdrop = LocalBackgroundImageBackdrop.current
    val surface = MiuixTheme.colorScheme.surface
    val backdrop = if (captureContent) {
        rememberScrollEdgeBackdrop(if (imageBackdrop == null) surface else Color.Unspecified)
    } else null
    val edgeBackdrop = if (imageBackdrop != null && backdrop != null)
        rememberCombinedBackdrop(imageBackdrop, backdrop) else backdrop
    val rampDistance = with(LocalDensity.current) { ScrollEdgeHeight.toPx() }
    Box(modifier.clipToBounds()) {
        content(Modifier.then(if (backdrop == null) Modifier else Modifier.layerBackdrop(backdrop)))
        ScrollEdgeBand(edgeBackdrop, top = true, solidEnd = true,
            color = backgroundPanelColor(surface),
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().height(ScrollEdgeHeight)
                .graphicsLayer { alpha = (scrollOffset() / rampDistance).coerceIn(0f, 1f) })
    }
}

@Composable
internal fun DialogScrollColumn(
    modifier: Modifier = Modifier, spacing: Dp = 0.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(spacing), content = content)
}

@Composable
internal fun DialogScrollList(
    modifier: Modifier = Modifier, spacing: Dp = 0.dp, contentPadding: PaddingValues = PaddingValues(0.dp),
    content: LazyListScope.() -> Unit,
) {
    LazyColumn(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing),
        contentPadding = contentPadding, content = content)
}

@Composable
internal fun ExpandableContent(expanded: Boolean, content: @Composable ColumnScope.() -> Unit) {
    CapturedAnimatedVisibility(
        visible = expanded,
        enter = fadeIn() + expandVertically(animationSpec = folmeSpring(damping = 1f, response = 0.4f), expandFrom = Alignment.Top),
        exit = fadeOut() + shrinkVertically(animationSpec = folmeSpring(damping = 1f, response = 0.4f), shrinkTowards = Alignment.Top),
    ) { Column(content = content) }
}

@Composable
internal fun ExpandablePreference(
    title: String, expanded: Boolean, toggle: () -> Unit, modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val angle = animateFloatAsState(if (expanded) 180f else 0f,
        animationSpec = folmeSpring(damping = 1f, response = 0.4f), label = "expand arrow")
    val state = stringResource(if (expanded) R.string.section_expanded else R.string.section_collapsed)
    Card(modifier.fillMaxWidth(), colors = backgroundCardColors()) {
        BasicComponent(title = title, modifier = Modifier.semantics { stateDescription = state },
            onClick = toggle, endActions = {
                Icon(MiuixIcons.Glass.ExpandMore, contentDescription = null,
                    modifier = Modifier.size(24.dp).graphicsLayer { rotationZ = angle.value },
                    tint = MiuixTheme.colorScheme.onSurfaceVariantActions)
            })
        ExpandableContent(expanded, content)
    }
}

/** Keep the dialog content mounted until Miuix completes its exit transition. */
@Composable
internal fun <T : Any> RetainedDialog(
    visibleData: T?,
    content: @Composable (data: T, show: Boolean, onDismissFinished: () -> Unit) -> Unit,
) {
    var retained by remember { mutableStateOf<T?>(null) }
    val data = visibleData ?: retained ?: return
    val current by rememberUpdatedState(visibleData)
    SideEffect { if (visibleData != null) retained = visibleData }
    content(data, visibleData != null) {
        if (current == null) retained = null
    }
}

@Composable
internal fun ActionPreference(
    label: String, icon: ImageVector, enabled: Boolean = true, summary: String? = null, onClick: () -> Unit,
) {
    BasicComponent(title = label, summary = summary, enabled = enabled, onClick = onClick,
        startAction = { Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp)) })
}

@Composable
internal fun PageAction(
    label: String, icon: ImageVector, enabled: Boolean = true, summary: String? = null, onClick: () -> Unit,
) {
    Card(Modifier.fillMaxWidth().padding(horizontal = SchedulePageMargin).padding(vertical = ControlSpacing),
        colors = backgroundCardColors()) {
        ActionPreference(label, icon, enabled, summary, onClick)
    }
}

@Composable
internal fun InlineFieldAction(label: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ControlSpacing),
        verticalAlignment = Alignment.CenterVertically) {
        content()
        InlineIconAction(label, icon, enabled, onClick)
    }
}

@Composable
internal fun InlineIconAction(label: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, minWidth = 44.dp, minHeight = 44.dp) {
        val tint = MiuixTheme.colorScheme.onSurfaceVariantActions.copy(alpha = if (enabled) 1f else 0.38f)
        Icon(icon, contentDescription = label, modifier = Modifier.size(24.dp), tint = tint)
    }
}

@Composable
internal fun DialogActions(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(ControlSpacing), verticalAlignment = Alignment.CenterVertically,
        content = content)
}

@Composable
internal fun TimetablePicker(
    tables: List<Timetable>, activeId: Long?, close: () -> Unit, show: Boolean, finish: () -> Unit, pick: (Long) -> Unit,
) {
    GlassDialog(
        show = show, onDismissFinished = finish, title = stringResource(R.string.pick_table),
        backdrop = LocalScheduleBackdrop.current, onDismissRequest = close,
    ) {
        DialogScrollList(
            modifier = Modifier.heightIn(max = 340.dp),
            spacing = ControlSpacing,
            contentPadding = PaddingValues(bottom = 4.dp),
        ) {
            items(tables.size, key = { tables[it].id }) { index ->
                val table = tables[index]
                GlassCard(Modifier.fillMaxWidth()) {
                    ArrowPreference(
                        title = table.displayName(androidx.compose.ui.platform.LocalResources.current),
                        summary = if (table.id == activeId) stringResource(R.string.table_active) else null,
                        enabled = show, onClick = { pick(table.id) },
                    )
                }
            }
        }
        DialogAction(
            stringResource(R.string.close_dialog),
            close, Modifier.fillMaxWidth().padding(top = 12.dp),
        )
    }
}

// Bottom-bar layout adapted from MiuixGuiTemplate and the Miuix example.
/** 玻璃底栏收敛后采用 Miuix 示例的胶囊宽度。 */
private val NavigationBarCapsuleMaxWidth = 344.dp

/** 胶囊可用宽度超过该值就收敛，否则铺满（示例阈值）。 */
private val NavigationBarCapsuleMaxAvailable = 400.dp

/** 每个 tab 在示例里额外计入可用宽度的间距。 */
private val NavigationBarItemSpacing = 10.dp

/** 示例里从 tab 间距中扣掉的固定量。 */
private val NavigationBarSpacingPadding = 6.dp

/**
 * 底部导航栏。
 *
 * @param onSearchClick 非空时在玻璃底栏右侧渲染独立的搜索按钮（全局搜索入口之一；另一个入口是
 *   各主页面的顶栏搜索按钮），点击唤起搜索界面。
 */
@Composable
internal fun ScheduleDock(
    liquid: Boolean,
    items: List<String>,
    icons: List<ImageVector>,
    selectedIndex: Int,
    backdrop: LayerBackdrop?,
    blurActive: Boolean,
    onItemSelected: (Int) -> Unit,
    onSearchClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    when (liquid) {
        // HyperOS 玻璃底栏：官方 miuix-glass 组件（与 miuix example 的 AppContent 一致）。
        // 高度、图标/文字尺寸、指示器内缩、边缘高光、模糊与折射全部由 GlassNavigationBar 负责，
        // 这里只保留 demo 的左右 24.dp 边距、宽度收敛逻辑、搜索按钮与「吞掉空白点按」的手势壳。
        false -> {
            val glassItems = items.mapIndexed { index, label ->
                GlassNavigationItem(icon = icons[index], label = label)
            }
            Box(
                modifier = modifier
                    .fillMaxWidth()
                    // 吞掉落在底栏空白处的点按（含两侧留白），避免穿透到底层 Pager。
                    .pointerInput(Unit) {
                        detectTapGestures { }
                    },
                contentAlignment = Alignment.Center,
            ) {
                GlassNavigationBar(
                    items = glassItems,
                    selectedIndex = selectedIndex,
                    onSelect = onItemSelected,
                    backdrop = if (blurActive) backdrop else null,
                    // 搜索按钮是胶囊之外独立的一颗玻璃圆钮（与 demo 的 trailingAction 一致）。
                    trailingAction = onSearchClick?.let { openSearch ->
                        {
                            GlassIconButton(
                                onClick = openSearch,
                                backdrop = if (blurActive) backdrop else null,
                                size = GlassNavigationBarDefaults.Height,
                                material = GlassNavigationBarDefaults.material(),
                            ) {
                                Icon(
                                    imageVector = MiuixIcons.Glass.Search,
                                    contentDescription = androidx.compose.ui.res.stringResource(R.string.search_courses),
                                    modifier = Modifier.size(28.dp),
                                    tint = MiuixTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    },
                    modifier = Modifier
                        .padding(horizontal = 24.dp)
                        .glassNavigationBarWidth(
                            items.size,
                            trailingActionWidth = if (onSearchClick == null) 0.dp
                            else GlassNavigationBarDefaults.Height + GlassNavigationBarDefaults.ActionSpacing,
                        ),
                )
            }
        }

        // iOS 液态玻璃底栏：移植自 miuix example 的 component/liquid（见 ui/component/liquid/）。
        true -> {
            Box(
                modifier = modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                IosLiquidGlassNavigationBar(
                    items = items,
                    icons = icons,
                    selectedIndex = selectedIndex,
                    onItemClick = onItemSelected,
                    backdrop = if (blurActive) backdrop else null,
                    isBlurActive = blurActive,
                    modifier = Modifier
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                        .padding(horizontal = 24.dp)
                        .glassNavigationBarWidth(items.size, trailingActionWidth = 0.dp),
                )
            }
        }
    }
}

/**
 * 玻璃底栏宽度（复刻 miuix 示例 `GlassPage` 的底栏写法）。
 *
 * 手机上底栏本就该铺满（左右各 24.dp 留白）；但宽度变大后继续拉伸会让胶囊被拉得很长、
 * tab 间距变得松散。示例的做法是：按「胶囊 + 右侧搜索按钮」估算胶囊可用宽度，
 * 超过 400.dp 时把底栏收成 344.dp 胶囊加预留的动作按钮宽度，由父级 `Box` 居中，
 * 否则保持铺满。液态玻璃底栏没有独立动作按钮，因此无需预留宽度。
 */
private fun Modifier.glassNavigationBarWidth(
    itemCount: Int,
    trailingActionWidth: Dp = GlassNavigationBarDefaults.Height + GlassNavigationBarDefaults.ActionSpacing,
): Modifier = layout { measurable, constraints ->
    val actionWidth = trailingActionWidth.roundToPx()
    // 示例里 4 个 tab 时胶囊宽 344.dp、每个 tab 的额外间距 10.dp - 6.dp 归入可用宽度判断，
    // 阈值 400.dp；这里保持同一组数值，仅把 tab 数换成参数。
    val extraSpacing = (NavigationBarItemSpacing * (itemCount - 1) - NavigationBarSpacingPadding).roundToPx()
    val available = constraints.maxWidth - actionWidth + extraSpacing
    val width = if (constraints.hasBoundedWidth && available > NavigationBarCapsuleMaxAvailable.roundToPx()) {
        (NavigationBarCapsuleMaxWidth.roundToPx() + actionWidth).coerceIn(constraints.minWidth, constraints.maxWidth)
    } else {
        constraints.maxWidth
    }
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
}

@Composable
internal fun DialogAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    role: GlassDialogButtonRole = GlassDialogButtonRole.Normal,
    enabled: Boolean = true,
) {
    GlassDialogButton(onClick = onClick, modifier = modifier, role = role, enabled = enabled) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.button,
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = MiuixTheme.textStyles.button.fontSize),
        )
    }
}
