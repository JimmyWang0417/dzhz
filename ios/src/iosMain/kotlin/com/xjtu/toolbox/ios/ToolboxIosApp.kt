package com.xjtu.toolbox.ios

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.xjtu.toolbox.demo.AccountPageScope
import com.xjtu.toolbox.demo.DemoAccountSettings
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.demo.LocalDemoAccountSettings
import com.xjtu.toolbox.legal.EulaScreen
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.BriefMessages
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.shell.AppShell
import com.xjtu.toolbox.shell.ProvideBottomPadding
import com.xjtu.toolbox.shell.ShellNavState
import com.xjtu.toolbox.shell.ShellPageHost
import com.xjtu.toolbox.shell.ShellTarget
import com.xjtu.toolbox.ui.LocalIsWideLayout
import com.xjtu.toolbox.ui.calculateIsWideLayout
import com.xjtu.toolbox.ui.glass.glassNavStyle
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState

/** iOS 外壳。结构照 `ToolboxDesktopApp`，去掉公告、小岱与深链；还不能登录学校，只有演示账号。 */
@Composable
internal fun ToolboxIosApp() {
    // lifecycle-viewmodel-compose 在 iOS 上没有 Activity：自己给 ViewModelStoreOwner（同桌面）
    val owner = remember { object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() } }
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner) { IosRoot() }
}

@Composable
private fun IosRoot() {
    val scope = rememberCoroutineScope()
    val options = remember { LocalDemoAccountSettings() }
    val demo = remember(options.demo) { if (options.demo) DemoScheduleHost() else null }
    var appearanceTick by remember { mutableIntStateOf(0) }
    var target by remember(demo) {
        mutableStateOf(iosStartTarget(iosSettings.defaultTab, iosTabs(iosSettings.bottomBar)))
    }
    var backTarget: IosTarget by remember(demo) { mutableStateOf(IosTarget.App(AppRoute.Main)) }

    fun navigate(destination: IosTarget, returnTo: IosTarget = backTarget) {
        target = destination
        backTarget = returnTo
    }

    val darkModeOverride = remember(appearanceTick) { iosSettings.darkMode }
    val dynamicColor = remember(appearanceTick) { iosSettings.dynamicColor }
    val navBarStyle = remember(appearanceTick) { iosSettings.navBarStyle }
    val customColorHex = remember(appearanceTick) { iosSettings.themeSeedHex(dark = false) }
    val customDarkColorHex = remember(appearanceTick) { iosSettings.themeSeedHex(dark = true) }

    XJTUToolBoxTheme(
        useHomeWallpaperSeed = true,
        darkModeOverride = darkModeOverride,
        dynamicColor = dynamicColor,
        customColorHex = customColorHex,
        customDarkColorHex = customDarkColorHex,
    ) {
        // 共享屏的 showBriefMessage 落到这里（没挂时只 NSLog，用户看不到）
        val snackbar = remember { SnackbarHostState() }
        // 短提示要让开底栏；没有底栏的页（协议、演示入口）是 0
        var messageClearance by remember { mutableStateOf(0.dp) }
        DisposableEffect(snackbar) {
            BriefMessages.sink = { message -> scope.launch { snackbar.showSnackbar(message) } }
            onDispose { BriefMessages.sink = null }
        }
        var eulaAccepted by remember { mutableStateOf(iosSettings.eulaAccepted) }

        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                val session = demo
                when {
                    !eulaAccepted -> EulaScreen(onAccept = {
                        iosSettings.eulaAccepted = true
                        eulaAccepted = true
                    })
                    session == null -> IosGuestContent(options) { appearanceTick++ }
                    else -> AccountPageScope(session, true) {
                        IosMainShell(
                            options, session, appearanceTick, navBarStyle, target, backTarget,
                            onAppearanceChanged = { appearanceTick++ },
                            navigate = ::navigate,
                            setTarget = { target = it },
                            onMessageClearance = { messageClearance = it },
                        )
                    }
                }
            }
            SnackbarHost(snackbar, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = messageClearance))
        }
    }
}

@Composable
private fun IosMainShell(
    options: DemoAccountSettings,
    demo: DemoScheduleHost,
    appearanceTick: Int,
    navBarStyle: String,
    target: IosTarget,
    backTarget: IosTarget,
    onAppearanceChanged: () -> Unit,
    navigate: (IosTarget, IosTarget) -> Unit,
    setTarget: (IosTarget) -> Unit,
    onMessageClearance: (Dp) -> Unit,
) {
    val tabs = remember(appearanceTick) { iosTabs(iosSettings.bottomBar) }
    val navState = ShellNavState(
        tabs = tabs,
        target = target.toShell(),
        onSelect = { tab -> tab.target.toIos()?.let { navigate(it, IosTarget.App(AppRoute.Main)) } },
        // 从「我的」进去的子页，仍让那一格高亮
        highlightOf = { current ->
            val subPage = current is ShellTarget.App && current.route != AppRoute.Main
            if (subPage && backTarget == IosTarget.Profile) backTarget.toShell() else current
        },
    )
    val wideLayout = calculateIsWideLayout()
    // 刘海 / 灵动岛 / Home 指示条：交给 Compose 的 safeDrawing，底栏贴着底部安全区
    // 待在真机上确认 bottomInset 与 contentWindowInsets 的取法（对照 AppNavigation 在 Android 上怎么给的）
    val safeInsets = WindowInsets.safeDrawing
    val bottomInset = safeInsets.asPaddingValues().calculateBottomPadding()
    CompositionLocalProvider(LocalIsWideLayout provides wideLayout) {
        AppShell(
            nav = navState,
            // 路由表式导航：只画当前这一页，不做「进过的 tab 常驻」
            pageHost = ShellPageHost.CURRENT_ONLY,
            glassStyle = glassNavStyle(navBarStyle, wideLayout),
            bottomInset = bottomInset,
            contentWindowInsets = safeInsets,
            page = { opened, insets ->
                DisposableEffect(insets.messageClearance) {
                    onMessageClearance(insets.messageClearance)
                    onDispose { onMessageClearance(0.dp) }
                }
                when (val destination = opened.target.toIos()) {
                    is IosTarget.App -> insets.ProvideBottomPadding(destination.route) {
                        IosPage(
                            options = options,
                            demo = demo,
                            route = destination.route,
                            bottomPadding = insets.bottomBarReserve,
                            onAppearanceChanged = onAppearanceChanged,
                            onBack = { setTarget(backTarget) },
                            onNavigate = { navigate(it, backTarget) },
                        )
                    }
                    IosTarget.Profile -> IosProfileScreen(
                        student = demo.student,
                        bottomPadding = insets.bottomBarReserve,
                        onNavigate = { navigate(IosTarget.App(it), IosTarget.Profile) },
                        onLeaveDemo = { if (!options.leave()) showBriefMessage("保存失败，请重试") },
                    )
                    null -> Unit
                }
            },
        )
    }
}
