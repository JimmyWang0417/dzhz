package com.xjtu.toolbox.sharedview

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjtu.toolbox.agent.feedPidaiTouch
import com.xjtu.toolbox.auth.AuthExpiryHandler
import com.xjtu.toolbox.auth.LocalAppLoginState
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.auth.MfaDialogHost
import com.xjtu.toolbox.auth.ProcessLoginState
import com.xjtu.toolbox.auth.handleAuthExpired
import com.xjtu.toolbox.data.AppearanceSettings
import com.xjtu.toolbox.data.CredentialStore
import com.xjtu.toolbox.game.board.LeaderboardHost
import com.xjtu.toolbox.main.AppRouter
import com.xjtu.toolbox.main.AppWindow
import com.xjtu.toolbox.main.AppWindowActivity
import com.xjtu.toolbox.main.ApplySystemWallpaperAfterTransition
import com.xjtu.toolbox.main.BarTab
import com.xjtu.toolbox.main.BottomTab
import com.xjtu.toolbox.main.MainHandoff
import com.xjtu.toolbox.main.MainTabState
import com.xjtu.toolbox.main.RegisterAppWindow
import com.xjtu.toolbox.main.WindowOverlays
import com.xjtu.toolbox.nav.AppNavigator
import com.xjtu.toolbox.nav.AppPageDeps
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.ExpandOriginPopOverlay
import com.xjtu.toolbox.nav.appPageEntries
import com.xjtu.toolbox.nav.appRouteOf
import com.xjtu.toolbox.nav.expandFromOrigin
import com.xjtu.toolbox.nav.refreshHomeAfterLeaving
import com.xjtu.toolbox.shell.forRoute
import com.xjtu.toolbox.shell.rememberSharedPageWallpaper
import com.xjtu.toolbox.ui.LocalIsWideLayout
import com.xjtu.toolbox.ui.calculateIsWideLayout
import com.xjtu.toolbox.ui.glass.LocalGlassStyle
import com.xjtu.toolbox.ui.glass.coui.couiBackdrop
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.rememberNavBackStack
import top.yukonga.miuix.kmp.nav.transition.NavTransition
import kotlin.reflect.KClass

/**
 * 「一镜到底」的通用页面宿主：ROM 声明支持金标联盟 SharedViewKit 时，卡片点开后由
 * [KitOneTake] 用系统级 Activity 转场启动本页；不支持或用户关掉时不会走到这里（压普通 Compose 路由）。
 *
 * 这是一个和主界面平级的窗口，不是主界面的附属：
 * - 窗口级的规矩（锁竖屏、换版不还原、按键防闪退、同窗口覆盖层、菜单材质、高帧率）和主界面同一份，见 [AppWindowActivity]；
 * - 页面、二级跳转、登录门禁、MFA、付款码、排行榜都复用主界面那一套（`appPageEntries`、`AppRouter`），
 *   会话来自进程级的 [ProcessLoginState]，不复制 SessionManager；
 * - 全局入口按「谁在前台谁接」交接（[RegisterAppWindow]）：插件跳转、待重开的页面、网络切换后的重登、密码失效弹窗；
 * - 只在主界面成立的事交回主界面：去底栏上的页面、切 tab（窗口关掉，由主界面切过去，见 [MainHandoff]）；
 *   问小岱就地弹出大半屏。
 */
class SeamlessPageActivity : AppWindowActivity() {

    /** 这个窗口的身份（`AppWindow.id`）：转屏、改字号重建时沿用，待重开的页面、插件页才认得回来。 */
    private lateinit var windowId: String

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val route = appRouteOf(intent.getStringExtra(EXTRA_ROUTE_ID).orEmpty())
        if (route == null) {
            finish()
            return
        }
        windowId = restoredState?.getString(KEY_WINDOW_ID) ?: "seamless:${java.util.UUID.randomUUID()}"
        setWindowContent {
            SeamlessPageHost(
                initialRoute = route,
                windowId = windowId,
                onExit = ::finish,
                onHandOff = ::finishIntoMain,
            )
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::windowId.isInitialized) outState.putString(KEY_WINDOW_ID, windowId)
    }

    /**
     * 交回主界面去切 tab / 开底栏页时关窗：不播缩回卡片的返回动画（主界面马上就不在首页那一格了，
     * 缩回去的那个位置已经不对），淡出露出主界面。
     */
    private fun finishIntoMain() {
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, android.R.anim.fade_in, android.R.anim.fade_out)
            finish()
        } else {
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        }
    }

    companion object {
        private const val EXTRA_ROUTE_ID = "seamless_route_id"
        private const val KEY_WINDOW_ID = "seamless_window_id"

        /** [route] 的 `id` 能经 [appRouteOf] 还原（带参数的路由也是），所以只传字符串。 */
        fun intent(context: Context, route: AppRoute): Intent =
            Intent(context, SeamlessPageActivity::class.java).putExtra(EXTRA_ROUTE_ID, route.id)
    }
}

@Composable
private fun SeamlessPageHost(initialRoute: AppRoute, windowId: String, onExit: () -> Unit, onHandOff: () -> Unit) {
    val context = LocalContext.current
    val viewModel = remember { ProcessLoginState.get(context) }
    val loginState = viewModel.loginState
    // 这个窗口属于打开它的那个账号：进了演示、切号（含正在切）就关掉。页面和它们的 ViewModel 跟着窗口一起走，
    // 不会带着上一个账号的数据留到新账号底下（主界面靠 AccountPageScope 按账号重建，这里直接关窗）
    val openedFor = remember { loginState.accountId }
    if (com.xjtu.toolbox.dev.DemoOptions.demo || viewModel.accountManager.identityChanging || loginState.accountId != openedFor) {
        LaunchedEffect(Unit) {
            releaseWindowState(windowId, loginState)
            onExit()
        }
        return
    }
    SeamlessWindow(initialRoute, windowId, onExit, onHandOff)
}

@Composable
private fun SeamlessWindow(initialRoute: AppRoute, windowId: String, onExit: () -> Unit, onHandOff: () -> Unit) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val viewModel = remember { ProcessLoginState.get(context) }
    val loginState = viewModel.loginState
    val credentialStore = viewModel.credentialStore
    val scope = rememberCoroutineScope()
    val exit by rememberUpdatedState(onExit)
    val handOffExit by rememberUpdatedState(onHandOff)

    val backStack = rememberNavBackStack<AppRoute>(initialRoute)
    val topRoute by remember(backStack) { derivedStateOf { backStack.lastOrNull() as? AppRoute ?: initialRoute } }
    LocalActivity.current?.window?.let { window ->
        val wallpaper = rememberSharedPageWallpaper().forRoute(topRoute)
        ApplySystemWallpaperAfterTransition(window, wallpaper?.system == true)
    }
    val hostView = LocalView.current
    val navigator = remember(backStack, hostView) { AppNavigator(backStack, hostView) }
    // 底栏和主界面读同一份设置：router 据此认出「这一页在主界面是底栏格」，交回主界面去切
    val tabs = remember { MainTabState(BottomTab.HOME.name) }
    val barIds by AppearanceSettings.get(context).bottomTabs.collectAsStateWithLifecycle()
    remember(tabs, barIds) { tabs.bar = BarTab.barOf(barIds) }
    val router = remember(navigator, tabs) {
        AppRouter(navigator, tabs, loginState, credentialStore, appContext)
    }
    SideEffect {
        router.offMain = { request ->
            MainHandoff.pending = request
            handOffExit()
        }
    }
    val back: () -> Unit = {
        if (backStack.size > 1) navigator.popBackStack() else exit()
    }

    val originScope = remember { com.xjtu.toolbox.nav.ExpandOrigins.newScope() }
    val window = remember(router) { AppWindow(windowId, router, originScope) { topRoute } }
    RegisterAppWindow(window)
    WindowLifetime(window, loginState, router, topRoute = { topRoute })

    var webVpnJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val openWithWebVpn: (String) -> Unit = { url ->
        if (router.canOpen(AppRoute.Browser(url))) {
            webVpnJob?.cancel()
            webVpnJob = scope.launch {
                if (loginState.ensureWebVpnClient() != null) router.open(AppRoute.Browser(url))
            }
        }
    }

    val navStyle by AppearanceSettings.get(context).navBarStyle.collectAsStateWithLifecycle()
    val reducedEffects by AppearanceSettings.get(context).reducedEffects.collectAsStateWithLifecycle()
    val screenCornerPx = com.xjtu.toolbox.nav.rememberScreenCornerPx()
    val transitions = remember(screenCornerPx) { mutableMapOf<KClass<out AppRoute>, NavTransition>() }

    androidx.compose.runtime.CompositionLocalProvider(
        LocalAppLoginState provides loginState,
        // 页面注册处和登录门禁读这一层的「返回」：只剩一页时是关掉这个窗口
        com.xjtu.toolbox.nav.LocalAppNavBack provides back,
        com.xjtu.toolbox.nav.LocalOpenAgentSettings provides {
            // 小岱卡未配置提示的跳转（#728）：挂上「进设置页」的请求，再打开小岱（下面就地弹大半屏）
            if (router.canOpen(AppRoute.Agent)) {
                com.xjtu.toolbox.nav.AgentSettingsRequest.request()
                router.open(AppRoute.Agent)
            }
        },
        LocalAuthExpiry provides AuthExpiryHandler { route, onBack ->
            when {
                // 过期的不是眼前这一页（刚退出去的页面在途请求才回来）：只让站点重登，不退别的页、不关窗
                backStack.lastOrNull() != route -> route.loginType?.let(loginState::clearLogin)
                // 栈里还有别的页：退回去、在这个窗口里重开（和主界面同一套）
                backStack.size > 1 -> loginState.handleAuthExpired(route, onBack, windowId)
                // 只剩这一页：退回就是关掉窗口，交给主界面重开，不留一个请求在已经关掉的窗口上
                else -> loginState.handleAuthExpired(route, onBack, AppWindow.MAIN)
            }
        },
        LocalIsWideLayout provides calculateIsWideLayout(),
        LocalGlassStyle provides (navStyle == CredentialStore.NAV_STYLE_FLOATING),
        com.xjtu.toolbox.ui.components.LocalReducedEffects provides reducedEffects,
    ) {
        // 全应用唯一的 MFA 弹窗 / 排行榜弹窗，在独立窗口里也要有（页面里补登录会用到）。
        MfaDialogHost(loginState.sessionManager)
        LeaderboardHost()

        val deps = remember(router, loginState, credentialStore) {
            AppPageDeps(router, loginState, credentialStore, viewModel.accountManager) { openWithWebVpn(it) }
        }
        // 子页上的悬浮小岱球和大半屏，与主界面同一套：页面登记的面板（通知盘点、排今天…）在这里也点得开
        val pidaiStage = com.xjtu.toolbox.main.rememberPidaiStage(top = { topRoute }, tabTitle = { null })
        // 问小岱（各页的小岱卡片、「问小岱」「转给小岱」、小岱给的建议）：这里没有底栏，一律就地弹大半屏
        SideEffect {
            router.pidaiOverlay = {
                pidaiStage.hover = true
                true
            }
        }
        val pageBackdrop = if (LocalGlassStyle.current) com.xjtu.toolbox.ui.glass.coui.rememberCouiBackdrop() else null
        com.xjtu.toolbox.main.ProvidePidaiStage(pidaiStage) {
            Box(
                Modifier.fillMaxSize().feedPidaiTouch()
                    .then(if (pageBackdrop != null) Modifier.couiBackdrop(pageBackdrop) else Modifier),
            ) {
                NavDisplay(backStack = backStack, onBack = back) {
                    appPageEntries(deps, back) { type ->
                        transitions.getOrPut(type) { expandFromOrigin(type, screenCornerPx) }
                    }
                }
                ExpandOriginPopOverlay(screenCornerPx)
                // 在这个窗口里打开的插件页（教材 PDF 的插件工具等）画在这里
                com.xjtu.toolbox.plugin.PluginPageOverlayHost(windowId)
            }
            com.xjtu.toolbox.main.PidaiStageHost(pidaiStage, topRoute, loginState, pageBackdrop, router::open)
        }

        com.xjtu.toolbox.main.BriefMessageHost(dockVisible = false)
        // 剪贴板校园链接在一镜到底的独立窗口里也要提醒（#1131 审核）：这里是和主界面平级的窗口，
        // 只有主界面挂了监听器的话，用户在这个窗口里回到盒子不会收到提醒，要等切回主界面才补冒。
        // 这个窗口没有主界面底栏上的小岱球，气泡位永远不算就绪 → 一律走底部消息条（画在本窗口最后，抽屉之上）。
        // 两个窗口的宿主各自按窗口焦点显示（ClipboardLinkBarHost 自己判断），被压在后面的那个不会抢着画。
        com.xjtu.toolbox.main.ClipboardLinkWatcher(bubbleSlotReady = { false })
        com.xjtu.toolbox.main.ClipboardLinkBarHost(onOpen = { link ->
            com.xjtu.toolbox.main.openClipboardLink(link, collapsePidai = { pidaiStage.hover = false }) { route -> router.open(route) }
        })
        com.xjtu.toolbox.nav.TrackSystemMotion()
        WindowOverlays(window, loginState)
        PasswordInvalidatedHost(window, loginState, router)
        // 网络切换后的重判与重登：每个窗口都挂，只有前台那个动手（进程回收后只恢复了这个窗口时也有人管）
        com.xjtu.toolbox.main.NetworkChangeWatcher(loginState, window.id)
    }
}

/**
 * 这个窗口活着时要接的、关掉时要收的：
 * - 归这个窗口的待重开页面（登录过期、网络切换），等退场动画走完在这里重开；
 * - 关掉时：撤掉还没来得及重开的请求和这个窗口开的插件页；回首页时让从栈顶那一页取数的卡重取（#951）。
 */
@Composable
private fun WindowLifetime(window: AppWindow, loginState: com.xjtu.toolbox.auth.AppLoginState, router: AppRouter, topRoute: () -> AppRoute) {
    LaunchedEffect(loginState.pendingRetry) {
        val retry = loginState.pendingRetry?.takeIf { it.window == window.id } ?: return@LaunchedEffect
        loginState.pendingRetry = null
        delay(200)
        if (retry.session == loginState.retrySession()) router.open(retry.route)
    }
    val activity = LocalActivity.current
    val currentTop by rememberUpdatedState(topRoute)
    DisposableEffect(window) {
        onDispose {
            // 只在真的关窗时收：转屏、改字号重建时窗口 id 沿用，待重开的页面和插件页留给重建后的自己
            if (activity?.isFinishing == true) {
                releaseWindowState(window.id, loginState)
                refreshHomeAfterLeaving(currentTop())
            }
        }
    }
}

/** 窗口关掉：撤掉归它的、还没来得及重开的页面和它开的插件页，不留到别的窗口里冒出来。 */
private fun releaseWindowState(windowId: String, loginState: com.xjtu.toolbox.auth.AppLoginState) {
    if (loginState.pendingRetry?.window == windowId) loginState.pendingRetry = null
    com.xjtu.toolbox.plugin.PluginOverlay.closeOwnedBy(windowId)
}

/**
 * 「密码可能已变更」：熔断状态是进程里同一份，弹窗只在前台那个窗口出现。
 * miuix 的 Overlay 弹窗要挂在 Scaffold 里才画得出来，这里没有壳，只在要弹时铺一层透明的。
 */
@Composable
private fun PasswordInvalidatedHost(window: AppWindow, loginState: com.xjtu.toolbox.auth.AppLoginState, router: AppRouter) {
    com.xjtu.toolbox.main.WatchPasswordInvalidated(loginState)
    if (!loginState.passwordInvalidatedDialogVisible || !com.xjtu.toolbox.main.AppWindows.isActive(window.id)) return
    top.yukonga.miuix.kmp.basic.Scaffold(containerColor = Color.Transparent) {
        com.xjtu.toolbox.main.PasswordInvalidatedDialog(loginState, window.id) { router.open(AppRoute.Settings) }
    }
}
