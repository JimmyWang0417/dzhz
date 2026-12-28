package com.xjtu.toolbox.main

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.xjtu.toolbox.agent.PidaiStage
import com.xjtu.toolbox.home.AppServices
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.components.LocalPidaiPageHost
import com.xjtu.toolbox.ui.components.PidaiPageContext

val LocalPidaiStage = staticCompositionLocalOf<PidaiStage> { error("PidaiStage 没装") }

/**
 * 装上这个窗口的小岱：本窗口的页面登记时记下它（[LocalPidaiPageHost]），
 * 窗口回到前台时把它设为当前窗口，小岱读页面只读它这边的。窗口销毁时撤下，回到上一个窗口。
 */
@Composable
fun ProvidePidaiStage(stage: PidaiStage, content: @Composable () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(stage, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) PidaiPageContext.activate(stage)
        }
        // 已经在前台时 addObserver 会立刻补发 ON_RESUME
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            PidaiPageContext.deactivate(stage)
        }
    }
    CompositionLocalProvider(
        LocalPidaiStage provides stage,
        LocalPidaiPageHost provides stage,
        content = content,
    )
}

/**
 * 小岱问「这是哪一页」时报的页名；[route] 为 null 是栈底主界面，报底栏当前那一格（[tabTitle]）。
 * 带参数的深链路由（思源某门课、某个活动）和目录里那条不相等：先按相等找，再按路由类型找。
 */
fun pidaiPageTitle(route: AppRoute?, tabTitle: () -> String?): String? {
    if (route == null) return tabTitle()
    return (AppServices.all.firstOrNull { it.route == route }
        ?: AppServices.all.firstOrNull { it.route::class == route::class })?.title
        ?: fallbackRouteTitle(route)
}

/** 不在 [AppServices.all] 里的压栈页，兜底页名。 */
private fun fallbackRouteTitle(route: AppRoute): String? = when (route) {
    AppRoute.Inbox -> "消息"
    AppRoute.Plugins -> "插件"
    is AppRoute.PluginDetail -> "插件详情"
    is AppRoute.PluginWeb -> "插件网页"
    is AppRoute.PluginTools -> "插件工具"
    is AppRoute.Plugin -> "插件"
    is AppRoute.NoticeDetail -> "通知详情"
    is AppRoute.CommunityPost -> "社区帖子"
    is AppRoute.CampusMap -> "校园地图"
    AppRoute.Jiaocai1 -> "教材全文"
    is AppRoute.Jiaocai1Reader -> route.title.ifBlank { "教材阅读" }
    else -> null
}
