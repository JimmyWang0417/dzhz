package com.xjtu.toolbox.shell

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.agent.PidaiOrb
import com.xjtu.toolbox.agent.PidaiStage
import com.xjtu.toolbox.agent.PidaiStageEnv
import com.xjtu.toolbox.agent.PidaiStageHost
import com.xjtu.toolbox.agent.ProactiveBubbleHost
import com.xjtu.toolbox.agent.ProactiveRules
import com.xjtu.toolbox.agent.ProactiveSource
import com.xjtu.toolbox.agent.hidesPidai
import com.xjtu.toolbox.agent.pidaiHiddenByPage
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.components.AppPageScaffold
import com.xjtu.toolbox.ui.isWideLayout

/**
 * 桌面和网页的小岱接线。这两端没有压栈导航，底栏（侧栏）一直露着：当前页是栏上某一格时它站在栏上，
 * 打开的是栏上没有的功能时跳到屏幕右边扒着。
 */
@Composable
fun rememberShellPidaiStage(nav: ShellNavState, source: ProactiveSource): PidaiStage {
    val now = rememberUpdatedState(nav)
    val chatter = rememberUpdatedState(source)
    val stage = remember { PidaiStage(voice = null, env = ShellStageEnv { chatter.value }, routeTitle = { null }, pageKey = { now.value.target }) }
    // 没有转场进度可跟，自己走一段
    val away = animateFloatAsState(if (nav.subPage() == null) 0f else 1f, tween(HOP_MS, easing = LinearEasing), label = "shellPidai")
    SideEffect { stage.mainDepth = { away.value } }
    LaunchedEffect(stage) { snapshotFlow { now.value.target }.collect {
        stage.hover = false
        ProactiveBubbleHost.clear()
    } }
    return stage
}

/** 站在栏上的那只，交给 [AppShell] 的 `barAccessory`。[openAgent] 是去整页对话。 */
@Composable
fun ShellPidaiAccessory(stage: PidaiStage, nav: ShellNavState, form: ShellBarAccessoryForm, demo: Boolean, openAgent: () -> Unit) {
    if (nav.hidesPidai()) return
    val rail = form == ShellBarAccessoryForm.RAIL
    PidaiOrb(
        voice = null,
        onTap = {
            if (ProactiveBubbleHost.message?.id == ProactiveRules.CHATTER_ID) ProactiveBubbleHost.clear()
            // 演示里没有那张卡片，和手机一样去整页
            if (demo) openAgent() else stage.tap {
                stage.hover = true
                stage.speak()
            }
        },
        onHoldStart = {},
        onHoldEnd = {},
        onBoundsChange = {},
        inRail = rail,
        anchor = stage.barAnchor,
        motion = stage.barMotion,
        strolls = !rail && !stage.hover,
    )
}

/** 扒在屏幕边上的那只，加上点开的对话卡片。画在 [AppShell] 上面，和它一样铺满窗口。 */
@Composable
fun ShellPidaiHost(stage: PidaiStage, nav: ShellNavState, demo: Boolean, open: (AppRoute) -> Unit, chat: @Composable (onNavigate: (AppRoute) -> Unit) -> Unit) {
    val wide = isWideLayout()
    PidaiStageHost(
        stage = stage,
        top = nav.subPage(),
        open = open,
        demo = demo,
        barClearance = if (wide) 0.dp else BAR_CLEARANCE,
        leftWall = !wide,
    ) { onNavigate, _ ->
        // 对话里的弹窗靠 Scaffold 画，卡片在 AppShell 外面，得自带一个；底色和留白由卡片给
        AppPageScaffold(containerColor = Color.Transparent, contentWindowInsets = WindowInsets(0)) { chat(onNavigate) }
    }
}

/** 这两端戳它只回闲话；没有截图，也不读没登记的页。 */
private class ShellStageEnv(private val source: () -> ProactiveSource) : PidaiStageEnv {
    override fun pokeLine(): String? = ProactiveRules.pickOnTap(source())?.also(ProactiveRules::markTapped)?.text
}

private fun ShellNavState.hidesPidai(): Boolean = pidaiHiddenByPage || appRoute()?.let(::hidesPidai) == true

/** 小岱此刻站在栏上。 */
internal fun ShellNavState.pidaiOnBar(): Boolean = !hidesPidai() && subPage() == null

private fun ShellNavState.appRoute(): AppRoute? = (target as? ShellTarget.App)?.route

/** 当前页不是栏上的任何一格时，它的路由。 */
internal fun ShellNavState.subPage(): AppRoute? = appRoute()?.takeIf { tabs.tabs.none { tab -> tab.target == target } }

/** 从栏上跳到屏幕边走多久。姿势要将近 300 毫秒变过去，得留够。 */
private const val HOP_MS = 420

/** 窄窗口的底栏一直在，边上那只的停靠范围到底栏上面为止。 */
private val BAR_CLEARANCE = 72.dp
