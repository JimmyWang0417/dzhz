package com.xjtu.toolbox.nav

import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.home.AppServices
import com.xjtu.toolbox.home.BottomBarTabs

/**
 * 这一页能不能不等登录先画内容：
 * - 没账号时，按账号存的缓存没什么可看，只放行不归账号的本地内容；
 * - 有缓存的页面（课表、成绩）直接画上次的内容；
 * - 教材例外：离线能看的只有书架，联网时仍先登录再检索。
 */
fun AppRoute.showsBeforeLogin(hasCredentials: Boolean, online: Boolean): Boolean = when {
    !hasCredentials -> usableWithoutAccount
    loginType == LoginType.JIAOCAI && online -> false
    else -> offlineCapable
}

/** 底栏原生标签自行加载，固定到栏上的业务页由底栏承接门禁，详情里的思源首次取数时登录。 */
fun AppRoute.mobileGateType(demo: Boolean, nativeTab: Boolean, pinnedTab: Boolean): LoginType? =
    if (demo || nativeTab || (this is AppRoute.Lms && !pinnedTab)) null else loginType

val AppRoute.isTextbookEntry: Boolean
    get() = this == AppRoute.Jiaocai || this == AppRoute.Jiaocai1

/** Both launchers retain their own expiry route and open the same reader. */
class MobileTextbookEntry(
    val route: AppRoute,
    hasCredentials: Boolean,
    navigate: (AppRoute) -> Unit,
    demo: Boolean = false,
) {
    val initialTab = when (route) {
        AppRoute.Jiaocai -> if (hasCredentials || demo) 0 else 1
        AppRoute.Jiaocai1 -> if (hasCredentials) 2 else 1
        else -> error("Expected a textbook launcher")
    }
    val onOpenBook: (String, String) -> Unit = { ssno, title ->
        navigate(AppRoute.Jiaocai1Reader(ssno, title))
    }
}

/** One decision for both pinned pages and navigation entries. Keep network reads lazy. */
class MobileRouteGate internal constructor(
    private val route: AppRoute,
    val type: LoginType,
    val title: String,
) {
    fun showsContent(hasCredentials: Boolean, online: () -> Boolean?): Boolean {
        val requiresNetworkState = hasCredentials && type == LoginType.JIAOCAI
        return route.showsBeforeLogin(hasCredentials, !requiresNetworkState || online() != false)
    }
}

fun AppRoute.mobileRouteGate(demo: Boolean, nativeTab: Boolean, pinnedTab: Boolean): MobileRouteGate? {
    val type = mobileGateType(demo, nativeTab, pinnedTab) ?: return null
    val title = if (pinnedTab) BottomBarTabs.label(this)
        // 带着服务名这类参数进来的，去掉参数再找
        else AppServices.all.firstOrNull { it.route.id == id.substringBefore('?') }?.title ?: type.label
    return MobileRouteGate(this, type, title)
}
