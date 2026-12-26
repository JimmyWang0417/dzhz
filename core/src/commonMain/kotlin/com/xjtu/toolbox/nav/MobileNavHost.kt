package com.xjtu.toolbox.nav

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.NonSkippableComposable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.util.trace
import com.xjtu.toolbox.home.RefreshHomeOnReturn
import com.xjtu.toolbox.main.LocalPidaiStage
import com.xjtu.toolbox.main.LoginGate
import com.xjtu.toolbox.main.SiteLoginHost
import com.xjtu.toolbox.platform.BackHandler
import com.xjtu.toolbox.shell.forRoute
import com.xjtu.toolbox.shell.rememberSharedPageWallpaper
import com.xjtu.toolbox.shell.usesSharedPageWallpaper
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.LocalPageVisible
import com.xjtu.toolbox.ui.components.PageSignal
import com.xjtu.toolbox.ui.components.PageWallpaperHost
import com.xjtu.toolbox.ui.components.excludeFromPageText
import com.xjtu.toolbox.ui.glass.LocalTabRoot
import top.yukonga.miuix.kmp.nav.core.LocalNavTransitionScope
import top.yukonga.miuix.kmp.nav.core.NavBackStack
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavEntryBuilder
import top.yukonga.miuix.kmp.nav.core.navBackStackOf
import top.yukonga.miuix.kmp.nav.transition.NavSwipeDirection
import top.yukonga.miuix.kmp.nav.transition.NavTransition
import kotlin.reflect.KClass

/** 子页外面那一层要问宿主的几件事。主导航、挂到底栏的子页、安卓一镜到底的独立窗口共用。 */
interface MobilePageHost {
    /** 站点登录（见 [LoginGate]）。 */
    val login: SiteLoginHost

    /** 是不是演示账号：演示里每一页都不用登录。 */
    val isDemo: Boolean

    /** 有没有网；读不出来返回 null，按有网处理。 */
    fun isOnline(): Boolean?
}

/**
 * 这一层页面的「返回」。凡是用 [mobilePage] 挂页面的宿主都要提供（主导航、挂到底栏的子页、一镜到底的独立窗口），
 * 页面注册处的返回拦截和登录门禁的返回键都读它。
 */
val LocalAppNavBack = staticCompositionLocalOf<() -> Unit> { error("LocalAppNavBack 未提供") }

/** 横向手势归页面自己用的（翻页、网页横滚、小游戏、手账）：关掉页内侧滑返回。 */
private val noSwipeBack: Set<KClass<out AppRoute>> = setOf(
    AppRoute.Jiaocai1Reader::class, AppRoute.Browser::class, AppRoute.TermReport::class,
    AppRoute.GameMerge::class, AppRoute.GameBlocks::class, AppRoute.GameHop::class,
    AppRoute.GameGomoku::class, AppRoute.GameGo::class, AppRoute.GameXiangqi::class,
)

/** 这种页面能不能侧滑返回；null = 用导航的默认。 */
fun swipeDismissOf(type: KClass<out AppRoute>): NavSwipeDirection? =
    if (type in noSwipeBack) NavSwipeDirection.None else null

/**
 * 登记一种子页。各端只写页面本身的内容；登录门禁、壁纸、转场期间不播入场不接触摸、侧滑返回都由这里统一带上。
 * 没登记的路由这一端就打不开。
 */
inline fun <reified T : AppRoute> NavEntryBuilder.mobilePage(
    host: MobilePageHost,
    transition: NavTransition,
    noinline content: @Composable (T) -> Unit,
) = entry<T>(transition = transition, swipeDismiss = swipeDismissOf(T::class)) { key ->
    MobilePageFrame(host, T::class, key) { content(key) }
}

/** [mobilePage] 给页面套的那一层。转场期间（含放大、平移、返回）不播控件入场、停常驻循环，页面画面在转场里保持不动。 */
// 不许跳过重组：下面的 originOf 读的是普通表，参数没变也要重读，否则返回拦截会停在上次进栈的样子
@NonSkippableComposable
@Composable
fun MobilePageFrame(host: MobilePageHost, type: KClass<out AppRoute>, key: AppRoute, content: @Composable () -> Unit) {
    // 预测性返回只给「划入划出」的子页（#736）：从首页卡片放大进来的页跟手缩回卡片观感很差，
    // 有起点时注册普通 BackHandler 抢在 NavDisplay 的预测式回调前面——返回键照常弹栈，只是不跟手。
    // 底栏里的页返回归壳级回调管（LocalTabRoot），不在这里截。originOf 是压栈时写、返回时清的
    // 普通表，页面成为栈顶必然重组，读到的值总与本次进栈方式一致。
    if (!LocalTabRoot.current && ExpandOrigins.originOf(type) != null) {
        BackHandler(onBack = LocalAppNavBack.current)
    }
    // 性能探针：这一页的组合耗时（录 trace 时按页面类型归账）
    trace("xjtu:compose:route:${type.simpleName}") {
        StableNavScope {
            SettlingGate {
                val tabRoot = LocalTabRoot.current
                val back = LocalAppNavBack.current
                // 要登录的页面先进、在页面里等登录（底栏上的那几格由壳统一套门禁；思源学堂自己在第一次取数时登）
                val gate = key.mobileRouteGate(host.isDemo, nativeTab = tabRoot, pinnedTab = false)
                val body: @Composable () -> Unit = if (gate == null) content else {
                    {
                        LoginGate(
                            type = gate.type,
                            title = gate.title,
                            cached = gate.showsContent(host.login.hasCredentials, host::isOnline),
                            loginState = host.login,
                            onBack = back,
                            content = content,
                        )
                    }
                }
                if (tabRoot || !key.usesSharedPageWallpaper()) {
                    body()
                } else {
                    val wallpaper = rememberSharedPageWallpaper().forRoute(key)
                    val navScope = LocalNavTransitionScope.current
                    PageWallpaperHost(
                        wallpaper,
                        Modifier.fillMaxSize().graphicsLayer {
                            if (wallpaper?.system == true) alpha = 1f - navScope.relativeDepth.coerceIn(0f, 1f)
                        },
                        frostCards = key == AppRoute.Schedule,
                    ) { body() }
                }
            }
        }
    }
}

/** 放大转场按页面类型缓存：每次重组换新对象会让页面元数据跟着变。 */
@Composable
fun rememberExpandTransitions(screenCornerPx: Float): (KClass<out AppRoute>) -> NavTransition {
    val transitions = remember(screenCornerPx) { mutableMapOf<KClass<out AppRoute>, NavTransition>() }
    return { type -> transitions.getOrPut(type) { expandFromOrigin(type, screenCornerPx) } }
}

/**
 * 返回栈：栈底是主界面，其余子页由 [pages] 登记（见 [mobilePage]）。转场用 miuix-nav 默认，首页格子进来的页面从那一格放大。
 *
 * @param screenCornerPx 屏幕圆角，页面退后缩小、从格子放大到全屏时四角要和它接上
 * @param onReturnHome 刚从某一页回到首页。挂在宿主上而不是栈底页：栈深时栈底页会退出组合，记不住从哪回来
 * @param mainContent 栈底的主界面
 */
@Composable
fun MobileNavHost(
    backStack: NavBackStack,
    onBack: () -> Unit,
    screenCornerPx: Float,
    onReturnHome: (AppRoute) -> Unit,
    pages: NavEntryBuilder.(expand: (KClass<out AppRoute>) -> NavTransition) -> Unit,
    mainContent: @Composable () -> Unit,
) {
    val expand = rememberExpandTransitions(screenCornerPx)
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalAppNavBack provides onBack) {
            NavDisplay(backStack = backStack, onBack = onBack) {
                entry<AppRoute.Main> { StableNavScope { MainEntry(backStack, mainContent) } }
                pages(expand)
            }
        }
        ExpandOriginPopOverlay(screenCornerPx)
    }
    TrackSystemMotion()
    RefreshHomeOnReturn({ backStack.lastOrNull() as? AppRoute }, onReturnHome)
}

/**
 * 把子页 [route] 挂到底栏上画：与压栈用同一份条目（[pages]），所以任何子页都能放进底栏。
 * [onBack]（页面里的返回、会话丢了的退回）改为回首页；返回键本身由 `LocalTabRoot` 藏掉。
 */
@Composable
fun PageAsTab(route: AppRoute, onBack: () -> Unit, pages: NavEntryBuilder.(expand: (KClass<out AppRoute>) -> NavTransition) -> Unit) {
    // 只有一页的返回栈：miuix 不公开单独取条目的接口
    val stack = remember(route) { navBackStackOf(route) }
    CompositionLocalProvider(LocalAppNavBack provides onBack) {
        NavDisplay(backStack = stack, onBack = onBack) { pages { TabPageTransition } }
    }
}

/** 栈底的主界面：被盖住时算不可见，并按盖住的深度压暗。 */
@Composable
private fun MainEntry(backStack: NavBackStack, mainContent: @Composable () -> Unit) {
    val navScope = LocalNavTransitionScope.current
    // 上面的页缩回去时还算盖着，落定才恢复
    val covered by remember(navScope) { derivedStateOf { navScope.relativeDepth > 0.001f } }
    // 被上面的页盖住时算不可见：液态背景这些循环动画要停下，
    // 否则它每帧都让整页玻璃重画，正好和转场抢时间。信号对象不换，只换里面的值（见 PageSignal）
    val visible = remember(navScope, backStack) {
        PageSignal { backStack.size <= 1 && !covered }
    }
    val systemWallpaper = rememberSharedPageWallpaper()?.system == true
    // 主界面被盖住的深度交给小岱球：子页上的悬浮球按它在底栏那颗球和停靠点之间走
    val pidaiStage = LocalPidaiStage.current
    DisposableEffect(navScope, pidaiStage) {
        pidaiStage.mainDepth = { navScope.relativeDepth.coerceIn(0f, 1f) }
        // 栈深了主界面会退出组合（导航只留栈顶附近的页面）：这时它是被完全盖住的，不是没被盖。
        // 归零的话悬浮球会回到底栏那颗的位置并完全透明，第二层及更深的子页就看不到小岱了
        onDispose { pidaiStage.mainDepth = { if (backStack.size > 1) 1f else 0f } }
    }
    // 被子页盖着时整棵不算「这页看得见的字」：否则小岱读子页时把底下首页的卡片一起读进去
    val hiddenUnder = covered || backStack.size > 1
    Box(
        Modifier.fillMaxSize().graphicsLayer {
            if (systemWallpaper) alpha = 1f - navScope.relativeDepth.coerceIn(0f, 1f)
        }.excludeFromPageText(hiddenUnder),
    ) {
        CompositionLocalProvider(
            LocalPageVisible provides visible,
        ) { mainContent() }
        // 压暗由这一页被盖住的深度现算：页面落定时深度必为 0，不会残留
        Box(
            Modifier.fillMaxSize().drawBehind {
                if (!ExpandOrigins.coveredFromOrigin.value) return@drawBehind
                // 跟飞回那一块的进度走（见 recedeDepth），落地时正好不压暗，不在结束那帧一下子变亮
                val dim = ButtonZoom.RECEDE_DIM * ButtonZoom.recedeDepth(navScope.relativeDepth).coerceIn(0f, 1f)
                if (dim > 0f) drawRect(Color.Black.copy(alpha = dim))
            },
        )
    }
}

/** 打开和返回都使用同一个源卡片叠加层，与目标页双向渐变。 */
@Composable
fun ExpandOriginPopOverlay(screenCornerPx: Float) {
    // 自适应刷新率下没人声明就按低档出帧（实测 30 帧）：转场在跑时每帧重画这一层，替整段转场要高帧率
    if (ExpandOrigins.contentTransition.value != null) {
        Box(
            Modifier.fillMaxSize()
                .preferredFrameRate(FrameRateCategory.High)
                .drawBehind { ExpandOrigins.contentTransition.value?.progress },
        )
    }
    OriginContentOverlay(screenCornerPx, AppCardColor)
}
