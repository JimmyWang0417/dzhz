package com.xjtu.toolbox.desktop.notify

import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.XjtuDeepLink
import com.xjtu.toolbox.notification.ReminderMessage
import com.xjtu.toolbox.notify.ChainNotifier
import com.xjtu.toolbox.notify.DesktopNotice
import com.xjtu.toolbox.notify.DesktopNotifier
import com.xjtu.toolbox.notify.LinuxNotifier
import com.xjtu.toolbox.notify.MacNotifier
import com.xjtu.toolbox.notify.WindowsToastNotifier

/**
 * 桌面这一端的通知通道，按「点得开 → 点不开」排：
 *
 * 1. Windows 原生 Toast：带 AppUserModelID（安装器建的快捷方式），点一下按 `xjtu://` 协议激活应用；
 * 2. Linux `org.freedesktop.Notifications` / `notify-send`；
 * 3. macOS `osascript` 的 `display notification`：送得到，但由「脚本编辑器」发出，点了不会回到本应用；
 * 4. 最后才退回 AWT 托盘气泡（[DesktopSystemTray]）：哪一端都能装，但点了没有回调。
 *
 * 前三档自己判断可用性：开发机没装快捷方式、没装 D-Bus、不是 macOS 都是「不可用」，直接落到下一档，不抛异常。
 */
internal object DesktopToasts {

    /** 进程内一份：Windows Toast 要设置一次 AppUserModelID，每次新建都设一遍没有意义。 */
    val chain: DesktopNotifier by lazy {
        ChainNotifier(listOf(WindowsToastNotifier(), LinuxNotifier(), MacNotifier(), TrayBalloonNotifier))
    }

    /** 这个端现在有没有能「真的弹出去」的通道（没有就只在收纳里留一条，不假装提醒过）。 */
    fun available(): Boolean = chain.available
}

/** AWT 托盘气泡：兜底通道，点了没有回调。 */
private object TrayBalloonNotifier : DesktopNotifier {
    override val available: Boolean get() = DesktopSystemTray.canNotify

    override fun notify(notice: DesktopNotice): Boolean {
        val n = notice.sanitized()
        return DesktopSystemTray.notify(n.title, n.text)
    }
}

/**
 * 共享层的提醒 → 桌面通知。[lines] 多于一行时拼成一条正文（系统通知不展开列表）；
 * [ReminderMessage.route] 生成 `xjtu://` 深链，点通知回到对应页面。
 */
internal fun ReminderMessage.toDesktopNotice(): DesktopNotice = DesktopNotice(
    title = title,
    text = if (lines.size > 1) lines.joinToString("\n") else text,
    // 通知激活经过外部协议，不能带入内部课程、作业或公告参数。统一退回学堂入口。
    launch = XjtuDeepLink.linkFor(if (route is AppRoute.Lms) AppRoute.Lms() else route),
)
