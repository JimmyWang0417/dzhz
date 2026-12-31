package com.xjtu.toolbox.main

import com.xjtu.toolbox.nav.AppRoute

fun acceptsLmsReminder(recipient: String, sessionAccount: String?, activeAccount: String?) =
    recipient.isNotBlank() && recipient == sessionAccount && recipient == activeAccount

/**
 * 从应用外面（通知、链接、小组件）打开 [route]。小岱浮窗盖在所有页面上面，真打开了就先收起它，不然新开的页被压在下面看不见；
 * 没打开，或者要去的就是这个浮窗，都不动它。
 */
fun AppRouter.tryOpenFromOutside(route: AppRoute, closePidai: () -> Unit): Boolean =
    tryOpen(route).also { if (it) closePidai() }

/** 从应用外面（日程小组件）切到底栏 [tab]，同样先收起小岱浮窗。已经在那一格时选中的格子不变，不能指望切格时顺带收起。 */
fun AppRouter.selectTabFromOutside(tab: BottomTab, closePidai: () -> Unit) {
    closePidai()
    selectTab(tab)
}

/** 打开启动时要去的那一页。旧通知和跨账号点击保留学堂首页入口，绝不沿用原来的公告、活动及已读动作。 */
fun openLaunchRoute(
    route: AppRoute,
    recipient: String?,
    sessionAccount: String?,
    activeAccount: () -> String?,
    tryOpen: (AppRoute) -> Boolean,
    acknowledge: () -> Unit,
): Boolean {
    if (route == AppRoute.Main) return false
    if (recipient == null || route !is AppRoute.Lms) {
        return tryOpen(route)
    }
    if (!acceptsLmsReminder(recipient, sessionAccount, activeAccount())) {
        return tryOpen(AppRoute.Lms())
    }
    val opened = tryOpen(route)
    if (opened && acceptsLmsReminder(recipient, sessionAccount, activeAccount())) acknowledge()
    return opened
}
