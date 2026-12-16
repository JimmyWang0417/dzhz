package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.nav.AppRoute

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
    private val quickRoutes: List<Pair<String, AppRoute>> = listOf(
        "课表" to AppRoute.Schedule,
        "空教室" to AppRoute.EmptyRoom,
        "校园卡" to AppRoute.CampusCard,
        "成绩" to AppRoute.JwappScore,
        "付款码" to AppRoute.PaymentCode,
        "通知" to AppRoute.Notification,
    )

    internal fun quickChips(openable: Set<String>?): List<String> =
        quickRoutes.mapNotNull { (label, route) -> label.takeIf { openable == null || route.id in openable } }

    private val agentPrompts = listOf(
        SearchEntry.AgentPrompt("问小岱", "我的校园卡余额还有多少？", "我的校园卡余额还有多少？",
            listOf("余额", "还有多少")),
        SearchEntry.AgentPrompt("问小岱", "今天我还有哪些课？", "今天我还有哪些课？",
            listOf("今天", "课程")),
        SearchEntry.AgentPrompt("问小岱", "GPA 怎么算？", "GPA 怎么算？",
            listOf("gpa 算法", "绩点算法")),
        SearchEntry.AgentPrompt("问小岱", "最近教务处有什么通知？", "教务处最近有什么通知？",
            listOf("新通知", "最新通知")),
        SearchEntry.AgentPrompt("问小岱", "帮我查空教室", "帮我查空教室",
            listOf("找空教室", "哪里空")),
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
                aliases = svc.aliases + svc.features.map { it.substringBefore('：') },
            )
        } + if (openable == null || AppRoute.Agent.id in openable) agentPrompts else emptyList()
    }

    fun search(
        query: String,
        accountType: AccountType? = null,
        extra: List<AppService> = emptyList(),
        openable: Set<String>? = null,
    ): List<SearchEntry> {
        if (query.isBlank()) return emptyList()
        val q = query.trim().lowercase()
        return entries(accountType, extra, openable).filter { entry ->
            entry.title.lowercase().contains(q) || entry.subtitle.lowercase().contains(q) ||
                entry.aliases.any { it.lowercase().contains(q) }
        }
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
