package com.xjtu.toolbox.nav

import io.github.dzhz.ui.nav.ExpandOrigins
import io.github.dzhz.ui.nav.rememberPageScene
import io.github.dzhz.ui.nav.SinglePage
import io.github.dzhz.ui.nav.barePage
import io.github.dzhz.ui.nav.PageTransition
import io.github.dzhz.ui.nav.PageEntries
import io.github.dzhz.ui.nav.PageStack
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.nav.swipeBack
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.util.trace
import com.xjtu.toolbox.cache.SavedPagesHost
import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.home.RefreshHomeOnReturn
import com.xjtu.toolbox.main.LocalPidaiStage
import com.xjtu.toolbox.main.LoginGate
import com.xjtu.toolbox.main.SiteLoginHost
import com.xjtu.toolbox.main.StayOnAuthExpiry
import com.xjtu.toolbox.shell.forRoute
import com.xjtu.toolbox.shell.rememberSharedPageWallpaper
import com.xjtu.toolbox.shell.usesSharedPageWallpaper
import io.github.dzhz.ui.page.LocalPageSettling
import io.github.dzhz.ui.background.PageWallpaperHost
import io.github.dzhz.ui.glass.LocalTabRoot
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.reflect.KClass
import io.github.dzhz.ui.nav.PageFrame
import io.github.dzhz.ui.nav.PageHost
import io.github.dzhz.ui.nav.PageRoute
import io.github.dzhz.ui.nav.rootPage
import com.xjtu.toolbox.shell.LocalShellCover
import com.xjtu.toolbox.shell.ShellCover
import androidx.compose.runtime.withFrameNanos
import io.github.dzhz.ui.page.TabPageMotion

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
val LocalAppNavBack = staticCompositionLocalOf<() -> Unit> { error(CoreStrings.current.errorNavBackMissing) }

/** 横向手势归页面自己用的（翻页、网页横滚、小游戏、手账）：关掉页内右滑返回，屏幕边缘的系统返回照常。 */
private val noSwipeBack: Set<KClass<out AppRoute>> = setOf(
    AppRoute.Jiaocai1Reader::class, AppRoute.Browser::class, AppRoute.TermReport::class,
    AppRoute.GameMerge::class, AppRoute.GameBlocks::class, AppRoute.GameHop::class,
    AppRoute.GameGomoku::class, AppRoute.GameGo::class, AppRoute.GameXiangqi::class,
)

/** 返回栈此刻的顶页能不能在页内右滑返回（见 [swipeBack]）。 */
fun PageStack.allowsSwipeBack(): Boolean = size > 1 && lastOrNull()?.let { it::class !in noSwipeBack } == true

/**
 * 登记一种子页。各端只写页面本身的内容；登录门禁、壁纸、转场期间不播入场不接触摸都由这里统一带上。
 * 没登记的路由这一端就打不开。
 */
inline fun <reified T : AppRoute> PageEntries.mobilePage(
    host: MobilePageHost,
    transition: PageTransition,
    noinline content: @Composable (T) -> Unit,
) = barePage<T>(transition) { key ->
    MobilePageFrame(host, T::class, key) { content(key) }
}

/** [mobilePage] 给页面套的那一层：转场里不演入场、不接触摸、被盖住时往后退，都在组件库的 [PageFrame] 里；这里加上登录门禁和壁纸。 */
@Composable
fun MobilePageFrame(host: MobilePageHost, type: KClass<out AppRoute>, key: AppRoute, content: @Composable () -> Unit) {
    val tabRoot = LocalTabRoot.current
    val back = LocalAppNavBack.current
    val body: @Composable () -> Unit = {
        ReportSettling()
        // 性能探针：这一页的组合耗时（录 trace 时按页面类型归账）
        trace("xjtu:compose:route:${type.simpleName}") {
            // 要登录的页面先进、在页面里等登录（底栏上的那几格由壳统一套门禁；思源学堂自己在第一次取数时登）
            val gate = key.mobileRouteGate(host.isDemo, nativeTab = tabRoot, pinnedTab = false)
            // 进了页面才失效的，留在原地重登（见 [StayOnAuthExpiry]）
            val page: @Composable () -> Unit = {
                if (host.isDemo || key.loginType == null) content()
                else StayOnAuthExpiry(key, onBack = if (tabRoot) null else back, content = content)
            }
            if (gate == null) page() else LoginGate(
                type = gate.type,
                title = gate.title,
                cached = gate.showsContent(host.login.hasCredentials, host::isOnline),
                loginState = host.login,
                onBack = back,
                content = page,
            )
        }
    }
    val wallpaper = if (tabRoot || !key.usesSharedPageWallpaper()) null else rememberSharedPageWallpaper().forRoute(key)
    if (tabRoot || wallpaper == null) {
        // 底栏上的那几格由壳统一铺底、统一退
        PageFrame(type, if (tabRoot) Color.Unspecified else DzhzTheme.colors.page, content = body)
        return
    }
    val scene = rememberPageScene()
    PageWallpaperHost(
        wallpaper,
        Modifier.fillMaxSize().graphicsLayer { if (wallpaper.system) alpha = 1f - scene.depth.coerceIn(0f, 1f) },
        frostCards = key == AppRoute.Schedule,
    ) { PageFrame(type, Color.Unspecified, content = body) }
}

/**
 * 返回栈：栈底是主界面，其余子页由 [pages] 登记（见 [mobilePage]）。从卡片、圆钮打开的页从那一块放大，见组件库的 [PageHost]。
 *
 * @param screenCornerPx 屏幕圆角，页面退后缩小、从格子放大到全屏时四角要和它接上
 * @param onReturnHome 刚从某一页回到首页。挂在宿主上而不是栈底页：栈深时栈底页会退出组合，记不住从哪回来
 * @param mainContent 栈底的主界面
 */
@Composable
fun MobileNavHost(
    backStack: PageStack,
    onBack: () -> Unit,
    screenCornerPx: Float,
    onReturnHome: (AppRoute) -> Unit,
    pages: PageEntries.(expand: (KClass<out PageRoute>) -> PageTransition) -> Unit,
    mainContent: @Composable () -> Unit,
) {
    val seeThrough = rememberSharedPageWallpaper()?.system == true
    CompositionLocalProvider(LocalAppNavBack provides onBack) {
        PageHost(backStack, onBack, screenCornerPx = screenCornerPx, canSwipeBack = backStack::allowsSwipeBack) { expand ->
            rootPage<AppRoute.Main>(backStack, seeThrough) { MainCover(backStack, mainContent) }
            pages(expand)
        }
    }
    RefreshHomeOnReturn({ backStack.lastOrNull() as? AppRoute }, onReturnHome)
}

/**
 * 把子页 [route] 挂到底栏上画：与压栈用同一份条目（[pages]），所以任何子页都能放进底栏。
 * [onBack]（页面里的返回、会话丢了的退回）改为回首页；返回键本身由 `LocalTabRoot` 藏掉。
 */
@Composable
fun PageAsTab(route: AppRoute, onBack: () -> Unit, pages: PageEntries.(expand: (KClass<out PageRoute>) -> PageTransition) -> Unit) {
    CompositionLocalProvider(LocalAppNavBack provides onBack) { SinglePage(route, onBack, pages) }
}

/** 把主界面被盖住的深度交给导航栏和小岱球：导航栏据此退场、回来，子页上的悬浮球按它在底栏那颗球和停靠点之间走。 */
@Composable
private fun MainCover(backStack: PageStack, content: @Composable () -> Unit) {
    val scene = rememberPageScene()
    val stage = LocalPidaiStage.current
    DisposableEffect(scene, stage) {
        stage.mainDepth = { scene.depth.coerceIn(0f, 1f) }
        stage.mainPulled = { scene.swiping }
        // 栈深了主界面会退出组合（导航只留栈顶附近的页面）：这时它是被完全盖住的，不是没被盖
        onDispose {
            stage.mainDepth = { if (backStack.size > 1) 1f else 0f }
            stage.mainPulled = { false }
        }
    }
    val cover = remember(scene, backStack) {
        ShellCover(
            covered = { backStack.size > 1 },
            peek = { if (backStack.size == 2 && scene.swiping) 1f - scene.depth.coerceIn(0f, 1f) else 0f },
        )
    }
    CompositionLocalProvider(LocalShellCover provides cover, content = content)
}

/** 正在进场、退场的页。先显示上次内容的页等它空了再把内容放上来（见 [SavedPagesHost.awaitSettled]）。 */
private val settlingPages = mutableStateListOf<() -> Boolean>()

private suspend fun awaitPagesSettled() {
    // 最长等一秒：动画出了岔子也不能一直不给内容
    withTimeoutOrNull(1_000) { snapshotFlow { settlingPages.any { it() } }.first { !it } }
}

/** 底栏正在换页的那几份进度。 */
private val movingTabs = mutableStateListOf<TabPageMotion>()

@Composable
internal fun ReportTabMotion(motion: TabPageMotion) = DisposableEffect(motion) {
    movingTabs += motion
    onDispose { movingTabs -= motion }
}

/** 等进出页面和底栏换页的动画都播完。动画晚一帧才开始，所以先让一帧过去。 */
suspend fun awaitWindowSettled() {
    withFrameNanos { }
    awaitPagesSettled()
    snapshotFlow { movingTabs.any { it.moving } }.first { !it }
}

/**
 * 等到适合更新首页：页面动画播完，从卡片点开的那一页也已经缩回原处、回弹停稳。
 * 返回途中更新首页，卡片重组和排版会与转场挤在同一帧，返回时就卡一下（#1364）。
 */
suspend fun awaitHomeSettled() {
    awaitWindowSettled()
    // 同样最长等一秒
    withTimeoutOrNull(1_000) { snapshotFlow { ExpandOrigins.contentTransition.value }.first { it == null } }
}

@Composable
private fun ReportSettling() {
    val settling = LocalPageSettling.current
    DisposableEffect(settling) {
        val page = { settling.value }
        settlingPages += page
        SavedPagesHost.awaitSettled = ::awaitPagesSettled
        onDispose { settlingPages -= page }
    }
}
