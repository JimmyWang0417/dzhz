package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.checkSessionGuard
import com.xjtu.toolbox.notification.MergedNotificationPage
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
        checkSessionGuard()
        var widget: AgentWidget? = null
        val text = lookup(args.argStr("source"), args.argInt("limit") ?: 10,
            args.argStr("keyword")?.trim()?.takeIf { it.isNotEmpty() }) { widget = it }
        checkSessionGuard()
        return ScheduleAgentResult(text, widget)
    }

    private suspend fun lookup(source: String?, limit: Int, keyword: String?, present: (AgentWidget) -> Unit): String {
        var requestedScope: String? = null
        fun unavailable(): String {
            val failure = ToolReply.failed("get_notifications", null)
            val key = requestedScope ?: return failure
            return dataCache.previousAgentReply("agent_notifications", key, "get_notifications")
        }
        return try {
            val all = NotificationSource.entries
            val sources = if (source.isNullOrBlank()) {
                // 仅查询身份相关的来源。
                identityNoticeSources()
            } else {
                all.filter { it.displayName.contains(source) || source.contains(it.displayName) }
                    .ifEmpty {
                        return ToolReply.notFound("source", source, all.take(12).map { it.displayName })
                    }
            }
            // 告诉模型查了哪几个站：没查到时它能说清范围，用户想看别的站也知道该怎么问
            val scope = sources.joinToString("、") { it.displayName } +
                if (source.isNullOrBlank()) "（按你的身份自动选）" else ""
            if (!keyword.isNullOrBlank()) {
                // 站内搜索：查的是各站全站索引，不是本地已抓的那几页（见 NotificationApi.search）
                val found = search(sources, keyword)
                val hits = found.items.take(limit.coerceIn(1, 20))
                if (hits.isEmpty()) return if (found.skipped.isNotEmpty()) {
                    ToolReply.failed("get_notifications", "部分来源暂时搜索失败：${found.skipped.joinToString("、") { it.displayName }}；已完成的来源未找到匹配，不能认定全站没有结果。")
                } else ToolReply.empty("notifications: $keyword（已查：$scope）")
                present(NoticeWidget(hits.map { NoticeWidgetItem(it.title, it.source.displayName, it.date.toString(), it.link, excerpt = it.description, dated = it.dated) }, query = keyword))
                return buildString {
                    append("「$keyword」站内搜索结果（${hits.size}条，按日期从新到旧")
                    if (found.skipped.isNotEmpty()) append("；${found.skipped.joinToString("、") { it.displayName }}这次没搜成")
                    append("）\n已查：$scope\n")
                    hits.forEach { n ->
                        append("${n.dateText}｜${n.source.displayName}｜${n.title}｜${n.link}\n")
                        noticeExcerpt(n.description)?.let { append("  摘要：$it\n") }
                    }
                }
            }
            // 限时取：慢的学院站不拖住整轮，到点没回来的写明这次没取到
            val key = "${limit.coerceIn(1, 20)}:$scope"
            requestedScope = key
            val merged = latest(sources, 6_000L)
            checkSessionGuard()
            if (merged.items.isEmpty() && sources.isNotEmpty() && sources.all { it in merged.skipped }) {
                return unavailable()
            }
            val list = merged.items
                .sortedByDescending { it.date }
                .take(limit.coerceIn(1, 20))
            val missed = merged.skipped.takeIf { it.isNotEmpty() }?.joinToString("、") { it.displayName }
            if (list.isEmpty()) {
                val reply = ToolReply.empty("notifications（已查：$scope${missed?.let { "；没取到：$it" }.orEmpty()}）")
                dataCache.saveAgentReply("agent_notifications", key, reply)
                return reply
            }
            present(NoticeWidget(list.map { NoticeWidgetItem(it.title, it.source.displayName, it.date.toString(), it.link, excerpt = it.description, dated = it.dated) }))
            val text = buildString {
                append("校内最新通知（${list.size}条）\n已查：$scope\n")
                missed?.let { append("这次没取到：$it\n") }
                list.forEach { n ->
                    append("${n.dateText}｜${n.source.displayName}｜${n.title}｜${n.link}\n")
                    noticeExcerpt(n.description)?.let { append("  摘要：$it\n") }
                }
            }
            checkSessionGuard()
            dataCache.saveAgentReply("agent_notifications", key, text)
            text
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            checkSessionGuard()
            unavailable()
        }
    }

    /** 通知的正文摘要（站点列表页给的那段），压成一行。 */
    private fun noticeExcerpt(raw: String?): String? =
        raw?.replace(Regex("""\s+"""), " ")?.trim()?.takeIf { it.isNotEmpty() }?.take(120)
}
