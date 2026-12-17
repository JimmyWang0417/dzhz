package com.xjtu.toolbox.nav

import com.xjtu.toolbox.auth.LoginType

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
