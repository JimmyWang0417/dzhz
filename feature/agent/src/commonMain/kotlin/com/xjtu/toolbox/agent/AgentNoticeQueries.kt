package com.xjtu.toolbox.agent

import com.xjtu.toolbox.notification.MergedNotificationPage
import com.xjtu.toolbox.notification.Notification
import com.xjtu.toolbox.notification.NotificationSource
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import kotlinx.serialization.json.*

class AgentNoticeQueries(
    private val dataCache: ScheduleCacheStore,
    private val identityNoticeSources: () -> List<NotificationSource>,
    private val latest: suspend (List<NotificationSource>, Long) -> MergedNotificationPage,
    private val search: suspend (List<NotificationSource>, String) -> MergedNotificationPage,
) {
    companion object {
        private const val TOOL = "get_notifications"
        private const val CACHE = "agent_notifications"
        private const val DEADLINE_MS = 6_000L

        fun profileSources(type: com.xjtu.toolbox.auth.AccountType, profile: com.xjtu.toolbox.hello.HelloProfile?) =
            sources(type == com.xjtu.toolbox.auth.AccountType.POSTGRADUATE,
                listOfNotNull(profile?.departmentName), profile?.academyName)

        fun sources(postgrad: Boolean, departments: List<String>, profileAcademy: String?): List<NotificationSource> {
            val college = departments.firstNotNullOfOrNull { NotificationSource.forOrg(it) }
            val academy = if (postgrad) null else NotificationSource.forOrg(profileAcademy)
            val gs = NotificationSource.GS
            val oa = NotificationSource.OA
            val base = if (postgrad) listOf(gs, oa) else listOf(
                NotificationSource.JWC,
                NotificationSource.XSC,
                NotificationSource.PEC,
                oa,
            )
            return (base + listOfNotNull(college, academy)).distinct()
        }
    }

    suspend fun query(args: JsonObject): ScheduleAgentResult {
        val source = args.argStr("source")
        val limit = (args.argInt("limit") ?: 10).coerceIn(1, 20)
        val keyword = args.argStr("keyword")?.trim()?.takeIf { it.isNotEmpty() }
        val sources = if (source.isNullOrBlank()) identityNoticeSources() else {
            val all = NotificationSource.entries
            all.filter { it.displayName.contains(source) || source.contains(it.displayName) }.ifEmpty {
                return ScheduleAgentResult(ToolReply.notFound("source", source, all.take(12).map { it.displayName }))
            }
        }
        // 告诉模型查了哪几个站：没查到时它能说清范围，用户想看别的站也知道该怎么问
        val scope = names(sources) + if (source.isNullOrBlank()) "（按你的身份自动选）" else ""
        return if (keyword != null) searched(sources, scope, keyword, limit) else recent(sources, scope, limit)
    }

    /** 站内搜索：查的是各站全站索引，不是本地已抓的那几页（见 NotificationApi.search）。 */
    private suspend fun searched(sources: List<NotificationSource>, scope: String, keyword: String, limit: Int) = agentLiveQuery(
        read = { search(sources, keyword) },
        onFailure = { ScheduleAgentResult(agentFailure(TOOL, it)) },
    ) { found ->
        val hits = found.items.take(limit)
        when {
            hits.isNotEmpty() -> ScheduleAgentResult(buildString {
                append("「$keyword」站内搜索结果（${hits.size}条，按日期从新到旧")
                if (found.skipped.isNotEmpty()) append("；${names(found.skipped)}这次没搜成")
                append("）\n已查：$scope\n")
                hits.forEach { appendNotice(it) }
            }, noticeWidget(hits, keyword))
            found.skipped.isNotEmpty() -> ScheduleAgentResult(ToolReply.failed(TOOL,
                "部分来源暂时搜索失败：${names(found.skipped)}；已完成的来源未找到匹配，不能认定全站没有结果。"))
            else -> ScheduleAgentResult(ToolReply.empty("notifications: $keyword（已查：$scope）"))
        }
    }

    private suspend fun recent(sources: List<NotificationSource>, scope: String, limit: Int): ScheduleAgentResult {
        val key = "$limit:$scope"
        fun previous(e: Exception?) = ScheduleAgentResult(dataCache.previousAgentReply(CACHE, key, TOOL, e))
        return agentLiveQuery(
            // 限时取：慢的学院站不拖住整轮，到点没回来的写明这次没取到
            read = { latest(sources, DEADLINE_MS) },
            onFailure = { previous(it) },
        ) { merged ->
            if (merged.items.isEmpty() && sources.isNotEmpty() && sources.all { it in merged.skipped }) return@agentLiveQuery previous(null)
            val list = merged.items.sortedByDescending { it.date }.take(limit)
            val missed = merged.skipped.takeIf { it.isNotEmpty() }?.let(::names)
            val text = if (list.isEmpty()) ToolReply.empty("notifications（已查：$scope${missed?.let { "；没取到：$it" }.orEmpty()}）") else buildString {
                append("校内最新通知（${list.size}条）\n已查：$scope\n")
                missed?.let { append("这次没取到：$it\n") }
                list.forEach { appendNotice(it) }
            }
            dataCache.saveAgentReply(CACHE, key, text)
            ScheduleAgentResult(text, if (list.isEmpty()) null else noticeWidget(list))
        }
    }

    private fun names(sources: Collection<NotificationSource>) = sources.joinToString("、") { it.displayName }

    private fun noticeWidget(list: List<Notification>, query: String = "") = NoticeWidget(
        list.map { NoticeWidgetItem(it.title, it.source.displayName, it.date.toString(), it.link, excerpt = it.description, dated = it.dated) },
        query = query,
    )

    private fun StringBuilder.appendNotice(n: Notification) {
        append("${n.dateText}｜${n.source.displayName}｜${n.title}｜${n.link}\n")
        noticeExcerpt(n.description)?.let { append("  摘要：$it\n") }
    }

    /** 通知的正文摘要（站点列表页给的那段），压成一行。 */
    private fun noticeExcerpt(raw: String?): String? =
        raw?.replace(Regex("""\s+"""), " ")?.trim()?.takeIf { it.isNotEmpty() }?.take(120)
}
