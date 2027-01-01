package com.xjtu.toolbox.nav

import com.xjtu.toolbox.plugin.PLUGIN_ID_PATTERN

/**
 * `xjtu://<host>?…` 深链的解析（三端共用；Android 的 Intent 入口与桌面的通知点击 / 命令行参数都走这里）。
 *
 * 输入一律按不可信处理：只认 scheme `xjtu`、host 在白名单里、总长有上限、不含控制字符；
 * 其余（含任何 `https://`、`file://`、带用户信息的地址）一律返回 null。
 */
object XjtuDeepLink {

    /** [prompt] 只有 `agent` 带；只是预填，不自动发送。 */
    data class Target(val route: AppRoute, val prompt: String? = null)

    private const val SCHEME = "xjtu"
    private const val MAX_LENGTH = 2048
    private val PLUGIN_PAGE_REGEX = Regex("^[A-Za-z0-9._-]{1,64}$")

    fun parse(raw: String): Target? {
        val text = raw.trim()
        if (text.length > MAX_LENGTH || text.any { it.code < 0x20 || it.code == 0x7f }) return null
        if (!text.startsWith("$SCHEME://", ignoreCase = true)) return null
        val rest = text.substring(SCHEME.length + 3).substringBefore('#')
        val host = rest.substringBefore('?').substringBefore('/').lowercase()
        if (host.isEmpty() || '@' in host || ':' in host) return null
        val query = queryOf(rest.substringAfter('?', ""))
        return resolveSimpleHost(host) ?: resolveParameterizedHost(host, rest, query)
    }

    private fun resolveSimpleHost(host: String): Target? = when (host) {
        "schedule", "course" -> Target(AppRoute.Schedule)
        "empty_room" -> Target(AppRoute.EmptyRoom)
        "campus_card" -> Target(AppRoute.CampusCard)
        "payment_code", "pay" -> Target(AppRoute.PaymentCode)
        "notification" -> Target(AppRoute.Notification)
        "score", "grade" -> Target(AppRoute.JwappScore)
        "lms" -> Target(AppRoute.Lms())
        "library" -> Target(AppRoute.Library)
        "inbox", "todo" -> Target(AppRoute.Inbox)
        "community" -> Target(AppRoute.Community)
        "plugins" -> Target(AppRoute.Plugins)
        "term_report" -> Target(AppRoute.TermReport)
        else -> null
    }

    private fun resolveParameterizedHost(host: String, rest: String, query: Map<String, String>): Target? = when (host) {
        "agent" -> Target(AppRoute.Agent, query["q"]?.takeIf { it.isNotBlank() })
        // 站内公告详情：只接受公告 id，由详情页按 id 从可信数据源查询，拒绝外部链接伪造标题/正文/外链。
        "notice_detail" -> query["id"]?.trim()?.takeIf { it.isNotEmpty() }?.let { Target(AppRoute.NoticeDetail(noticeId = it)) }
        "plugin" -> parsePluginTarget(rest, query)
        else -> null
    }

    private fun parsePluginTarget(rest: String, query: Map<String, String>): Target? {
        val path = rest.substringBefore('?')
        val segments = path.substringAfter('/', "").split('/').filter { it.isNotEmpty() }
        val pluginId = if (segments.isNotEmpty()) segments[0] else query["id"].orEmpty().trim()
        val page = when {
            segments.size == 2 -> segments[1]
            segments.size > 2 -> return null
            else -> query["page"].orEmpty().trim()
        }
        if (!PLUGIN_ID_PATTERN.matches(pluginId)) return null
        if (page.isNotEmpty() && !PLUGIN_PAGE_REGEX.matches(page)) return null
        return Target(AppRoute.Plugin(pluginId, page))
    }

    /**
     * 反向：通知点击要带的深链。只给能原样还原的路由生成，`parse(linkFor(r))` 必得回 [r]。
     *
     * 带参数的 [AppRoute.Lms]（指向某份作业）不生成：`parse` 只认 `xjtu://lms` 这一种形态，
     * 生成出来会静默丢参数、把用户带到学堂首页 —— 宁可让调用方拿不到链接、退回普通提示。
     */
    fun linkFor(route: AppRoute): String? {
        if (route is AppRoute.Plugin) return pluginLinkFor(route)
        val host = when (route) {
            AppRoute.Schedule -> "schedule"
            AppRoute.EmptyRoom -> "empty_room"
            AppRoute.CampusCard -> "campus_card"
            AppRoute.PaymentCode -> "payment_code"
            AppRoute.Notification -> "notification"
            AppRoute.JwappScore -> "score"
            AppRoute.Library -> "library"
            AppRoute.Inbox -> "inbox"
            AppRoute.Community -> "community"
            AppRoute.Agent -> "agent"
            AppRoute.Plugins -> "plugins"
            AppRoute.TermReport -> "term_report"
            is AppRoute.Lms ->
                if (route == AppRoute.Lms()) "lms" else return null
            is AppRoute.NoticeDetail ->
                return "$SCHEME://notice_detail?id=${percentEncode(route.noticeId)}"
            else -> return null
        }
        return "$SCHEME://$host"
    }

    private fun pluginLinkFor(route: AppRoute.Plugin): String? {
        if (!PLUGIN_ID_PATTERN.matches(route.pluginId)) return null
        if (route.page.isNotEmpty() && !PLUGIN_PAGE_REGEX.matches(route.page)) return null
        return if (route.page.isEmpty()) {
            "$SCHEME://plugin/${route.pluginId}"
        } else {
            "$SCHEME://plugin/${route.pluginId}/${route.page}"
        }
    }

    /** 百分号编码（UTF-8）：只保留 RFC 3986 的 unreserved 字符，其余一律转义。 */
    internal fun percentEncode(s: String): String = buildString {
        for (byte in s.encodeToByteArray()) {
            val c = byte.toInt() and 0xFF
            val ch = c.toChar()
            if (ch.isLetterOrDigit() && c < 0x80 || ch in "-._~") {
                append(ch)
            } else {
                append('%')
                append(HEX[c shr 4])
                append(HEX[c and 0x0F])
            }
        }
    }

    private const val HEX = "0123456789ABCDEF"

    private fun queryOf(raw: String): Map<String, String> =
        raw.split('&').filter { it.isNotEmpty() }.associate {
            it.substringBefore('=').let(::percentDecode) to it.substringAfter('=', "").let(::percentDecode)
        }

    /** 百分号解码（UTF-8），`+` 当空格；坏的转义原样保留。 */
    internal fun percentDecode(s: String): String {
        val out = ArrayList<Byte>()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%' && i + 2 < s.length) {
                val v = s.substring(i + 1, i + 3).toIntOrNull(16)
                if (v != null) { out.add(v.toByte()); i += 3; continue }
            }
            if (c == '+') out.add(' '.code.toByte()) else out.addAll(c.toString().encodeToByteArray().toList())
            i++
        }
        return out.toByteArray().decodeToString()
    }
}
