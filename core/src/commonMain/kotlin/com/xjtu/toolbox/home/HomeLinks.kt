package com.xjtu.toolbox.home

import com.xjtu.toolbox.agent.AgentPendingPrompt
import com.xjtu.toolbox.library.LibraryFocus
import com.xjtu.toolbox.library.LibraryLastSeat
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.appRouteOf

/** 首页卡片明细里的一条链接要打开哪一页，顺手备好那一页要的内容。电话和认不出的是 null，拨号由各端自己做。 */
fun openHomeLink(link: String): AppRoute? = when {
    link.startsWith("app:") -> appRouteOf(link.removePrefix("app:"))
    // 上次预约推荐里的座位：进图书馆页选中它，预约要用户自己点
    link.startsWith(LibraryLastSeat.LINK_PREFIX) -> {
        LibraryLastSeat.parseLink(link)?.let(LibraryFocus::request)
        AppRoute.Library
    }
    link.startsWith("agent:") -> {
        AgentPendingPrompt.set(link.removePrefix("agent:"), draftOnly = true)
        AppRoute.Agent
    }
    link.startsWith("http://") || link.startsWith("https://") -> AppRoute.Browser(link)
    else -> null
}
