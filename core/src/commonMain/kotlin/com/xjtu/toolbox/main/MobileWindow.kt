package com.xjtu.toolbox.main

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import com.xjtu.toolbox.agent.PidaiStage
import com.xjtu.toolbox.agent.feedPidaiTouch
import com.xjtu.toolbox.nav.AgentSettingsRequest
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.LocalOpenAgentSettings
import com.xjtu.toolbox.ui.LocalIsWideLayout
import com.xjtu.toolbox.ui.calculateIsWideLayout
import com.xjtu.toolbox.ui.components.LocalReducedEffects
import com.xjtu.toolbox.ui.glass.LocalGlassStyle
import top.yukonga.miuix.kmp.nav.core.NavBackStack

/** 底栏选中的那一格，跟着会话存盘恢复。演示账号每次从头来，默认的那格演示里没有就回首页。 */
@Composable
fun rememberMainTabs(defaultTab: () -> String, barIds: () -> List<String>, demo: Boolean): MainTabState {
    val tabs = if (!demo) rememberSaveable(saver = MainTabState.Saver) {
        MainTabState(defaultTab())
    } else remember {
        MainTabState(defaultTab()).apply {
            val tab = BarTab.barOf(barIds()).firstOrNull { it.id == selectedId }
            if (!isDemoTabAvailable(tab)) jumpHome()
        }
    }
    // 启动意图在主界面收集设置之前就要按底栏分流，这里先填一次
    remember(tabs) { tabs.bar = BarTab.barOf(barIds()) }
    return tabs
}

/** 首页和小岱以外，底栏当前那一格的名字；小岱据此知道「这一页」叫什么。首页上点球是直接进小岱页，没有「这一页」；小岱页自己也不算。 */
fun MainTabState.pidaiTabTitle(): String? =
    bar.firstOrNull { it.id == selectedId && it.core != BottomTab.HOME && it.core != BottomTab.PIDAI }?.label

/** 栈顶子页；主界面露着时为 null。 */
@Composable
fun rememberTopSubRoute(backStack: NavBackStack): State<AppRoute?> = remember(backStack) {
    derivedStateOf { (backStack.lastOrNull() as? AppRoute)?.takeIf { it != AppRoute.Main } }
}

/**
 * 一镜到底的独立页要去底栏页 / 切 tab / 回主界面时（[MobileHandoff]）：独立页已经关掉，这里接着做。
 * 登录恢复落定前（[ready] 为 false）不动，和启动意图一个规矩。
 */
@Composable
fun MainHandoffEffect(ready: Boolean, router: AppRouter) {
    LaunchedEffect(MobileHandoff.pending, ready) {
        val request = MobileHandoff.pending ?: return@LaunchedEffect
        if (!ready) return@LaunchedEffect
        MobileHandoff.pending = null
        when (request) {
            is MobileHandoff.Request.Route -> router.open(request.route)
            is MobileHandoff.Request.Tab -> router.selectTab(request.tab)
        }
    }
}

/** 每个窗口都要往下传的几样：宽屏判断（在根部算一次，保证同一帧各处结论一致）、界面风格、小岱卡「去设置」怎么走。 */
@Composable
fun ProvideMobileWindow(router: AppRouter, glassStyle: Boolean, reducedEffects: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalOpenAgentSettings provides {
            // 小岱卡未配置提示的跳转（#728）：先挂上「进设置页」的请求，再走小岱；子页上会弹大半屏
            if (router.canOpen(AppRoute.Agent)) {
                AgentSettingsRequest.request()
                router.open(AppRoute.Agent)
            }
        },
        LocalIsWideLayout provides calculateIsWideLayout(),
        LocalGlassStyle provides glassStyle,
        LocalReducedEffects provides reducedEffects,
        content = content,
    )
}

/**
 * 主窗口里几层东西的上下顺序：导航（连同 [pages] 里画的覆盖层）在最下面；小岱的悬浮球和大半屏（[pidai]）盖在所有页面之上；
 * [abovePidai] 再往上；全 App 的短提示在最上面，主界面露着时让开底栏。
 */
@Composable
fun MobileWindowLayers(
    router: AppRouter,
    tabs: MainTabState,
    stage: PidaiStage,
    /** 此刻的栈顶子页，见 [rememberTopSubRoute]；要能随时读到最新值，所以传函数。 */
    topRoute: () -> AppRoute?,
    pages: @Composable () -> Unit,
    pidai: @Composable () -> Unit,
    abovePidai: @Composable () -> Unit = {},
) {
    // 在首页以外（子页、别的底栏页）要打开小岱：弹大半屏，不整页跳
    SideEffect {
        router.pidaiOverlay = {
            val elsewhere = topRoute() != null || tabs.selectedId != BottomTab.HOME.name
            if (elsewhere) stage.hover = true
            elsewhere
        }
    }
    ProvidePidaiStage(stage) {
        // 别在这里套 Scaffold 给弹窗当宿主：SubcomposeLayout 会让整棵导航树被丢弃重建。
        // 外面这层 Box 喂手指位置给屁岱的眼睛，全 App 所有页面都算
        Box(Modifier.fillMaxSize().feedPidaiTouch()) { pages() }
        pidai()
        abovePidai()
        BriefMessageHost(dockVisible = topRoute() == null)
    }
}
