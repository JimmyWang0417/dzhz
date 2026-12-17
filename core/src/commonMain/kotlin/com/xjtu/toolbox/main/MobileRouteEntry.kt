package com.xjtu.toolbox.main

import com.xjtu.toolbox.demo.DEMO_UNAVAILABLE
import com.xjtu.toolbox.demo.isAvailableInDemo
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.MobileRoutePolicy
import com.xjtu.toolbox.termreport.AppUsage

val mobileRoutePolicy = MobileRoutePolicy(AppRoute::isAvailableInDemo, DEMO_UNAVAILABLE)

/** 一镜到底的独立页也会直接调用。学期总结不记录网址、帖子号等参数。 */
fun recordMobileOpen(route: AppRoute) {
    if (route.id.none { it == '?' || it == '/' }) AppUsage.add("open:" + route.id)
}
