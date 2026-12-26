package com.xjtu.toolbox.main

import com.xjtu.toolbox.nav.AppRoute

fun acceptsLmsReminder(recipient: String, sessionAccount: String?, activeAccount: String?) =
    recipient.isNotBlank() && recipient == sessionAccount && recipient == activeAccount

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
