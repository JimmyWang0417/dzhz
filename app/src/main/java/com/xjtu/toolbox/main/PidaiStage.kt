package com.xjtu.toolbox.main

import com.xjtu.toolbox.ui.overlay.CoverWhile
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.agent.AgentPendingPrompt
import com.xjtu.toolbox.agent.AgentVoiceInput
import com.xjtu.toolbox.agent.PERCH_BOX
import com.xjtu.toolbox.agent.PidaiFlight
import com.xjtu.toolbox.agent.PANEL_COVERS_DOCK
import com.xjtu.toolbox.agent.PidaiDetent
import com.xjtu.toolbox.agent.PidaiInputPanel
import com.xjtu.toolbox.agent.PidaiPanelState
import com.xjtu.toolbox.agent.PidaiMotion
import com.xjtu.toolbox.agent.PidaiOrb
import com.xjtu.toolbox.agent.PidaiPanelSheet
import com.xjtu.toolbox.agent.ProactiveBubbleHost
import com.xjtu.toolbox.agent.rememberAndroidAgentVoiceInput
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.home.AppServices
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.shell.ShellBarAccessoryForm
import com.xjtu.toolbox.ui.components.PidaiPageContext
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 小岱球的全局一份（#557）：大半屏面板开没开、按住说话的语音。底栏右边的球和子页上的悬浮球共用它，
 * 面板挂在导航最外层，子页上也能弹。点球只是打开小岱，不往对话里带东西；用户正在看的那一页由模型自己
 * 用工具读（见 [PidaiPageContext]），这里只在点球那一刻替它留一张截图。
 */
@Stable
internal class PidaiStage(
    val voice: AgentVoiceInput,
    private val context: Context,
    /** 没登记快照的子页：至少告诉小岱是哪一页。 */
    private val routeTitle: () -> String?,
    /**
     * 「哪一页」的身份：压栈页是栈顶那个路由对象（同名的两次打开是两页），栈底主界面是底栏那一格。
     * 读到的界面文字、截图都记着身份，页换了就不再拿出来——只按页名比，同名的另一页会读到上一页的内容。
     */
    private val pageKey: () -> Any?,
    /** 截图用的窗口。 */
    private val window: () -> android.view.Window?,
    /** 此刻这页不许截图（账号页这类）。 */
    private val noScreenshot: () -> Boolean,
) : com.xjtu.toolbox.ui.components.PidaiPageHost {
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val shotDir = java.io.File(context.cacheDir, "pidai_page")

    /** 开着的那张卡片：底栏变成的输入框，往上长成回答窗。 */
    val panel = PidaiPanelState()
    private var hovering by mutableStateOf(false)

    /** 这次按住说话自己截了图，取消时才删；开着时用的是打开那一刻的，得留着。 */
    private var ownShot = false
    var hover: Boolean
        get() = hovering
        set(value) {
            // 本来就没开着的（切底栏时也会设一次）不算收起
            if (hovering && !value) panel.agent.closings++
            hovering = value
            // 截图只活到这次小岱收起
            if (!value) dropShot()
        }

    /** 开着，或者还没收完。 */
    val hoverShown: Boolean get() = hovering || panel.open.value > 0f || panel.fly.value > 0f

    /**
     * 边上那只该扒着探头了：没开着，或者正往回跳、过了半路。跳回来的那只和边上那只读同一份，同一帧开始摆同一个姿势，
     * 换手时两只一模一样。
     */
    val clinging: Boolean get() = !hoverShown || !hovering && panel.fly.value < 0.5f

    private var capturing = false

    /**
     * 底栏那颗球的元素锚点：报告它在窗口里的位置（子页悬浮球在它和停靠点之间走、气泡对着它冒），
     * 悬浮球接手时由锚点把它整颗藏起（见 [PidaiStageHost]）。
     */
    val barAnchor = com.xjtu.toolbox.ui.overlay.ElementAnchor()

    /** 底栏本体的位置：小岱的输入框从这里长出来。 */
    val dockAnchor = com.xjtu.toolbox.ui.overlay.ElementAnchor()

    /** 子页边上那只的位置，用处同 [barAnchor]。 */
    val edgeAnchor = com.xjtu.toolbox.ui.overlay.ElementAnchor()

    /** 底栏那只的身体。 */
    val barMotion = PidaiMotion()

    /** 主界面此刻被上面的页盖住多少（0 = 没盖，1 = 盖满），跟着转场和返回手势逐帧变。 */
    var mainDepth: () -> Float by mutableStateOf({ 0f })


    /** 一份「属于哪一页」的东西：页面身份变了就作废。 */
    private class PageBound<T>(val key: Any?, val value: T)

    /**
     * 没登记的页在点球那一刻从界面读到的文字。之后工具在后台线程读这页时用它——那时大半屏小岱盖在页面上，
     * 不能再现读（会把对话内容当成页面读进去）。页已经换了就不给，见 [pageKey]。
     */
    @kotlin.concurrent.Volatile
    private var scanned: PageBound<String>? = null

    /** 点球那一刻这页的截图（本机文件路径）。 */
    @kotlin.concurrent.Volatile
    private var shot: PageBound<String>? = null

    /** 这页上有密码框：不读文字、不截图。 */
    private var scannedPassword = false

    init {
        // 兜底：上次进程没来得及删的截图，启动时整个清掉
        Thread { shotDir.deleteRecursively() }.start()
    }

    /** 压栈路由按对象认（同一个路由打开两次是两页），底栏格按名字认。 */
    private fun samePage(a: Any?, b: Any?): Boolean = if (a is AppRoute || b is AppRoute) a === b else a == b

    override fun fallbackTitle(): String? = routeTitle()

    override fun fallbackText(): String? = scanned?.takeIf { samePage(it.key, pageKey()) }?.value

    override fun screenshot(): String? = shot?.takeIf { samePage(it.key, pageKey()) }?.value

    /** 没登记的页：在主线程从界面的无障碍语义树里读一遍看得见的文字，存给 [fallbackText]。 */
    private fun scanPage() {
        scannedPassword = false
        // 先作废上一页的：这页读不出来（或这页登记了快照）时别让旧的顶上
        scanned = null
        if (PidaiPageContext.current() != null) return
        val key = pageKey()
        if (routeTitle() == null) return
        val read = PageTextReader.read(window())
        scannedPassword = read == PageTextReader.PASSWORD
        scanned = PageBound(key, if (scannedPassword) "（这页有密码输入，内容没有读取）" else read ?: return)
    }

    private fun page(): Pair<String, String>? {
        scanPage()
        return PidaiPageContext.describe()
    }

    /** 点球：只打开小岱（[open] 由调用方决定进小岱页还是弹大半屏）。 */
    fun tap(open: () -> Unit) {
        val isCurrent = com.xjtu.toolbox.dev.DemoOptions.captureNormalSession()
        if (!isCurrent() || hover || capturing) return
        shoot(isCurrent, open)
    }

    /** 点了页面气泡里的提议：带着这一页把这句直接问出去。 */
    fun ask(text: String, open: () -> Unit) {
        val isCurrent = com.xjtu.toolbox.dev.DemoOptions.captureNormalSession()
        if (!isCurrent()) return
        val here = page() ?: return
        AgentPendingPrompt.fromPage(here.first, here.second, asUserRequest(text))
        shoot(isCurrent, open)
    }

    /**
     * 截下这一页再 [then]。截图留在本机，对话里模型用 read_current_page 要了才交出去，小岱收起就删。
     * 首页、有密码框的页、账号页、登记时说不能截的页不截。没登记的页顺带把界面文字读一遍给工具用。
     */
    private fun shoot(isCurrent: () -> Boolean, then: () -> Unit) {
        dropShot()
        scanPage()
        val entry = PidaiPageContext.current()
        val shootable = PidaiPageContext.title() != null &&
            (entry?.screenshotAllowed() ?: (!scannedPassword && !noScreenshot()))
        if (!shootable) {
            then()
            return
        }
        capturing = true
        val key = pageKey()
        captureWindow(isCurrent) { path ->
            capturing = false
            if (!isCurrent()) {
                path?.let { java.io.File(it).delete() }
                return@captureWindow
            }
            shot = path?.let { PageBound(key, it) }
            then()
        }
    }

    private fun dropShot() {
        shot?.let { java.io.File(it.value).delete() }
        shot = null
    }

    /** 气泡是小岱的口吻（「要我帮你看看…吗？」），发出去要换成用户的口吻（「帮我看看…」），不然模型以为是它自己问的。 */
    private fun asUserRequest(offer: String): String =
        Regex("""^要我帮你(.+?)吗[？?]?$""").find(offer.trim())?.groupValues?.get(1)?.let { "帮我$it" } ?: offer

    /** 截当前窗口（PixelCopy，禁止截屏的窗口会失败），缩到 720 宽存 JPEG，主线程回调路径或 null。 */
    private fun captureWindow(isCurrent: () -> Boolean, done: (String?) -> Unit) {
        val win = window()
        val decor = win?.decorView
        if (win == null || decor == null || decor.width == 0 || decor.height == 0) {
            done(null)
            return
        }
        val full = android.graphics.Bitmap.createBitmap(decor.width, decor.height, android.graphics.Bitmap.Config.ARGB_8888)
        runCatching {
            android.view.PixelCopy.request(win, full, { result ->
                val path = if (!isCurrent() || result != android.view.PixelCopy.SUCCESS) null else runCatching {
                    val scale = (720f / full.width).coerceAtMost(1f)
                    val small = android.graphics.Bitmap.createScaledBitmap(full, (full.width * scale).toInt(), (full.height * scale).toInt(), true)
                    shotDir.mkdirs()
                    val file = java.io.File(shotDir, "page_${System.currentTimeMillis()}.jpg")
                    file.outputStream().use { small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, it) }
                    if (small !== full) small.recycle()
                    file.absolutePath
                }.getOrNull()
                full.recycle()
                done(path)
            }, main)
        }.onFailure {
            full.recycle()
            done(null)
        }
    }

    /** 被戳了回一句：从它身上冒出来；小岱页的首屏也用这一句。 */
    fun speak() {
        // 带着一句话打开的（按住说的、点了页面提议）是有正事，不插嘴
        if (AgentPendingPrompt.waiting) return
        val line = com.xjtu.toolbox.agent.ProactiveRules.pickOnTap(context) ?: return
        com.xjtu.toolbox.agent.ProactiveRules.markTapped(context, line)
        ProactiveBubbleHost.heroLine = line.text
        ProactiveBubbleHost.heroPokes++
        if (hover) panel.whisper = line.text
    }

    /** 按住：开始听；松手转写后开新对话直接发。这一页只截图留着，不随消息带上。卡片已经开着时用打开那一刻的截图。 */
    fun holdStart(open: () -> Unit) {
        val isCurrent = com.xjtu.toolbox.dev.DemoOptions.captureNormalSession()
        if (!isCurrent()) return
        val config = runCatching { com.xjtu.toolbox.agent.AgentConfigStore().load() }.getOrNull()
        val key = config?.voiceKey.orEmpty()
        // 语音用不了（关了，或主模型不是 DeepSeek 又没另填 DeepSeek Key）：按久了也只是想打开小岱，
        // 照点按处理，不拦下来提示配 Key——那样看着像「打开小岱却要配 Key」
        if (key.isBlank()) {
            open()
            return
        }
        ProactiveBubbleHost.clear()
        // 按下那一刻的页面：说话期间页面可能还在变，以开口时看到的为准
        ownShot = !hover
        if (ownShot) shoot(isCurrent) {}
        val session = panel.agent.closings
        voice.begin(key) { text ->
            if (!isCurrent() || session != panel.agent.closings) return@begin
            AgentPendingPrompt.set(text)
            open()
        }
    }

    fun holdEnd(cancel: Boolean) {
        voice.end(cancel)
        if (cancel && ownShot) dropShot()
    }
}

internal val LocalPidaiStage = staticCompositionLocalOf<PidaiStage> { error("PidaiStage 没装") }

/**
 * 装上这个窗口的小岱：本窗口的页面登记时记下它（[com.xjtu.toolbox.ui.components.LocalPidaiPageHost]），
 * 窗口回到前台时把它设为当前窗口，小岱读页面只读它这边的。窗口销毁时撤下，回到上一个窗口。
 */
@Composable
internal fun ProvidePidaiStage(stage: PidaiStage, content: @Composable () -> Unit) {
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(stage, lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) PidaiPageContext.activate(stage)
        }
        // 已经在前台时 addObserver 会立刻补发 ON_RESUME
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            PidaiPageContext.deactivate(stage)
        }
    }
    androidx.compose.runtime.CompositionLocalProvider(
        LocalPidaiStage provides stage,
        com.xjtu.toolbox.ui.components.LocalPidaiPageHost provides stage,
        content = content,
    )
}

@Composable
internal fun rememberPidaiStage(top: () -> AppRoute?, tabTitle: () -> String?): PidaiStage {
    val context = LocalContext.current
    val voice = rememberAndroidAgentVoiceInput()
    return remember(voice) {
        PidaiStage(
            voice,
            context.applicationContext,
            // 带参数的深链路由（思源某门课、某个活动）和目录里那条不相等：先按相等找，再按路由类型找
            // 栈底主界面就报底栏当前那一格
            routeTitle = {
                val route = top()
                if (route == null) {
                    tabTitle()
                } else {
                    (AppServices.all.firstOrNull { it.route == route }
                        ?: AppServices.all.firstOrNull { it.route::class == route::class })?.title
                        ?: fallbackRouteTitle(route)
                }
            },
            pageKey = { top() ?: tabTitle() },
            window = {
                var c: Context? = context
                while (c is android.content.ContextWrapper && c !is android.app.Activity) c = c.baseContext
                (c as? android.app.Activity)?.window
            },
            noScreenshot = { top() is AppRoute.Accounts },
        )
    }
}

/** 不在 [AppServices.all] 里的压栈页，兜底页名。 */
private fun fallbackRouteTitle(route: AppRoute): String? = when (route) {
    AppRoute.Inbox -> "消息"
    AppRoute.Plugins -> "插件"
    is AppRoute.PluginDetail -> "插件详情"
    is AppRoute.PluginWeb -> "插件网页"
    is AppRoute.PluginTools -> "插件工具"
    is AppRoute.Plugin -> "插件"
    is AppRoute.NoticeDetail -> "通知详情"
    is AppRoute.CommunityPost -> "社区帖子"
    AppRoute.Jiaocai1 -> "教材全文"
    is AppRoute.Jiaocai1Reader -> route.title.ifBlank { "教材阅读" }
    else -> null
}

/** 栈顶路由上一次是什么：用来分辨悬浮球这次出场是不是从主界面进来的。 */
private class OrbRouteTrack(var last: AppRoute?) {
    var fromHome = false

    /** 最近那张子页放不放球：回主界面的路上按它算。 */
    var allowed = false
}

/** 球的位移曲线（转场进度 0..1 → 走了多少）：两头缓、中间快，起步和落位都不突兀。 */
private fun orbCurve(t: Float): Float = smooth(t)

/** 0..1 的平滑台阶，两端速度和加速度都为 0。 */
private fun smooth(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return t * t * t * (t * (t * 6f - 15f) + 10f)
}


/** 在底栏和停靠点之间是跳过去的：最高离直线这么高。 */
private val HOP_HEIGHT = 44.dp

/** 页内全屏的东西（思源里的视频播放器）开着的个数：路由没变、球却不该出来，见 [PidaiHideOrb]。 */
private var orbHiders by mutableIntStateOf(0)

/** 页内开了全屏内容（视频播放器）时调用：期间不放悬浮球，挡画面、也破坏沉浸。 */
@Composable
internal fun PidaiHideOrb() {
    DisposableEffect(Unit) { orbHiders++; onDispose { orbHiders-- } }
}

/** 子页上不放悬浮球的路由：小岱页自己、整屏扫码。 */
private fun hidesOrb(route: AppRoute): Boolean = route in NO_ORB_ROUTES

/** 不放悬浮球的页：小岱页自己、整屏扫码、设置、小游戏（全屏玩，球会挡手）、学期总结（全屏翻看，球坏沉浸感）。 */
private val NO_ORB_ROUTES: Set<AppRoute> = setOf(
    AppRoute.Agent, AppRoute.QrScan, AppRoute.Settings, AppRoute.TermReport,
    AppRoute.Games, AppRoute.Game2048, AppRoute.GameMerge, AppRoute.GameBlocks,
    AppRoute.GameHop, AppRoute.GameGomoku, AppRoute.GameGo, AppRoute.GameXiangqi,
)

/**
 * 导航最外层的那一份：子页上的悬浮球 + 大半屏小岱。
 * [top] 是栈顶路由，栈底主界面（有底栏球）时为 null。
 */
@Composable
internal fun PidaiStageHost(
    stage: PidaiStage,
    top: AppRoute?,
    loginState: AppLoginState,
    open: (AppRoute) -> Unit,
    demo: Boolean = false,
) {
    val context = LocalContext.current
    // 看键盘要去哪，不看此刻多高：收起小岱时键盘还在往下走，按高度算会把边上那只藏一下再放出来
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    val imeShown = WindowInsets.imeAnimationTarget.getBottom(LocalDensity.current) > 0
    val bottomClearance = PidaiPageContext.current()?.orbBottomClearance() ?: 0.dp
    // 小岱球只有一颗：主界面被子页盖住多少，悬浮球就从底栏那颗球的位置往自己的停靠点走多少，
    // 转场、返回手势都逐帧跟着；它画在导航最外层，放大 / 缩回的页面盖不住。底栏那颗这段时间不画
    val track = remember { OrbRouteTrack(top) }
    if (track.last != top) {
        track.fromHome = track.last == null
        track.last = top
    }
    if (top != null) track.allowed = !hidesOrb(top)
    val dock: () -> Rect? = remember(stage) { { stage.barAnchor.boundsInWindow } }
    val follow by remember(stage) { androidx.compose.runtime.derivedStateOf { stage.barAnchor.boundsInWindow != null } }
    // 球的位置由「主界面被盖住多少」直接换算，和转场同一拍、手势也跟手；换算用一条两头缓的曲线（见 orbCurve）
    val travel: () -> Float = remember(stage) { { orbCurve(stage.mainDepth().coerceIn(0f, 1f)) } }
    val away by remember(stage) { androidx.compose.runtime.derivedStateOf { stage.mainDepth() > 0.001f } }
    // 回主界面的路上（栈顶已经是主界面，但还没缩回完）球也留着
    val returning = top == null && track.allowed && away && follow
    val shown by remember(stage) { androidx.compose.runtime.derivedStateOf { stage.hoverShown } }
    // 卡片开着时边上那只还在，只是藏着（见下面的 edgeAnchor）：收起时要回到它那儿。键盘是卡片自己弹的，不算
    val visible = (top != null && !hidesOrb(top) || returning) && (!imeShown || shown) && orbHiders == 0
    // 和底栏那颗交接走元素锚点（同菜单、首页卡片放大）：主界面一被盖住（深度离开 0），悬浮球整颗不透明地接手、
    // 锚点把底栏那颗整颗藏起；回到主界面落定（深度回到 0，两颗正好重合）那一帧换回去。
    // 「悬浮球在不在画」和「底栏那颗藏没藏」读的是同一个 covering，又画在同一个窗口里：只硬切一次，同一帧换手（#952）。
    // 以前在深度 0–0.3 里按 a / 1−a 交叉淡化、底栏那颗还借「显示」一起缩放：中途两颗都半透明、
    // 位置大小又没对齐，落地那一帧叠出一个发灰的重影（录屏逐帧可见），就是「闪一下」
    val handing = androidx.compose.runtime.rememberUpdatedState(visible && follow)
    val covering: () -> Boolean = remember(stage) {
        { handing.value && stage.mainDepth() > 0.001f }
    }
    val onMain = androidx.compose.runtime.rememberUpdatedState(top == null && !demo)
    with(stage.barAnchor) { CoverWhile { covering() || onMain.value && stage.hoverShown } }
    with(stage.edgeAnchor) { CoverWhile { !demo && stage.hoverShown } }
    // 卡片盖严了底栏才藏，同一帧换手；没盖严的那一小段两样叠着
    with(stage.dockAnchor) { CoverWhile { onMain.value && stage.panel.open.value > PANEL_COVERS_DOCK } }
    // 跳回底栏，落地。不看 handing：它和 away 同一刻变，谁先谁后不一定
    LaunchedEffect(stage) {
        var jumped = false
        androidx.compose.runtime.snapshotFlow { away }.collectLatest { gone ->
            if (gone) {
                jumped = true
            } else if (jumped) {
                jumped = false
                if (track.allowed) stage.barMotion.land()
            }
        }
    }
    val lift: () -> Float = remember(covering) { { if (covering()) 1f else 0f } }
    AnimatedVisibility(
        visible = visible,
        // 从主界面出来、回主界面：球就在底栏那颗的位置上，直接换，不淡不缩
        enter = if (track.fromHome && follow) androidx.compose.animation.EnterTransition.None else fadeIn() + scaleIn(initialScale = 0.6f),
        exit = if (top == null && follow) androidx.compose.animation.ExitTransition.None else fadeOut() + scaleOut(targetScale = 0.6f),
    ) {
        FloatingOrb(stage, bottomClearance = bottomClearance, dock = dock, travel = travel, lift = lift.takeIf { follow }, allowVoice = !demo) {
            if (demo) open(AppRoute.Agent) else {
                stage.hover = true
                stage.speak()
            }
        }
    }
    if (demo) return
    // 打开的那一刻定下这次先出哪个：这一页登记了面板（通知盘点、排今天…）就先出面板，否则直接对话。
    // 有一句等着发的（页面气泡、按住说话）直接进对话。收起的动画里还是那一个，不半路换
    val session = remember { PanelSession() }
    if (stage.hover && !session.open) {
        session.open = true
        session.panel = if (AgentPendingPrompt.waiting) null else PidaiPageContext.panel()
        session.id++
    } else if (!stage.hover) {
        session.open = false
    }
    var chatting by remember(session.id) { mutableStateOf(false) }
    var wantsKeyboard by remember(session.id) { mutableStateOf(false) }
    // 这一页的面板、有话等着发、要去看推送、正在生成：直接展开；否则只是一条输入栏，弹出键盘等着打字
    LaunchedEffect(session.id) {
        if (session.id == 0) return@LaunchedEffect
        when {
            session.panel != null -> stage.panel.moveTo(PidaiDetent.SHEET)
            AgentPendingPrompt.waiting || com.xjtu.toolbox.agent.AgentPushFocus.pending != null ||
                com.xjtu.toolbox.agent.AgentThinkingHost.isThinking -> stage.panel.moveTo(PidaiDetent.SHEET)
            else -> wantsKeyboard = true
        }
    }
    // 开着的时候又来了一句（按住小岱说的话）
    LaunchedEffect(stage, session.id) {
        androidx.compose.runtime.snapshotFlow { AgentPendingPrompt.generation }.collect {
            if (!stage.hover || !AgentPendingPrompt.waiting) return@collect
            // 正开着这一页的面板：转进对话才有人取走这句话
            chatting = true
            stage.panel.agent.expand(false)
        }
    }
    LaunchedEffect(shown) { if (!shown) stage.panel.reset() }
    if (!shown) return
    val figureMotion = remember { PidaiMotion() }
    // 有底栏就踩底栏；子页和侧栏没有，从边上掉下来，歪着的身子路上正过来
    val bar: () -> Rect? = { if (top == null) stage.dockAnchor.boundsInWindow else null }
    val home: () -> Rect? = { if (top == null) stage.barAnchor.boundsInWindow else stage.edgeAnchor.boundsInWindow }
    val width = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width
    val onLeft = remember(session.id) { bar() == null && (home()?.center?.x ?: width.toFloat()) < width / 2f }
    // 跳回边上的后半程就摆好扒着的样子
    LaunchedEffect(session.id, onLeft) {
        androidx.compose.runtime.snapshotFlow { bar() == null && stage.clinging }.collect { figureMotion.edge = if (!it) 0f else if (onLeft) -1f else 1f }
    }
    val plain = com.xjtu.toolbox.agent.PidaiAppearanceHost.plain
    val figureScope = rememberCoroutineScope()
    val unit = with(LocalDensity.current) { 1.dp.toPx() }
    var nudge by remember(session.id) { mutableIntStateOf(0) }
    PidaiInputPanel(
        state = stage.panel,
        visible = stage.hover,
        dock = bar,
        figureOrigin = home,
        onLeft = onLeft,
        still = plain,
        // 吓得乱蹬着跳起来；踩住了才是挨戳的那一下，这时它已经站在输入框上，看得见
        onTakeOff = { figureMotion.cue = com.xjtu.toolbox.agent.PidaiBeat.STRUGGLE },
        onLand = {
            figureMotion.cue = null
            nudge++
            if (wantsKeyboard) stage.panel.agent.focusRequested = true
            figureScope.launch { figureMotion.land(depth = 0.14f) }
        },
        floor = if (session.panel != null && !chatting) PidaiDetent.SHEET else PidaiDetent.BAR,
        onDismiss = { stage.hover = false },
        figure = { room ->
            PidaiOrb(
                form = ShellBarAccessoryForm.FLOATING,
                voice = stage.voice,
                // 开着时戳它只是逗它玩：换一句话、按戳的位置歪一下，脚下跟着沉。收起靠点空白处、返回、往下拽
                onTap = { if (plain) stage.hover = false else stage.speak() },
                onPokeAt = { at ->
                    if (!plain) {
                        figureScope.launch { figureMotion.shove(at) }
                        figureScope.launch { stage.panel.sink(unit, force = 0.5f) }
                    }
                },
                onCombo = {
                    figureScope.launch {
                        stage.panel.fallOver()
                        launch { figureMotion.land() }
                        stage.panel.sink(unit)
                    }
                },
                nudge = nudge,
                onHoldStart = { stage.holdStart { stage.panel.agent.expand(false) } },
                onHoldEnd = stage::holdEnd,
                onBoundsChange = {},
                shown = room,
                motion = figureMotion,
                lean = { if (top == null) 0f else (if (onLeft) HANG_LEAN else -HANG_LEAN) * (1f - stage.panel.fly.value) },
                air = { PidaiMotion.hopArc(stage.panel.fly.value) },
            )
        },
    ) {
        val panel = session.panel
        androidx.compose.animation.AnimatedContent(
            targetState = panel != null && !chatting,
            transitionSpec = { fadeIn(tween(220, delayMillis = 60)) togetherWith fadeOut(tween(140)) },
            label = "panelOrChat",
        ) { showPanel ->
            if (showPanel && panel != null) {
                PidaiPanelSheet(
                    panel = panel,
                    onClose = { stage.hover = false },
                    onChat = { text ->
                        if (text != null) AgentPendingPrompt.set(text, snapshot = PidaiPageContext.panelChat(), label = panel.title)
                        chatting = true
                    },
                )
            } else {
                AgentRoutePage(
                    loginState = loginState,
                    onNavigate = { route ->
                        stage.hover = false
                        open(route)
                    },
                    onBack = { stage.hover = false },
                    inHoverPanel = true,
                )
            }
        }
    }
}

/** 一次打开小岱的会话：开着没有、这次先出的面板、第几次打开。只在组合里读写，不是状态。 */
private class PanelSession {
    var open = false
    var panel: com.xjtu.toolbox.ui.components.PidaiPanel? = null
    var id = 0
}

/**
 * 子页上的小岱：扒在屏幕左右边上，藏起一截身子往里探头。能拎起来拖着走，松手跳回最近的一边，位置记住。
 * 点开大半屏，按住说话。
 */
@Composable
private fun FloatingOrb(
    stage: PidaiStage,
    bottomClearance: Dp = 0.dp,
    /** 底栏那只在窗口里的位置：在它和停靠点之间走。在布局阶段读，底栏那只踱步时不用重组这里。 */
    dock: () -> Rect? = { null },
    /** 走到哪了：0 = 在底栏那只的位置上，1 = 在停靠点。 */
    travel: () -> Float = { 1f },
    /** 和底栏那只交接时的不透明度；null = 不交接。 */
    lift: (() -> Float)? = null,
    allowVoice: Boolean = true,
    onOpen: () -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("pidai_orb", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val motion = remember { PidaiMotion() }
    // 不算键盘：键盘升降不该推着它的停靠点跑，小岱收起时要跳回这里
    val safe = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(safe)) {
        val orb = with(density) { PERCH_BOX.toPx() }
        val margin = with(density) { 12.dp.toPx() }
        val clearancePx = with(density) { bottomClearance.toPx() }
        val maxX = (constraints.maxWidth - orb - margin).coerceAtLeast(margin)
        val baseMaxY = (constraints.maxHeight - orb - margin).coerceAtLeast(margin)
        val maxY = (baseMaxY - clearancePx).coerceAtLeast(margin)
        // 底栏那只的位置换到这一层的坐标（这一层让开了系统栏）
        val insetLeft = safe.getLeft(density, androidx.compose.ui.platform.LocalLayoutDirection.current)
        val insetTop = safe.getTop(density)
        val hopPx = with(density) { HOP_HEIGHT.toPx() }
        val x = remember { Animatable(if (prefs.getInt("side", 1) > 0) maxX else margin) }
        val y = remember { Animatable(margin + (maxY - margin) * prefs.getFloat("y", 0.78f)) }
        // 屏幕转了、窗口变了：按记下的边和比例重新摆
        LaunchedEffect(maxX, baseMaxY) {
            x.snapTo(if (prefs.getInt("side", 1) > 0) maxX else margin)
            y.snapTo(margin + (maxY - margin) * prefs.getFloat("y", 0.78f))
        }
        // 底部操作栏弹出/收起时柔和让位，不硬跳
        LaunchedEffect(maxY) {
            y.animateTo(
                margin + (maxY - margin) * prefs.getFloat("y", 0.78f),
                spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
            )
        }
        // 页面在滚：再往边里缩一截、变淡，停手后再探出来——它是浮在内容上的，滚着看的时候不该一路压着
        val tuck = remember { Animatable(0f) }
        LaunchedEffect(Unit) {
            androidx.compose.runtime.snapshotFlow { com.xjtu.toolbox.agent.PidaiTouch.scrolling && !stage.hoverShown }.collectLatest { scrolling ->
                if (scrolling) {
                    tuck.animateTo(1f, tween(180))
                } else {
                    kotlinx.coroutines.delay(500)
                    tuck.animateTo(0f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow))
                }
            }
        }
        // 扒在哪边、扒了几成：右边 1、左边 -1、拎起来 0。带着方向连续地变，飞过屏幕中线时身子不会突然跳到另一侧
        val hang = remember { Animatable(if (prefs.getInt("side", 1) > 0) 1f else -1f) }
        val side: () -> Float = { if (x.value > (maxX + margin) / 2) 1f else -1f }
        // 松手后飞到边上：正在飞、腾空几成
        var flying by remember { mutableStateOf(false) }
        val flight = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }
        val leap = remember { Animatable(0f) }
        // 拎着时直接按手指摆：手指在窗口里的位置减去抓在身上的那一点。null = 没拎着
        var carried by remember { mutableStateOf<Offset?>(null) }
        val swinging = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }
        // 到了停靠点才开始探头；从底栏过来、飞在半空的时候还是平常的样子
        LaunchedEffect(maxX) {
            androidx.compose.runtime.snapshotFlow { if (!motion.held && !flying && stage.clinging && travel() > 0.7f) side() else 0f }.collect { motion.edge = it }
        }
        // 飞在半空、从底栏跳过来的路上：脚下没东西，摆悬空的样子
        LaunchedEffect(Unit) {
            androidx.compose.runtime.snapshotFlow { flying || travel() in 0.03f..0.97f }.collect {
                motion.cue = if (it) com.xjtu.toolbox.agent.PidaiBeat.DANGLE else null
            }
        }
        val air: () -> Float = { maxOf(leap.value, PidaiMotion.hopArc(travel())) }
        // 从底栏跳过来，扒住的那一下
        LaunchedEffect(Unit) {
            androidx.compose.runtime.snapshotFlow { travel() >= 0.999f }.collectLatest { if (it) motion.land(onWall = true) }
        }
        // 小岱收起、跳回来扒住的那一下
        LaunchedEffect(stage) {
            var out = false
            androidx.compose.runtime.snapshotFlow { stage.hoverShown }.collectLatest { shown ->
                if (shown) {
                    out = true
                } else if (out) {
                    out = false
                    motion.land(onWall = true)
                }
            }
        }
        val hangOutPx = with(density) { HANG_OUT.toPx() }
        val throwTo: (Offset) -> Unit = { velocity ->
            // 按甩出去的方向和速度定落点：往哪边甩就去哪边，不是只看松手时离哪边近
            // 从手里的位置出发；还没收完的那点扒边的偏移先折进去
            val from = carried?.let { Offset(it.x - hang.value * hangOutPx, it.y) } ?: Offset(x.value, y.value)
            val right = from.x + velocity.x * THROW_SECONDS > (maxX + margin) / 2
            val toX = if (right) maxX else margin
            val toY = (from.y + velocity.y * THROW_SECONDS).coerceIn(margin, maxY)
            prefs.edit()
                .putInt("side", if (right) 1 else -1)
                .putFloat("y", ((toY - margin) / (maxY - margin).coerceAtLeast(1f)).coerceIn(0f, 1f))
                .apply()
            // 先记下在飞再松手：中间隔一帧的话，会先摆一下扒边的姿势再换回来
            flying = true
            motion.release()
            val wall = if (right) 1f else -1f
            val path = PidaiFlight(
                from, Offset(toX, toY), velocity,
                // 本来就在边上的只轻轻一跳
                hop = minOf(hopPx, hopPx * 0.25f + kotlin.math.abs(toX - from.x) * 0.3f),
            )
            flight[0]?.cancel()
            flight[0] = scope.launch {
                motion.head(wall)
                x.snapTo(from.x)
                y.snapTo(from.y)
                carried = null
                try {
                    androidx.compose.animation.core.animate(0f, 1f, animationSpec = tween((path.seconds * 1000).roundToInt(), easing = androidx.compose.animation.core.LinearEasing)) { t, _ ->
                        val at = path.at(t)
                        launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                            x.snapTo(at.x)
                            y.snapTo(at.y)
                            leap.snapTo(PidaiMotion.hopArc(t))
                        }
                    }
                } finally {
                    // 被下一次松手接管的不管
                    if (flight[0] === coroutineContext[kotlinx.coroutines.Job]) {
                        flying = false
                        motion.head(0f)
                    }
                }
                launch { motion.land(onWall = true) }
                // 余速交给扒边的弹簧：往外冲一点再探回来，中间不停
                hang.animateTo(wall, spring(dampingRatio = 0.62f, stiffness = 240f), initialVelocity = (path.arrival / hangOutPx).coerceIn(-10f, 10f))
            }
        }
        // 拖过一点距离才算拖：没过就是点或长按，交给小岱自己；长按说话时它会吃掉移动，这里不会跟着拖
        val seat = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
        Box(
            Modifier
                .offset {
                    carried?.let { return@offset IntOffset(it.x.roundToInt(), it.y.roundToInt()) }
                    val t = travel()
                    // 停靠时身子往屏幕外藏一截，滚动时藏得更多
                    val aside = hang.value * (HANG_OUT.toPx() + orb * 0.25f * tuck.value)
                    // 直线上走，竖直方向再叠一道抛物线
                    val lifted = hopPx * PidaiMotion.hopArc(t)
                    val from = dock() ?: return@offset IntOffset((x.value + aside).roundToInt(), (y.value - lifted).roundToInt())
                    val dockX = from.center.x - orb / 2 - insetLeft
                    val dockY = from.center.y - orb / 2 - insetTop
                    IntOffset(
                        // 只在停靠点上才往外藏：从底栏走过来的路上不藏
                        (dockX + (x.value - dockX) * t + aside * t).roundToInt(),
                        (dockY + (y.value - dockY) * t - lifted).roundToInt(),
                    )
                }
                // 贴着边，横着拎它时别触发系统的侧滑返回
                .systemGestureExclusion()
                .onGloballyPositioned { seat[0] = it }
                .pointerInput(maxX, maxY) {
                    val tracker = androidx.compose.ui.input.pointer.util.VelocityTracker()
                    // 手指按下时抓在身上的哪一点、上一次在窗口里的位置。按窗口坐标算，它自己挪了也不影响
                    var hold = Offset.Zero
                    var finger = Offset.Zero
                    var movedAt = 0L
                    fun inWindow(local: Offset): Offset = seat[0]?.takeIf { it.isAttached }?.localToWindow(local) ?: local
                    fun carry(change: androidx.compose.ui.input.pointer.PointerInputChange) {
                        val now = inWindow(change.position)
                        motion.drag(now - finger)
                        finger = now
                        movedAt = change.uptimeMillis
                        tracker.addPosition(change.uptimeMillis, now)
                        carried = now - hold - Offset(insetLeft.toFloat(), insetTop.toFloat())
                    }
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        hold = down.position
                        finger = inWindow(down.position)
                        // 走过一小段才算拎起；拎起后身子很快滑过去，让中心对准手指
                        val start = awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() } ?: return@awaitEachGesture
                        com.xjtu.toolbox.agent.PidaiTouch.orbHeld = true
                        tracker.resetTracking()
                        flight[0]?.cancel()
                        swinging[0]?.cancel()
                        swinging[0] = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { motion.grab(0.5f) }
                        val touched = hold
                        val middle = Offset(size.width / 2f, size.height / 2f)
                        val centering = scope.launch {
                            androidx.compose.animation.core.animate(0f, 1f, animationSpec = tween(130)) { k, _ ->
                                hold = touched + (middle - touched) * k
                                if (carried != null) carried = finger - hold - Offset(insetLeft.toFloat(), insetTop.toFloat())
                            }
                        }
                        scope.launch { leap.animateTo(0f, tween(120)) }
                        scope.launch { hang.animateTo(0f, tween(120)) }
                        var dropped = false
                        val finished = try {
                            carry(start)
                            drag(down.id) { change ->
                                change.consume()
                                carry(change)
                            }.also { dropped = true }
                        } finally {
                            centering.cancel()
                            com.xjtu.toolbox.agent.PidaiTouch.orbHeld = false
                            // 拖到一半窗口变了，这段手势作废：放手，按新的大小摆
                            if (!dropped) {
                                carried = null
                                motion.release()
                                scope.launch { hang.animateTo(if (prefs.getInt("side", 1) > 0) 1f else -1f) }
                            }
                        }
                        // 停住了再松手：最后一次挪动已经过去一会儿，不按那时的速度甩
                        val still = (currentEvent.changes.firstOrNull()?.uptimeMillis ?: 0L) - movedAt > 60L
                        throwTo(if (finished && !still) tracker.calculateVelocity().let { Offset(it.x, it.y) } else Offset.Zero)
                    }
                },
        ) {
            PidaiOrb(
                form = ShellBarAccessoryForm.FLOATING,
                voice = stage.voice,
                onTap = { if (allowVoice) stage.tap(onOpen) else onOpen() },
                onHoldStart = { if (allowVoice) stage.holdStart(onOpen) else onOpen() },
                onHoldEnd = stage::holdEnd,
                onBoundsChange = {},
                fade = { (lift?.invoke() ?: 1f) * (1f - 0.5f * tuck.value) },
                anchor = stage.edgeAnchor,
                motion = motion,
                air = air,
                lean = { -HANG_LEAN * hang.value * travel().coerceIn(0f, 1f) },
            )
            PageHintBubble(stage, onOpen, onRight = { side() > 0f })
        }
    }
}

/** 扒在边上时比平常的停靠点再往屏幕外藏多少。 */
private val HANG_OUT = 34.dp

/** 松手时按当前速度再飞多久算落点。 */
private const val THROW_SECONDS = 0.16f

/** 扒在边上时头往里歪多少度。 */
private const val HANG_LEAN = 14f

/** 页面提议气泡四周留给阴影的透明边（阴影 12dp，略多一点免得边缘发硬）。 */
private val BUBBLE_SHADOW_ROOM = 16.dp

/**
 * 每类页面第一次出现小岱球时，在球上方冒一句这页的提议（「要我帮你看看哪个教室适合吗？」），
 * 点一下就带着这页把这句问出去；7 秒后自己收起。每类页面只冒一次，记在本机。
 */
@Composable
private fun PageHintBubble(stage: PidaiStage, onOpen: () -> Unit, onRight: () -> Boolean) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("pidai_orb", Context.MODE_PRIVATE) }
    val entry = PidaiPageContext.current()
    val hint = entry?.hint
    val title = entry?.title
    val state = remember { androidx.compose.animation.core.MutableTransitionState(false) }
    var shown by remember { mutableStateOf<Pair<String, String>?>(null) }
    LaunchedEffect(title, hint) {
        state.targetState = false
        if (title == null || hint == null) return@LaunchedEffect
        val seen = prefs.getStringSet("hinted", emptySet()).orEmpty()
        if (title in seen) return@LaunchedEffect
        // 等页面落定、球出场完再冒
        kotlinx.coroutines.delay(900)
        if (stage.hover || stage.voice.phase != com.xjtu.toolbox.agent.VoicePhase.IDLE) return@LaunchedEffect
        prefs.edit().putStringSet("hinted", seen + title).apply()
        shown = title to hint
        state.targetState = true
        kotlinx.coroutines.delay(7000)
        state.targetState = false
    }
    // 打开小岱、开始说话、被拎起来时立刻收起
    if (stage.hover || com.xjtu.toolbox.agent.PidaiTouch.orbHeld || stage.voice.phase != com.xjtu.toolbox.agent.VoicePhase.IDLE) state.targetState = false
    val content = shown ?: return
    if (!state.currentState && !state.targetState) return
    val right = onRight()
    val density = LocalDensity.current
    val provider = remember(right, density) {
        val gap = with(density) { 10.dp.roundToPx() }
        // 弹层窗口比气泡大一圈（留给阴影），定位时把这圈减回去，气泡本身仍贴着球
        val room = with(density) { BUBBLE_SHADOW_ROOM.roundToPx() }
        object : androidx.compose.ui.window.PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: androidx.compose.ui.unit.IntRect,
                windowSize: androidx.compose.ui.unit.IntSize,
                layoutDirection: androidx.compose.ui.unit.LayoutDirection,
                popupContentSize: androidx.compose.ui.unit.IntSize,
            ): IntOffset {
                val x = if (right) anchorBounds.right - popupContentSize.width + room else anchorBounds.left - room
                return IntOffset(
                    x.coerceIn(gap - room, (windowSize.width - popupContentSize.width - gap + room).coerceAtLeast(gap - room)),
                    (anchorBounds.top - popupContentSize.height - gap + room).coerceAtLeast(-room),
                )
            }
        }
    }
    androidx.compose.ui.window.Popup(popupPositionProvider = provider, properties = androidx.compose.ui.window.PopupProperties(focusable = false)) {
        AnimatedVisibility(
            visibleState = state,
            enter = fadeIn(androidx.compose.animation.core.tween(180)) +
                scaleIn(spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow), initialScale = 0.6f, transformOrigin = androidx.compose.ui.graphics.TransformOrigin(if (right) 1f else 0f, 1f)),
            exit = fadeOut(androidx.compose.animation.core.tween(160)) +
                scaleOut(targetScale = 0.8f, transformOrigin = androidx.compose.ui.graphics.TransformOrigin(if (right) 1f else 0f, 1f)),
        ) {
            val accent = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.primary
            val shape = androidx.compose.foundation.shape.RoundedCornerShape(
                topStart = 18.dp, topEnd = 18.dp,
                bottomStart = if (right) 18.dp else 4.dp, bottomEnd = if (right) 4.dp else 18.dp,
            )
            // 弹层是单独的窗口，窗口外面不画：气泡四周留一圈透明的地方给阴影，不然阴影在窗口边上被齐刷刷切掉。
            // 这圈放在出场动画的里面，动画图层也一样大，淡入缩放时阴影同样不被裁
            androidx.compose.foundation.layout.Box(Modifier.padding(BUBBLE_SHADOW_ROOM)) {
                androidx.compose.foundation.layout.Row(
                    Modifier
                        .widthIn(max = 250.dp)
                        .shadow(12.dp, shape)
                        .clip(shape)
                        .background(top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.surfaceContainerHigh)
                        .clickable {
                            state.targetState = false
                            stage.ask(content.second, onOpen)
                        }
                        .padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    top.yukonga.miuix.kmp.basic.Text(
                        content.second,
                        style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.body2,
                        color = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    androidx.compose.foundation.layout.Spacer(Modifier.width(6.dp))
                    top.yukonga.miuix.kmp.basic.Icon(
                        androidx.compose.material.icons.Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}
