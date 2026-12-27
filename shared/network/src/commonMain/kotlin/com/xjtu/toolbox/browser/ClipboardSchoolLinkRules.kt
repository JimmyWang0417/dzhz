package com.xjtu.toolbox.browser

import com.xjtu.toolbox.network.l10n.NetworkStrings
/** 剪贴板提醒气泡的固定 id：主界面气泡靠它识别「这是剪贴板提醒」。 */
const val CLIPBOARD_LINK_MESSAGE_ID = "clipboard_link"

/** 展示前认领结果。 */
enum class AlertClaim {
    /** 认领成功：已写下这次复制「已提醒」，调用方随即发布气泡 / 消息条。 */
    Granted,

    /** 不用再显示：开关关了，或同一次复制已经提醒过。 */
    AlreadyDone,

    /** 正被默认打开抑制着：先别显示，挂起等抑制结束后再复核。 */
    Suppressed,
}

/** 抑制启动的结清结果。 */
enum class LaunchSettlement {
    /** 不是当前这次启动的抑制（已被新启动替换、已撤销或已结清）：什么都没动。 */
    NotOwner,

    /** 结清了：抑制已解除（那次复制已记为已提醒，或剪贴板里已确定不是那次复制）。 */
    Settled,

    /** 还没结清（窗口不在前台有焦点，或剪贴板这次没读成）：保留抑制等前台扫描补结清。 */
    Deferred,
}

/** 一次剪贴板探测的结果：读到了可用的一条文本 / 确定没有可用文本 / 读取本身失败。 */
sealed interface ClipboardProbe {
    data class Text(val snapshot: ClipboardSnapshot) : ClipboardProbe

    /** 确定没有可用文本：空剪贴板、标了敏感、多条目、不是非空文本。 */
    data object Absent : ClipboardProbe

    /** 读取本身失败（剪贴板服务不可用、读取抛异常）：不能当成没有。 */
    data object Unreadable : ClipboardProbe
}

/** 展示前复核的结果。 */
sealed interface PendingRecheck {
    /** 剪贴板里仍是待显示的这一次复制，可以显示。 */
    data object Current : PendingRecheck

    /** 剪贴板已经变了：[next] 是此刻该显示的那次复制；null 表示作废。 */
    data class Changed(val next: ClipboardLinkHit?) : PendingRecheck

    /** 这次复制正被系统默认打开抑制着：先不冒，等结清后照常提醒或作废。 */
    data object Deferred : PendingRecheck

    /** 不用再显示：开关关了，或这次复制已经提醒过。 */
    data object Done : PendingRecheck
}

/** 剪贴板里读到的一条文本，以及系统记的「这次复制是什么时候放的」（剪贴板时间戳）。 */
data class ClipboardSnapshot(val text: String, val stamp: Long)

/** 一条值得提醒的校园链接：解析后的目标地址 + 来源那次复制的剪贴板时间戳。 */
data class ClipboardLinkHit(val target: String, val stamp: Long)

/**
 * 「同一条链接」的比较键：协议统一 `https`、主机名小写、去掉默认端口，路径 / 查询 / 锚点原样保留。
 * 省了协议的写法按 `https` 补全后再规范化（只用于比较，不用于打开）。
 * 不做登录中转还原；解析不出时退回原串。
 */
fun clipboardTargetKey(target: String): String {
    val text = target.trim()
    if (text.isEmpty()) return ""
    val candidate = if (text.startsWith("http://", ignoreCase = true) || text.startsWith("https://", ignoreCase = true)) {
        text
    } else {
        "https://$text"
    }
    return parseSchoolHttpUrl(candidate)?.upgradedHttps ?: text
}

/** 剪贴板提醒气泡 / 消息条的开头：后面跟「域名 + …」（不露路径和参数）。 */
val CLIPBOARD_LINK_PROMPT: String get() = NetworkStrings.current.clipboardLinkPrompt

/**
 * 气泡 / 消息条里显示的链接摘要：只显示域名，后面跟「…」。
 * 域名取解析后目标地址的主机（小写、去掉末尾根点）；拿不到主机时退回整条地址。
 */
fun clipboardLinkDisplay(target: String): String {
    val host = parseSchoolHttpUrl(target)?.host?.removeSuffix(".")?.takeIf { it.isNotEmpty() }
    return (host ?: target) + "…"
}

/** 气泡文案：`剪贴板校园链接：jwxt.xjtu.edu.cn…`。 */
fun clipboardLinkBubbleText(target: String): String = "$CLIPBOARD_LINK_PROMPT：${clipboardLinkDisplay(target)}"

/**
 * 剪贴板文本 → 可以打开的校园链接；不是整条校园链接返回 null。
 * 与「校园链接」页输入框共用 [parseSchoolLinkInput]：http 升级 https、登录中转还原、只认 xjtu.edu.cn 及子域名。
 */
fun clipboardSchoolLink(raw: String?): String? {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty() || text.any { it.isWhitespace() }) return null
    return (parseSchoolLinkInput(text) as? SchoolLinkInput.Open)?.url
}

/**
 * 这次读到的剪贴板内容该不该提醒：是校园链接，且不是「上一次已经提醒过的那一次复制」。
 * 时间戳拿不到（恒为 0）时退化成按比较键「同一条链接只提醒一次」。
 */
fun announceableClipboardLink(
    raw: String?,
    stamp: Long,
    lastTarget: String?,
    lastStamp: Long,
): ClipboardLinkHit? {
    val target = clipboardSchoolLink(raw) ?: return null
    if (lastTarget != null && stamp == lastStamp && clipboardTargetKey(target) == clipboardTargetKey(lastTarget)) return null
    return ClipboardLinkHit(target, stamp)
}
