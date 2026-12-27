package com.xjtu.toolbox.home

import com.xjtu.toolbox.navigation.l10n.NavigationStrings
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.appRouteOf
import com.xjtu.toolbox.settings.SettingsStore

/**
 * 一端对底栏的约束：[openableRouteIds] 限定能放哪些功能（null = 不限）；
 * [agentTab] = 小岱占一格（没有悬浮球的端，如桌面）。
 */
data class BottomBarRules(
    val openableRouteIds: Set<String>? = null,
    val agentTab: Boolean = false,
) {
    fun allows(route: AppRoute): Boolean = openableRouteIds?.contains(route.id) != false
}

/**
 * 底栏由哪几格组成。首页恒在最左（返回键回到它），我的恒在最右（设置与账号的入口），
 * 中间 [MIN_MIDDLE]–[MAX_MIDDLE] 格从首页上的一级功能里挑（[candidates]）。
 *
 * 存盘的是中间那几格的路由 id。格子自己的 id（ShellTab.id、默认启动页）：首页、我的，以及
 * 日程、屁岱、学辅沿用早已存盘的名字（[SettingsStore.TAB_HOME] 等），其余功能用路由 id。
 */
object BottomBarTabs {
    const val MIN_MIDDLE = 1
    const val MAX_MIDDLE = 3
    val DEFAULT_MIDDLE: List<AppRoute> = listOf(AppRoute.Schedule, AppRoute.Zyxf)

    /**
     * 不能当底栏格的：付款码是盖在当前页上的弹层，没有自己的页面；小岱已经从底栏里拿出来，
     * 成了底栏右边那颗常驻的球（#557），老设置里存着它的会在 [middleOf] 里被滤掉；
     * 网站导航是外部网页，不是 App 里的一页。
     */
    private val EXCLUDED: Set<AppRoute> = setOf(AppRoute.PaymentCode, AppRoute.Agent, AppServices.XJTU_LINKS)

    /** 能放进底栏的功能：首页上显示的一级功能，按首页目录的顺序。 */
    fun candidates(accountType: AccountType, rules: BottomBarRules = BottomBarRules()): List<AppService> =
        AppServices.homeFor(accountType).filter { it.route !in EXCLUDED && rules.allows(it.route) }

    /** 存盘串 → 中间几格：丢掉认不得的、不在候选里的和重复的，超出的截掉，一格不剩时回默认。 */
    fun middleOf(raw: String?, accountType: AccountType, rules: BottomBarRules = BottomBarRules()): List<AppRoute> {
        val allowed = candidates(accountType, rules).map { it.route }.toSet()
        return raw.orEmpty().split(',').mapNotNull { appRouteOf(it.trim()) }
            .filter { it in allowed }.distinct().take(MAX_MIDDLE)
            .ifEmpty { DEFAULT_MIDDLE }
    }

    fun encode(middle: List<AppRoute>): String = middle.joinToString(",") { it.id }

    fun tabId(route: AppRoute): String = when (route) {
        AppRoute.Schedule -> SettingsStore.TAB_COURSES
        AppRoute.Agent -> SettingsStore.TAB_PIDAI
        AppRoute.Zyxf -> SettingsStore.TAB_TOOLS
        else -> route.id
    }

    /** 底栏从左到右全部格子的 id。[BottomBarRules.agentTab] 时小岱占中间第一格之后的一格。 */
    fun barIds(raw: String?, accountType: AccountType, rules: BottomBarRules = BottomBarRules()): List<String> {
        val middle = middleOf(raw, accountType, rules).map(::tabId)
        val withAgent = if (rules.agentTab) middle.take(1) + SettingsStore.TAB_PIDAI + middle.drop(1) else middle
        return listOf(SettingsStore.TAB_HOME) + withAgent + SettingsStore.TAB_PROFILE
    }

    /**
     * 默认启动页不在底栏上时回首页。
     *
     * 存盘的是规范化值（`SettingsStore.TAB_KEY_*`，见台账 B-2），底栏用的是格子 id（`TAB_HOME` 等历史存盘名）
     * ⇒ 先翻成格子 id 再判「在不在底栏上」。
     */
    fun defaultTab(raw: String, barIds: List<String>): String =
        resolveDefaultTab(raw, barIds) ?: SettingsStore.TAB_HOME

    /** 存档预览需要区分明确选择首页和无法识别的启动页。 */
    fun resolveDefaultTab(raw: String, barIds: List<String>): String? {
        // 先按原样认：本端存的就是格子 id（`HOME`/`COURSES`/…) 或某个一级功能的路由 id
        if (raw in barIds) return raw
        // 旧 id 按路由规范化后再认：并存期存下的「新思源」（`lms_new`）现在就是思源学堂（`lms`）
        appRouteOf(raw.trim())?.let(::tabId)?.takeIf { it in barIds }?.let { return it }
        // 再认规范化值：桌面 / 浏览器那边存的是 `TAB_KEY_*`，跨端导入档案时本端会读到这种
        return tabIdOfKey(raw).takeIf { it in barIds }
    }

    /** 规范化值 → 底栏格子 id（认不出返回空串，让调用方落回首页）。 */
    private fun tabIdOfKey(raw: String): String = when (raw.trim().lowercase()) {
        SettingsStore.TAB_KEY_SCHEDULE -> SettingsStore.TAB_COURSES
        SettingsStore.TAB_KEY_AGENT -> SettingsStore.TAB_PIDAI
        SettingsStore.TAB_KEY_SERVICES -> SettingsStore.TAB_TOOLS
        SettingsStore.TAB_KEY_PROFILE -> SettingsStore.TAB_PROFILE
        SettingsStore.TAB_KEY_HOME -> SettingsStore.TAB_HOME
        else -> ""
    }

    /** 底栏格上的字：用首页目录的名字，学辅沿用底栏一直以来的短名。 */
    fun label(route: AppRoute): String = when (route) {
        AppRoute.Zyxf -> NavigationStrings.current.tabZyxf
        else -> AppServices.all.firstOrNull { it.route == route }?.title ?: route.id
    }

    /** 格子 id 对应的字（设置里列默认启动页用）。 */
    fun labelOf(tabId: String): String = when (tabId) {
        SettingsStore.TAB_HOME -> NavigationStrings.current.tabHome
        SettingsStore.TAB_PROFILE -> NavigationStrings.current.tabProfile
        SettingsStore.TAB_COURSES -> label(AppRoute.Schedule)
        SettingsStore.TAB_PIDAI -> label(AppRoute.Agent)
        SettingsStore.TAB_TOOLS -> label(AppRoute.Zyxf)
        else -> appRouteOf(tabId)?.let(::label) ?: tabId
    }
}
