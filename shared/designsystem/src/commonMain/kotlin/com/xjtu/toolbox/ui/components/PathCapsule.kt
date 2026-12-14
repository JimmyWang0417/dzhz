package com.xjtu.toolbox.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Home
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 层级路径：整条路径一个浅底胶囊，段与段之间一个细箭头；上级是灰字、点了跳回那一级，
 * 当前所在那一级是白底凸起的一段。路径太长时中间折成「…」，点「…」展开全路径。
 *
 * 第 0 段是根，画成一个小房子（文字作无障碍说明）。学辅的文件夹、全文库的分类树共用。
 *
 * @param onJump 点了第几段（当前那段点不了）。
 */
@Composable
fun PathCapsule(
    segments: List<String>,
    onJump: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** 超过这么多段就把中间折起来（根和最后两段总在）。 */
    collapseAbove: Int = 4,
) {
    if (segments.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    // 走到别的层级就重新折起来
    LaunchedEffect(segments.size) { expanded = false }
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val last = segments.lastIndex
    val shown: List<Int?> = if (expanded || segments.size <= collapseAbove) segments.indices.toList()
    else listOf(0, null) + listOf(last - 1, last)
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(MiuixTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f))
            .animateContentSize()
            .horizontalScroll(rememberScrollState())
            .padding(3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        shown.forEachIndexed { n, i ->
            if (n > 0) Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = muted.copy(alpha = 0.6f),
                modifier = Modifier.size(14.dp),
            )
            when {
                i == null -> Segment("…", current = false, onClick = { expanded = true })
                i == 0 && i != last -> Box(
                    Modifier.clip(RoundedCornerShape(50)).clickable(onClickLabel = segments[0]) { onJump(0) }
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                ) { Icon(Icons.Default.Home, contentDescription = segments[0], tint = muted, modifier = Modifier.size(15.dp)) }
                else -> Segment(segments[i], current = i == last, onClick = { onJump(i) })
            }
        }
    }
}

@Composable
private fun Segment(text: String, current: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Text(
        text,
        style = MiuixTheme.textStyles.footnote1,
        fontWeight = if (current) FontWeight.Medium else FontWeight.Normal,
        color = if (current) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.onSurfaceVariantSummary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = (
            if (current) Modifier.shadow(1.dp, shape).clip(shape).background(AppCardColor)
            else Modifier.clip(shape).clickable(onClick = onClick)
            ).padding(horizontal = 10.dp, vertical = 5.dp),
    )
}
