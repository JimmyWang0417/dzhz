package com.xjtu.toolbox.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 标题式的页面标签：一排文字，选中的用正文色加粗，其余用次要色。没有轨道也没有底，
 * 放在顶栏里当标题用（`CouiPageTopAppBar` 的 `titleTabs`）：顶栏只有一行，标签居中，
 * 和返回键与按钮同一行。放不下时可横向滑。
 *
 * [reselectable]：再点已选中的那一格也回调（日程「第 N 周」再点弹选周）。
 * [anchored] 画在每一格自己的框里，给挂在这一格下面的菜单当锚点。
 */
@Composable
fun TitleTabs(
    tabs: List<String>,
    selectedTabIndex: Int,
    onTabSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    reselectable: Boolean = false,
    anchored: @Composable BoxScope.(Int) -> Unit = {},
) {
    Row(
        modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(TitleTabGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEachIndexed { index, label ->
            val selected = index == selectedTabIndex
            val color by animateColorAsState(
                if (selected) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                tween(180),
                label = "titleTab",
            )
            Box(
                Modifier
                    .clickable(interactionSource = null, indication = null, role = Role.Tab) {
                        if (!selected || reselectable) onTabSelected(index)
                    }
                    .padding(vertical = 10.dp),
            ) {
                Text(
                    label,
                    fontSize = 20.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    color = color,
                    maxLines = 1,
                )
                anchored(index)
            }
        }
    }
}

private val TitleTabGap = 24.dp
