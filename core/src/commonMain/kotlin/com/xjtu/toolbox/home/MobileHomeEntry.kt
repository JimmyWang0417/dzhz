package com.xjtu.toolbox.home

import com.xjtu.toolbox.agent.AgentPendingPrompt
import com.xjtu.toolbox.demo.DEMO_UNAVAILABLE
import com.xjtu.toolbox.library.LibraryFocus
import com.xjtu.toolbox.library.LibraryLastSeat
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.appRouteOf
import com.xjtu.toolbox.platform.showBriefMessage
import kotlinx.datetime.LocalDate

/** 两端共用首页点击规则。日程格子优先切到底栏，普通深链仍按路由声明检查登录。 */
abstract class MobileHomeEntry(
    today: () -> LocalDate,
    private val demo: Boolean,
    private val navigate: (AppRoute) -> Unit,
    private val courses: () -> Unit,
    private val profile: () -> Unit,
    private val settings: () -> Unit,
    private val dial: (String) -> Unit,
) : MobileHomeHost(today) {
    final override val hasHomeSettings get() = true
    final override fun onOpenHomeSettings() = settings()
    final override fun onProfile() = profile()

    final override fun onRoute(route: AppRoute) {
        if (route == AppRoute.Schedule) courses() else navigate(route)
    }

    final override fun onOpenLink(link: String) {
        when {
            demo && !link.startsWith("app:") -> showBriefMessage(DEMO_UNAVAILABLE)
            link.startsWith("app:") -> appRouteOf(link.removePrefix("app:"))?.let(::onRoute)
            link.startsWith(LibraryLastSeat.LINK_PREFIX) -> {
                LibraryLastSeat.parseLink(link)?.let(LibraryFocus::request)
                onRoute(AppRoute.Library)
            }
            link.startsWith("agent:") -> {
                AgentPendingPrompt.set(link.removePrefix("agent:"), draftOnly = true)
                onRoute(AppRoute.Agent)
            }
            link.startsWith("tel:") -> dial(link.removePrefix("tel:"))
            else -> navigate(AppRoute.Browser(link))
        }
    }
}
