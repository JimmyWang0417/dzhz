package com.xjtu.toolbox.nav

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.reflect.KClass
import io.github.dzhz.ui.nav.OriginContentOverlay
import io.github.dzhz.ui.nav.expandFromOrigin
import io.github.dzhz.ui.motion.TrackSystemMotion
import kotlinx.coroutines.flow.first
import top.yukonga.miuix.kmp.nav.core.*
import top.yukonga.miuix.kmp.nav.transition.NavTransition
import top.yukonga.miuix.kmp.nav.transition.NavTransitionScope

/** Both mobile hosts use the same entry keys, gesture controller and origin transition cache. */
@Composable
fun MobileNavDisplay(
    backStack: NavBackStack,
    back: () -> Unit,
    main: @Composable () -> Unit,
    overlay: @Composable (Float) -> Unit = { MobileOriginOverlay(it) },
    pages: NavEntryBuilder.((KClass<out AppRoute>) -> NavTransition) -> Unit,
) {
    val screenCornerPx = io.github.dzhz.ui.platform.LocalWindowCornerRadiusPx.current
    val transitions = remember(screenCornerPx) { mutableMapOf<KClass<out AppRoute>, NavTransition>() }
    Box(Modifier.fillMaxSize()) {
        NavDisplay(backStack = backStack, onBack = back) {
            entry<AppRoute.Main> { StableNavScope(main) }
            pages { type -> transitions.getOrPut(type) { expandFromOrigin(type, screenCornerPx) } }
        }
        overlay(screenCornerPx)
    }
    TrackSystemMotion()
}

@Composable
fun MobileOriginOverlay(screenCornerPx: Float) {
    OriginContentOverlay(screenCornerPx, io.github.dzhz.ui.surface.AppCardColor)
}

/**
 * miuix-nav 每次重组都给每个条目新建一份 [NavTransitionScope]，经 [LocalNavTransitionScope] 往下传。
 * Local 一换值，条目里所有子组合（页签插槽、懒列表的项、BoxWithConstraints）下一次重组都不能跳过——
 * 入栈、出栈时连栈底常驻的几个页签一起整页重跑。这里换成每个条目一个、终身不变的转发对象：
 * 读到的始终是库最新给的那份，往下传的 Local 值不再变。
 */
@Composable
fun StableNavScope(content: @Composable () -> Unit) {
    val live = androidx.compose.runtime.rememberUpdatedState(LocalNavTransitionScope.current)
    val stable = remember { ForwardingNavTransitionScope(live) }
    androidx.compose.runtime.CompositionLocalProvider(LocalNavTransitionScope provides stable, content = content)
}

@androidx.compose.runtime.Stable
private class ForwardingNavTransitionScope(
    private val live: androidx.compose.runtime.State<NavTransitionScope>,
) : NavTransitionScope {
    override val relativeDepth get() = live.value.relativeDepth
    override val role get() = live.value.role
    override val change get() = live.value.change
    override val gesture get() = live.value.gesture
    override val isRunning get() = live.value.isRunning
    override val settle get() = live.value.settle
    override val layoutSize get() = live.value.layoutSize
    override val layoutDirection get() = live.value.layoutDirection
    override val density get() = live.value.density
}

/** 正在进场、退场的页。先显示上次内容的页等它空了再把内容放上来（见 [com.xjtu.toolbox.cache.SavedPagesHost.awaitSettled]）。 */
private val settlingPages = mutableStateListOf<() -> Boolean>()

private suspend fun awaitPagesSettled() {
    // 最长等一秒：动画出了岔子也不能一直不给内容
    kotlinx.coroutines.withTimeoutOrNull(1_000) {
        snapshotFlow { settlingPages.any { it() } }.first { !it }
    }
}

@Composable
fun SettlingGate(content: @Composable () -> Unit) {
    val navScope = LocalNavTransitionScope.current
    // relativeDepth < 0：这一页正在进场或退场；被上面的页盖住（> 0）不算
    val settling by remember(navScope) { derivedStateOf { navScope.relativeDepth < -0.001f } }
    DisposableEffect(navScope) {
        val page = { settling }
        settlingPages += page
        com.xjtu.toolbox.cache.SavedPagesHost.awaitSettled = ::awaitPagesSettled
        onDispose {
            settlingPages -= page
            if (settlingPages.isEmpty()) com.xjtu.toolbox.cache.SavedPagesHost.awaitSettled = {}
        }
    }
    // 转场开始、落定时只换信号里的值，不换 Local 的值：后者会让这一页所有子组合（插槽、列表项）整体重跑
    val outerEnter = io.github.dzhz.ui.page.LocalEnterAnimations.current
    val enter = remember(navScope, outerEnter) {
        io.github.dzhz.ui.page.PageSignal { !settling && outerEnter.value }
    }
    val settlingSignal = remember(navScope) { io.github.dzhz.ui.page.PageSignal { settling } }
    // 被上面的子页盖住（> 0）就不算看得见：和栈底主界面同一个口径。否则盖在下面的子页仍报「我在显示」，
    // 小岱读「这一页」可能读到它；页内的常驻动画也不必在底下空转
    val covered by remember(navScope) { derivedStateOf { navScope.relativeDepth > 0.001f } }
    val outerVisible = io.github.dzhz.ui.page.LocalPageVisible.current
    val visible = remember(navScope, outerVisible) {
        io.github.dzhz.ui.page.PageSignal { outerVisible.value && !covered }
    }
    androidx.compose.runtime.CompositionLocalProvider(
        io.github.dzhz.ui.page.LocalEnterAnimations provides enter,
        io.github.dzhz.ui.page.LocalPageSettling provides settlingSignal,
        io.github.dzhz.ui.page.LocalPageVisible provides visible,
    ) {
        // 进场、退场途中这一页不接触摸：转场只改画出来的样子，命中区域还是整屏原位，
        // 页面缩回卡片的路上点屏幕，会点中它原位置上的按钮
        Box(
            Modifier.fillMaxSize().pointerInput(navScope) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        if (settling) event.changes.forEach { it.consume() }
                    }
                }
            },
        ) { content() }
    }
}
