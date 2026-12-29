package com.xjtu.toolbox.shell

import io.github.dzhz.ui.theme.DzhzTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import io.github.dzhz.ui.page.TabPageHost
import androidx.compose.runtime.remember
import com.xjtu.toolbox.nav.ReportTabMotion
import io.github.dzhz.ui.page.TabPageMotion

/** 页面底色跟着内容一起画：这一层同时是底栏的取样源，底色由外面铺的话，自己不透底的页录出来是一片透明。 */
private fun Modifier.pageBackdropBase(color: Color): Modifier = drawWithContent {
    drawRect(color)
    drawContent()
}

/** 当前页那一层：画哪几页由 [ShellPageHost] 说。换页的样子和手势在组件库的 [TabPageHost]。 */
@Composable
fun ShellTabHost(
    nav: ShellNavState,
    pageHost: ShellPageHost = ShellPageHost.VISITED_TABS,
    modifier: Modifier = Modifier,
    /** 换页时两页交接；false 时直接换（侧栏）。 */
    animated: Boolean = true,
    /** 此刻能不能左右滑着换页。 */
    swipeEnabled: Boolean = animated,
    overWallpaper: Boolean = false,
    /** 所有页后面先铺一层底色。跟随系统壁纸时不铺：不透明，会把窗口后面的壁纸整个盖住。 */
    solidBackdrop: Boolean = true,
    content: @Composable (ShellPage) -> Unit,
) {
    val base = modifier.fillMaxSize().pageBackdropBase(if (solidBackdrop) DzhzTheme.colors.page else Color.Transparent)
    val tabs = nav.tabs.tabs
    if (!nav.keepsVisitedTabPages(pageHost)) {
        Box(base) { content(nav.currentShellPage()) }
        return
    }
    // 用户改了底栏上的格子，页面整套重来
    key(tabs.map { it.id }) {
        val selected = nav.tabs.indexOf(nav.selected?.id).coerceAtLeast(0)
        val motion = remember { TabPageMotion(tabs.size, selected) }
        ReportTabMotion(motion)
        TabPageHost(
            pageCount = tabs.size,
            selected = selected,
            canSelect = { nav.canSelect(tabs[it]) },
            onSelect = { nav.selectApproved(tabs[it]) },
            modifier = base,
            animated = animated,
            swipeEnabled = swipeEnabled,
            overWallpaper = overWallpaper,
            prewarm = { tabs[it].prewarm },
            motion = motion,
        ) { index -> content(ShellPage(tabs[index].target, tabs[index])) }
    }
}

/** 壳交给 [AppShell] 的 `page` lambda 的那一页：是哪一页（[target]）+ 它落在哪一格上（[tab]）。 */
class ShellPage(
    val target: ShellTarget,
    val tab: ShellTab?,
)

/** 当前页那一层留下谁 —— [AppShell] / [ShellTabHost] 按它分派两种摆法。 */
enum class ShellPageHost {

    /** 进过组合的 tab 常驻（`:app` 的五格）。 */
    VISITED_TABS,

    /** 只画当前这一页（桌面 / web）。 */
    CURRENT_ONLY,
}

/** 这一端要不要走「tab 常驻」那一档 —— 纯函数，好单测（壳的语义，不是端的事）。 */
fun ShellNavState.keepsVisitedTabPages(pageHost: ShellPageHost): Boolean =
    pageHost == ShellPageHost.VISITED_TABS && selected != null

/** 只画当前这一页时，壳交给 `page` 的那一个 [ShellPage] —— 纯函数，好单测。 */
fun ShellNavState.currentShellPage(): ShellPage = ShellPage(target, selected)
