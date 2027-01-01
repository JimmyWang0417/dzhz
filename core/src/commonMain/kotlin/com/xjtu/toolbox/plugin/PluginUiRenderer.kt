package com.xjtu.toolbox.plugin

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.home.HomeIcons
import com.xjtu.toolbox.plugin.api.UiAlign
import com.xjtu.toolbox.plugin.api.UiBadgeNode
import com.xjtu.toolbox.plugin.api.UiBadgeTone
import com.xjtu.toolbox.plugin.api.UiButtonNode
import com.xjtu.toolbox.plugin.api.UiButtonStyle
import com.xjtu.toolbox.plugin.api.UiCardNode
import com.xjtu.toolbox.plugin.api.UiCollapsibleNode
import com.xjtu.toolbox.plugin.api.UiColumnNode
import com.xjtu.toolbox.plugin.api.UiConfirmActionNode
import com.xjtu.toolbox.plugin.api.UiCountdownNode
import com.xjtu.toolbox.plugin.api.UiDebouncedFieldNode
import com.xjtu.toolbox.plugin.api.UiDividerNode
import com.xjtu.toolbox.plugin.api.UiEmptyNode
import com.xjtu.toolbox.plugin.api.UiFieldNode
import com.xjtu.toolbox.plugin.api.UiFillWidthNode
import com.xjtu.toolbox.plugin.api.UiFlowRowNode
import com.xjtu.toolbox.plugin.api.UiGridNode
import com.xjtu.toolbox.plugin.api.UiIconButtonNode
import com.xjtu.toolbox.plugin.api.UiIconNode
import com.xjtu.toolbox.plugin.api.UiImageNode
import com.xjtu.toolbox.plugin.api.UiKeyValueNode
import com.xjtu.toolbox.plugin.api.UiKeyedNode
import com.xjtu.toolbox.plugin.api.UiListItemNode
import com.xjtu.toolbox.plugin.api.UiLoadingNode
import com.xjtu.toolbox.plugin.api.UiNode
import com.xjtu.toolbox.plugin.api.UiProgressNode
import com.xjtu.toolbox.plugin.api.UiRichTextNode
import com.xjtu.toolbox.plugin.api.UiRowNode
import com.xjtu.toolbox.plugin.api.UiScrollRowNode
import com.xjtu.toolbox.plugin.api.UiSelectNode
import com.xjtu.toolbox.plugin.api.UiSliderNode
import com.xjtu.toolbox.plugin.api.UiSpacerNode
import com.xjtu.toolbox.plugin.api.UiSwitchNode
import com.xjtu.toolbox.plugin.api.UiTextColor
import com.xjtu.toolbox.plugin.api.UiTextNode
import com.xjtu.toolbox.plugin.api.UiTextStyle
import com.xjtu.toolbox.plugin.api.UiWeightNode
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.controls.AppIconButton
import io.github.dzhz.ui.controls.AppSlider
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.controls.TextLinkDefaults
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.feedback.ProgressLine
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.input.appSinkFeedback
import io.github.dzhz.ui.lists.FieldRow
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.lists.SectionDivider
import io.github.dzhz.ui.lists.SwitchPreference
import io.github.dzhz.ui.media.PictureBox
import io.github.dzhz.ui.media.PictureState
import io.github.dzhz.ui.overlay.AppDropdownPreference
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.surface.ContinuousRoundedShape
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.theme.SemanticColors
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlinx.coroutines.delay

/**
 * 把插件返回的界面树画出来（跨端公共渲染器）。
 *
 * 这里是插件系统**唯一**碰 Compose 的地方，而且只碰宿主的 Compose——插件那边一个类都没有。
 * 所有组件都用盒子自己的，所以插件页面和 App 内页看起来是一套东西，
 * 深色模式、莫奈取色、字阶也都自动跟着走，插件不用管。
 */
private val LocalUiAutoAction = compositionLocalOf<((String, String?) -> Unit)?>(defaultFactory = { null })
private val LocalPluginUiRenderRevision = compositionLocalOf { 0 }

@Composable
fun PluginUiTree(
    node: UiNode,
    onAction: (String, String?) -> Unit,
    modifier: Modifier = Modifier,
    onAutoAction: ((String, String?) -> Unit)? = null,
) {
    if (onAutoAction != null) {
        CompositionLocalProvider(LocalUiAutoAction provides onAutoAction) {
            PluginUiTreeNode(node, onAction, modifier)
        }
    } else {
        PluginUiTreeNode(node, onAction, modifier)
    }
}

@Composable
fun PluginUiTree(
    node: UiNode,
    onAction: (String, String?) -> Unit,
    modifier: Modifier = Modifier,
    renderRevision: Int,
    onAutoAction: ((String, String?) -> Unit)? = null,
) {
    if (onAutoAction != null) {
        CompositionLocalProvider(
            LocalPluginUiRenderRevision provides renderRevision,
            LocalUiAutoAction provides onAutoAction,
        ) {
            PluginUiTreeNode(node, onAction, modifier)
        }
    } else {
        CompositionLocalProvider(LocalPluginUiRenderRevision provides renderRevision) {
            PluginUiTreeNode(node, onAction, modifier)
        }
    }
}

@Composable
private fun PluginUiTreeNode(
    node: UiNode,
    onAction: (String, String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    when (node) {
        is UiColumnNode,
        is UiRowNode,
        is UiWeightNode,
        is UiFillWidthNode,
        is UiScrollRowNode,
        is UiFlowRowNode,
        is UiCardNode,
        is UiGridNode,
        is UiKeyedNode,
        -> PluginLayoutNode(node, onAction, modifier)

        is UiTextNode,
        is UiRichTextNode,
        is UiKeyValueNode,
        is UiBadgeNode,
        -> PluginTextDisplayNode(node, onAction, modifier)

        is UiImageNode,
        is UiIconNode,
        is UiDividerNode,
        is UiSpacerNode,
        is UiLoadingNode,
        is UiEmptyNode,
        -> PluginStaticDisplayNode(node, modifier)

        is UiButtonNode,
        is UiIconButtonNode,
        is UiListItemNode,
        is UiSwitchNode,
        is UiSelectNode,
        is UiFieldNode,
        is UiProgressNode,
        -> PluginControlNode(node, onAction, modifier)

        is UiCountdownNode,
        is UiDebouncedFieldNode,
        is UiCollapsibleNode,
        is UiConfirmActionNode,
        is UiSliderNode,
        -> PluginInteractiveNode(node, onAction, modifier)
    }
}

@Composable
private fun PluginLayoutNode(
    node: UiNode,
    onAction: (String, String?) -> Unit,
    modifier: Modifier,
) {
    when (node) {
        is UiColumnNode -> PluginColumn(node, onAction, modifier)
        is UiRowNode -> PluginRow(node, onAction, modifier)
        is UiWeightNode -> PluginUiTree(node.child, onAction, modifier)
        // 撑满宽度：modifier 会一路传给子节点自己的 Column / Text
        is UiFillWidthNode -> PluginUiTree(node.child, onAction, modifier.fillMaxWidth())
        is UiScrollRowNode -> PluginScrollRow(node, onAction, modifier)
        is UiFlowRowNode -> CompositionLocalProvider(LocalUiTextAlign provides UiAlign.Start) {
            FlowRowLayout(spacing = node.spacingDp.dp, modifier = modifier) {
                node.children.forEach { child ->
                    if (child is UiKeyedNode) key(child.key) { PluginUiTree(child.child, onAction) }
                    else PluginUiTree(child, onAction)
                }
            }
        }
        is UiCardNode -> PluginCard(node, onAction, modifier)
        is UiGridNode -> PluginGrid(node, onAction, modifier)
        is UiKeyedNode -> key(node.key) {
            PluginUiTree(node.child, onAction, modifier)
        }
        else -> Unit
    }
}

@Composable
private fun PluginTextDisplayNode(
    node: UiNode,
    onAction: (String, String?) -> Unit,
    modifier: Modifier,
) {
    when (node) {
        is UiTextNode -> PluginText(node, onAction, modifier)
        is UiRichTextNode -> PluginRichText(node, onAction, modifier)
        is UiKeyValueNode -> FieldRow(
            node.label,
            node.value,
            modifier.fillMaxWidth(),
            valueColor = if (node.secondary) DzhzTheme.colors.muted else Color.Unspecified,
        )
        is UiBadgeNode -> PluginBadge(node, modifier)
        else -> Unit
    }
}

@Composable
private fun PluginStaticDisplayNode(
    node: UiNode,
    modifier: Modifier,
) {
    when (node) {
        is UiImageNode -> PluginImage(node.url, modifier.fillMaxWidth().height(node.heightDp.dp))
        is UiIconNode -> PluginIcon(node, modifier)
        is UiDividerNode -> SectionDivider(0.dp, 0.dp, modifier)
        is UiSpacerNode -> Column(modifier.height(node.heightDp.dp)) {}
        is UiLoadingNode -> LoadingState(message = node.text, modifier = modifier)
        is UiEmptyNode -> EmptyState(title = node.title, subtitle = node.subtitle, modifier = modifier)
        else -> Unit
    }
}

@Composable
private fun PluginControlNode(
    node: UiNode,
    onAction: (String, String?) -> Unit,
    modifier: Modifier,
) {
    when (node) {
        is UiButtonNode -> PluginButton(node, onAction, modifier)
        is UiIconButtonNode -> PluginIconButton(node, onAction, modifier)
        is UiListItemNode -> PluginListItem(node, onAction, modifier)
        is UiSwitchNode -> SwitchPreference(
            title = node.label,
            summary = node.summary.takeIf { it.isNotBlank() },
            checked = node.checked,
            enabled = node.enabled,
            modifier = modifier.fillMaxWidth(),
            onCheckedChange = { checked -> onAction(node.actionId, if (checked) "true" else "false") },
        )
        is UiSelectNode -> PluginSelect(node, onAction, modifier)
        is UiFieldNode -> PluginField(node, onAction, modifier)
        is UiProgressNode -> PluginProgress(node, modifier)
        else -> Unit
    }
}

@Composable
private fun PluginInteractiveNode(
    node: UiNode,
    onAction: (String, String?) -> Unit,
    modifier: Modifier,
) {
    when (node) {
        is UiCountdownNode -> PluginCountdown(node, onAction, modifier)
        is UiDebouncedFieldNode -> PluginDebouncedField(node, onAction, modifier)
        is UiCollapsibleNode -> PluginCollapsible(node, onAction, modifier)
        is UiConfirmActionNode -> PluginConfirmAction(node, onAction, modifier)
        is UiSliderNode -> PluginSlider(node, onAction, modifier)
        else -> Unit
    }
}

private fun optionalAction(
    actionId: String,
    onAction: (String, String?) -> Unit,
): (() -> Unit)? {
    if (actionId.isEmpty()) return null
    return { onAction(actionId, null) }
}

@Composable
private fun PluginColumn(
    node: UiColumnNode,
    onAction: (String, String?) -> Unit,
    modifier: Modifier,
) {
    CompositionLocalProvider(LocalUiTextAlign provides node.alignment) {
        Column(
            modifier = modifier,
            verticalArrangement = Arrangement.spacedBy(node.spacingDp.dp),
            horizontalAlignment = node.alignment.toHorizontalAlignment(),
        ) {
            node.children.forEach { child ->
                if (child is UiKeyedNode) key(child.key) { PluginUiTree(child.child, onAction) }
                else PluginUiTree(child, onAction)
            }
        }
    }
}

@Composable
private fun PluginRow(
    node: UiRowNode,
    onAction: (String, String?) -> Unit,
    modifier: Modifier,
) {
    CompositionLocalProvider(LocalUiTextAlign provides node.horizontal) {
        Row(
            modifier = modifier,
            horizontalArrangement = Arrangement.spacedBy(
                node.spacingDp.dp,
                node.horizontal.toHorizontalAlignment(),
            ),
            verticalAlignment = node.vertical.toVerticalAlignment(),
        ) {
            node.children.forEach { rawChild ->
                val childKey = (rawChild as? UiKeyedNode)?.key
                val child = if (rawChild is UiKeyedNode) rawChild.child else rawChild
                val renderRowChild: @Composable () -> Unit = {
                    // 权重节点只在 Row 里有意义：分到 weight 份宽度
                    if (child is UiWeightNode) {
                        Box(Modifier.weight(child.weight.coerceAtLeast(0.01f))) {
                            PluginUiTree(child.child, onAction)
                        }
                    } else {
                        PluginUiTree(child, onAction)
                    }
                }
                if (childKey != null) key(childKey) { renderRowChild() } else renderRowChild()
            }
        }
    }
}

// 横滑行：子节点按内容宽度排，给个上限免得一张卡占满整行
@Composable
private fun PluginScrollRow(
    node: UiScrollRowNode,
    onAction: (String, String?) -> Unit,
    modifier: Modifier,
) {
    CompositionLocalProvider(LocalUiTextAlign provides UiAlign.Start) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(node.spacingDp.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            node.children.forEach { child ->
                if (child is UiKeyedNode) {
                    key(child.key) {
                        Box(Modifier.widthIn(max = 280.dp)) { PluginUiTree(child.child, onAction) }
                    }
                } else {
                    Box(Modifier.widthIn(max = 280.dp)) { PluginUiTree(child, onAction) }
                }
            }
        }
    }
}

// 可点的卡与宿主列表卡一致：下沉按压 + 按压遮罩
@Composable
private fun PluginCard(
    node: UiCardNode,
    onAction: (String, String?) -> Unit,
    modifier: Modifier,
) {
    SolidCard(
        modifier = modifier.fillMaxWidth(),
        color = DzhzTheme.colors.card,
        onClick = optionalAction(node.actionId, onAction),
        padding = PaddingValues(),
    ) {
        CompositionLocalProvider(LocalUiTextAlign provides UiAlign.Start) {
            // 撑满卡片宽度：否则内容列只有最宽子节点的宽度，里面的 End 对齐就只是对齐到那一小块
            Column(Modifier.fillMaxWidth().padding(node.paddingDp.dp)) {
                PluginUiTree(node.child, onAction)
            }
        }
    }
}

internal data class GridItemPlacement(
    val x: Int,
    val y: Int,
    val width: Int,
)

internal data class GridLayoutResult(
    val width: Int,
    val height: Int,
    val cellWidth: Int,
    val placements: List<GridItemPlacement>,
)

internal fun computeGridLayout(
    itemHeights: List<Int>,
    columns: Int,
    maxWidth: Int,
    gapPx: Int,
): GridLayoutResult {
    val cols = columns.coerceIn(1, 4)
    val safeMaxWidth = maxWidth.coerceAtLeast(0)
    val safeGap = gapPx.coerceAtLeast(0)
    val cellWidth = (safeMaxWidth - safeGap * (cols - 1)).coerceAtLeast(0) / cols
    val placements = ArrayList<GridItemPlacement>(itemHeights.size)
    var y = 0
    var index = 0
    while (index < itemHeights.size) {
        val rowEnd = minOf(index + cols, itemHeights.size)
        var rowHeight = 0
        for (i in index until rowEnd) {
            val h = itemHeights[i].coerceAtLeast(0)
            if (h > rowHeight) rowHeight = h
            val col = i - index
            placements += GridItemPlacement(
                x = col * (cellWidth + safeGap),
                y = y,
                width = cellWidth,
            )
        }
        y += rowHeight
        if (rowEnd < itemHeights.size) y += safeGap
        index = rowEnd
    }
    return GridLayoutResult(
        width = safeMaxWidth,
        height = y,
        cellWidth = cellWidth,
        placements = placements,
    )
}

@Composable
private fun PluginGrid(
    node: UiGridNode,
    onAction: (String, String?) -> Unit,
    modifier: Modifier,
) {
    val columns = node.columns.coerceIn(1, 4)
    CompositionLocalProvider(LocalUiTextAlign provides UiAlign.Start) {
        // 使用扁平 Layout 而非按行 chunked 拆 Row：列数变化导致换行时子节点仍留在同一组合作用域，不丢失输入等局部状态。
        PluginGridLayout(
            columns = columns,
            spacing = 10.dp,
            modifier = modifier.fillMaxWidth(),
        ) {
            node.children.forEach { child ->
                if (child is UiKeyedNode) {
                    key(child.key) {
                        Box { PluginUiTreeNode(child.child, onAction) }
                    }
                } else {
                    Box { PluginUiTreeNode(child, onAction) }
                }
            }
        }
    }
}

@Composable
private fun PluginGridLayout(
    columns: Int,
    spacing: Dp,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        val gapPx = spacing.roundToPx()
        val cols = columns.coerceIn(1, 4)
        val placeables: List<Placeable>
        val layoutWidth: Int
        if (constraints.hasBoundedWidth) {
            layoutWidth = constraints.maxWidth
            val cellWidth = (layoutWidth - gapPx * (cols - 1)).coerceAtLeast(0) / cols
            val childConstraints = Constraints(
                minWidth = cellWidth,
                maxWidth = cellWidth,
                minHeight = 0,
                maxHeight = Constraints.Infinity,
            )
            placeables = measurables.map { it.measure(childConstraints) }
        } else {
            val childConstraints = Constraints(
                minWidth = 0,
                maxWidth = Constraints.Infinity,
                minHeight = 0,
                maxHeight = Constraints.Infinity,
            )
            placeables = measurables.map { it.measure(childConstraints) }
            val maxChildWidth = placeables.maxOfOrNull { it.width } ?: 0
            layoutWidth = maxChildWidth * cols + gapPx * (cols - 1)
        }
        val result = computeGridLayout(
            itemHeights = placeables.map { it.height },
            columns = cols,
            maxWidth = layoutWidth,
            gapPx = gapPx,
        )
        layout(result.width, result.height) {
            placeables.forEachIndexed { index, placeable ->
                val pos = result.placements[index]
                placeable.place(pos.x, pos.y)
            }
        }
    }
}

@Composable
private fun PluginText(
    node: UiTextNode,
    onAction: (String, String?) -> Unit,
    modifier: Modifier,
) {
    Text(
        text = node.text,
        modifier = if (node.actionId.isNotEmpty()) {
            modifier
                .clip(ContinuousRoundedShape(Corners.Block))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = appSinkFeedback(sink = false),
                    onClick = { onAction(node.actionId, null) },
                )
        } else {
            modifier
        },
        style = node.style.toTextStyle(),
        color = resolveTextColor(
            color = node.color,
            argb = node.argb,
            secondary = node.secondary,
            // 可点但没指定颜色：默认主色，用户才看得出能点
            fallbackPrimary = node.actionId.isNotEmpty() &&
                node.color == null && node.argb == null && !node.secondary,
        ),
        fontWeight = if (node.bold) FontWeight.Bold else null,
        fontStyle = if (node.italic) FontStyle.Italic else null,
        textDecoration = textDecorationOf(node.underline, node.strikeThrough),
        maxLines = node.maxLines.takeIf { it > 0 } ?: Int.MAX_VALUE,
        overflow = TextOverflow.Ellipsis,
        textAlign = LocalUiTextAlign.current.toTextAlign(),
    )
}

@Composable
private fun PluginRichText(
    node: UiRichTextNode,
    onAction: (String, String?) -> Unit,
    modifier: Modifier,
) {
    Text(
        text = buildAnnotatedString {
            node.spans.forEach { span ->
                val spanStyle = SpanStyle(
                    color = resolveTextColor(
                        color = span.color,
                        argb = span.argb,
                        secondary = false,
                        fallbackPrimary = span.actionId.isNotEmpty() &&
                            span.color == null && span.argb == null,
                    ),
                    fontWeight = if (span.bold) FontWeight.Bold else null,
                    fontStyle = if (span.italic) FontStyle.Italic else null,
                    textDecoration = textDecorationOf(span.underline, span.strikeThrough),
                )
                if (span.actionId.isEmpty()) {
                    withStyle(spanStyle) { append(span.text) }
                } else {
                    withLink(
                        LinkAnnotation.Clickable(
                            tag = span.actionId,
                            linkInteractionListener = { onAction(span.actionId, null) },
                        ),
                    ) {
                        withStyle(spanStyle) { append(span.text) }
                    }
                }
            }
        },
        modifier = modifier,
        style = node.style.toTextStyle(),
        textAlign = LocalUiTextAlign.current.toTextAlign(),
    )
}

@Composable
private fun PluginBadge(
    node: UiBadgeNode,
    modifier: Modifier,
) {
    val foreground = when (node.tone) {
        UiBadgeTone.Accent -> DzhzTheme.colors.accent
        UiBadgeTone.Warning -> SemanticColors.current.warning.foreground
        UiBadgeTone.Neutral -> Color.Unspecified
    }
    Tag(node.text, modifier, color = foreground)
}

@Composable
private fun PluginIcon(
    node: UiIconNode,
    modifier: Modifier,
) {
    val known = HomeIcons.semantic(node.name)
    Icon(
        imageVector = known ?: PluginIconFallback,
        contentDescription = null,
        modifier = modifier.size(node.sizeDp.dp),
        tint = if (known != null) {
            DzhzTheme.colors.ink
        } else {
            DzhzTheme.colors.muted
        },
    )
}

@Composable
private fun PluginButton(
    node: UiButtonNode,
    onAction: (String, String?) -> Unit,
    modifier: Modifier,
) {
    val buttonModifier = if (node.fillWidth) modifier.fillMaxWidth() else modifier
    when (node.style) {
        UiButtonStyle.Filled -> PillButton(
            text = node.label,
            onClick = { onAction(node.actionId, null) },
            enabled = node.enabled,
            modifier = buttonModifier,
            primary = true,
        )

        UiButtonStyle.Tonal -> PillButton(
            text = node.label,
            onClick = { onAction(node.actionId, null) },
            enabled = node.enabled,
            modifier = buttonModifier,
            primary = true,
            tonal = true,
        )

        UiButtonStyle.Plain -> TextLink(
            node.label,
            { onAction(node.actionId, null) },
            buttonModifier,
            enabled = node.enabled,
            contentPadding = TextLinkDefaults.TouchPadding,
        )
    }
}

@Composable
private fun PluginIconButton(
    node: UiIconButtonNode,
    onAction: (String, String?) -> Unit,
    modifier: Modifier,
) {
    val known = HomeIcons.semantic(node.name)
    AppIconButton({ onAction(node.actionId, null) }, modifier, enabled = node.enabled) {
        Icon(
            imageVector = known ?: PluginIconFallback,
            contentDescription = node.description.ifBlank { null },
            modifier = Modifier.size(node.sizeDp.dp),
            tint = when {
                !node.enabled -> DzhzTheme.colors.muted
                known == null -> DzhzTheme.colors.muted
                else -> DzhzTheme.colors.accent
            },
        )
    }
}

@Composable
private fun PluginListItem(
    node: UiListItemNode,
    onAction: (String, String?) -> Unit,
    modifier: Modifier,
) {
    val clickable = node.actionId.isNotEmpty()
    val itemModifier = if (clickable) modifier.clip(ContinuousRoundedShape(Corners.Block)) else modifier
    val onClick = optionalAction(node.actionId, onAction)
    if (node.trailing.isEmpty()) {
        ListRow(
            node.title,
            itemModifier,
            note = node.subtitle,
            trailing = null,
            contentPadding = PaddingValues(vertical = 10.dp),
            onClick = onClick,
        )
    } else {
        ListRow(
            node.title,
            itemModifier,
            note = node.subtitle,
            trailing = {
                Text(
                    text = node.trailing,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                )
            },
            contentPadding = PaddingValues(vertical = 10.dp),
            onClick = onClick,
        )
    }
}

@Composable
private fun PluginSelect(
    node: UiSelectNode,
    onAction: (String, String?) -> Unit,
    modifier: Modifier,
) {
    AppDropdownPreference(
        title = node.label,
        items = node.options.map { it.label },
        selectedIndex = node.options.indexOfFirst { it.key == node.value },
        onSelectedIndexChange = { index ->
            node.options.getOrNull(index)?.let { onAction(node.actionId, it.key) }
        },
        modifier = modifier.fillMaxWidth(),
        summary = node.summary.takeIf { it.isNotBlank() }
            ?: if (node.options.isEmpty()) CoreStrings.current.pluginNoOptions else null,
        enabled = node.options.isNotEmpty(),
    )
}

@Composable
private fun PluginProgress(
    node: UiProgressNode,
    modifier: Modifier,
) {
    val target = node.value.coerceIn(0f, 1f)
    // 数值变化平滑过去，别一跳一跳的
    val fraction by animateFloatAsState(
        targetValue = target,
        animationSpec = tween(durationMillis = 420),
        label = "pluginProgress",
    )
    Column(modifier.fillMaxWidth()) {
        if (node.label.isNotEmpty()) {
            Text(
                text = node.label,
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted,
            )
            Spacer(Modifier.height(6.dp))
        }
        ProgressLine(fraction, Modifier.fillMaxWidth(), height = 8.dp)
    }
}

/**
 * 计算计时器当前显示的毫秒数与 0..1 进度比例。
 * - `countUp = false`：返回 `(remainingMs, remainingFraction)`，归零后停在 `(0L, 0f)`。
 * - `countUp = true`：当 `durationMs > 0` 时返回 `(elapsedMs, elapsedFraction)`；
 *   当 `durationMs <= 0` 时按开放式正计时返回已过毫秒与 `0f`。
 */
internal fun computeCountdownMs(
    endsAtMs: Long,
    durationMs: Long,
    pausedRemainingMs: Long?,
    nowMs: Long,
    countUp: Boolean,
): Pair<Long, Float> {
    val safeDuration = durationMs.coerceAtLeast(0L)
    if (countUp) {
        if (safeDuration > 0L) {
            val remaining = (pausedRemainingMs ?: (endsAtMs - nowMs)).coerceAtLeast(0L)
            val elapsed = (safeDuration - remaining).coerceIn(0L, safeDuration)
            val fraction = (elapsed.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
            return elapsed to fraction
        }
        val elapsed = pausedRemainingMs?.coerceAtLeast(0L) ?: (nowMs - endsAtMs).coerceAtLeast(0L)
        return elapsed to 0f
    }
    val remaining = (pausedRemainingMs ?: (endsAtMs - nowMs)).coerceAtLeast(0L)
    val fraction = if (safeDuration > 0L) {
        (remaining.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
    } else {
        if (remaining > 0L) 1f else 0f
    }
    return remaining to fraction
}

/** 格式化毫秒为 `MM:SS`（满 1 小时为 `HH:MM:SS`），不使用 `String.format` 以保证全平台兼容。 */
internal fun formatCountdown(ms: Long): String {
    val totalSeconds = ms.coerceAtLeast(0L) / 1000L
    val hours = totalSeconds / 3600L
    val minutes = totalSeconds % 3600L / 60L
    val seconds = totalSeconds % 60L
    val mm = minutes.toString().padStart(2, '0')
    val ss = seconds.toString().padStart(2, '0')
    return if (hours > 0L) {
        val hh = hours.toString().padStart(2, '0')
        "$hh:$mm:$ss"
    } else {
        "$mm:$ss"
    }
}

/** 记录每个 `endsAtMs:dueActionId` 是否已经触发过归零回调，避免重组、切回旧截止时间或暂停恢复导致重复触发。 */
internal class CountdownDueTracker {
    private val firedKeys = mutableSetOf<String>()

    fun shouldFire(
        endsAtMs: Long,
        remainingMs: Long,
        paused: Boolean,
        dueActionId: String,
    ): Boolean {
        if (dueActionId.isEmpty() || paused || remainingMs > 0L) return false
        return firedKeys.add("$endsAtMs:$dueActionId")
    }
}

/** 记录派发输入时刻的渲染代次与权威值，用于在插件拒绝输入但回传相同字符串时可靠回滚。 */
internal data class FieldDispatchSnapshot(
    val renderRevision: Int,
    val authoritativeValueAtDispatch: String,
)

/** 外部回推文本仅在输入法未处于组合态且文本确实变化时才覆盖本地编辑态，保护中文拼音输入。 */
internal fun shouldAcceptExternalFieldValue(current: TextFieldValue, incoming: String): Boolean =
    current.composition == null && current.text != incoming

/** 判断是否应将输入框显示值与插件权威值对账（支持拒绝后回传未变字符串）。 */
internal fun shouldReconcileFieldValue(
    current: TextFieldValue,
    incoming: String,
    renderRevision: Int,
    dispatch: FieldDispatchSnapshot?,
    pendingDebounce: Boolean = false,
): Boolean {
    if (pendingDebounce || !shouldAcceptExternalFieldValue(current, incoming)) return false
    if (dispatch == null) return true
    return renderRevision != dispatch.renderRevision || incoming != dispatch.authoritativeValueAtDispatch
}

/** 将原始滑块数值夹到 `[min, max]`，若 `step > 0` 则吸附到最近的步进刻度。 */
internal fun snapSliderValue(raw: Float, min: Float, max: Float, step: Float): Float {
    val safeMin = if (min.isFinite()) min else 0f
    val safeMax = if (max.isFinite()) max else safeMin
    val low = minOf(safeMin, safeMax)
    val high = maxOf(safeMin, safeMax)
    if (!raw.isFinite() || high <= low) return low
    val clamped = raw.coerceIn(low, high)
    if (step <= 0f || !step.isFinite()) return clamped
    val lowD = low.toDouble()
    val stepD = step.toDouble()
    val ratio = (clamped.toDouble() - lowD) / stepD
    if (!ratio.isFinite()) return clamped
    val stepsFromMin = round(ratio)
    val snapped = lowD + stepsFromMin * stepD
    return if (snapped.isFinite()) snapped.coerceIn(lowD, high.toDouble()).toFloat() else clamped
}

/** 将 `:core` 的平台无关 [PluginUiNode] 树转换为 `:plugin:api` 的 [UiNode] 树。 */
fun PluginUiNode.toApiUiNode(): UiNode = when (this) {
    is PluginUiNode.Column -> UiColumnNode(
        children = children.map { it.toApiUiNode() },
        spacingDp = spacingDp,
    )

    is PluginUiNode.Row -> UiRowNode(
        children = children.map { it.toApiUiNode() },
        spacingDp = spacingDp,
    )

    is PluginUiNode.Card -> {
        val body = UiColumnNode(
            children = children.map { it.toApiUiNode() },
            spacingDp = 8,
        )
        if (title.isNotEmpty()) {
            UiCardNode(
                child = UiColumnNode(
                    children = listOf(
                        UiTextNode(title, style = UiTextStyle.Section, bold = true),
                        body,
                    ),
                    spacingDp = 8,
                ),
            )
        } else {
            UiCardNode(child = body)
        }
    }

    is PluginUiNode.Text -> UiTextNode(
        text = value,
        style = when (style.lowercase()) {
            "display" -> UiTextStyle.Display
            "title" -> UiTextStyle.Title
            "section" -> UiTextStyle.Section
            "caption" -> UiTextStyle.Caption
            else -> UiTextStyle.Body
        },
        secondary = style.equals("secondary", ignoreCase = true),
    )

    is PluginUiNode.Button -> UiButtonNode(
        label = label,
        actionId = id,
        style = if (primary) UiButtonStyle.Filled else UiButtonStyle.Tonal,
        enabled = enabled,
    )

    is PluginUiNode.ListItem -> UiListItemNode(
        title = title,
        subtitle = subtitle,
        trailing = trailing,
        actionId = id,
    )

    is PluginUiNode.Field -> if (multiline) {
        UiDebouncedFieldNode(
            label = label,
            value = value,
            actionId = id,
            hint = placeholder,
            debounceMs = 0,
            multiline = true,
        )
    } else {
        UiFieldNode(
            label = label,
            value = value,
            actionId = id,
            hint = placeholder,
        )
    }

    is PluginUiNode.Switch -> UiSwitchNode(
        label = label,
        checked = checked,
        actionId = id,
        enabled = enabled,
    )

    is PluginUiNode.KeyValue -> UiKeyValueNode(
        label = label,
        value = value,
    )

    is PluginUiNode.Progress -> UiProgressNode(
        value = value ?: 0f,
        label = label,
    )

    is PluginUiNode.Badge -> UiBadgeNode(
        text = label,
        tone = when (tone.lowercase()) {
            "accent" -> UiBadgeTone.Accent
            "warning" -> UiBadgeTone.Warning
            else -> UiBadgeTone.Neutral
        },
    )

    PluginUiNode.Divider -> UiDividerNode()

    is PluginUiNode.Spacer -> UiSpacerNode(heightDp = heightDp)

    is PluginUiNode.Loading -> UiLoadingNode(text = label)

    is PluginUiNode.Empty -> UiEmptyNode(title = title, subtitle = message)
}

@Composable
private fun PluginCountdown(
    node: UiCountdownNode,
    onAction: (String, String?) -> Unit,
    modifier: Modifier,
) {
    val currentOnAutoAction by rememberUpdatedState(LocalUiAutoAction.current ?: onAction)
    val tracker = remember { CountdownDueTracker() }
    var nowMs by remember(node.endsAtMs, node.pausedRemainingMs) {
        mutableLongStateOf(Clock.System.now().toEpochMilliseconds())
    }

    LaunchedEffect(node.endsAtMs, node.pausedRemainingMs, node.countUp, node.dueActionId, node.durationMs) {
        if (node.pausedRemainingMs != null) return@LaunchedEffect
        while (true) {
            val currentNow = Clock.System.now().toEpochMilliseconds()
            nowMs = currentNow
            val remaining = (node.endsAtMs - currentNow).coerceAtLeast(0L)
            if (tracker.shouldFire(node.endsAtMs, remaining, paused = false, node.dueActionId)) {
                currentOnAutoAction(node.dueActionId, null)
            }
            val openEndedCountUp = node.countUp && node.durationMs <= 0L
            if (remaining <= 0L && !openEndedCountUp) break
            delay(250L)
        }
    }

    val (displayMs, fraction) = computeCountdownMs(
        endsAtMs = node.endsAtMs,
        durationMs = node.durationMs,
        pausedRemainingMs = node.pausedRemainingMs,
        nowMs = nowMs,
        countUp = node.countUp,
    )

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (node.label.isNotEmpty()) {
            Text(
                text = node.label,
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted,
            )
        }
        Text(
            text = formatCountdown(displayMs),
            style = DzhzTheme.type.large.copy(fontFeatureSettings = "tnum"),
            color = DzhzTheme.colors.ink,
            fontWeight = FontWeight.SemiBold,
            textAlign = LocalUiTextAlign.current.toTextAlign(),
        )
        if (node.showProgress) {
            ProgressLine(fraction, Modifier.fillMaxWidth(), height = 6.dp)
        }
    }
}

@Composable
private fun PluginField(
    node: UiFieldNode,
    onAction: (String, String?) -> Unit,
    modifier: Modifier,
) {
    val renderRevision = LocalPluginUiRenderRevision.current
    var fieldValue by remember(node.actionId) { mutableStateOf(TextFieldValue(node.value)) }
    var lastDispatch by remember(node.actionId) { mutableStateOf<FieldDispatchSnapshot?>(null) }
    LaunchedEffect(node.value, fieldValue.composition == null, renderRevision, lastDispatch) {
        if (fieldValue.text == node.value) {
            lastDispatch = null
            return@LaunchedEffect
        }
        if (shouldReconcileFieldValue(fieldValue, node.value, renderRevision, lastDispatch)) {
            fieldValue = fieldValue.withIncomingText(node.value)
            lastDispatch = null
        }
    }

    val useHintAsPlaceholder = node.label.isEmpty() && node.hint.isNotEmpty()
    Column(modifier.fillMaxWidth()) {
        TextField(
            value = fieldValue,
            onValueChange = { next ->
                val textChanged = next.text != fieldValue.text
                fieldValue = next
                if (textChanged) {
                    lastDispatch = FieldDispatchSnapshot(renderRevision, node.value)
                    onAction(node.actionId, next.text)
                }
            },
            label = if (useHintAsPlaceholder) node.hint else node.label,
            useLabelAsPlaceholder = useHintAsPlaceholder,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        if (node.label.isNotEmpty() && node.hint.isNotEmpty()) {
            Text(
                text = node.hint,
                modifier = Modifier.padding(start = 18.dp, top = 4.dp),
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted,
            )
        }
    }
}

@Composable
private fun PluginDebouncedField(
    node: UiDebouncedFieldNode,
    onAction: (String, String?) -> Unit,
    modifier: Modifier,
) {
    val renderRevision = LocalPluginUiRenderRevision.current
    val currentRenderRevision by rememberUpdatedState(renderRevision)
    val currentAuthoritativeValue by rememberUpdatedState(node.value)
    val currentOnAction by rememberUpdatedState(onAction)
    var fieldValue by remember(node.actionId) { mutableStateOf(TextFieldValue(node.value)) }
    var latestUserText by remember(node.actionId) { mutableStateOf<String?>(null) }
    var lastDispatch by remember(node.actionId) { mutableStateOf<FieldDispatchSnapshot?>(null) }
    var emitToken by remember(node.actionId) { mutableIntStateOf(0) }

    LaunchedEffect(node.value, fieldValue.composition == null, renderRevision, lastDispatch, latestUserText == null) {
        if (fieldValue.text == node.value && latestUserText == null) {
            lastDispatch = null
            return@LaunchedEffect
        }
        if (shouldReconcileFieldValue(
                current = fieldValue,
                incoming = node.value,
                renderRevision = renderRevision,
                dispatch = lastDispatch,
                pendingDebounce = latestUserText != null,
            )
        ) {
            fieldValue = fieldValue.withIncomingText(node.value)
            lastDispatch = null
        }
    }

    LaunchedEffect(emitToken, node.actionId, node.debounceMs) {
        val pending = latestUserText ?: return@LaunchedEffect
        val waitMs = node.debounceMs.coerceIn(0, 5_000).toLong()
        if (waitMs > 0L) delay(waitMs)
        if (latestUserText == pending) {
            latestUserText = null
            lastDispatch = FieldDispatchSnapshot(currentRenderRevision, currentAuthoritativeValue)
            currentOnAction(node.actionId, pending)
        }
    }

    val onSubmit = {
        if (node.submitActionId.isNotEmpty()) {
            val pending = latestUserText
            latestUserText = null
            lastDispatch = FieldDispatchSnapshot(currentRenderRevision, currentAuthoritativeValue)
            flushAndSubmitDebouncedField(node, pending, fieldValue.text, currentOnAction)
        }
    }

    PluginDebouncedFieldInput(
        node = node,
        fieldValue = fieldValue,
        onValueChange = { next ->
            val textChanged = next.text != fieldValue.text
            fieldValue = next
            if (textChanged) {
                latestUserText = next.text
                emitToken++
            }
        },
        onSubmit = onSubmit,
        modifier = modifier,
    )
}

private fun flushAndSubmitDebouncedField(
    node: UiDebouncedFieldNode,
    pending: String?,
    currentText: String,
    onAction: (String, String?) -> Unit,
) {
    if (pending != null && node.actionId != node.submitActionId) {
        onAction(node.actionId, pending)
    }
    onAction(node.submitActionId, currentText)
}

private fun debouncedFieldImeAction(node: UiDebouncedFieldNode): ImeAction = when {
    node.multiline -> ImeAction.Default
    node.submitActionId.isNotEmpty() -> ImeAction.Done
    else -> ImeAction.Default
}

private fun debouncedFieldKeyboardActions(onSubmit: () -> Unit): KeyboardActions = KeyboardActions(
    onDone = { onSubmit() },
    onSend = { onSubmit() },
    onGo = { onSubmit() },
    onSearch = { onSubmit() },
)

@Composable
private fun PluginDebouncedFieldInput(
    node: UiDebouncedFieldNode,
    fieldValue: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier,
) {
    val useHintAsPlaceholder = node.label.isEmpty() && node.hint.isNotEmpty()
    val imeAction = debouncedFieldImeAction(node)
    val keyboardType = if (node.secret) KeyboardType.Password else KeyboardType.Text

    Column(modifier.fillMaxWidth()) {
        TextField(
            value = fieldValue,
            onValueChange = onValueChange,
            label = if (useHintAsPlaceholder) node.hint else node.label,
            useLabelAsPlaceholder = useHintAsPlaceholder,
            modifier = Modifier.fillMaxWidth(),
            singleLine = !node.multiline,
            minLines = if (node.multiline) 3 else 1,
            maxLines = if (node.multiline) 6 else 1,
            visualTransformation = if (node.secret) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
            keyboardActions = debouncedFieldKeyboardActions(onSubmit),
        )
        PluginFieldHint(label = node.label, hint = node.hint)
    }
}

@Composable
private fun PluginFieldHint(label: String, hint: String) {
    if (label.isNotEmpty() && hint.isNotEmpty()) {
        Text(
            text = hint,
            modifier = Modifier.padding(start = 18.dp, top = 4.dp),
            style = DzhzTheme.type.note,
            color = DzhzTheme.colors.muted,
        )
    }
}

private fun TextFieldValue.withIncomingText(incoming: String): TextFieldValue = TextFieldValue(
    text = incoming,
    selection = TextRange(
        start = selection.start.coerceIn(0, incoming.length),
        end = selection.end.coerceIn(0, incoming.length),
    ),
)

@Composable
private fun PluginCollapsible(
    node: UiCollapsibleNode,
    onAction: (String, String?) -> Unit,
    modifier: Modifier,
) {
    var expanded by rememberSaveable { mutableStateOf(node.expandedByDefault) }
    Column(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(ContinuousRoundedShape(Corners.Block))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = appSinkFeedback(sink = false),
                    onClick = { expanded = !expanded },
                )
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = node.title,
                    style = DzhzTheme.type.body,
                    color = DzhzTheme.colors.ink,
                    fontWeight = FontWeight.Medium,
                )
                if (node.summary.isNotEmpty()) {
                    Text(
                        text = node.summary,
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted,
                    )
                }
            }
            Icon(
                imageVector = if (expanded) Icons.Default.ExpandMore else Icons.Default.ChevronRight,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = DzhzTheme.colors.muted,
            )
        }
        if (expanded) {
            Box(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                PluginUiTree(node.child, onAction)
            }
        }
    }
}

@Composable
private fun PluginConfirmAction(
    node: UiConfirmActionNode,
    onAction: (String, String?) -> Unit,
    modifier: Modifier,
) {
    var open by remember { mutableStateOf(false) }
    val interceptedOnAction: (String, String?) -> Unit = { id, value ->
        if (node.actionId.isEmpty() || id == node.actionId) {
            open = true
        } else {
            onAction(id, value)
        }
    }
    val childInteractive = hasAction(node.child)
    val wrapperModifier = if (childInteractive) {
        modifier
    } else {
        modifier
            .clip(ContinuousRoundedShape(Corners.Block))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = appSinkFeedback(sink = false),
                onClick = { open = true },
            )
    }

    Box(wrapperModifier) {
        PluginUiTree(node.child, interceptedOnAction)
    }

    RoundDialog(
        show = open,
        title = node.title,
        summary = node.message.ifEmpty { null },
        onDismissRequest = { open = false },
    ) {
        DialogButtons(
            confirm = node.confirmLabel.ifBlank { CoreStrings.current.pluginConfirmAction },
            onConfirm = {
                open = false
                onAction(node.actionId, null)
            },
            cancel = CommonStrings.current.cancel,
            onCancel = { open = false },
            danger = node.destructive,
        )
    }
}

private data class SanitizedSliderSpec(
    val low: Float,
    val high: Float,
    val step: Float,
    val stepCount: Int,
)

private fun sanitizeFinite(value: Float, fallback: Float): Float =
    if (value.isFinite()) value else fallback

private fun sanitizeSliderStep(step: Float): Float =
    if (step.isFinite() && step > 0f) step else 0f

private fun rawSliderIntervalsOrNull(range: Float, step: Float): Float? {
    if (step <= 0f || range <= 0f) return null
    val raw = range / step
    return raw.takeIf { it.isFinite() && it <= 100f }
}

private fun isAlignedSliderIntervalCount(intervals: Int, step: Float, range: Float): Boolean =
    intervals in 2..100 && abs(intervals * step - range) <= 1e-4f * range

private fun computeSliderStepCount(range: Float, step: Float): Int {
    val intervals = rawSliderIntervalsOrNull(range, step)?.roundToInt() ?: return 0
    return if (isAlignedSliderIntervalCount(intervals, step, range)) intervals - 1 else 0
}

private fun sanitizeSliderSpec(min: Float, max: Float, step: Float): SanitizedSliderSpec {
    val safeMin = sanitizeFinite(min, 0f)
    val safeMax = sanitizeFinite(max, 1f)
    val safeStep = sanitizeSliderStep(step)
    val low = minOf(safeMin, safeMax)
    val high = maxOf(safeMin, safeMax)
    val stepCount = computeSliderStepCount(high - low, safeStep)
    return SanitizedSliderSpec(low, high, safeStep, stepCount)
}

internal fun shouldSyncSliderExternal(dragging: Boolean, enabled: Boolean): Boolean =
    !dragging || !enabled

@Composable
private fun PluginSlider(
    node: UiSliderNode,
    onAction: (String, String?) -> Unit,
    modifier: Modifier,
) {
    val spec = sanitizeSliderSpec(node.min, node.max, node.step)
    val external = snapSliderValue(node.value, spec.low, spec.high, spec.step)
    var localValue by remember(spec.low, spec.high, spec.step) { mutableFloatStateOf(external) }
    var dragging by remember(node.min, node.max, node.step, node.enabled) { mutableStateOf(false) }

    LaunchedEffect(external, dragging, node.enabled) {
        if (shouldSyncSliderExternal(dragging, node.enabled)) localValue = external
    }

    val previewText = formatSliderValue(localValue, spec.step) + node.unit
    val interactive = node.enabled && spec.high > spec.low

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = node.label,
                modifier = Modifier.weight(1f),
                style = DzhzTheme.type.body,
                color = DzhzTheme.colors.ink,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = previewText,
                style = DzhzTheme.type.small.copy(fontFeatureSettings = "tnum"),
                color = if (interactive) DzhzTheme.colors.accent else DzhzTheme.colors.muted,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
        AppSlider(
            value = localValue,
            onValueChange = { raw ->
                dragging = true
                localValue = snapSliderValue(raw, spec.low, spec.high, spec.step)
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = interactive,
            valueRange = if (spec.high > spec.low) spec.low..spec.high else spec.low..(spec.low + 1f),
            steps = spec.stepCount,
            onValueChangeFinished = {
                dragging = false
                val snapped = snapSliderValue(localValue, spec.low, spec.high, spec.step)
                localValue = snapped
                if (node.actionId.isNotEmpty()) {
                    onAction(node.actionId, snapped.toString())
                }
            },
        )
    }
}

private const val SLIDER_FORMAT_MAX_LONG_MAGNITUDE = 9e18

internal fun formatSliderValue(value: Float, step: Float): String {
    val valueD = value.toDouble()
    if (!valueD.isFinite()) return value.toString()
    val normalized = if (valueD == 0.0) 0.0 else valueD
    val stepD = if (step.isFinite() && step > 0f) step.toDouble() else 0.0
    if (isIntegerSliderFormat(normalized)) {
        return formatWholeSliderValue(normalized, value)
    }
    val decimals = sliderPreviewDecimals(normalized, stepD) ?: return value.toString()
    return formatFixedSliderValue(normalized, decimals, value)
}

private fun isIntegerSliderFormat(value: Double): Boolean = value == round(value)

private fun formatWholeSliderValue(value: Double, raw: Float): String {
    val rounded = round(value)
    if (abs(rounded) >= SLIDER_FORMAT_MAX_LONG_MAGNITUDE) return raw.toString()
    return rounded.toLong().toString()
}

private fun sliderPreviewDecimals(value: Double, step: Double): Int? {
    val fractional = abs(value - round(value))
    val reference = if (step > 0.0) minOf(step, fractional) else abs(value)
    if (reference < 5e-7) return null
    val minScaled = if (step > 0.0) 1.0 else 10.0
    var decimals = 2
    var scale = 100.0
    while (decimals < 6 && reference * scale < minScaled) {
        decimals++
        scale *= 10.0
    }
    while (step > 0.0 && decimals < 6 && (!isNearlyWhole(step * scale) || !isNearlyWhole(value * scale))) {
        decimals++
        scale *= 10.0
    }
    return decimals
}

private fun isNearlyWhole(scaled: Double): Boolean =
    abs(scaled - round(scaled)) <= maxOf(1e-4, abs(scaled) * 1e-6)

private fun formatFixedSliderValue(value: Double, decimals: Int, raw: Float): String {
    var scale = 1L
    repeat(decimals) { scale *= 10L }
    val scaledDouble = round(value * scale.toDouble())
    if (abs(scaledDouble) >= SLIDER_FORMAT_MAX_LONG_MAGNITUDE) return raw.toString()
    val scaled = scaledDouble.toLong()
    val sign = if (scaled < 0L) "-" else ""
    val absScaled = abs(scaled)
    val intPart = absScaled / scale
    val frac = (absScaled % scale).toString().padStart(decimals, '0').trimEnd('0')
    return if (frac.isEmpty()) "$sign$intPart" else "$sign$intPart.$frac"
}

private fun hasAction(node: UiNode): Boolean = when (node) {
    is UiButtonNode -> node.actionId.isNotEmpty()
    is UiCardNode -> node.actionId.isNotEmpty() || hasAction(node.child)
    is UiListItemNode -> node.actionId.isNotEmpty()
    is UiIconButtonNode -> node.actionId.isNotEmpty()
    is UiTextNode -> node.actionId.isNotEmpty()
    is UiRichTextNode -> node.spans.any { it.actionId.isNotEmpty() }
    is UiSwitchNode -> node.actionId.isNotEmpty()
    is UiSelectNode -> node.actionId.isNotEmpty()
    is UiFieldNode -> node.actionId.isNotEmpty()
    is UiDebouncedFieldNode -> node.actionId.isNotEmpty() || node.submitActionId.isNotEmpty()
    is UiSliderNode -> node.actionId.isNotEmpty()
    is UiConfirmActionNode -> true
    is UiCollapsibleNode -> true
    is UiFillWidthNode -> hasAction(node.child)
    is UiWeightNode -> hasAction(node.child)
    is UiKeyedNode -> hasAction(node.child)
    is UiColumnNode -> node.children.any(::hasAction)
    is UiRowNode -> node.children.any(::hasAction)
    is UiGridNode -> node.children.any(::hasAction)
    is UiScrollRowNode -> node.children.any(::hasAction)
    is UiFlowRowNode -> node.children.any(::hasAction)
    is UiCountdownNode,
    is UiKeyValueNode,
    is UiProgressNode,
    is UiBadgeNode,
    is UiImageNode,
    is UiIconNode,
    is UiDividerNode,
    is UiSpacerNode,
    is UiLoadingNode,
    is UiEmptyNode,
    -> false
}

/** 名字不在白名单里时画的占位图标（灰色），不是错误也不报警。 */
private val PluginIconFallback: ImageVector = Icons.Outlined.Extension

/** Column 的水平对齐。 */
private fun UiAlign.toHorizontalAlignment(): Alignment.Horizontal = when (this) {
    UiAlign.Start -> Alignment.Start
    UiAlign.Center -> Alignment.CenterHorizontally
    UiAlign.End -> Alignment.End
}

/**
 * 当前容器给文字用的水平对齐：Column 传 [com.xjtu.toolbox.plugin.api.UiColumnNode.alignment]，
 * Row 传 [com.xjtu.toolbox.plugin.api.UiRowNode.horizontal]。
 *
 * 文本节点自己填满宽度时，靠修改器对齐是没用的（Compose 的 Text 默认左起排），
 * 所以把对齐透传给它，`UiColumnNode(alignment = End)` 里的长文本才真的靠右。
 * 卡片、网格、横滑行、流式换行这些容器内部按 Start 排，进去重置成 Start。
 */
private val LocalUiTextAlign = compositionLocalOf { UiAlign.Start }

private fun UiAlign.toTextAlign(): TextAlign = when (this) {
    UiAlign.Start -> TextAlign.Start
    UiAlign.Center -> TextAlign.Center
    UiAlign.End -> TextAlign.End
}

/** Row 的垂直对齐：Start 是顶部，End 是底部。 */
private fun UiAlign.toVerticalAlignment(): Alignment.Vertical = when (this) {
    UiAlign.Start -> Alignment.Top
    UiAlign.Center -> Alignment.CenterVertically
    UiAlign.End -> Alignment.Bottom
}

/**
 * 流式换行布局：一行放不下就换行，每行按最高的那个定行高。
 *
 * 没用 Compose 的 `FlowRow`（还是实验 API），自己算一个，行为可预期：
 * 子节点按自身宽度排，超宽就换行，行内左对齐。
 */
@Composable
private fun FlowRowLayout(
    spacing: Dp,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        val gap = spacing.roundToPx()
        val maxWidth = if (constraints.maxWidth == Int.MAX_VALUE) 0 else constraints.maxWidth
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }

        val rows = mutableListOf<MutableList<Placeable>>()
        var current = mutableListOf<Placeable>()
        var lineWidth = 0
        placeables.forEach { placeable ->
            val extra = if (current.isEmpty()) placeable.width else placeable.width + gap
            if (current.isNotEmpty() && maxWidth > 0 && lineWidth + extra > maxWidth) {
                rows += current
                current = mutableListOf()
                lineWidth = 0
            }
            current += placeable
            lineWidth += if (current.size == 1) placeable.width else placeable.width + gap
        }
        if (current.isNotEmpty()) rows += current

        val rowHeights = rows.map { row -> row.maxOfOrNull { it.height } ?: 0 }
        val height = rowHeights.sum() + gap * (rows.size - 1).coerceAtLeast(0)
        val width = if (maxWidth > 0) maxWidth else rowHeights.maxOrNull() ?: 0

        layout(width, height) {
            var y = 0
            rows.forEachIndexed { index, row ->
                var x = 0
                row.forEach { placeable ->
                    placeable.place(x, y)
                    x += placeable.width + gap
                }
                y += rowHeights[index] + gap
            }
        }
    }
}

/** 按插件给的颜色枚举/ARGB 解析出实际颜色；都没给就跟主题走。 */
@Composable
private fun resolveTextColor(
    color: UiTextColor?,
    argb: Int?,
    secondary: Boolean,
    fallbackPrimary: Boolean = false,
): Color {
    if (argb != null) return Color(argb)
    if (color == null && fallbackPrimary) return DzhzTheme.colors.accent
    return when (color) {
        UiTextColor.Default -> DzhzTheme.colors.ink
        UiTextColor.Secondary -> DzhzTheme.colors.muted
        UiTextColor.Primary -> DzhzTheme.colors.accent
        UiTextColor.Success -> SemanticColors.current.success.foreground
        UiTextColor.Warning -> SemanticColors.current.warning.foreground
        UiTextColor.Error -> DzhzTheme.colors.danger
        null -> if (secondary) {
            DzhzTheme.colors.muted
        } else {
            DzhzTheme.colors.ink
        }
    }
}

private fun textDecorationOf(underline: Boolean, strikeThrough: Boolean): TextDecoration? = when {
    underline && strikeThrough -> TextDecoration.combine(
        listOf(TextDecoration.Underline, TextDecoration.LineThrough),
    )
    underline -> TextDecoration.Underline
    strikeThrough -> TextDecoration.LineThrough
    else -> null
}

@Composable
private fun UiTextStyle.toTextStyle(): TextStyle = when (this) {
    UiTextStyle.Display -> DzhzTheme.type.large
    UiTextStyle.Title -> DzhzTheme.type.large
    UiTextStyle.Section -> DzhzTheme.type.title
    UiTextStyle.Body -> DzhzTheme.type.small
    UiTextStyle.Caption -> DzhzTheme.type.note
}

/** 插件给的网络图：没来时是一块呼吸的底色，没拿到是一颗断图标。 */
@Composable
private fun PluginImage(url: String, modifier: Modifier) {
    var state by remember(url) { mutableStateOf(PictureState.Loading) }
    PictureBox(state, modifier) {
        AsyncImage(
            model = url,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
            onState = {
                state = when (it) {
                    is AsyncImagePainter.State.Success -> PictureState.Ready
                    is AsyncImagePainter.State.Error -> PictureState.Failed
                    else -> PictureState.Loading
                }
            },
        )
    }
}
