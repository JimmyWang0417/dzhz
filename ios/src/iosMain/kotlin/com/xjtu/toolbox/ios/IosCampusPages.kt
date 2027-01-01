package com.xjtu.toolbox.ios

import io.github.dzhz.ui.theme.DzhzTheme
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.xjtu.toolbox.agent.AgentForward
import com.xjtu.toolbox.agent.AgentPendingPrompt
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.bus.BusScreen
import com.xjtu.toolbox.cache.DemoData
import com.xjtu.toolbox.campus.IosFaculty
import com.xjtu.toolbox.campus.activities
import com.xjtu.toolbox.campus.campusCard
import com.xjtu.toolbox.campus.emptyRooms
import com.xjtu.toolbox.campus.iosBus
import com.xjtu.toolbox.home.HomeStatStore
import com.xjtu.toolbox.home.couponEntry
import com.xjtu.toolbox.home.publishCoupons
import com.xjtu.toolbox.campus.iosAccountSuffix
import com.xjtu.toolbox.campus.iosNotices
import com.xjtu.toolbox.campus.iosPublicRooms
import com.xjtu.toolbox.campus.iosYellowPages
import com.xjtu.toolbox.campus.mealCoupons
import com.xjtu.toolbox.campus.paymentCode
import com.xjtu.toolbox.campus.schoolInbox
import com.xjtu.toolbox.campus.sportsVenues
import com.xjtu.toolbox.card.CampusCardScreen
import com.xjtu.toolbox.card.MealReportExport
import com.xjtu.toolbox.coupon.CouponScreen
import com.xjtu.toolbox.demo.DEMO_UNAVAILABLE
import com.xjtu.toolbox.demo.DemoBusSource
import com.xjtu.toolbox.emptyroom.EmptyRoomScreen
import com.xjtu.toolbox.emptyroom.SeatReminderRequest
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.faculty.FacultyMember
import com.xjtu.toolbox.faculty.FacultyScreen
import com.xjtu.toolbox.faculty.InitialsFacultyPhoto
import com.xjtu.toolbox.inbox.InboxScreen
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.appRouteOf
import com.xjtu.toolbox.notification.MergedNotificationPage
import com.xjtu.toolbox.notification.NoticeSource
import com.xjtu.toolbox.notification.Notification
import com.xjtu.toolbox.notification.NotificationPage
import com.xjtu.toolbox.notification.NotificationScreen
import com.xjtu.toolbox.notification.NotificationSource
import com.xjtu.toolbox.pay.PaymentCodeScreen
import com.xjtu.toolbox.pay.PaymentSelectionStore
import io.github.dzhz.ui.platform.BitmapLruCache
import io.github.dzhz.ui.platform.decodeImage
import io.github.dzhz.ui.platform.decodeImageSize
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.secureKeyValueStore
import com.xjtu.toolbox.platform.showFailure
import io.github.dzhz.ui.platform.toPngBytes
import com.xjtu.toolbox.schedule.ScheduleCache
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.glass.LocalGlassStyle
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.platform.sensitive
import com.xjtu.toolbox.ss.SsActivityScreen
import com.xjtu.toolbox.util.todayOnCampus
import com.xjtu.toolbox.venue.MobileVenuePage
import com.xjtu.toolbox.yellowpage.YellowPageScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import platform.UIKit.UIScreen
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.xjtu.toolbox.main.AppRouter
import com.xjtu.toolbox.main.LoginGate
import com.xjtu.toolbox.main.SiteLoginHost
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.xjtu.toolbox.ios.l10n.IosStrings

/** 没有演示数据的功能。首页不会给入口，从深链进来才会看到。 */
@Composable
internal fun IosNoDemoPage(title: String, context: IosPageContext) {
    PageScaffold(title = title, onBack = context.back) { page ->
        EmptyState(title = DEMO_UNAVAILABLE, modifier = Modifier.fillMaxSize().padding(top = page.top))
    }
}

// ── 校园卡、付款码、加餐券 ──

@Composable
internal fun IosCampusCardPage(context: IosPageContext) {
    val demo = context.demo
    if (demo != null) {
        CampusCardScreen(
            source = demo.student.campusCard,
            onBack = context.back,
            glass = LocalGlassStyle.current,
            onOpenCoupon = { context.open(AppRoute.Coupon) },
            mealReportExport = mealReportExport,
        )
        return
    }
    IosSiteGate(context, LoginType.CAMPUS_CARD) { session ->
        CampusCardScreen(
            source = remember(session) { session.campusCard(IosCardCache(context.workspace)) },
            onBack = context.back,
            glass = LocalGlassStyle.current,
            onOpenCoupon = { context.open(AppRoute.Coupon) },
            couponStat = { withContext(Dispatchers.Default) { HomeStatStore(context.workspace.cache).couponEntry() } },
            mealReportExport = mealReportExport,
        )
    }
}

/** 海报交给系统分享面板，「存储图像」和发给别人都在里面。 */
private val mealReportExport = MealReportExport(IosStrings.current.campusMealReportExport) { image ->
    val png = withContext(Dispatchers.Default) { image.toPngBytes() }
    if (png == null || !shareIosBytes(IosStrings.current.campusMealReportFilename, png)) showFailure(IosStrings.current.campusImageExportFailed)
}

/** 付款码：盖在当前页上的一张卡，不进返回栈。演示账号由跳转那一步拦下。 */
@Composable
internal fun IosPaymentCodeOverlay(router: AppRouter, context: IosPageContext, login: SiteLoginHost) {
    val session = context.session
    if (!router.showPaymentCode || session == null) return
    val close = { router.showPaymentCode = false }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        LoginGate(
            type = LoginType.CAMPUS_CARD,
            title = IosStrings.current.campusPaymentCodeTitle,
            cached = false,
            loginState = login,
            onBack = close,
            asCard = true,
        ) {
            FullBrightness()
            Box(Modifier.sensitive()) {
                PaymentCodeScreen(
                    source = remember(session) { session.paymentCode() },
                    // 券是各人自己的，按账号分开存
                    selections = remember(session) { PaymentSelectionStore(secureKeyValueStore(iosPaymentStore(session.accountId))) },
                    onDismiss = close,
                )
            }
        }
    }
}

/** 付款时勾了哪些加餐券，在钥匙串里。删账号时要清。 */
internal fun iosPaymentStore(accountId: String): String = "payment_code" + iosAccountSuffix(accountId)

/** 出示付款码时把屏幕调到最亮；离开这一页或切到后台就恢复，系统不会替应用恢复。 */
@Composable
private fun FullBrightness() {
    LifecycleResumeEffect(Unit) {
        val screen = UIScreen.mainScreen
        val before = screen.brightness
        screen.brightness = 1.0
        onPauseOrDispose {
            // 期间用户自己调暗过，就按用户的来
            if (screen.brightness > 0.95) screen.brightness = before
        }
    }
}

@Composable
internal fun IosCouponPage(context: IosPageContext) {
    if (context.demo != null) return IosNoDemoPage(IosStrings.current.campusMealCouponTitle, context)
    IosSiteGate(context, LoginType.COUPON) { session ->
        val stats = remember(session) { HomeStatStore(context.workspace.cache) }
        CouponScreen(
            source = remember(session) { session.mealCoupons() },
            onBack = context.back,
            onSummary = { value, detail, count ->
                session.publishIfCurrent { stats.publishCoupons(value, detail, count) }
            },
        )
    }
}

// ── 场馆、空闲教室、校车、黄页 ──

@Composable
internal fun IosVenuePage(context: IosPageContext) {
    if (context.demo != null) return IosNoDemoPage(IosStrings.current.campusSportsVenueTitle, context)
    IosSiteGate(context, LoginType.VENUE) { session ->
        MobileVenuePage(
            source = remember(session) { session.sportsVenues() },
            onBack = context.back,
            onOpenBrowser = { url, then -> context.open(AppRoute.Browser(url, then)) },
        )
    }
}

/** 公开课表不用登录；实时占用、直接查教务要用到时才登。 */
@Composable
internal fun IosEmptyRoomPage(context: IosPageContext) {
    val demo = context.demo
    val session = context.session
    val prefs = remember { keyValueStore("empty_room") }
    EmptyRoomScreen(
        source = remember(demo, session) { demo?.emptyRooms ?: session?.emptyRooms() ?: iosPublicRooms },
        accountType = if (demo != null) null else context.workspace.accountType,
        onBack = context.back,
        showCdnTip = demo == null && !prefs.getBoolean("empty_room_cdn_tip", false),
        onCdnTipRead = { prefs.putBoolean("empty_room_cdn_tip", true) },
        requestSeatReminder = if (demo != null) null else rememberSeatReminderRequest(),
    )
}

@Composable
private fun rememberSeatReminderRequest(): SeatReminderRequest {
    val scope = rememberCoroutineScope()
    return remember(scope) {
        { onResult -> scope.launch { onResult(IosSystem.requestNotifications()) } }
    }
}

@Composable
internal fun IosBusPage(context: IosPageContext) {
    BusScreen(
        source = if (context.demo != null) DemoBusSource else iosBus, onBack = context.back,
        requestReminder = if (context.demo != null) null else rememberSeatReminderRequest(),
    )
}

@Composable
internal fun IosYellowPagePage(context: IosPageContext) {
    if (context.demo != null) return IosNoDemoPage(IosStrings.current.campusYellowPagesTitle, context)
    YellowPageScreen(
        api = remember(context.workspace) { iosYellowPages(context.workspace.cache) },
        onBack = context.back,
        errorText = { FriendlyError.of(it, IosStrings.current.campusLoadYellowPages) },
    )
}

// ── 教师主页 ──

@Composable
internal fun IosFacultyPage(context: IosPageContext) {
    if (context.demo != null) return IosNoDemoPage(IosStrings.current.campusTeacherHomepageTitle, context)
    FacultyScreen(
        source = IosFaculty.source,
        onBack = context.back,
        onOpenUrl = context::openWeb,
        photo = { member, modifier -> IosFacultyPhoto(member, modifier) },
    )
}

/** 证件照都是小图，只留在内存里。确认没有照片的记下来，不反复去要；断网、超时不记，下次再试。都只在主线程读写。 */
private object FacultyPhotos {
    private const val MAX_SIDE = 720
    private val images = BitmapLruCache(12L * 1024 * 1024)
    private val missing = mutableSetOf<String>()

    fun cached(url: String): ImageBitmap? = images[url]

    suspend fun load(url: String): ImageBitmap? {
        if (url.isBlank() || url in missing) return null
        val bytes = try {
            IosFaculty.photo(url)
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            return null
        }
        val image = bytes?.let {
            withContext(Dispatchers.Default) { decodeImageSize(it)?.let { size -> decodeImage(it, size, MAX_SIDE) } }
        }
        if (image != null) images[url] = image else missing += url
        return image
    }
}

/** 教师照片，取不到时画姓名首字。尺寸和形状由 [modifier] 给。 */
@Composable
private fun IosFacultyPhoto(member: FacultyMember, modifier: Modifier) {
    val url = remember(member.picUrl) { IosFaculty.photoUrl(member.picUrl) }
    // 先读内存：不然滚回来、进详情都要先闪一下首字
    var image by remember(url) { mutableStateOf(FacultyPhotos.cached(url)) }
    LaunchedEffect(url) { if (image == null) image = FacultyPhotos.load(url) }
    val photo = image ?: return InitialsFacultyPhoto(member, modifier)
    Image(
        bitmap = photo,
        contentDescription = null,
        modifier = modifier.background(DzhzTheme.colors.card),
        contentScale = ContentScale.Crop,
        // 证件照的脸在上半，裁剪时对齐顶部
        alignment = Alignment.TopCenter,
    )
}

// ── 通知、消息、活动 ──

@Composable
internal fun IosNotificationPage(context: IosPageContext) {
    val demo = context.demo != null
    NotificationScreen(
        source = if (demo) DemoNotices else iosNotices,
        onBack = context.back,
        onNavigate = context.open,
        onAskAgent = if (iosSettings.agentEnabled) context::askPidai else null,
        // 真实账号传 null：页面自己按账号记住选了哪些来源
        preferences = remember(demo) { if (demo) keyValueStore("notification_sources_demo") else null },
        article = if (demo) null else ({ link, close -> IosArticle(context, link, close) }),
    )
}

/** 分栏右边的原文。每篇自己一份网页，换一篇或关掉就释放，不攒着。 */
@Composable
private fun IosArticle(context: IosPageContext, link: String, close: () -> Unit) {
    val owner = remember(link) { object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() } }
    DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
        IosBrowserPage(IosPageContext(context.workspace, context.bulletins, close, context.open), AppRoute.Browser(link))
    }
}

/** 带着这段内容打开小岱，只填进输入框，由用户自己发。 */
private fun IosPageContext.askPidai(forward: AgentForward) {
    AgentPendingPrompt.set(forward.text, snapshot = forward.snapshot, draftOnly = true, label = forward.label)
    open(AppRoute.Agent)
}

/** 演示账号不联网，给几条看得出是示例的。 */
private object DemoNotices : NoticeSource, DemoData {
    private val titles = listOf("示例：期末考试安排", "示例：下学期选课时间", "示例：假期值班安排") // l10n-ignore

    private fun noticesOf(source: NotificationSource): List<Notification> {
        val today = todayOnCampus()
        return titles.mapIndexed { index, title ->
            Notification(
                title = title,
                link = "${source.baseUrl}#demo-$index",
                source = source,
                date = today.minus(index * 2, DateTimeUnit.DAY),
            )
        }
    }

    override suspend fun page(source: NotificationSource, page: Int) =
        NotificationPage(if (page == 1) noticesOf(source) else emptyList(), hasMore = false)

    override suspend fun merged(sources: List<NotificationSource>, page: Int) = MergedNotificationPage(
        items = if (page == 1) sources.flatMap(::noticesOf).sortedByDescending { it.date } else emptyList(),
        skipped = emptySet(),
        hasMore = false,
    )

    override suspend fun search(sources: List<NotificationSource>, keyword: String) = MergedNotificationPage(
        items = sources.flatMap(::noticesOf).filter { keyword in it.title },
        skipped = emptySet(),
        hasMore = false,
    )
}

/** 消息收纳。先画本机存的，进页静默拉一次；用户下拉时才可能弹登录。 */
@Composable
internal fun IosInboxPage(context: IosPageContext) {
    if (context.demo != null) return IosNoDemoPage(IosStrings.current.campusInboxTitle, context)
    val session = context.session ?: return IosPageBox {
        EmptyState(title = IosStrings.current.commonSignInRequired, modifier = Modifier.fillMaxSize())
    }
    val workspace = context.workspace
    val source = remember(session) {
        session.schoolInbox(silent = false, online = IosNetwork::isOnline) { refreshIosLibrary(workspace, session) }
    }
    LaunchedEffect(session) {
        if (!session.canRefreshSilently()) return@LaunchedEffect
        try {
            // 没到该拉的时候它自己会跳过
            session.schoolInbox(silent = true, online = IosNetwork::isOnline).refresh(session.accountId)
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
        }
    }
    val termStart by produceState<LocalDate?>(null, workspace) {
        value = withContext(Dispatchers.Default) {
            runCatching { ScheduleCache.readCurrentTermSchedule(workspace.cache)?.start }.getOrNull()
        }
    }
    InboxScreen(
        source = source,
        onBack = context.back,
        onOpen = { id -> appRouteOf(id)?.let(context.open) },
        account = session.accountId,
        onAskPidai = if (!iosSettings.agentEnabled) null else { item ->
            AgentPendingPrompt.set(
                "展开说说「${item.title}」", // l10n-ignore
                snapshot = "用户从消息收纳里你发的这条消息点进来：\n${item.title}\n${item.body}", // l10n-ignore
            )
            context.open(AppRoute.Agent)
        },
        onForwardToAgent = if (iosSettings.agentEnabled) context::askPidai else null,
        termStart = termStart,
    )
}

@Composable
internal fun IosSsActivityPage(context: IosPageContext) {
    if (context.demo != null) return IosNoDemoPage(IosStrings.current.campusActivitySignupTitle, context)
    IosSiteGate(context, LoginType.SS) { session ->
        SsActivityScreen(
            source = remember(session) { session.activities() },
            onBack = context.back,
            onOpenWeb = context::openWeb,
            locate = { IosLocation.current() },
        )
    }
}
