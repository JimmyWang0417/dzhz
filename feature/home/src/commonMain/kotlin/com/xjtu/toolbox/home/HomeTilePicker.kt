package com.xjtu.toolbox.home

import com.xjtu.toolbox.ui.input.appSinkFeedback
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.xjtu.toolbox.ui.components.AppCardColor
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val PICKER_COLUMNS = 3
private val PickerShape = RoundedCornerShape(22.dp)

/**
 * 往一个组里放功能：三列的图标格，按分类分段（已经放过的**也列**，允许再放一块）。
 * 从「+」那一角弹出来：贴着按钮右缘，下面放不下就翻到上面。
 */
@Composable
internal fun TilePickerPanel(
    expanded: Boolean,
    candidates: List<AppService>,
    onDismiss: () -> Unit,
    onPick: (AppService) -> Unit,
) {
    val state = remember { MutableTransitionState(false) }
    state.targetState = expanded
    if (!state.currentState && !state.targetState) return
    val density = LocalDensity.current
    var above by remember { mutableStateOf(false) }
    val gap = with(density) { 6.dp.roundToPx() }
    val margin = with(density) { 12.dp.roundToPx() }
    val position = remember(gap, margin) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset {
                val x = (anchorBounds.right - popupContentSize.width)
                    .coerceIn(margin, (windowSize.width - popupContentSize.width - margin).coerceAtLeast(margin))
                val below = anchorBounds.bottom + gap
                val fitsBelow = below + popupContentSize.height <= windowSize.height - margin
                val up = anchorBounds.top - gap - popupContentSize.height
                above = !fitsBelow && up >= margin
                val y = if (above) up else below.coerceAtMost((windowSize.height - popupContentSize.height - margin).coerceAtLeast(margin))
                return IntOffset(x, y)
            }
        }
    }
    Popup(popupPositionProvider = position, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        val origin = TransformOrigin(0.9f, if (above) 1f else 0f)
        AnimatedVisibility(
            visibleState = state,
            // 从按钮那一角长出来，带一点回弹，很快到位；收的时候更快，不拖
            enter = scaleIn(spring(dampingRatio = 0.78f, stiffness = 620f), initialScale = 0.72f, transformOrigin = origin) +
                fadeIn(tween(90)),
            exit = scaleOut(tween(120), targetScale = 0.86f, transformOrigin = origin) + fadeOut(tween(100)),
        ) {
            // 四周留出投影的地方，不然被弹窗边界裁掉
            Box(Modifier.padding(10.dp)) {
                Column(
                    Modifier
                        .width(312.dp)
                        .shadow(18.dp, PickerShape, clip = false)
                        .clip(PickerShape)
                        .background(AppCardColor)
                        .border(0.6.dp, MiuixTheme.colorScheme.outline.copy(alpha = 0.14f), PickerShape)
                        .heightIn(max = 430.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                ) {
                    if (candidates.isEmpty()) {
                        Text(
                            "这一端没有可添加的功能",
                            fontSize = 13.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                    // 内置功能按分类分段；插件页一个插件一段，小标题就是插件名（副标题）
                    pickerSections(candidates).forEachIndexed { index, (title, services) ->
                        Text(
                            title,
                            fontSize = 12.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = if (index == 0) 2.dp else 12.dp, bottom = 4.dp),
                        )
                        services.chunked(PICKER_COLUMNS).forEach { row ->
                            Row(Modifier.fillMaxWidth()) {
                                row.forEach { service -> PickerCell(service, Modifier.weight(1f)) { onPick(service) } }
                                repeat(PICKER_COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 按出现顺序分段：内置功能按分类，插件页按插件名。 */
internal fun pickerSections(candidates: List<AppService>): List<Pair<String, List<AppService>>> {
    val sections = LinkedHashMap<String, MutableList<AppService>>()
    candidates.forEach { service ->
        val title = if (service.pluginPage) service.subtitle else service.category.title
        sections.getOrPut(title) { mutableListOf() } += service
    }
    return sections.map { it.key to it.value }
}

@Composable
private fun PickerCell(service: AppService, modifier: Modifier, onClick: () -> Unit) {
    val tint = serviceTint(service)
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(remember { MutableInteractionSource() }, appSinkFeedback(), onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(42.dp).background(tint.copy(alpha = 0.14f), RoundedCornerShape(13.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(HomeIcons.of(service.route, service.iconName), contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(
            service.title,
            fontSize = 12.sp,
            color = MiuixTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}
