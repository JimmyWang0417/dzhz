package com.xjtu.toolbox.home

import androidx.compose.ui.layout.layout
import androidx.compose.ui.Modifier
import io.github.dzhz.ui.feedback.RefreshState
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.components.JiaoxiaoxiAvatar
import io.github.dzhz.ui.board.BoardTopBar
import io.github.dzhz.ui.glass.GlassPageBackdrop
import kotlinx.coroutines.launch

/** 首页的折叠顶栏，两种布局共用一份：停在顶部是问好，滑下去换成「交小西」头像，右上角是宿主给的按钮。 */
@Composable
internal fun HomeBar(
    host: HomeHost,
    refresh: RefreshState?,
    head: HomeHeadState,
    scroll: ScrollState,
    page: GlassPageBackdrop?,
    topInset: Dp,
    actions: (@Composable () -> Unit)?,
    searchContent: (@Composable () -> Unit)?,
    searching: Boolean,
    editing: Boolean = false,
    onSaveEdit: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    BoardTopBar(
        progress = rememberCollapseProgress(scroll),
        topInset = topInset,
        pageBackdrop = page,
        onTapCollapsed = { scope.launch { scroll.animateScrollTo(0) } },
        actions = actions,
        searchContent = searchContent,
        searching = searching,
        editing = editing,
        // 原地打开「主页设置」面板：编辑态不关，手上的草稿原样留着
        onHomeSettings = { host.onOpenHomeSettings() },
        onSaveEdit = onSaveEdit,
        greeting = if (HomeCard.GREETING in host.honoredCards) { { HomeGreeting(host, head, Modifier.noWiderThan { head.greetingWidth }, touchable = false, lineEnd = GREETING_END - 20.dp) } } else null,
        avatar = { JiaoxiaoxiAvatar(it) },
        refresh = refresh,
    )
}

/** 小字那一排右边给搜索、消息两颗圆钮让出的宽度（从屏幕边算）。 */
internal val GREETING_END = 118.dp

/** 最多 [width] 像素宽；还没量到（0）时不限。 */
private fun Modifier.noWiderThan(width: () -> Int) = layout { measurable, constraints ->
    val limit = width()
    val placeable = measurable.measure(if (limit in 1..<constraints.maxWidth) constraints.copy(minWidth = 0, maxWidth = limit) else constraints)
    layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
}
