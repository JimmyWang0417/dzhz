package com.xjtu.toolbox.agent

import com.xjtu.toolbox.inbox.InboxItem
import com.xjtu.toolbox.lms.LmsActivity
import com.xjtu.toolbox.lms.LmsCourseSummary
import com.xjtu.toolbox.lms.agentLabel
import com.xjtu.toolbox.lms.agentTimeText
import com.xjtu.toolbox.notification.Notification

/**
 * 「转给小岱」的提示词：[text] 进聊天气泡，[snapshot] 只发给模型。
 * 快照里是通知标题、网页正文这类外部内容，一律标成数据（[ToolReply.EXTERNAL_DATA]）。
 */
data class AgentForward(
    val text: String,
    val snapshot: String,
    /** 给用户看的来源名，标在输入框和消息上（「附带：通知」）。 */
    val label: String = "页面内容",
) {
    companion object {
        /** 网页正文最多带这么多字，够看懂一页，又不至于把上下文撑爆。 */
        const val MAX_PAGE_CHARS = 6000
        private const val MAX_LMS_CHARS = 1500
        private const val NOTICE_ASK = "说清要点、跟用户有没有关系、要不要做什么。要看全文就读链接，读不到就如实说只看到了标题。"
        private val HTML_TAG = Regex("<[^>]+>")
        private val BLANKS = Regex("""[ \t ]+""")
        private val BLANK_LINES = Regex("""\n\s*\n+""")

        private fun data(body: String) = "${body.trim()}\n${ToolReply.EXTERNAL_DATA}"

        private fun compact(text: String) = text.replace(BLANKS, " ").replace(BLANK_LINES, "\n").trim()

        fun notice(n: Notification) = AgentForward(
            text = "帮我看看这条通知：${n.title}",
            label = "通知",
            snapshot = data(buildString {
                appendLine("通知标题：${n.title}")
                appendLine("来源：${n.source.displayName}")
                appendLine("日期：${n.dateText}")
                if (n.tags.isNotEmpty()) appendLine("分类：${n.tags.joinToString("、")}")
                appendLine("链接：${n.link}")
                append(NOTICE_ASK)
            }),
        )

        /** 通知栏一次推来好几条时用。 */
        fun notices(list: List<Notification>): AgentForward = list.singleOrNull()?.let(::notice) ?: AgentForward(
            text = "帮我看看这 ${list.size} 条新通知，哪些跟我有关？",
            label = "${list.size} 条通知",
            snapshot = data(list.joinToString("\n") { "${it.source.displayName} ${it.dateText} ${it.title} ${it.link}" }),
        )

        /** 消息收纳里的通知。链接在 id 里（`notice:<url>`，见 `OwnInbox.notice`）。 */
        fun inboxNotice(item: InboxItem) = AgentForward(
            text = "帮我看看这条通知：${item.title}",
            label = "通知",
            snapshot = data(buildString {
                appendLine("通知标题：${item.title}")
                appendLine("来源：${item.source}")
                item.id.removePrefix("notice:").takeIf { it.startsWith("http") }?.let { appendLine("链接：$it") }
                append(NOTICE_ASK)
            }),
        )

        fun lmsActivity(course: LmsCourseSummary, activity: LmsActivity, typeName: String) = AgentForward(
            text = "帮我看看${course.name}的${typeName}：${activity.title}",
            label = "思源$typeName",
            snapshot = data(buildString {
                appendLine("课程：${course.agentLabel()}")
                appendLine("活动：${activity.title}（id ${activity.id}，$typeName）")
                activity.agentTimeText().takeIf { it.isNotEmpty() }?.let { appendLine("时间：$it（北京时间）") }
                activity.description?.replace(HTML_TAG, " ")?.let(::compact)?.takeIf { it.isNotEmpty() }
                    ?.let { appendLine("说明：${it.take(MAX_LMS_CHARS)}") }
                append("未含：提交情况、老师附件、本人提交的文件（get_lms_activity 用上面的 course_id、activity_id 可查）。")
            }),
        )

        /** 只发送可见对话的宿主把公开链接直接放入可编辑草稿。 */
        fun webPageQuestion(title: String, url: String, includeLink: Boolean): String {
            val subject = title.trim().takeUnless { it.isEmpty() || it == url }
            val link = if (includeLink && subject != null) "\n$url" else ""
            return "帮我看看这个网页：${subject ?: url}$link"
        }

        /**
         * 内置浏览器当前页。正文是页面上已经显示的文字（WebView 里读的），所以要登录的页面、
         * WebVPN 页面也能看，模型不必自己去开链接。
         *
         * [needsLogin]：这一页要登录态才打得开（WebVPN 里的页面）。照实告诉模型读网页的工具打不开它，
         * 只能以带过去的页面文字为准，免得它先去读链接、读到登录页再瞎答。
         */
        fun webPage(title: String, url: String, pageText: String, needsLogin: Boolean = false): AgentForward {
            val body = compact(pageText)
            return AgentForward(
                text = webPageQuestion(title, url, includeLink = false),
                label = "网页内容",
                snapshot = data(buildString {
                    appendLine("网页标题：$title")
                    appendLine("链接：$url")
                    if (needsLogin) appendLine("注意：这个网址要登录态（经 WebVPN）才打得开，读网页的工具读不到它，不要去读链接。")
                    if (body.isEmpty()) {
                        append(
                            if (needsLogin) "没读到页面文字，这一页的内容无从得知，如实告诉用户。"
                            else "没读到页面文字。试着读链接；它可能要登录，读不到就如实说。",
                        )
                    } else {
                        if (needsLogin) appendLine("以下页面文字是用户此刻看到的内容，以它为准：")
                        appendLine("页面文字${if (body.length > MAX_PAGE_CHARS) "（太长，只带了开头）" else ""}：")
                        append(body.take(MAX_PAGE_CHARS))
                    }
                }),
            )
        }
    }
}
