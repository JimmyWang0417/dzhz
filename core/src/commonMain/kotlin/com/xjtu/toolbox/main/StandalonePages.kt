package com.xjtu.toolbox.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.xjtu.toolbox.agent.LocalAgentPanel
import com.xjtu.toolbox.ui.components.AppPageScaffold
import com.xjtu.toolbox.ui.components.BackButton
import com.xjtu.toolbox.ui.components.pageBackgroundColor
import com.xjtu.toolbox.ui.glass.CouiPageTopAppBar
import com.xjtu.toolbox.ui.glass.CouiTopBarScrollBehavior
import com.xjtu.toolbox.ui.glass.LocalOnGlassBar
import com.xjtu.toolbox.ui.glass.LocalTabBottomPadding
import com.xjtu.toolbox.ui.glass.couiPageBackdropFor
import com.xjtu.toolbox.ui.glass.glassBarColor
import com.xjtu.toolbox.ui.glass.glassSource
import com.xjtu.toolbox.ui.glass.glassTop
import com.xjtu.toolbox.ui.glass.rememberCouiTopAppBarScrollBehavior
import com.xjtu.toolbox.ui.glass.rememberPageGlass
import com.xjtu.toolbox.ui.glass.withoutTop

/*
 * 底栏那几格的页，在两种宿主里画：挂在底栏上（MobileMainScreen，顶栏由主界面画），
 * 或被用户移出底栏后作为普通页压栈（下面的 *RoutePage，自带顶栏和返回键）。
 * 页面内容由各端给，外面这一层骨架两种宿主、各端都一样。
 */

typealias SchedulePageHeader = ScheduleHeader

/** 页面内容要自己让开的上下留白，和宿主顶栏的折叠行为（挂到页面的列表上）。 */
@Immutable
data class PageFrame(
    val topPadding: Dp,
    val bottomPadding: Dp,
    val scrollBehavior: CouiTopBarScrollBehavior,
)

/** 移出底栏的小岱：自带小标题顶栏，屏送上来的导航钮排在返回键后面；半屏面板模式省略重复返回箭头。 */
@Composable
fun AgentRoutePage(
    onBack: () -> Unit,
    inHoverPanel: Boolean = false,
    content: @Composable (PageFrame, AgentPageHeader) -> Unit,
) {
    val tabBottomPadding = LocalTabBottomPadding.current
    val header = remember { AgentPageHeader() }
    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
    val panel = LocalAgentPanel.current
    Box(Modifier.fillMaxSize()) {
        StandalonePage(
            // 小岱卡片自己让开了系统栏；只剩输入栏时不要顶栏
            insets = if (panel != null) WindowInsets(0) else null,
            topBar = { glass ->
                if (panel?.collapsed != true) CouiPageTopAppBar(
                    title = header.title,
                    pinned = header.title.isBlank(),
                    color = glassBarColor(glass),
                    scrollBehavior = scrollBehavior,
                    pageBackdrop = couiPageBackdropFor(glass),
                    navigationIcon = {
                        val customNav = header.navIcon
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
                    actions = { header.actions?.invoke(this) },
                )
            },
        ) { topPadding -> content(PageFrame(topPadding, tabBottomPadding, scrollBehavior), header) }
        header.overlays.Content()
    }
}

/** 移出底栏的日程：按钮、标签行照样由日程页送上来，挂到自己的顶栏上。 */
@Composable
fun ScheduleRoutePage(onBack: () -> Unit, content: @Composable (PageFrame, SchedulePageHeader) -> Unit) {
    val tabBottomPadding = LocalTabBottomPadding.current
    val header = remember { SchedulePageHeader() }
    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
    StandalonePage(
        topBar = { glass ->
            CouiPageTopAppBar(
                title = "日程",
                largeTitle = "日程",
                color = glassBarColor(glass),
                scrollBehavior = scrollBehavior,
                pageBackdrop = couiPageBackdropFor(glass),
                navigationIcon = { BackButton(onBack) },
                actions = { header.actions?.invoke(this) },
                bottomContent = {
                    // 分段条和顶栏是一整块玻璃
                    CompositionLocalProvider(LocalOnGlassBar provides (glass != null)) {
                        header.bottomContent?.invoke()
                    }
                },
            )
        },
    ) { topPadding -> content(PageFrame(topPadding, tabBottomPadding, scrollBehavior), header) }
}

/** 移出底栏的学辅资料站。搜索框由页面画在列表顶部（压栈页没有学辅 tab 那条带搜索的顶栏）。 */
@Composable
fun ZyxfRoutePage(onBack: () -> Unit, content: @Composable (PageFrame) -> Unit) {
    val tabBottomPadding = LocalTabBottomPadding.current
    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
    StandalonePage(
        topBar = { glass ->
            CouiPageTopAppBar(
                title = ZYXF_TITLE,
                largeTitle = ZYXF_TITLE,
                color = glassBarColor(glass),
                scrollBehavior = scrollBehavior,
                pageBackdrop = couiPageBackdropFor(glass),
                navigationIcon = { BackButton(onBack) },
            )
        },
    ) { topPadding -> content(PageFrame(topPadding, tabBottomPadding, scrollBehavior)) }
}



/**
 * 压栈页的骨架：玻璃顶栏 + 内容区（玻璃风格铺到顶栏下，顶部留白交给页面自己放进列表）。
 * 内容区已垫过的 inset 标成已消费，页面里再按导航条留白不会重复。
 */
@Composable
private fun StandalonePage(
    topBar: @Composable (glass: LayerBackdrop?) -> Unit,
    /** 非空 = 画在别的容器里：系统栏按它让，底色也由容器给。 */
    insets: WindowInsets? = null,
    content: @Composable (topPadding: Dp) -> Unit,
) {
    val glass = rememberPageGlass()
    AppPageScaffold(
        topBar = { topBar(glass) },
        containerColor = if (insets != null) Color.Transparent else pageBackgroundColor,
        contentWindowInsets = insets ?: WindowInsets.systemBars.union(WindowInsets.displayCutout),
    ) { padding ->
        val glassTop = padding.glassTop(glass)
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding.withoutTop(glass))
                .consumeWindowInsets(padding)
                // 小岱卡片只剩输入栏时没有顶栏要采它，也不能铺页面的底色
                .then(if (LocalAgentPanel.current?.collapsed == true) Modifier else Modifier.glassSource(glass)),
        ) {
            CompositionLocalProvider(LocalTabBottomPadding provides 0.dp) {
                content(glassTop)
            }
        }
    }
}
