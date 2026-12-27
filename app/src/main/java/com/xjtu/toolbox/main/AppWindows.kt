package com.xjtu.toolbox.main

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.xjtu.toolbox.nav.AppRoute

/**
 * 一个显示页面的窗口：主界面，或者某个一镜到底的独立页（`SeamlessPageActivity`）。
 * [currentRoute] 是这个窗口栈顶的页面（主界面露着时是 [AppRoute.Main]）。
 */
@Stable
internal class AppWindow(
    val id: String,
    val router: AppRouter,
    /** 这个窗口自己的转场起点与状态（主界面用 [io.github.dzhz.ui.nav.ExpandOrigins.mainScope]）。 */
    val originScope: io.github.dzhz.ui.nav.ExpandOrigins.Scope,
    val currentRoute: () -> AppRoute,
) {
    val isMain: Boolean get() = id == MAIN

    companion object {
        /** 主界面窗口的 [id]。待重开的页面、插件覆盖层没写窗口时都归它。 */
        const val MAIN = com.xjtu.toolbox.auth.AppLoginState.PendingRetry.MAIN_WINDOW
    }
}

/**
 * 进程里同一时刻只有一个窗口在前台，全局入口一律交给它：插件跳转、「打开插件管理」、
 * 网络切换后的重登、「密码可能已变更」弹窗，以及卡片放大转场的起点（[io.github.dzhz.ui.nav.ExpandOrigins]）。
 *
 * 不能认「最后一个组合到的那个」：主界面被一镜到底的窗口盖住时还活着，副作用照样在跑；
 * 独立页关掉之后，它绑上去的回调也不会自己解开。所以按 resume 换手：哪个窗口回到前台，就由哪个窗口接。
 */
internal object AppWindows {
    var active by mutableStateOf<AppWindow?>(null)
        private set

    fun isActive(id: String): Boolean = active?.id == id

    fun activate(window: AppWindow) {
        active = window
        io.github.dzhz.ui.nav.ExpandOrigins.activate(window.originScope)
        val router = window.router
        com.xjtu.toolbox.plugin.PluginLauncher.openRoute = { id, page -> router.open(AppRoute.Plugin(id, page)) }
        com.xjtu.toolbox.plugin.PluginLauncher.openDetail = { id -> router.open(AppRoute.PluginDetail(id)) }
        com.xjtu.toolbox.plugin.PluginLauncher.openWeb = { id -> router.open(AppRoute.PluginWeb(id)) }
        com.xjtu.toolbox.plugin.PluginLauncher.openTools = { id -> router.open(AppRoute.PluginTools(id)) }
    }

    fun release(window: AppWindow) {
        if (active !== window) return
        active = null
        com.xjtu.toolbox.plugin.PluginLauncher.openRoute = null
        com.xjtu.toolbox.plugin.PluginLauncher.openDetail = null
        com.xjtu.toolbox.plugin.PluginLauncher.openWeb = null
        com.xjtu.toolbox.plugin.PluginLauncher.openTools = null
    }
}

/** 登记 [window]：回到前台时接管全局入口，退出组合时交出去。 */
@Composable
internal fun RegisterAppWindow(window: AppWindow) {
    LifecycleResumeEffect(window) {
        AppWindows.activate(window)
        onPauseOrDispose { }
    }
    DisposableEffect(window) { onDispose { AppWindows.release(window) } }
}

/**
 * 一镜到底的窗口里要去底栏上的页面、要切底栏格或回主界面：这些只在主界面上成立，
 * 独立页关掉，由主界面接着做（和主界面里从子页去底栏页一样：子页收起，切到那一格）。
 */
internal object MainHandoff {
    sealed interface Request {
        data class Route(val route: AppRoute) : Request
        class Seat(val request: com.xjtu.toolbox.library.LibraryFocus.Request) : Request
        data class Tab(val tab: BottomTab) : Request
    }

    var pending by mutableStateOf<Request?>(null)
}
