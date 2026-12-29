package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.Log
import java.awt.Desktop
import java.net.URI

/**
 * macOS 上的 `xjtu://` 激活。
 *
 * macOS 不像 Windows / Linux 那样把协议链接作为命令行参数交给新进程：LaunchServices 对同一个 `.app` 只会有一个实例，
 * 链接以 Apple Event 送进**已在运行**的进程（没在运行就先启动它，事件在启动后送到），AWT 把它转成
 * [Desktop.setOpenURIHandler] 的回调。所以单实例与协议激活在 macOS 上是同一件事：回调里解出路由，交给正在运行的这一个实例。
 *
 * 链接按不可信输入处理，走和命令行同一个解析（[DesktopActivation.parse]，`XjtuDeepLink` 白名单）；认不出来的丢掉。
 */
internal object DesktopOpenUri {

    private const val TAG = "DesktopOpenUri"

    /** 链接 → 路由；不在白名单里返回 `null`。 */
    fun route(uri: URI): AppRoute? =
        (DesktopActivation.parse(arrayOf(uri.toString())) as? ActivationCommand.Open)?.route

    /**
     * 装上回调，返回是否装上了。非 macOS、无头环境、AWT 不支持时什么都不做（`setOpenURIHandler` 在不支持的平台会抛异常，所以先问）。
     * 越早装越好，但不必赶在窗口之前：JDK 会把先到的事件排队，装上时补发。
     */
    fun install(
        onOpen: (AppRoute) -> Unit,
        mac: Boolean = System.getProperty("os.name").orEmpty().startsWith("Mac", ignoreCase = true),
        register: ((URI) -> Unit) -> Boolean = ::registerWithAwt,
    ): Boolean {
        if (!mac) return false
        return register { uri ->
            val route = route(uri)
            if (route == null) Log.w(TAG, "丢掉一条认不出的 xjtu 链接") else onOpen(route) // l10n-ignore
        }
    }

    private fun registerWithAwt(handler: (URI) -> Unit): Boolean = try {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.APP_OPEN_URI)) {
            Desktop.getDesktop().setOpenURIHandler { handler(it.uri) }
            true
        } else {
            false
        }
    } catch (e: Exception) {
        Log.w(TAG, "装不上 OpenURI 回调：${e.javaClass.simpleName} ${e.message}") // l10n-ignore
        false
    }
}
