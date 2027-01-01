package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.nav.AppRoute

/** 同步功能页所管理的摘要，包括已清除的项。学期报告等其他来源保留。 */
internal fun Map<String, HomeStat>.withSavedSummaries(
    managed: List<AppRoute>,
    saved: Map<String, HomeStat>,
): Map<String, HomeStat> = toMutableMap().apply {
    for (route in managed) {
        val stat = saved[route.id]
        if (stat == null) remove(route.id) else put(route.id, stat)
    }
}

internal fun mobileQuickRoutes(
    keys: List<String>,
    audience: AccountType,
    plugins: List<AppService>,
    openable: Set<String>,
    agentEnabled: Boolean,
): List<AppRoute> {
    val catalog = AppServices.homeFor(audience) + plugins.filter {
        it.showOnHome && (it.audience == null || it.audience == audience)
    }
    return keys.mapNotNull { key -> catalog.firstOrNull { it.route.id == key }?.route }
        .filter { it.id in openable && (agentEnabled || it != AppRoute.Agent) }
}
