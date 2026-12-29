package com.xjtu.toolbox.shell

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.lists.Dot
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable

/**
 * 底栏 / 侧栏共用的状态：当前在哪一页、哪一格该高亮、有没有账号角标、点了怎么办。
 *
 * 当前页按需读取（[targetOf] 可以读快照状态）：切页时只有读它的
 * 底栏和页面容器重组，持有这份状态的宿主不必跟着重组。
 */
@Stable
class ShellNavState(
    val tabs: ShellTabs,
    private val targetOf: () -> ShellTarget,
    onSelect: (ShellTab) -> Unit,
    val signedOut: Boolean = false,
    /** 当前页该算作哪一格：从某一格进去的子页仍让那一格高亮（默认就是页面自己）。 */
    private val highlightOf: (ShellTarget) -> ShellTarget = { it },
    /** 点按或横滑决定换页时才问一次，宿主可以在拒绝时提示。 */
    internal val canSelect: (ShellTab) -> Boolean = { true },
) {

    constructor(
        tabs: ShellTabs,
        target: ShellTarget,
        onSelect: (ShellTab) -> Unit,
        signedOut: Boolean = false,
        highlightOf: (ShellTarget) -> ShellTarget = { it },
        canSelect: (ShellTab) -> Boolean = { true },
    ) : this(tabs, { target }, onSelect, signedOut, highlightOf, canSelect)

    /** 横滑由 [ShellTabHost] 分两步处理：先让组件知道是否该回弹，通过后再切页。 */
    internal val selectApproved = onSelect

    /** 底栏和侧栏点按走同一个判断。 */
    fun onSelect(tab: ShellTab) {
        if (canSelect(tab)) selectApproved(tab)
    }

    val target: ShellTarget get() = targetOf()

    /** [target] 落在的那一格；null = 不属于任何一格 ⇒ 底栏 / 侧栏一格都不高亮。 */
    val selected: ShellTab? get() = highlightOf(target).let { t -> tabs.tabs.firstOrNull { it.target == t } }

    /** [tab] 这一格上的角标：没登录时一个红点，别的时候不画。 */
    fun badge(tab: ShellTab): (@Composable () -> Unit)? =
        if (signedOut && tab.showsAccountBadge) { { Dot(DzhzTheme.colors.danger) } } else null
}
