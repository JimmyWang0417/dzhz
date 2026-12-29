package com.xjtu.toolbox.main

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.home.BottomBarTabs
import com.xjtu.toolbox.home.HomeIcons
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.appRouteOf
import com.xjtu.toolbox.shell.ShellPage
import com.xjtu.toolbox.shell.ShellTab
import com.xjtu.toolbox.shell.ShellTabs
import com.xjtu.toolbox.shell.ShellTarget

/**
 * 主界面原生的五格（页面专为挂在底栏上写，顶栏由主界面画）。[name] 已存进设置和启动意图，不能改。
 *
 * [iconSize] 是按墨迹面积拉平的光学尺寸（同为 24dp 的 Material 图标视觉大小差很多），
 * 只在玻璃底栏生效，miuix 自带的几种导航栏把图标尺寸写死了。
 * [route] 是这一格不在底栏上时压栈打开的那一页；首页和我的恒在底栏上，没有。
 */
enum class BottomTab(
    val icon: ImageVector,
    val iconSize: Dp,
    val route: AppRoute?,
) {
    HOME(Icons.Filled.Home, 24.dp, null),
    COURSES(Icons.Filled.CalendarMonth, 23.dp, AppRoute.Schedule),

    /** 小岱，画成机器人（PidaiNavButton），[icon] 用不上。 */
    PIDAI(Icons.Filled.SmartToy, 27.dp, AppRoute.Agent),
    TOOLS(Icons.AutoMirrored.Filled.MenuBook, 22.dp, AppRoute.Zyxf),
    PROFILE(Icons.Filled.Person, 27.dp, null);

    val label: String
        get() = when (this) {
            HOME -> CoreStrings.current.tabHome
            COURSES -> CoreStrings.current.tabCourses
            PIDAI -> CoreStrings.current.tabPidai
            TOOLS -> CoreStrings.current.tabTools
            PROFILE -> CoreStrings.current.tabProfile
        }

    companion object {
        fun of(name: String?): BottomTab? = entries.firstOrNull { it.name == name }
    }
}

/**
 * 底栏上的一格：原生五格之一（[core]），或用户放上来的一个功能页（[route]，原本是压栈的子页，
 * 自带顶栏，由 MainScreen 的 RouteTabPage 挂上去）。[id] 见 [BottomBarTabs.tabId]。
 */
@Immutable
data class BarTab(
    val id: String,
    private val fixedLabel: String,
    val icon: ImageVector,
    val iconSize: Dp,
    val core: BottomTab?,
    val route: AppRoute?,
) {
    val label: String
        get() = core?.label ?: route?.let(BottomBarTabs::label) ?: fixedLabel

    val isRouteTab: Boolean get() = core == null

    fun shellTab(): ShellTab = ShellTab(
        id = id,
        label = label,
        icon = icon,
        iconSize = iconSize,
        target = when (core) {
            BottomTab.HOME -> ShellTarget.App(AppRoute.Main)
            BottomTab.TOOLS -> ShellTarget.Custom("zyxf")
            BottomTab.PROFILE -> ShellTarget.Custom("profile")
            else -> ShellTarget.App(route!!)
        },
        showsAccountBadge = core == BottomTab.PROFILE,
        // 首页的按钮和模糊带都在页面内容里
        drawsOwnTopBar = isRouteTab || core == BottomTab.HOME,
        drawsOwnBackground = core == BottomTab.HOME,
        // 可以在后台提前落地（含首次测量）的格：落地时的联网要么等页面可见（首页、小岱、我的、底栏登录门），
        // 要么本来在组合时就发了（校园卡的 ViewModel 在 init 里取数，预组合就已触发）。
        // 日程、学辅（落地即请求按 IP 限流的接口）和其余子页不提前
        prewarm = core == BottomTab.HOME || core == BottomTab.PIDAI || core == BottomTab.PROFILE ||
            route == AppRoute.CampusCard,
    )

    companion object {
        fun of(tab: BottomTab) = BarTab(tab.name, "", tab.icon, tab.iconSize, tab, tab.route)

        /** 格子 id → 这一格；认不得返回 null。 */
        fun of(id: String): BarTab? {
            BottomTab.of(id)?.let { return of(it) }
            val route = appRouteOf(id) ?: return null
            return BarTab(id, "", HomeIcons.of(route), 24.dp, null, route)
        }

        /** 设置里的格子 id → 底栏，认不得的跳过。 */
        fun barOf(ids: List<String>): List<BarTab> = ids.mapNotNull(::of).distinctBy { it.id }
    }
}

/** 手机端 tab 集合（顺序 = 底栏从左到右）。 */
fun mobileShellTabs(bar: List<BarTab>): ShellTabs = ShellTabs(bar.map { it.shellTab() })

fun androidShellTabs(bar: List<BarTab>): ShellTabs = mobileShellTabs(bar)

/** 小岱那一格（共享壳只按 id 认；自绘由 `AndroidShellTabArt` 接）。 */
val PIDAI_TAB: ShellTab get() = BarTab.of(BottomTab.PIDAI).shellTab()

/** 始终按正在渲染的槽位解析，退场页不能取新选中页的路由。 */
val ShellPage.mobileTab: BottomTab?
    get() = BottomTab.of(tab?.takeIf { it.target == target }?.id)

/** 我的没有独立路由。功能页连同参数透传，底栏自定义格回到原始定义取路由。 */
val ShellPage.mobileRoute: AppRoute?
    get() = when (val page = target) {
        is ShellTarget.App -> page.route
        is ShellTarget.Custom -> mobileTab?.route
        ShellTarget.AllPages -> null
    }
