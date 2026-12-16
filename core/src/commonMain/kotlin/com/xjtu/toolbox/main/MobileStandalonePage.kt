package com.xjtu.toolbox.main

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.xjtu.toolbox.ui.components.AppPageScaffold
import com.xjtu.toolbox.ui.components.BackButton
import com.xjtu.toolbox.ui.glass.*

/**
 * 压栈页的骨架：玻璃顶栏 + 内容区（玻璃风格铺到顶栏下，顶部留白交给页面自己放进列表）。
 * 内容区已垫过的 inset 标成已消费，页面里再按导航条留白不会重复。
 */
@Composable
fun MobileStandalonePage(
    topBar: @Composable (glass: LayerBackdrop?) -> Unit,
    content: @Composable (topPadding: Dp, bottomPadding: Dp) -> Unit,
) {
    val glass = rememberPageGlass()
    AppPageScaffold(topBar = { topBar(glass) }) { padding ->
        val glassTop = padding.glassTop(glass)
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding.withoutTop(glass))
                .consumeWindowInsets(padding)
                .glassSource(glass),
        ) {
            CompositionLocalProvider(LocalTabBottomPadding provides 0.dp) {
                content(glassTop, padding.calculateBottomPadding())
            }
        }
    }
}

@Composable
fun StandaloneAgent(
    title: String,
    navIcon: (@Composable () -> Unit)?,
    actions: (@Composable RowScope.() -> Unit)?,
    scrollBehavior: CouiTopBarScrollBehavior,
    onBack: () -> Unit,
    inHoverPanel: Boolean = false,
    content: @Composable (Dp) -> Unit,
) {
    MobileStandalonePage(
        topBar = { glass ->
            CouiPageTopAppBar(
                title = title,
                pinned = title.isBlank(),
                color = glassBarColor(glass),
                scrollBehavior = scrollBehavior,
                pageBackdrop = couiPageBackdropFor(glass),
                navigationIcon = {
                    val customNav = navIcon
                    if (!inHoverPanel || customNav != null) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (!inHoverPanel) BackButton(onBack)
                            customNav?.invoke()
                        }
                    }
                },
                actions = { actions?.invoke(this) },
            )
        },
    ) { topPadding, _ -> content(topPadding) }
}

@Composable
fun StandaloneSchedule(
    actions: (@Composable RowScope.() -> Unit)?,
    bottomContent: (@Composable () -> Unit)?,
    scrollBehavior: CouiTopBarScrollBehavior,
    onBack: () -> Unit,
    content: @Composable (Dp) -> Unit,
) {
    MobileStandalonePage(
        topBar = { glass ->
            CouiPageTopAppBar(
                title = "日程",
                largeTitle = "日程",
                color = glassBarColor(glass),
                scrollBehavior = scrollBehavior,
                pageBackdrop = couiPageBackdropFor(glass),
                navigationIcon = { BackButton(onBack) },
                actions = { actions?.invoke(this) },
                bottomContent = {
                    // 分段条和顶栏是一整块玻璃
                    CompositionLocalProvider(com.xjtu.toolbox.ui.glass.LocalOnGlassBar provides (glass != null)) {
                        bottomContent?.invoke()
                    }
                },
            )
        },
    ) { topPadding, _ -> content(topPadding) }
}
