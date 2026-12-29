package com.xjtu.toolbox.nav

import com.xjtu.toolbox.app.l10n.AppStrings
import com.xjtu.toolbox.main.MobileRouteContent
import com.xjtu.toolbox.main.mobileLoginSession
import com.xjtu.toolbox.main.sendToPidai
import com.xjtu.toolbox.ui.components.excludeFromPageText
import com.xjtu.toolbox.sharedview.isOnline
import com.xjtu.toolbox.demo.DemoBusSource
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.demo.DemoScoreSupplement
import com.xjtu.toolbox.demo.withDemoCapabilities
import com.xjtu.toolbox.demo.accounts
import com.xjtu.toolbox.demo.MobileSettingsPage
import com.xjtu.toolbox.demo.withDeveloperOptions
import io.github.dzhz.ui.background.PageWallpaperHost
import com.xjtu.toolbox.shell.usesSharedPageWallpaper
import com.xjtu.toolbox.shell.forRoute
import com.xjtu.toolbox.shell.rememberSharedPageWallpaper
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.DisposableEffect
import kotlinx.coroutines.flow.first
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.xjtu.toolbox.account.AccountManager
import com.xjtu.toolbox.account.MobileAccountManagerScreen
import com.xjtu.toolbox.account.AppAccountPhotoSource
import com.xjtu.toolbox.attendance.AppAttendanceSource
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.ensureLmsWebSso
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.auth.ensureYwtbWebSso
import com.xjtu.toolbox.auth.siteKey
import com.xjtu.toolbox.browser.BrowserDestination
import com.xjtu.toolbox.browser.BrowserScreen
import com.xjtu.toolbox.browser.SchoolLinksScreen
import com.xjtu.toolbox.browser.browserCarriesCampusSession
import com.xjtu.toolbox.browser.browserEntryUrl
import com.xjtu.toolbox.browser.isSchoolHost
import com.xjtu.toolbox.browser.isVenueBrowserFlow
import com.xjtu.toolbox.browser.isXjtuLinksNavigation
import com.xjtu.toolbox.bulletin.MobileBulletinDetail
import com.xjtu.toolbox.card.AppCampusCardSource
import com.xjtu.toolbox.card.appCampusCardStore
import com.xjtu.toolbox.community.MobileCommunityPage
import com.xjtu.toolbox.community.GithubNetwork
import com.xjtu.toolbox.coupon.AppCouponSource
import com.xjtu.toolbox.data.CredentialStore
import com.xjtu.toolbox.dzpz.AppTranscriptSaver
import com.xjtu.toolbox.dzpz.AppTranscriptSource
import com.xjtu.toolbox.emptyroom.AppEmptyRoomSource
import com.xjtu.toolbox.emptyroom.EmptyRoomCache
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.faculty.FacultyApiSource
import com.xjtu.toolbox.faculty.FacultyPhoto
import com.xjtu.toolbox.game.merge.AndroidMergeSurface
import com.xjtu.toolbox.game.net.rememberAppOnlineLobby
import com.xjtu.toolbox.game.hop.rememberHopLandmarkImages
import com.xjtu.toolbox.iclassface.AppIclassfaceSource
import com.xjtu.toolbox.home.HomeStats
import com.xjtu.toolbox.jiaocai.AppJiaocaiScreen
import com.xjtu.toolbox.jiaocai1.AndroidLocalPdfStore
import com.xjtu.toolbox.jiaocai1.AndroidTextbookAgentLayout
import com.xjtu.toolbox.jiaocai1.AndroidTextbookAnnotations
import com.xjtu.toolbox.jiaocai.MobileTextbookReader
import com.xjtu.toolbox.jiaocai1.AppJiaocai1ShelfStore
import com.xjtu.toolbox.jiaocai1.AppJiaocai1Source
import com.xjtu.toolbox.jiaocai1.TextbookPluginBridge
import com.xjtu.toolbox.plugin.PluginManager
import com.xjtu.toolbox.plugin.PluginOverlay
import com.xjtu.toolbox.plugin.PluginReaderAssistant
import com.xjtu.toolbox.plugin.apiVersionError
import com.xjtu.toolbox.plugin.hostVersionError
import com.xjtu.toolbox.judge.rememberAppJudge
import com.xjtu.toolbox.jwapp.AppJwappScoreSource
import com.xjtu.toolbox.jwapp.appJwappScoreCache
import com.xjtu.toolbox.library.focusTarget
import com.xjtu.toolbox.library.AppLibrarySource
import com.xjtu.toolbox.library.MobileLibrary
import com.xjtu.toolbox.library.LibraryStatus
import com.xjtu.toolbox.lms.AppLmsSink
import com.xjtu.toolbox.lms.AppLmsSource
import com.xjtu.toolbox.lms.LmsScreen
import com.xjtu.toolbox.lms.MobileLmsPage
import com.xjtu.toolbox.lms.StoreLmsCache
import com.xjtu.toolbox.main.AgentRoutePage
import com.xjtu.toolbox.main.AppRouter
import com.xjtu.toolbox.main.ScheduleRoutePage
import com.xjtu.toolbox.main.ZyxfRoutePage
import com.xjtu.toolbox.media.AndroidVideoPlayerHost
import com.xjtu.toolbox.media.AppDownloadManagerScreen
import com.xjtu.toolbox.notification.AppNoticeSource
import com.xjtu.toolbox.schedule.AppSchoolCourseSource
import io.github.dzhz.ui.platform.BackHandler
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.settings.rememberAppSettingsHost
import com.xjtu.toolbox.social.rememberAppMatch
import com.xjtu.toolbox.termreport.TermReportScreen
import com.xjtu.toolbox.venue.AppVenueSource
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.webvpn.WebVpnUtil
import com.xjtu.toolbox.yellowpage.appYellowPageApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.dzhz.ui.nav.ExpandOrigins
import io.github.dzhz.ui.nav.Recede
import io.github.dzhz.ui.nav.TabPageTransition
import top.yukonga.miuix.kmp.nav.core.LocalNavTransitionScope
import top.yukonga.miuix.kmp.nav.core.NavBackStack
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavEntryBuilder
import top.yukonga.miuix.kmp.nav.core.navBackStackOf
import com.xjtu.toolbox.main.MobilePageCatalog
import com.xjtu.toolbox.main.MobilePages
import top.yukonga.miuix.kmp.nav.transition.NavTransition
import kotlin.reflect.KClass

/** 画子页要用的那几样（压栈与放到底栏上共用）。 */
class AppPageDeps(
    val router: AppRouter,
    val loginState: AppLoginState,
    val credentialStore: CredentialStore,
    val accountManager: AccountManager,
    val demo: DemoScheduleHost? = null,
    /** WebVPN 转换页「用 WebVPN 打开」。 */
    val onOpenWithWebVpn: (String) -> Unit,
) {
    // 离开学堂去网页提交时页面可能退出组合。返回同一账号须沿用原缓存实例才能恢复详情和复查标记。
    private var lmsCache: Pair<Pair<String, Long>, StoreLmsCache>? = null
    internal fun lmsCache(context: android.content.Context, account: String, epoch: Long): StoreLmsCache {
        val owner = account to epoch
        return lmsCache?.takeIf { it.first == owner }?.second
            ?: StoreLmsCache(com.xjtu.toolbox.data.DataCache(context.applicationContext, account.ifEmpty { null }), Dispatchers.IO)
                .also { lmsCache = owner to it }
    }
}

/**
 * 这一层页面的「返回」。凡是用 [appPageEntries] 挂页面的宿主都要提供（主导航、挂到底栏的子页、一镜到底的独立窗口），
 * 页面注册处的返回拦截和登录门禁的返回键都读它。
 */
internal val LocalAppNavBack = androidx.compose.runtime.staticCompositionLocalOf<() -> Unit> {
    error("LocalAppNavBack 未提供") // l10n-ignore — 内部诊断
}

/**
 * 这个路由能不能在一镜到底的独立 Activity 宿主（`SeamlessPageActivity`）里单独画：
 * 只有 [appPageEntries] 注册过 entry 的页面才行；`Main` 是栈底、`PaymentCode` 是 AppRoot 的覆盖层，都不算。
 */
fun isStandaloneHostable(route: AppRoute): Boolean = when (route) {
    // 原生底栏和插件页仍由主窗口处理。首页和付款码不在子页登记表里。
    AppRoute.Schedule, AppRoute.Agent, AppRoute.Zyxf, AppRoute.Plugins,
    is AppRoute.Plugin, is AppRoute.PluginWeb, is AppRoute.PluginDetail, is AppRoute.PluginTools -> false
    AppRoute.SchoolLinks -> true
    else -> route::class in MobilePageCatalog.types
}

/**
 * 返回栈：栈底是主界面，其余子页见 [appPageEntries]。转场用 miuix-nav 默认，首页格子进来的页面从那一格放大。
 *
 * @param mainContent 栈底的主界面
 */
@Composable
fun AppNavHost(
    backStack: NavBackStack,
    deps: AppPageDeps,
    mainContent: @Composable () -> Unit,
) {
    val back: () -> Unit = deps.router::back
    androidx.compose.runtime.CompositionLocalProvider(LocalAppNavBack provides back) {
        MobileNavDisplay(backStack, back,
            main = { MainEntry(backStack, mainContent) }, overlay = { ExpandOriginPopOverlay(it) },
        ) { transitions -> appPageEntries(deps, back, transitions) }
    }
    RefreshHomeOnReturn(backStack)
}

/**
 * 从某页回到首页时，首页上从那一页取数的卡过期、重取一次（#951）：比如在图书馆点了临时离馆，
 * 回首页卡片就是新的，不用等那张卡的有效期。挂在宿主上而不是栈底页：栈深时栈底页会退出组合，记不住从哪回来。
 */
@Composable
private fun RefreshHomeOnReturn(backStack: NavBackStack) {
    com.xjtu.toolbox.home.RefreshHomeOnReturn(
        current = { backStack.lastOrNull() as? AppRoute },
        onReturn = ::refreshHomeAfterLeaving,
    )
}

/**
 * 刚从 [from] 回到首页：首页上从那一页取数的卡过期、重取一次。主界面的返回（[RefreshHomeOnReturn]）
 * 和关掉一镜到底的独立页（那时独立页的栈顶就是 [from]）走同一条。
 */
internal fun refreshHomeAfterLeaving(from: AppRoute) {
    if (from !is AppRoute.Main && com.xjtu.toolbox.home.HomeStatsRefresher.hasCardFor(from)) {
        com.xjtu.toolbox.home.HomeSignals.requestRefresh(force = false, from = from)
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
        io.github.dzhz.ui.page.PageSignal { backStack.size <= 1 && !covered }
    }
    val systemWallpaper = rememberSharedPageWallpaper()?.system == true
    // 主界面被盖住的深度交给小岱球：子页上的悬浮球按它在底栏那颗球和停靠点之间走
    val pidaiStage = com.xjtu.toolbox.main.LocalPidaiStage.current
    androidx.compose.runtime.DisposableEffect(navScope, pidaiStage) {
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
        androidx.compose.runtime.CompositionLocalProvider(
            io.github.dzhz.ui.page.LocalPageVisible provides visible,
        ) { mainContent() }
        // 压暗由这一页被盖住的深度现算：页面落定时深度必为 0，不会残留
        Box(
            Modifier.fillMaxSize().drawBehind {
                if (!ExpandOrigins.coveredFromOrigin.value) return@drawBehind
                // 跟飞回那一块的进度走（见 Recede.ofRoot），落地时正好不压暗，不在结束那帧一下子变亮
                val dim = Recede.dim(Recede.ofRoot(navScope.relativeDepth))
                if (dim > 0f) drawRect(androidx.compose.ui.graphics.Color.Black.copy(alpha = dim))
            },
        )
    }
}

/**
 * 把子页 [route] 挂到底栏上画：与压栈用同一份条目（[appPageEntries]），所以任何子页都能放进底栏。
 * [onBack]（页面里的返回、会话丢了的退回）改为回首页；返回键本身由 `LocalTabRoot` 藏掉。
 */
@Composable
fun AppPageAsTab(route: AppRoute, deps: AppPageDeps, onBack: () -> Unit) {
    // 只有一页的返回栈：miuix 不公开单独取条目的接口
    val stack = remember(route) { navBackStackOf(route) }
    androidx.compose.runtime.CompositionLocalProvider(LocalAppNavBack provides onBack) {
        NavDisplay(backStack = stack, onBack = onBack) {
            appPageEntries(deps, onBack) { TabPageTransition }
        }
    }
}

/** 子页条目：转场期间（含放大、平移、返回）不播控件入场、停常驻循环，页面画面在转场里保持不动。 */
@Composable
private fun AndroidPage(key: AppRoute, content: @Composable () -> Unit) {
    // 预测性返回只给「划入划出」的子页（#736）：从首页卡片放大进来的页跟手缩回卡片观感很差，
    // 有起点时注册普通 BackHandler 抢在 NavDisplay 的预测式回调前面——返回键照常弹栈，只是不跟手。
    // 底栏里的页返回归壳级回调管（LocalTabRoot），不在这里截。originOf 是压栈时写、返回时清的
    // 普通表，页面成为栈顶必然重组，读到的值总与本次进栈方式一致。
    if (!io.github.dzhz.ui.glass.LocalTabRoot.current && ExpandOrigins.originOf(key::class) != null) {
        BackHandler(onBack = LocalAppNavBack.current)
    }
    // 性能探针：这一页的组合耗时（录 trace 时按页面类型归账）
    androidx.compose.ui.util.trace("xjtu:compose:route:${key::class.simpleName}") {
        StableNavScope {
            SettlingGate {
                val tabRoot = io.github.dzhz.ui.glass.LocalTabRoot.current
                val demo = com.xjtu.toolbox.dev.DemoOptions.demo
                val loginState = com.xjtu.toolbox.auth.LocalAppLoginState.current
                val back = LocalAppNavBack.current
                val gateContext = androidx.compose.ui.platform.LocalContext.current
                val body: @Composable () -> Unit = {
                    MobileRouteContent(
                        key, demo, nativeTab = tabRoot,
                        session = loginState::mobileLoginSession, online = { gateContext.isOnline() },
                        onBack = back,
                    ) { content() }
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

/** 返回栈里每种子页画什么；跳转一律交给 router。[back] 是页面要退回时调的。 */
fun NavEntryBuilder.appPageEntries(
    deps: AppPageDeps,
    back: () -> Unit,
    expand: (KClass<out AppRoute>) -> NavTransition,
) {
    MobilePageCatalog.install(this, PageEnv(deps, back).bindings(), expand) { key, content ->
        AndroidPage(key, content)
    }
    // 学校链接（#1056）：独立功能页，不是设置里的一行。只登记在 Android 端，避免给鸿蒙的 MobilePages 加必填槽位。
    // 顶部粘贴学校网址直接交给内置浏览器，其余篇幅说明默认打开、当前授权状态与厂商差异。外链入口（external）不走 dzpz 登录门禁，
    // 没有校园账号也能打开；有登录态时由 Browser 页按学校域名白名单注入。
    entry<AppRoute.SchoolLinks>(transition = expand(AppRoute.SchoolLinks::class)) { key ->
        AndroidPage(key) {
            SchoolLinksScreen(
                onBack = back,
                onOpen = { url -> deps.router.open(AppRoute.Browser(url, external = true)) },
            )
        }
    }
}

/** 平台会话和系统能力的绑定。路由与手势统一在 MobilePageCatalog 登记。 */
private class PageEnv(
    private val deps: AppPageDeps,
    val back: () -> Unit,
) {
    val demo = deps.demo
    fun openPublicUrl(context: Context, url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
    val router = deps.router
    val loginState = deps.loginState
    val credentialStore = deps.credentialStore
    val accountManager = deps.accountManager
    val onOpenWithWebVpn = deps.onOpenWithWebVpn

    fun androidCouponSummary(context: Context, accountId: String?) =
        com.xjtu.toolbox.home.MobileHomeSummaries.coupons(com.xjtu.toolbox.data.DataCache(context, accountId))

    /** 拿站点会话，拿不到（被清掉、切了账号）就退回。 */
    @Composable
    fun WithSite(siteKey: String, content: @Composable (SiteSession) -> Unit) {
        val site = loginState.sessionManager?.getSiteOrNull(siteKey)
        if (site != null) content(site) else LaunchedEffect(Unit) { back() }
    }

    fun bindings() = MobilePages(
        schedule = {
            ScheduleRoutePage(loginState, onNavigate = router::open, onBack = back, demo = demo)
        },
        agent = {
            AgentRoutePage(loginState, onNavigate = router::open, onBack = back, demo = demo)
        },
        study = {
            ZyxfRoutePage(onBack = back, onLocateDownload = { router.open(AppRoute.DownloadManager(focusFileUri = it)) }, demo = demo != null)
        },
        campusMap = { route ->
            val mapContext = LocalContext.current
            com.xjtu.toolbox.campusmap.CampusMapScreen(route.place, back) {
                com.xjtu.toolbox.agent.AgentLocation.current(mapContext)
            }
        },
        faceCheckIn = {
            if (demo != null || loginState.accountType != AccountType.UNDERGRADUATE || loginState.accountId.isBlank()) {
                LaunchedEffect(Unit) { back() }
            } else WithSite("new_attendance") { site ->
                com.xjtu.toolbox.attendance.FaceCheckInScreen(site, loginState.accountId, onBack = back)
            }
        },
        campus = { route ->
            val destination = MobileCampusPage.pages.getValue(route)
            val context = LocalContext.current
            destination.Content(
                onBack = back, onNavigate = router::open, onAskAgent = { sendToPidai(it, router::open) },
                accountType = { remember { credentialStore.accountType } },
                demoLibrary = demo?.let { fixtures -> { fixtures.library } },
                library = { provide ->
                    WithSite("library") { site ->
                        val libraryEpoch = com.xjtu.toolbox.account.AccountContext.switchEpoch
                        provide(MobileLibrary(
                            seatRequests = router.seatRequests,
                            source = remember(site, libraryEpoch) { AppLibrarySource(site, context) },
                            onBookingChanged = { booking, atDesk -> LibraryStatus.publish(context, booking, bookedAtDesk = atDesk) },
                            initialTimer = remember(context, libraryEpoch) { com.xjtu.toolbox.library.LibrarySeatStore.loadTimer(context) },
                            onTimerChanged = { timer ->
                                val activeAccount = com.xjtu.toolbox.account.AccountContext.activeAccountId
                                com.xjtu.toolbox.library.LibrarySeatStore.saveTimer(context, timer, fromLocalAction = true)
                                com.xjtu.toolbox.notification.LibraryCountdownNotifier.sync(context, timer, account = activeAccount)
                                com.xjtu.toolbox.home.HomeSignals.bumpStatsVersion()
                            },
                            reAuthenticate = {
                                val creds = loginState.sessionManager?.credentials ?: error(AppStrings.current.navCredentialsNotConfigured)
                                withContext(Dispatchers.IO) {
                                    site.ensureLogin(creds.first, creds.second, force = true, userInitiated = true)
                                }
                            },
                            scanner = { dismiss, onSeat ->
                                com.xjtu.toolbox.qrlogin.QrLoginScreen(loginState.sessionManager, dismiss, onSeat)
                            },
                            scanWindow = { dismiss, content ->
                                androidx.compose.ui.window.Dialog(
                                    onDismissRequest = dismiss,
                                    properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
                                    content = content,
                                )
                            },
                        ))
                    }
                },
                rooms = { demo?.emptyRooms ?: remember { AppEmptyRoomSource(loginState.sessionManager, EmptyRoomCache(context)) } },
                notices = { remember { AppNoticeSource() } },
                bus = { if (demo != null) DemoBusSource else com.xjtu.toolbox.bus.appBusApi },
                directory = { remember(loginState.accountId) {
                    appYellowPageApi(context, loginState.accountId.takeIf { it.isNotEmpty() })
                } },
                faculty = { MobileFaculty(remember { FacultyApiSource() }) { member, modifier -> FacultyPhoto(member, modifier) } },
                courses = {
                    val site = loginState.sessionManager?.getSiteOrNull("jwxt")
                    demo?.student?.schoolCourses ?: remember(site) { site?.let { AppSchoolCourseSource(it) } }
                },
                calendar = { demo?.schoolCalendar ?: remember { com.xjtu.toolbox.calendar.SchoolCalendarApi() } },
                calendarImage = if (demo == null) ({ year -> com.xjtu.toolbox.calendar.AppSchoolCalendarImage(year) }) else null,
                certificateAccount = { loginState.accountType },
                onOpenFaceCheckIn = if (demo == null) com.xjtu.toolbox.attendance.faceCheckInLauncher(loginState.accountType) {
                    router.open(AppRoute.FaceCheckIn)
                } else null,
                attendance = {
                    demo?.student?.attendance ?: run {
                        val site = loginState.sessionManager?.getSiteOrNull("new_attendance")
                        remember(site) {
                            site?.let { com.xjtu.toolbox.attendance.AppAttendanceRecordingSource(
                                AppAttendanceSource(it), context.applicationContext,
                            ) }
                        }
                    }
                },
                savedState = { createSavedStateHandle() },
                student = { com.xjtu.toolbox.profile.rememberAppStudent(loginState, accountManager, demo?.student) },
                match = { rememberAppMatch() },
                inbox = {
                    val manager = loginState.sessionManager
                    val account = loginState.accountId.ifEmpty { null }
                    val source = remember(context, manager, account) {
                        com.xjtu.toolbox.inbox.AppInboxSource(manager,
                            com.xjtu.toolbox.inbox.appInboxLibraryBooking(context, manager))
                    }
                    MobileInbox(source, account, cache = { com.xjtu.toolbox.data.DataCache(context) })
                },
                card = { render ->
                    if (demo != null) {
                        render(MobileCard(demo.student.campusCard, couponStat = { null }))
                    } else AwaitSite(loginState, "campus_card", onTimeout = back) { site ->
                        val couponPage = remember(context, loginState.accountId) {
                            androidCouponSummary(context, loginState.accountId.takeIf { it.isNotBlank() })
                        }
                        render(MobileCard(
                            source = remember(site, loginState.retrySession()) { AppCampusCardSource(site, appCampusCardStore(context)) },
                            cachedBalance = com.xjtu.toolbox.card.rememberCardAmounts(loginState.accountId).balance?.toDouble(),
                            couponStat = { withContext(Dispatchers.IO) { couponPage.entry() } },
                            export = remember(context) { com.xjtu.toolbox.card.appMealReportExport(context) },
                            cacheUpdated = { loginState.campusCardCacheVersion++ },
                            balanceChanged = { com.xjtu.toolbox.widget.CampusCardWidgetUpdater.requestUpdate(context) },
                        ))
                    }
                },
                judge = { loginState.sessionManager?.getSiteOrNull("qms")?.let { rememberAppJudge(it) } },
                activitySite = { loginState.sessionManager?.getSiteOrNull(com.xjtu.toolbox.auth.SsSession.SITE_KEY) },
                locate = { com.xjtu.toolbox.agent.AgentLocation.current(context) },
                checkins = {
                    val site = loginState.sessionManager?.getSiteOrNull("iclassface")
                    remember(site) { site?.let { AppIclassfaceSource(it) } }
                },
                venue = {
                    val site = loginState.sessionManager?.getSiteOrNull("venue")
                    remember(site) { site?.let { AppVenueSource(it) } }
                },
                openVenueOrder = router::open,
                scores = {
                    val source = if (demo == null) remember(loginState.sessionManager) {
                        loginState.sessionManager?.let { AppJwappScoreSource(it) { loginState.activeUsername } }
                    } else null
                    MobileScores(
                        source = demo?.student?.scores ?: source,
                        precise = if (demo != null) remember(demo) { DemoScoreSupplement(demo.student) } else source,
                        cache = if (demo == null) remember(context, loginState.accountId) {
                            appJwappScoreCache(context, loginState.accountId)
                        } else null,
                        demo = demo != null,
                    )
                },
                transcript = {
                    val site = loginState.sessionManager?.getSiteOrNull("dzpz")
                    val epoch = com.xjtu.toolbox.account.AccountContext.switchEpoch
                    remember(site, epoch) { site?.let { AppTranscriptSource(it, epoch) } }
                },
                saveTranscript = { remember(context) { AppTranscriptSaver(context) } },
                degree = {
                    demo?.degree ?: remember(context, loginState.sessionManager) {
                        loginState.sessionManager?.let { com.xjtu.toolbox.degree.appDegreeSource(context, it) }
                    }
                },
                coupon = {
                    val site = loginState.sessionManager?.getSiteOrNull("coupon")
                    remember(site) { site?.let { AppCouponSource(it) } }
                },
                couponSummary = {
                    remember(context, loginState.accountId) {
                        androidCouponSummary(context, loginState.accountId.takeIf { it.isNotBlank() })
                    }
                },
                openCertificateLink = router::open,
                tipRoutes = { demo?.let { com.xjtu.toolbox.demo.demoTipRouteIds() } },
                bulletinHistory = if (demo != null || destination != MobileCampusPage.TIPS) null else remember {
                    com.xjtu.toolbox.bulletin.BulletinHistorySource(
                        com.xjtu.toolbox.BuildConfig.VERSION_NAME, com.xjtu.toolbox.BuildConfig.VERSION_CODE,
                    ) {
                        com.xjtu.toolbox.bulletin.BulletinApi.fetch(com.xjtu.toolbox.BuildConfig.VERSION_NAME)?.rawJson
                    }
                },
                vpn = WebVpnUtil, openVpn = onOpenWithWebVpn,
                demoOpenUrl = if (demo != null) ({ url -> openPublicUrl(context, url) }) else null,
                requestSeatReminder = if (demo != null || destination != MobileCampusPage.ROOMS) null else run {
                    var onPermission by remember { mutableStateOf<((Boolean) -> Unit)?>(null) }
                    val permission = androidx.activity.compose.rememberLauncherForActivityResult(
                        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
                    ) {
                        onPermission?.invoke(com.xjtu.toolbox.notification.NoticeNotifier.canPost(context))
                        onPermission = null
                    }
                    remember(permission, context) {
                        val request: com.xjtu.toolbox.emptyroom.SeatReminderRequest = { onResult ->
                            if (com.xjtu.toolbox.notification.NoticeNotifier.canPost(context)) onResult(true)
                            else {
                                onPermission = onResult
                                permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }
                        request
                    }
                },
            )
        },
        downloads = { route ->
            AppDownloadManagerScreen(onBack = back, focusFileUri = route.focusFileUri)
        },
        lms = { route ->
            val manager = loginState.sessionManager
            if (demo != null) {
                LmsScreen(
                    source = demo.lms, initialCourseId = route.courseId, initialActivityId = route.activityId,
                    initialBulletinId = route.bulletinId, initialMessages = route.messages, onBack = back,
                )
            } else if (manager == null) {
                LaunchedEffect(Unit) { back() }
            } else {
                val lmsContext = LocalContext.current
                val accountId = loginState.accountId
                val lmsEpoch = com.xjtu.toolbox.account.AccountContext.switchEpoch
                MobileLmsPage(
                    sessionCurrent = {
                        loginState.sessionManager === manager && loginState.accountId == accountId &&
                            com.xjtu.toolbox.account.AccountContext.switchEpoch == lmsEpoch
                    },
                    route = route, navigate = router::open,
                    // 第一次取数时才登录，页面不用等
                    source = remember(manager) {
                        AppLmsSource.lazy(
                            { manager.ensureSite(com.xjtu.toolbox.auth.LoginType.LMS, userInitiated = true) },
                            AppLmsSink(lmsContext),
                        )
                    },
                    onBack = back,
                    cacheStore = deps.lmsCache(lmsContext, accountId, lmsEpoch),
                    // 导航条目退出时会销毁自己的 LifecycleOwner，提交复查要能继续到宿主 Activity 结束。
                    homeworkScope = (LocalActivity.current as? LifecycleOwner)?.lifecycleScope,
                    onHomeworkSubmitted = { course, activity ->
                        withContext(Dispatchers.IO) {
                            if (accountId.isNotEmpty() && accountId == com.xjtu.toolbox.account.AccountContext.activeAccountId &&
                                lmsEpoch == com.xjtu.toolbox.account.AccountContext.switchEpoch
                            ) com.xjtu.toolbox.lms.LmsDueStore.confirmSubmitted(accountId, course, activity)
                        }
                    },
                    videoPlayer = AndroidVideoPlayerHost,
                    onAskAgent = { sendToPidai(it, router::open) },
                    warmUpSso = { manager.ensureLmsWebSso() },
                    // 附件「已经下过就不再重复下载、点一下打开」用的登记表 —— 与「我的-下载管理」同一份
                    files = remember(lmsContext) { com.xjtu.toolbox.media.AppDownloadedFilesHost(lmsContext) },
                )
            }
        },
        textbooks = { route ->
            val preview = demo.takeIf { route == AppRoute.Jiaocai }
            val entry = MobileTextbookEntry(route, loginState.hasCredentials, router::open, preview != null)
            AppJiaocaiScreen(
                site = if (preview == null) jiaocaiSite(loginState) else null,
                demo = preview,
                onBack = back,
                onOpenBook = entry.onOpenBook,
                initialTab = entry.initialTab,
                authExpiredRoute = entry.route,
            )
        },
        reader = { reader ->
            val jiaocai1Context = LocalContext.current
            val plugins = remember(jiaocai1Context) { PluginManager.get(jiaocai1Context) }
            LaunchedEffect(plugins) { plugins.refresh() }
            val compatiblePlugins = if (demo == null) plugins.records.filter {
                it.enabled && it.id !in plugins.brokenIds &&
                    it.manifest.apiVersionError() == null && it.manifest.hostVersionError() == null
            } else emptyList()
            val textbookPlugin = compatiblePlugins.firstOrNull { it.id == TextbookPluginBridge.ID }
            val textbookPluginEnabled = textbookPlugin != null
            val annotationProfile = textbookPlugin?.manifest?.readerAnnotations
            val penPalette = remember(annotationProfile) {
                annotationProfile?.let { profile ->
                    fun colors(values: List<com.xjtu.toolbox.plugin.PluginReaderColor>) = values.map {
                        com.xjtu.toolbox.jiaocai1.Jiaocai1PenColor(
                            it.label,
                            it.rgb.drop(1).toInt(16) or (0xFF shl 24),
                        )
                    }
                    fun widths(value: com.xjtu.toolbox.plugin.PluginReaderWidths?) = value?.let { widthSet ->
                        com.xjtu.toolbox.jiaocai1.Jiaocai1PenWidthRange(
                            widthSet.minPercent, widthSet.maxPercent, widthSet.defaultPercent,
                        )
                    }
                    com.xjtu.toolbox.jiaocai1.Jiaocai1PenPalette(
                        colors(profile.ink), colors(profile.highlighter), widths(profile.inkWidths), widths(profile.highlighterWidths),
                    )
                }
            }
            val readerAssistant = compatiblePlugins.firstNotNullOfOrNull { it.manifest.readerAssistant }
                ?: PluginReaderAssistant().takeIf { textbookPluginEnabled }
            val epoch = com.xjtu.toolbox.account.AccountContext.switchEpoch
            val annotationStore = remember(jiaocai1Context, reader.ssno, textbookPluginEnabled, epoch) {
                if (textbookPluginEnabled) AndroidTextbookAnnotations(jiaocai1Context, reader.ssno) else null
            }
            AndroidTextbookAgentLayout(readerAssistant, loginState, router) { askAgent ->
                MobileTextbookReader(
                    route = reader,
                    localPdf = remember(jiaocai1Context, reader.ssno) { AndroidLocalPdfStore(jiaocai1Context) },
                    shelf = remember(jiaocai1Context) { AppJiaocai1ShelfStore(jiaocai1Context) },
                    onBack = back,
                    localPageTools = if (textbookPluginEnabled) {
                        { title, index ->
                            if (TextbookPluginBridge.select(reader.ssno, title, index)) {
                                PluginOverlay.open(TextbookPluginBridge.ID, TextbookPluginBridge.PAGE)
                            }
                        }
                    } else null,
                    annotationStore = annotationStore, penPalette = penPalette,
                    onAskAgent = askAgent, askAgentLabel = readerAssistant?.actionLabel.orEmpty(),
                ) { show ->
                    WithSite("jiaocai") { site ->
                        show(remember(site, jiaocai1Context, reader.ssno) {
                            AppJiaocai1Source(site, jiaocai1Context.cacheDir)
                        })
                    }
                }
            }
        },
        fitness = {
            val fitnessContext = LocalContext.current
            val account = loginState.accountId.takeIf { it.isNotEmpty() }
            val sportsEpoch = com.xjtu.toolbox.account.AccountContext.switchEpoch
            val page = remember(account, sportsEpoch, router, fitnessContext) {
                val session = com.xjtu.toolbox.schedule.DataScheduleSession(
                    { loginState.sessionManager }, { loginState.sessionManager?.credentials },
                )
                com.xjtu.toolbox.sports.MobileFitnessPage(
                    account.orEmpty(), sportsEpoch, com.xjtu.toolbox.data.DataCache(fitnessContext, account),
                    teaching = { session.ensureLogin(userInitiated = false) },
                    current = {
                        com.xjtu.toolbox.account.AccountContext.switchEpoch == sportsEpoch &&
                            loginState.accountId == account.orEmpty()
                    },
                    navigate = router::open, dispatcher = Dispatchers.IO,
                ) { stat ->
                    HomeStats.push(fitnessContext, AppRoute.Fitness, stat.value, stat.detail, account, stat.lines)
                    HomeStats.markFetched(fitnessContext, AppRoute.Fitness, account)
                    com.xjtu.toolbox.home.HomeSignals.bumpStatsVersion()
                }
            }
            WithSite("fitness") { site ->
                com.xjtu.toolbox.sports.CampusSportsScreen(
                    source = remember(site, account, sportsEpoch) { com.xjtu.toolbox.fitness.CampusSportsApi(site) },
                    fitnessSource = remember(site, account, sportsEpoch) { com.xjtu.toolbox.fitness.FitnessApi(site) },
                    accountKey = page.accountKey,
                    runningAccountId = account.orEmpty(),
                    runningWebSession = site,
                    onBack = back,
                    onOpenWeb = page::openWeb,
                    loadTermStart = page.calendar::start,
                    onScoreLoaded = page::scoreLoaded,
                )
            }
        },
        plugins = { it ->
            com.xjtu.toolbox.plugin.PluginManagement(it, back, router::open)
        },
        webPlugin = { web ->
            com.xjtu.toolbox.plugin.PluginWebScreen(
                pluginId = web.pluginId,
                loginState = loginState,
                demo = demo != null,
                onBack = back,
            )
        },
        pluginTools = { tools ->
            com.xjtu.toolbox.plugin.PluginToolsScreen(
                pluginId = tools.pluginId,
                onBack = back,
            )
        },
        plugin = { plugin ->
            com.xjtu.toolbox.plugin.PluginPageScreen(
                pluginId = plugin.pluginId,
                pageId = plugin.page,
                onBack = back,
            )
        },
        browser = { browser ->
            val destination = remember(browser.url, browser.then) { BrowserDestination(browser.url, browser.then) }
            val host = destination.initialHost
            val destinationHost = destination.destinationHost
            // #1056 安全：自动登录（cookie/TGC 注入）只给学校域名白名单与场馆 IP。
            // 以前这里对任意网址都回退 jwxt 会话，内置浏览器打开一个普通外链也会被注进学校 cookie。
            val manager = loginState.sessionManager
            val venueFlow = isVenueBrowserFlow(host, destinationHost)
            val campusBrowser = isSchoolHost(host) || isSchoolHost(destinationHost) || venueFlow
            // 「网站导航」（xjtu-links.com）不是学校域，但它是校内服务的目录页：同样带 jwxt 会话进来
            // （browserCarriesCampusSession，含目录页），点开的校内链接才能补新后注进新 TGC、按当前访问方式
            // 走网关（#1020）。cookie 注入仍受 restrictToSchool 白名单约束，目录自己的域拿不到任何会话 cookie。
            val carriesSession = browserCarriesCampusSession(host, destinationHost, browser.url)
            val site = if (carriesSession) {
                manager?.getSiteOrNull(destination.site.siteKey())
                    ?: manager?.getSiteOrNull("jwxt")
            } else {
                null
            }
            // 这个站点走着 WebVPN（「校外全部经 WebVPN」）时，它的登录态在网关会话里，直连地址上一个 cookie 都没有，
            // 浏览器打开直连地址就得重新登录（#1015）。改成网关地址打开，cookie 用网关那份
            val viaGateway = site?.currentAccessMode == com.xjtu.toolbox.auth.AccessMode.WEBVPN
            // 「网站导航」（xjtu-links.com）里点开的都是校内服务：进页时先把统一认证的登录态补新，
            // 点开时注进 WebView 的 TGC 才是活的；补不上（没网、取消短信验证、未登录）也照常打开，
            // 页里点开时网页还能自己登录。与「官方服务」同一条路，见 ensureYwtbWebSso（#1020、#918）。
            // #1056：只有学校链接的**外部入口**（系统「默认打开」/页内粘贴，external = true）首载前才补新并等待；
            // 普通内置浏览器路由（学籍证明 dzpz、学堂作业提交等应用内页面）保持基线——不额外启动前台补新
            // （可能弹短信验证或拖慢首载），也不改变它们原来的首载时序。场馆预订有自己的会话，不额外补新。
            val schoolEntry = browser.external && campusBrowser && !venueFlow
            // 学校链接外部入口要补的是**目标页真正要用的那一份**登录态（#1056 审查）：「校外全部经 WebVPN」关着时，
            // 一网通办 / 教务钉死直连，图书馆、考勤却绑在网关后端——只跑 ensureYwtbWebSso 补的是直连那份，
            // 校外打开图书馆 / 考勤的链接时网关会话过期了照样落到网关登录页。目标站点此刻在网关后端（viaGateway，
            // 取自同一份 site 快照）时改补网关会话（ensureWebVpnLogin：探活 / 续票 / 必要时重登，顺带覆盖网关背后
            // 那份统一认证登录态）；直连目标仍走 ensureYwtbWebSso（同一 NORMAL backend 的 TGC 各站点共用）。
            val prepareWebSso: (suspend () -> Boolean)? = remember(browser.url, manager, demo, viaGateway, schoolEntry) {
                val m = manager
                if (demo != null || m == null || !(isXjtuLinksNavigation(browser.url) || schoolEntry)) {
                    null
                } else {
                    val prepare: suspend () -> Boolean = {
                        if (schoolEntry && viaGateway) {
                            m.ensureWebVpnLogin()
                            true
                        } else m.ensureYwtbWebSso()
                    }
                    prepare
                }
            }
            val deferred = schoolEntry && prepareWebSso != null
            val targets = remember(destination, viaGateway, deferred) {
                if (deferred) {
                    BrowserDestination.Targets(
                        browserEntryUrl(browser.url, viaGateway, deferred = true),
                        browserEntryUrl(browser.then, viaGateway, deferred = true),
                    )
                } else {
                    runCatching { destination.resolve(viaGateway, WebVpnUtil) }
                        .getOrElse { destination.resolve(false, WebVpnUtil) }
                }
            }
            val url = targets.url
            val thenUrl = targets.then
            BrowserScreen(
                initialUrl = url,
                thenUrl = thenUrl,
                site = site,
                cookieClient = if (WebVpnUtil.isWebVpnUrl(url)) loginState.webVpnClientOrNull else null,
                extraCookieDomains = if (carriesSession) {
                    listOfNotNull(host, destinationHost, "webvpn.xjtu.edu.cn".takeIf { viaGateway })
                } else {
                    emptyList()
                },
                prepareWebSso = prepareWebSso,
                webSsoOnDemand = deferred,
                onAskAgent = { sendToPidai(it, router::open) },
                onBack = back,
            )
        },
        official = {
            WithSite(com.xjtu.toolbox.auth.YwtbSession.SITE_KEY) { site ->
                com.xjtu.toolbox.officialservices.OfficialServicesScreen(
                    site = site,
                    manager = loginState.sessionManager,
                    onBack = back,
                    onOpen = { url -> router.open(AppRoute.Browser(url)) },
                )
            }
        },
        settings = {
            val context = androidx.compose.ui.platform.LocalContext.current
            val options = remember(context) { com.xjtu.toolbox.dev.DemoOptions.settings(context) }
            MobileSettingsPage(
                versionName = com.xjtu.toolbox.BuildConfig.VERSION_NAME,
                hasCredentials = loginState.hasCredentials, demo = demo != null,
                guestOptions = {
                    it.withDeveloperOptions(
                        options,
                        forced = if (com.xjtu.toolbox.dev.DemoOptions.ALWAYS_ON) true else null,
                        page = if (com.xjtu.toolbox.dev.DemoOptions.ALWAYS_ON) ({ com.xjtu.toolbox.dev.DeveloperOptionsScreen(it) }) else null,
                    )
                },
                onBack = back,
                openDeveloperPage = com.xjtu.toolbox.dev.DemoOptions.openDeveloperPage,
                onDeveloperPageOpened = { com.xjtu.toolbox.dev.DemoOptions.openDeveloperPage = false },
                store = remember { SettingsStore(keyValueStore(SettingsStore.APP_SETTINGS_FILE)) },
                dataPrivacySection = { com.xjtu.toolbox.settings.AppDataPrivacySection(allowCredentials = false) },
            ) {
                rememberAppSettingsHost(
                    credentialStore = credentialStore,
                    onNetworkModeChanged = { loginState.onNetworkChanged() },
                    agentPage = { onAgentBack ->
                        val agentContext = androidx.compose.ui.platform.LocalContext.current
                        com.xjtu.toolbox.agent.AgentSettingsStandalone(
                            host = remember(agentContext, loginState) {
                                com.xjtu.toolbox.agent.AndroidAgentHost(agentContext, loginState, demo)
                            },
                            onBack = onAgentBack,
                            appearanceSection = if (demo == null) ({ com.xjtu.toolbox.agent.PidaiAppearancePanel { com.xjtu.toolbox.agent.PidaiPushPreferences() } }) else null,
                        )
                    },
                ).let { if (demo != null) it.withDemoCapabilities() else it }
            }
        },
        scan = {
            com.xjtu.toolbox.qrlogin.QrLoginScreen(
                sessionManager = loginState.sessionManager,
                onBack = back,
                onLibrarySeat = { qr ->
                    if (router.isScanning()) router.scannedSeat(qr, back)
                },
            )
        },
        bulletin = { route ->
            val context = LocalContext.current
            MobileBulletinDetail(
                route, com.xjtu.toolbox.BuildConfig.VERSION_NAME, com.xjtu.toolbox.BuildConfig.VERSION_CODE,
                hasUpdater = true, onBack = back,
                onOpenUrl = { url -> if (demo != null) openPublicUrl(context, url) else router.open(AppRoute.Browser(url)) },
            )
        },
        community = { route ->
            val context = LocalContext.current
            val app = context.applicationContext
            androidx.compose.runtime.CompositionLocalProvider(
                com.xjtu.toolbox.community.LocalCommunityDiagnostics provides {
                    if (route == AppRoute.Feedback) feedbackDiagnostics(app) else communityDiagnostics(app)
                },
            ) {
                MobileCommunityPage(
                    route = route, demo = demo != null,
                    client = { GithubNetwork.client },
                    polls = { com.xjtu.toolbox.feedback.AppFeedbackPolls },
                    onBack = back, openUrl = { openPublicUrl(context, it) }, navigate = router::open,
                )
            }
        },
        game = { game ->
            game.Content(back, router::open, { rememberHopLandmarkImages() }, { rememberAppOnlineLobby() }) { session, state, modifier ->
                AndroidMergeSurface(session, state, modifier, back)
            }
        },
        report = {
            TermReportScreen(onBack = back, onNavigate = router::openAsPage)
        },
        accounts = {
            val context = androidx.compose.ui.platform.LocalContext.current
            val options = remember(context) { com.xjtu.toolbox.dev.DemoOptions.settings(context) }
            MobileAccountManagerScreen(
                accountManager = remember(options, accountManager) { options.accounts(accountManager) },
                accountsRevision = options.added,
                hasCredentials = loginState.hasCredentials,
                onOpenSettings = { router.open(AppRoute.Settings) },
                activeAccountId = loginState.accountId,
                demo = demo != null,
                accountPhoto = AppAccountPhotoSource,
                onBack = back,
            )
        },
    )
}

/** 打开和返回都使用同一个源卡片叠加层，与目标页双向渐变。 */
@Composable
internal fun ExpandOriginPopOverlay(screenCornerPx: Float) {
    // 自适应刷新率下没人声明就按低档出帧（实测 30 帧）：转场在跑时每帧重画这一层，替整段转场要高帧率
    if (ExpandOrigins.contentTransition.value != null) {
        androidx.compose.foundation.layout.Box(
            Modifier.fillMaxSize()
                .preferredFrameRate(androidx.compose.ui.FrameRateCategory.High)
                .drawBehind { ExpandOrigins.contentTransition.value?.progress },
        )
    }
    MobileOriginOverlay(screenCornerPx)
}

/** 等站点会话出现再显示（刚登上时可能晚一两帧注册），约 1.5 秒还没有就 [onTimeout]。 */
@Composable
fun AwaitSite(
    loginState: AppLoginState,
    siteKey: String,
    onTimeout: () -> Unit,
    content: @Composable (SiteSession) -> Unit,
) {
    var site by remember { mutableStateOf(loginState.sessionManager?.getSiteOrNull(siteKey)) }
    val ready = site
    if (ready != null) {
        content(ready)
    } else {
        LaunchedEffect(Unit) {
            repeat(12) {
                delay(120)
                loginState.sessionManager?.getSiteOrNull(siteKey)?.let {
                    site = it
                    return@LaunchedEffect
                }
            }
            onTimeout()
        }
    }
}

/** 公开社区沿用原有诊断字段，不读取手动工单的冷启动统计。 */
internal fun communityDiagnostics(context: android.content.Context): String = diagnosticsText(context, null)

internal fun feedbackDiagnostics(context: android.content.Context): String = diagnosticsText(
    context,
    runCatching { com.xjtu.toolbox.feedback.FeedbackApi.config?.diagnostics?.invoke() }
        .getOrNull()?.takeIf { it.isNotBlank() },
)

private fun diagnosticsText(context: android.content.Context, startup: String?): String = listOfNotNull(
    "app版本：${com.xjtu.toolbox.BuildConfig.VERSION_NAME} (${com.xjtu.toolbox.BuildConfig.VERSION_CODE})", // l10n-ignore — GitHub 反馈中的诊断字段
    "预览版：${if (com.xjtu.toolbox.BuildConfig.IS_PREVIEW) "是" else "否"}", // l10n-ignore — GitHub 反馈中的诊断字段
    "设备型号：${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}", // l10n-ignore — GitHub 反馈中的诊断字段
    "系统版本：${android.os.Build.DISPLAY}, Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})", // l10n-ignore — GitHub 反馈中的诊断字段
    startup,
    com.xjtu.toolbox.error.CrashReporter.latestCrash(context)?.let {
        "<details><summary>最近一次崩溃日志</summary>\n\n```\n${it.trim()}\n```\n</details>" // l10n-ignore — GitHub 反馈中的诊断字段
    },
).joinToString("\n")

/** 教材中心会话；没账号时为 null，教材页只剩书架里的本地 PDF 可用。 */
private fun jiaocaiSite(loginState: AppLoginState): SiteSession? =
    loginState.sessionManager?.getSiteOrNull("jiaocai")?.takeIf { loginState.hasCredentials }
