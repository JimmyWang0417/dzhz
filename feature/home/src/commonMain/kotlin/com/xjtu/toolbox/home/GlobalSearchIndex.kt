package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.home.l10n.HomeStrings
import com.xjtu.toolbox.home.l10n.HomeStringsTable
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.util.searchRanked

/**
 * 搜索结果条目。两种类型：
 * - [SearchEntry.Screen]：跳屏
 * - [SearchEntry.AgentPrompt]：把搜索词直接送给小岱
 */
sealed class SearchEntry {
    abstract val title: String
    abstract val subtitle: String
    abstract val aliases: List<String>

    data class Screen(
        override val title: String,
        override val subtitle: String,
        val route: AppRoute,
        override val aliases: List<String> = emptyList(),
    ) : SearchEntry()

    data class AgentPrompt(
        override val title: String,
        override val subtitle: String,
        val prompt: String,
        override val aliases: List<String> = emptyList(),
    ) : SearchEntry()
}

object GlobalSearchIndex {
    private fun quickRoutes(s: HomeStringsTable): List<Pair<String, AppRoute>> = listOf(
        s.searchChipSchedule to AppRoute.Schedule,
        s.searchChipEmptyRoom to AppRoute.EmptyRoom,
        s.searchChipCampusCard to AppRoute.CampusCard,
        s.searchChipScore to AppRoute.JwappScore,
        s.searchChipPaymentCode to AppRoute.PaymentCode,
        s.searchChipNotification to AppRoute.Notification,
    )

    internal fun quickChips(openable: Set<String>?): List<String> =
        quickRoutes(HomeStrings.current).mapNotNull { (label, route) -> label.takeIf { openable == null || route.id in openable } }

    private fun agentPrompts(s: HomeStringsTable) = listOf(
        SearchEntry.AgentPrompt(s.searchAgentTitle, s.searchAgentBalanceSubtitle, s.searchAgentBalancePrompt,
            listOf("余额", "还有多少", "balance")), // l10n-ignore
        SearchEntry.AgentPrompt(s.searchAgentTitle, s.searchAgentCoursesSubtitle, s.searchAgentCoursesPrompt,
            listOf("今天", "课程", "classes", "today")), // l10n-ignore
        SearchEntry.AgentPrompt(s.searchAgentTitle, s.searchAgentGpaSubtitle, s.searchAgentGpaPrompt,
            listOf("gpa 算法", "绩点算法", "gpa")), // l10n-ignore
        SearchEntry.AgentPrompt(s.searchAgentTitle, s.searchAgentNoticesSubtitle, s.searchAgentNoticesPrompt,
            listOf("新通知", "最新通知", "notices")), // l10n-ignore
        SearchEntry.AgentPrompt(s.searchAgentTitle, s.searchAgentEmptyRoomSubtitle, s.searchAgentEmptyRoomPrompt,
            listOf("找空教室", "哪里空", "empty room")), // l10n-ignore
    )

    fun entries(
        accountType: AccountType? = null,
        extra: List<AppService> = emptyList(),
        openable: Set<String>? = null,
    ): List<SearchEntry> {
        // 附加入口（插件公开页）接在末尾：目录里没有它，但搜得到、点得开
        val services = (if (accountType == null) AppServices.all else AppServices.visibleFor(accountType)) + extra
        val available = if (openable == null) services else services.filter { it.route.id in openable }
        return available.map { svc ->
            SearchEntry.Screen(
                title = svc.title,
                subtitle = svc.subtitle,
                route = svc.route,
                // 页内功能的名称也能搜到，比如「干饭人账单」直达校园卡
                aliases = svc.aliases + svc.features.map { it.substringBefore('：').substringBefore(':') },
            )
        } + if (openable == null || AppRoute.Agent.id in openable) agentPrompts(HomeStrings.current) else emptyList()
    }

    fun search(
        query: String,
        accountType: AccountType? = null,
        extra: List<AppService> = emptyList(),
        openable: Set<String>? = null,
    ): List<SearchEntry> {
        val entries = entries(accountType, extra, openable)
        val found = entries.searchRanked(query) { entry -> listOf(entry.title, entry.subtitle) + entry.aliases }
        // 目录里没写的说法按词表认，接在后面
        val screens = entries.filterIsInstance<SearchEntry.Screen>().associateBy { it.route.id }
        val spoken = SearchWords.routesFor(query, loose = found.none { it is SearchEntry.Screen }).mapNotNull(screens::get)
        return (found + spoken).distinct()
    }
}

private val UrlHost = Regex(
    """([a-zA-Z0-9]([a-zA-Z0-9-]*[a-zA-Z0-9])?\.)+[a-zA-Z]{2,}(:\d{1,5})?|(\d{1,3}\.){3}\d{1,3}(:\d{1,5})?""",
)
private val UrlScheme = Regex("""^[hH][tT][tT][pP][sS]?://""")

/**
 * 搜索词看起来像网址就补全成可访问的 URL，否则 null。
 * 有 http(s):// 前缀的直接认；没有前缀的要求首段像域名（`xxx.xjtu.edu.cn/...`、`example.com`），补 https://。
 */
fun searchUrlOf(input: String): String? {
    val text = input.trim()
    if (text.isEmpty() || text.any { it.isWhitespace() }) return null
    val scheme = UrlScheme.find(text)
    val rest = text.substring(scheme?.value?.length ?: 0)
    val host = rest.takeWhile { it != '/' && it != '?' && it != '#' }
    if (scheme != null) return text.takeIf { host.isNotEmpty() }
    return if (UrlHost.matches(host)) "https://$text" else null
}
