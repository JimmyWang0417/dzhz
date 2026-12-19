package com.xjtu.toolbox.main

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.xjtu.toolbox.agent.MobileAgentVoice
import com.xjtu.toolbox.agent.MobilePidaiNavButton
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.home.BottomBarTabs
import com.xjtu.toolbox.nav.AppNavigator
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.onboarding.FirstRunOnboarding
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.shell.*
import com.xjtu.toolbox.ui.glass.*
import com.xjtu.toolbox.ui.overlay.OverlayHost
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 窗口级服务可跨账号存活，账号级服务只在 MobileAppRoot 的会话作用域里创建。 */
class MobileSession(
    val key: Any?,
    val type: AccountType,
    val accountCount: Int,
    val loggedIn: Boolean,
    val ready: Boolean,
    val bind: @Composable (AppNavigator, MainTabState, ShellTarget, MobileHomeSearch) -> MobileWindowBindings,
)

class MobileWindowBindings(
    val open: (AppRoute) -> Unit,
    val login: () -> MobileLoginSession,
    val online: () -> Boolean?,
    val scheduleKey: Any,
    val voice: MobileAgentVoice,
    val holdStart: () -> (() -> Unit)?,
    val overlays: @Composable () -> Unit,
    val sheets: @Composable () -> Unit,
    val toolsSearchBar: @Composable () -> Unit,
    val content: @Composable MobilePageFrame.() -> MobileContent,
)

class MobileContent(
    val home: @Composable () -> Unit,
    val profile: @Composable () -> Unit,
    val pages: MobilePages,
)

class MobilePageFrame(
    val tab: ShellTab?,
    val insets: ShellPageInsets,
    val scrollBehavior: CouiTopBarScrollBehavior,
    val agentHeader: AgentPageHeader,
    val scheduleHeader: ScheduleHeader,
) {
    val top get() = insets.contentTopPadding
    val bottom get() = insets.bottomBarReserve
}

/** 单窗口宿主直接挂载。多 Activity 宿主使用同一 MobileAppRoot、MobileMainShell 和页面登记表。 */
@Composable
fun MobileApplication(
    systemPaletteSeed: () -> Color?,
    bindBack: ((() -> Boolean)?) -> Unit,
    session: @Composable (SettingsStore, () -> Unit) -> MobileSession,
) {
    val settings = remember { SettingsStore() }
    var appearance by remember { mutableIntStateOf(0) }
    val revision = appearance
    val onboarding = remember { FirstRunOnboarding(settings) }
    XJTUToolBoxTheme(settings.darkMode, settings.dynamicColor, settings.themeSeedHex(false),
        settings.themeSeedHex(true), useHomeWallpaperSeed = settings.colorFromHomeWallpaper,
        systemPaletteSeed = systemPaletteSeed) {
        if (!mobileAgreementAccepted({ settings.eulaAccepted }, onboarding::acceptEula)) return@XJTUToolBoxTheme
        val user = session(settings) { appearance++ }
        val bar = remember(revision, user.type) {
            BarTab.barOf(BottomBarTabs.barIds(settings.bottomBar, user.type))
        }
        val tabs = remember(bar) { androidShellTabs(bar) }
        MobileAppRoot(
            session = user.key,
            initialTab = { BottomBarTabs.defaultTab(settings.defaultTab, tabs.ids) },
            initialBar = { bar },
        ) { navigator, mainTabs ->
            BindMobileTabs(mainTabs, bar)
            val target = if (navigator.current == AppRoute.Main) bar.selectedOf(mainTabs.selectedId).shellTab().target
                else ShellTarget.App(navigator.current)
            val search = rememberMobileHomeSearch()
            val host = user.bind(navigator, mainTabs, target, search)
            FirstRunLogin(onboarding, user.ready, { user.loggedIn }, host.open)
            val home = BarTab.of(BottomTab.HOME).shellTab().target
            val nav = ShellNavState(tabs, { target }, { tab ->
                if (tab.target != home) {
                    search.expanded = false
                    search.keyboard?.hide()
                }
                navigator.selectBarTab(mainTabs, tab.id)
            }, accountBadge = ShellAccountBadge.of(user.accountCount, user.loggedIn),
                returningOf = { mainTabs.returning })
            val exit = remember { MobileExit() }
            val backAction by rememberUpdatedState<() -> Boolean> {
                mainTabs.consumeBack(bar, exit, search.takeIf { target == home }, navigator::popBackStack)
            }
            DisposableEffect(bindBack) {
                bindBack { backAction() }
                onDispose { bindBack(null) }
            }
            MobileWindow(settings.navBarStyle, settings.reducedEffects) {
                OverlayHost(
                    modifier = Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface),
                    predictiveBack = false,
                ) {
                    host.overlays()
                    SingleWindowPages(nav, host, target == home && search.expanded) {
                        if (!navigator.popBackStack()) mainTabs.select(BottomTab.HOME)
                    }
                }
            }
        }
    }
}

@Composable
private fun SingleWindowPages(nav: ShellNavState, host: MobileWindowBindings, searchingHome: Boolean, back: () -> Unit) {
    val savedTabs = rememberSaveableStateHolder()
    val owners = nav.tabs.tabs.associate { tab -> tab.id to key(tab.id) { rememberMobilePageOwner() } }
    val detail = nav.target.takeIf { nav.selected == null }
    val detailOwner = key(detail) { rememberMobilePageOwner() }
    val scrolls = nav.tabs.tabs.associate { tab ->
        tab.id to key(tab.id) { rememberCouiTopAppBarScrollBehavior() }
    }
    val detailScroll = key(detail) { rememberCouiTopAppBarScrollBehavior() }
    fun scrollFor(tab: ShellTab?) = scrolls[tab?.id] ?: detailScroll
    val scheduleHeader = remember(host.scheduleKey) { ScheduleHeader() }
    val agentHeader = remember { AgentPageHeader() }
    MobileMainShell(
        nav = nav, glassStyle = LocalGlassStyle.current,
        agent = agentHeader, schedule = scheduleHeader, scrollFor = ::scrollFor,
        toolsSearchBar = host.toolsSearchBar, sheets = host.sheets,
        onScan = { host.open(AppRoute.QrScan) }, onSettings = { host.open(AppRoute.Settings) },
        barAccessory = { form ->
            val diameter = form.mobileOrbDiameter
            val shown = androidx.compose.animation.core.animateFloatAsState(
                if (searchingHome) 0f else 1f, label = "orbShown",
            )
            val slot = Modifier.size(diameter * 1.5f).graphicsLayer {
                alpha = shown.value
                scaleX = 0.6f + shown.value * 0.4f
                scaleY = scaleX
            }
            if (searchingHome) Spacer(slot.clearAndSetSemantics {})
            else MobilePidaiNavButton(
                onClick = { host.open(AppRoute.Agent) }, modifier = slot, diameter = diameter,
                voicePhase = host.voice.phase, voiceLevel = { host.voice.level },
                onHoldStart = host.holdStart(), onHoldEnd = host.voice::end,
            )
        },
        page = { page, insets ->
            val tab = page.tab
            val route = page.mobileRoute
            val pinned = tab?.drawsOwnTopBar == true && route != AppRoute.Main
            val render: @Composable () -> Unit = {
                MobileRouteContent(
                    route, demo = false, nativeTab = tab != null && !pinned,
                    pinnedBottomReserve = if (pinned) insets.bottomBarReserve else null,
                    session = host.login, online = host.online, onBack = back,
                ) {
                    CompositionLocalProvider(LocalViewModelStoreOwner provides (owners[tab?.id] ?: detailOwner)) {
                        val scroll = scrollFor(tab)
                        val frame = remember(tab, insets, scroll, agentHeader, scheduleHeader) {
                            MobilePageFrame(tab, insets, scroll, agentHeader, scheduleHeader)
                        }
                        val content = host.content(frame)
                        when {
                            page.mobileTab == BottomTab.PROFILE -> content.profile()
                            route == AppRoute.Main -> content.home()
                            route != null -> content.pages.Content(route)
                        }
                    }
                }
            }
            if (page.target == ShellTarget.App(AppRoute.Agent)) savedTabs.SaveableStateProvider("page:agent", render)
            else if (tab == null) key(page.target) { render() }
            else savedTabs.SaveableStateProvider(tab.id, render)
        },
    )
}
