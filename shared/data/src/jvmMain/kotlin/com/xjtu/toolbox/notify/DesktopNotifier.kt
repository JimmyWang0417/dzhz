package com.xjtu.toolbox.notify

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
/**
 * 一条桌面系统通知。[launch] 是点击后交给本应用的 `xjtu://` 深链（只在系统支持点击回调的端生效），
 * 不是白名单里的链接一律丢掉，不进通知。
 */
data class DesktopNotice(val title: String, val text: String, val launch: String? = null) {
    /** 过了长度上限与控制字符清理的副本：各端实现只看这个。 */
    fun sanitized(): DesktopNotice = DesktopNotice(
        title = clean(title).take(MAX_TITLE).ifBlank { SharedDataStrings.current.platformAppName },
        text = clean(text).take(MAX_TEXT),
        launch = launch?.takeIf { it.startsWith("xjtu://") && it.length <= MAX_LAUNCH && it.none { c -> c.code < 0x21 || c == '"' || c == '<' || c == '>' } },
    )

    private fun clean(s: String) = s.map { if (it.code < 0x20 && it != '\n') ' ' else it }.joinToString("").trim()

    private companion object {
        const val MAX_TITLE = 80
        const val MAX_TEXT = 240
        const val MAX_LAUNCH = 200
    }
}

/** 桌面通知的送达口。实现不得抛异常：送不出去返回 false，由调用方降级。 */
interface DesktopNotifier {
    /** 这一端现在有没有这条通道（不代表一定送得到）。 */
    val available: Boolean

    /** 真的交给系统了才返回 true。 */
    fun notify(notice: DesktopNotice): Boolean
}

/** 按顺序试，第一个成功的为准；全失败返回 false。 */
class ChainNotifier(private val notifiers: List<DesktopNotifier>) : DesktopNotifier {
    override val available: Boolean get() = notifiers.any { it.available }

    override fun notify(notice: DesktopNotice): Boolean = notifiers.any { it.available && runCatching { it.notify(notice) }.getOrDefault(false) }
}
