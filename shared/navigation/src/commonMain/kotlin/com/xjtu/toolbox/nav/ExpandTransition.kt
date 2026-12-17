package com.xjtu.toolbox.nav

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import top.yukonga.miuix.kmp.nav.runtime.NavChange
import com.xjtu.toolbox.util.singletonState
import top.yukonga.miuix.kmp.nav.transition.NavTransition
import top.yukonga.miuix.kmp.nav.transition.navGraphicsTransition
import com.xjtu.toolbox.ui.overlay.ElementAnchor
import com.xjtu.toolbox.ui.overlay.ElementTransform
import kotlin.reflect.KClass
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/**
 * 首页格子 → 功能页的「从那一格放大出来」转场（plan2 PR V）。
 *
 * miuix-nav v1 不支持跨页面的共享元素，所以做法是：点格子时记下它在屏幕上的矩形和圆角，
 * 目的地的转场读这个矩形，让窗口从那一格长到全屏；页面等比缩放到刚好铺满窗口，
 * 先在那一格上淡入页面内容，再整体放大，所以看起来是那一格长成了页面，返回时再缩回那一格。
 * 转场是 `relativeDepth` 的纯函数，返回和系统预测式返回用的是同一个深度，
 * 所以同一个函数倒着走就是「缩回那一格」，而且跟手、可以反悔。
 *
 * 没有起点的（从全局搜索、深链、别的页面打开的）走和 miuix-nav 默认转场一样的平移。
 */
object ExpandOrigins {

    /** 起点：格子在根布局里的矩形（px）、圆角半径（px），以及返回时画在窗口里的源元素快照。 */
    data class Origin(
        /** 点开那一刻的位置。读位置一律用 [bounds]。 */
        private val armedBounds: Rect,
        val cornerPx: Float,
        val snapshot: (@Composable (Modifier) -> Unit)? = null,
        /** 被点的那个元素：转场期间藏起来（经它的 [ElementAnchor]），飞走的是它自己，原地不留一份。 */
        val source: ZoomOrigin? = null,
        /**
         * 圆钮自己的底色与有无投影（见 [ButtonMorphCover]）：按钮面板缩回按钮的最后一段渐变成它，
         * 落地那一帧和真按钮一模一样。null = 首页玻璃圆钮那种（页面底色半透明 + 投影）。
         */
        val restFill: androidx.compose.ui.graphics.Color? = null,
        val restShadow: Boolean = true,
        /** 点开那一刻被按下去的程度：内缩的比例（横、纵）、压暗的透明度。打开从这个样子出发（见 [CardZoom]）。 */
        val pressShrink: Float = 0f,
        val pressShrinkY: Float = pressShrink,
        val pressDim: Float = 0f,
        /** 起点是一颗圆钮（走 [ButtonZoom] 的容器变形），不是卡片。由登记的地方明说，不按尺寸猜。 */
        val round: Boolean = false,
    ) {
        /**
         * 起点此刻在哪：每次现读被点的那个元素。首页滚动、重排之后它不在点开时的位置了，
         * 飞回去要落在它现在的位置上。元素读不到时：返回途中见过它，就停在最后见到的位置（[landing]）；
         * 没见过（比如被盖住的那页还没组合回来）才退回点开那一刻记下的矩形。
         */
        val bounds: Rect get() = if (round) armedBounds else source?.liveBounds() ?: landing ?: armedBounds

        /**
         * 返回途中最后一次见到原卡的位置（[ContentTransition.advance] 记）。原卡随后离开布局时卡面停在这里，
         * 不折回点开那一刻的位置；转场也就此结束（同 Compose 共享元素：目标被移除即取消）。
         */
        internal var landing: Rect? = null

        // 圆钮不现读：点开之后它不会挪位置，而返回途中它所在的那一页正缩着，现读到的是缩小后的位置，
        // 面板会朝偏的地方收、转场一结束再跳回去

        /** 这一页已经退回去了：导航库事后再让它画，一律不画（见 [ExpandOrigins.atRest]）。 */
        internal var gone = false
    }

    /** 一次内容交接。进度仅在图层读，逐帧更新不重组源卡片。 */
    class ContentTransition(
        val origin: Origin, progress: Float, full: Size, val popping: Boolean,
        /** 卡片窗口的弹簧；圆钮没有（按进度走 [ButtonZoom] 的曲线）。 */
        internal val motion: CardMotion? = null,
    ) {
        var progress by mutableFloatStateOf(progress)
            internal set
        var full by mutableStateOf(full)
            internal set

        // 弹簧每走一步加一：读 [window] / [grown] 的图层跟着重画
        private var tick by mutableIntStateOf(0)
        private var ticks = 0

        /** 卡片窗口此刻的矩形（绘制阶段读）。 */
        val window: Rect
            get() {
                tick
                return motion?.rect ?: origin.bounds
            }

        /** 窗口长到了几成（0 = 卡片，1 = 全屏）：圆角、内容交接、底下那页退多深都按它走。 */
        val grown: Float
            get() {
                tick
                return motion?.grown(origin.bounds, full) ?: progress
            }

        val depth: Float get() = grown

        /** 卡面还在动（返回落位、回弹没停稳）。 */
        internal val moving: Boolean get() = motion?.settled == false

        /** 飞着的那一块此刻的矩形：卡片是弹簧给的，圆钮按进度走 [ButtonZoom] 的曲线。 */
        internal val flight: Rect
            get() = if (motion != null) window else ButtonZoom.window(origin.bounds, full, progress)

        /**
         * 返回时飞着的那一块离原位还有多远：1 以上 = 还远，0 = 就在原位。大小差到 [NEAR_SIZE]、位置差到短边的 [NEAR_SHIFT] 各算 1，取大的。
         * 小于 1 起由真元素自己接着飞（见 [ExpandOrigins.follow]），叠加层的替身同时淡出。
         */
        internal val away: Float
            get() {
                if (!popping || held) return Float.MAX_VALUE
                val at = flight
                val anchor = origin.bounds
                val size = maxOf(
                    kotlin.math.abs(at.width / anchor.width.coerceAtLeast(1f) - 1f),
                    kotlin.math.abs(at.height / anchor.height.coerceAtLeast(1f) - 1f),
                ) / NEAR_SIZE
                val shift = (at.center - anchor.center).getDistance() / (anchor.minDimension.coerceAtLeast(1f) * NEAR_SHIFT)
                return maxOf(size, shift)
            }

        /** 叠加层的替身还剩几成：真卡片接手后在它上面淡掉，贴近原位之前就退完。 */
        internal val standIn: Float
            get() {
                val t = ((away - STAND_IN_GONE) / (1f - STAND_IN_GONE)).coerceIn(0f, 1f)
                return t * t * (3f - 2f * t)
            }

        private var waits = 0

        /** 返回途中原卡离开了布局：叠加层就此收尾，不等卡面停稳（见 [advance]）。 */
        internal var lost = false
            private set

        /**
         * 弹簧走到此刻。由叠加层在每帧开头（绘制之前）调一次，导航库收尾之后也接着走（返回的落位和回弹常常比它晚停）。
         * 叠加层能画之前不走：开头组合新页面、叠加层那一两帧里卡片原地不动，画面恢复后从头演起。
         */
        internal fun advance() {
            val m = motion ?: return
            if (origin.snapshot != null && !overlayReady && waits++ < READY_WAIT_FRAMES) return
            if (popping && origin.source != null) {
                // 原卡所在的页在离场（又按了一次返回）或列表把它滚走回收了：卡面一直追着它，
                // 它离开布局的那一刻转场取消，停在最后见到的位置，不折回点开时的位置
                val live = origin.source.liveBounds()
                if (live != null) origin.landing = live
                else if (origin.landing != null) {
                    origin.gone = true
                    lost = true
                    return
                }
            }
            val anchor = origin.bounds
            val whole = Rect(0f, 0f, full.width, full.height)
            when {
                !popping -> m.advance(nowNanos(), whole, CardMotion.Mode.Open)
                // 返回手势按着：窗口跟着手指的进度在全屏和原卡之间走
                held -> m.advance(nowNanos(), mix(anchor, whole, progress), CardMotion.Mode.Held)
                // 松手或按返回键：追原卡此刻的真实位置
                else -> m.advance(nowNanos(), anchor, CardMotion.Mode.Pop)
            }
            tick = ++ticks
        }

        /**
         * 叠加层已经组合、摆好过一帧，这一帧起可以画了。原卡等它为真才藏，叠加层等它为真才画：
         * 两边在同一帧换手。不等的话原卡先藏、叠加层的卡面晚一两帧才画得出来，点下去那一刻卡片会空一下。
         */
        var overlayReady by mutableStateOf(false)
            internal set

        /** 转场已结束：原卡放出来、叠加层同一帧不画，再留两帧才撤（见 [finishContent]）。 */
        var ending by mutableStateOf(false)
            internal set

        /**
         * 导航库报了结束，但还没切到 [ending]。结束通常是在绘制阶段报的，那一帧原卡已经按「藏着」画完了，
         * 叠加层却排在后面画：要是当场切，叠加层这一帧就不画了，两边都空，就是返回最后闪的那一下。
         * 所以只记一笔（不是 State，不触发重画），由叠加层在下一帧开头统一切，原卡和叠加层同一帧换手。
         */
        internal var endRequested = false

        /** 最近一次上报时手势正按着：按住不动时导航库不续报，不能当残留收掉。 */
        internal var held = false

        /** 距上次上报过了几帧：叠加层每帧加一，上报时清零（见 [OriginContentOverlay]）。 */
        internal var framesSinceReport = 0

        internal var lastRaw = 0f
    }

    /** 转场每帧上报后，这一帧页面怎么画。 */
    internal enum class Frame { Draw, Hide }


    /**
     * 一个导航宿主（窗口）自己的起点和转场状态。Android 上主界面和一镜到底的独立窗口各一份：
     * 独立窗口里压栈不能清掉主界面栈里那些页的返回落点，也不能动主界面的压暗。
     * 同一时刻只有前台那个窗口在点、在压栈、在播转场，所以全局只读写 [activate] 过的那一份。
     */
    class Scope internal constructor() {
        internal val contentState = mutableStateOf<ContentTransition?>(null)
        internal val coveredFromOriginState = mutableStateOf(false)
        internal var armed: Pair<String, Origin>? = null

        /**
         * 按页面类型记。转场是按类型注册的（`entry<T>(transition = …)`），拿不到具体的路由值；
         * 同一类型同时在栈里出现两份的情况（比如两个不同课程的思源学堂）实际不会从首页格子触发。
         */
        internal val byType = mutableMapOf<KClass<out AppRoute>, Origin>()
    }

    /** 只有一个导航宿主的端（以及 Android 的主界面）用的那一份。 */
    // 状态对象在全局快照里建（见 singletonState）：常在组合里第一次用到，组合那次快照作废时不能连带作废它们
    val mainScope: Scope = singletonState { Scope() }

    private val scopeState = singletonState { mutableStateOf(mainScope) }
    private val scope: Scope get() = scopeState.value

    /** 另一个窗口要自己的一份（一镜到底的独立窗口）。 */
    fun newScope(): Scope = singletonState { Scope() }

    /** 窗口回到前台时切过去：之后的点击、压栈、转场都记在它的那一份上。 */
    fun activate(target: Scope) {
        scopeState.value = target
    }

    private val contentState get() = scope.contentState

    private val coveredFromOriginState get() = scope.coveredFromOriginState

    /**
     * 这个元素此刻正在转场里飞着（它的锚点据此藏起来，见 [ZoomOrigin.cover]）。绘制阶段读。
     * 直接由进行中的转场推出来，不单独存状态：转场一结束自然恢复，不会一直藏着。
     */
    internal fun isHidden(source: ZoomOrigin): Boolean {
        val transition = contentState.value ?: return false
        if (transition.origin.source !== source || transition.ending) return false
        // 没有叠加层的：页面自己缩回原处并淡出，最后一小段露出原件
        if (transition.origin.snapshot == null) return transition.progress > SOURCE_HANDOFF
        // 返回飞到原位附近时真元素自己接手，不再藏。圆钮一开始就藏；卡片等叠加层就绪、两边同一帧换手
        return (ButtonZoom.isCircle(transition.origin) || transition.overlayReady) && transition.away >= 1f
    }

    /**
     * 返回的最后一段由真元素自己飞：给出它相对原位该怎么画（元素本地像素、绕中心缩放，即锚点的
     * [ElementAnchor.followTransform]），不在这一段返回 null。
     * 真元素在它自己那一页里——压在顶栏下面、跟着页面滚动和缩放，气泡、投影这些旁边的东西也都是真的。
     * 飞行前半程用叠加层的替身（它得盖在一切之上），接近原位时换成真的，替身在上面淡掉：被顶栏盖着的看起来
     * 是钻到了栏下，没被盖的看不出交接；落地时它本来就是它，没有换人那一下。
     */
    internal fun follow(source: ZoomOrigin): ElementTransform? {
        val transition = contentState.value ?: return null
        if (transition.origin.source !== source || transition.ending || !transition.overlayReady) return null
        if (transition.away >= 1f) return null
        val size = source.localSize() ?: return null
        val at = transition.flight
        val rest = transition.origin.bounds
        val shift = at.topLeft - rest.topLeft
        // 圆钮的原位是点开那一刻记下的（那时页面没缩放，根坐标就是本地像素）；卡片的是此刻现读的根坐标，
        // 要按这一页此刻被缩放到的比例换回本地
        val page = if (ButtonZoom.isCircle(transition.origin)) 1f else
            ((source.liveBounds()?.width ?: size.width) / size.width).takeIf { it > 0f } ?: 1f
        return pivotAtCenter(
            shift / page, at.width / rest.width.coerceAtLeast(1f), at.height / rest.height.coerceAtLeast(1f), size,
        )
    }

    /**
     * 原件旁边跟着它一起藏的东西（角标气泡）该显示几成：飞行中为 0，真元素接手后随替身淡出而浮现，
     * 不在落地那一帧突然冒出来。绘制阶段读（经锚点的 [ElementAnchor.presence]）。
     */
    internal fun presence(source: ZoomOrigin): Float {
        val transition = contentState.value ?: return 1f
        if (transition.origin.source !== source || transition.ending) return 1f
        return 1f - transition.standIn
    }

    /** 紧贴主界面的那一页是从起点放大出来的：主界面被它盖住时才压暗（默认转场不压）。 */
    val coveredFromOrigin: State<Boolean> get() = coveredFromOriginState

    val contentTransition: State<ContentTransition?> get() = contentState

    /** 有转场正在跑：这时不该再从别的卡片发起一次（全局只有这一份转场状态）。 */
    val busy: Boolean get() = contentState.value?.let { !it.ending && !it.endRequested } == true

    /*
     * 谁在转场不靠猜，由页面自己的位置定（见 expandFromOrigin）：只有正在进出的那一页（−1 < d < 0）在转场，
     * 返回栈里同一时刻至多一页。它每帧调 [report]；停稳在栈顶的调 [atRest]，已经出屏的调 [offScreen]。
     * 别的页在动时，停着的、被盖住的、出了屏的页都不会登记转场，也顶不掉正在跑的那次。
     */

    /** 这一页停稳在栈顶（d = 0）：它的转场到此结束。 */
    internal fun atRest(origin: Origin): Frame {
        if (origin.gone) return Frame.Hide
        val current = contentState.value?.takeIf { it.origin === origin } ?: return Frame.Draw
        clearContent()
        // 返回演过半程却回到了「停稳」：是出栈收尾时导航库多报的一帧，这一页其实已经走了，不能整页画出来
        if (current.popping && current.lastRaw < 0.5f) {
            origin.gone = true
            return Frame.Hide
        }
        return Frame.Draw
    }

    /** 这一页在屏幕外（d ≤ −1）：返回演完了，或打开还没开始。 */
    internal fun offScreen(origin: Origin) {
        val current = contentState.value?.takeIf { it.origin === origin } ?: return
        clearContent()
        if (current.popping) origin.gone = true
    }

    /** 正在进出的那一页每帧上报（绘制阶段）。 */
    internal fun report(origin: Origin, progress: Float, full: Size, popping: Boolean, running: Boolean, held: Boolean): Frame {
        if (origin.gone) return Frame.Hide
        val current = contentState.value
        if (!running) {
            if (current?.origin === origin) clearContent()
            return Frame.Draw
        }
        val live = if (current?.origin !== origin || current.popping != popping || current.ending) {
            // 同一个起点换了方向（打开到一半就返回）：弹簧接着用，位置和速度都不断。
            // 别的起点那次到这儿必然已经不在动了（同一时刻只有一页在进出），直接换掉
            val carried = current?.takeIf { it.origin === origin && !it.ending }
            // 被顶掉的是另一页的返回（它的收起还没落地，这一页就开始进出了）：那一页之后不再画，同 [interrupt]
            if (current != null && current.origin !== origin && current.popping) current.origin.gone = true
            val motion = when {
                ButtonZoom.isCircle(origin) -> null
                carried?.motion != null -> carried.motion
                // 被顶掉的那次返回还没落地：这一页正被它压着往后退，从退着的大小起步收，不先跳回全屏
                popping -> CardMotion(receded(full, if (current?.popping == true && !current.ending) ButtonZoom.recedeDepth(1f) else 0f))
                else -> CardMotion(pressed(origin))
            }
            ContentTransition(origin, progress, full, popping, motion).also {
                if (carried != null) it.overlayReady = carried.overlayReady
                contentState.value = it
            }
        } else {
            current.progress = progress
            current.full = full
            // 报了结束又接着动（返回手势反悔后重来）：撤销那次结束
            current.endRequested = false
            current
        }
        live.lastRaw = progress
        live.held = held
        live.framesSinceReport = 0
        // 弹簧不在这里推：这里是绘制阶段，推一步就要改状态，而读这个状态的正是当前这一层——
        // 它会被立刻判成要重画、重画又推一步，同一帧里没完没了。弹簧只由叠加层在每帧开头推（见 OriginContentOverlay）
        return Frame.Draw
    }

    /** 整页按 [depth] 往后退时的矩形：绕中心缩到 [ButtonZoom.RECEDE_SCALE]，同被盖住那一页的画法。 */
    internal fun receded(full: Size, depth: Float): Rect {
        val s = lerp(1f, ButtonZoom.RECEDE_SCALE, depth.coerceIn(0f, 1f))
        return Rect(
            full.width * (1f - s) / 2f, full.height * (1f - s) / 2f,
            full.width * (1f + s) / 2f, full.height * (1f + s) / 2f,
        )
    }

    /** 点开那一刻卡片被按下去的样子：打开从它出发，不跳回原大。 */
    private fun pressed(origin: Origin): Rect {
        val from = origin.bounds
        val kx = 1f - origin.pressShrink
        val ky = 1f - origin.pressShrinkY
        return Rect(
            from.center.x - from.width * kx / 2f, from.center.y - from.height * ky / 2f,
            from.center.x + from.width * kx / 2f, from.center.y + from.height * ky / 2f,
        )
    }

    internal fun mix(a: Rect, b: Rect, t: Float): Rect = Rect(
        lerp(a.left, b.left, t), lerp(a.top, b.top, t), lerp(a.right, b.right, t), lerp(a.bottom, b.bottom, t),
    )

    private val clock = kotlin.time.TimeSource.Monotonic.markNow()
    internal fun nowNanos(): Long = clock.elapsedNow().inWholeNanoseconds

    /**
     * 转场结束。不直接置空，也不当场切 [ContentTransition.ending]：这个调用常发生在绘制阶段，
     * 当场切会空出一帧什么都没画（卡片闪一下，见 [ContentTransition.endRequested]）。
     * 有叠加层的只记一笔，由 [OriginContentOverlay] 在下一帧开头切 ending、再留两帧撤掉。
     */
    internal fun clearContent() {
        val current = contentState.value ?: return
        if (current.origin.snapshot == null) {
            contentState.value = null
        } else {
            current.endRequested = true
        }
    }

    /** 叠加层收尾：只撤自己那一次，期间若已开始新的转场就不动。 */
    internal fun finishContent(transition: ContentTransition) {
        if (contentState.value === transition) contentState.value = null
    }

    /** 返回的卡面大小差到这么多以内、位置差到短边的这么多以内，才交给真卡片。 */
    private const val NEAR_SIZE = 0.14f
    private const val NEAR_SHIFT = 0.6f

    /** 离原位近到这个程度时，替身已经退完。 */
    private const val STAND_IN_GONE = 0.3f

    private var armed: Pair<String, Origin>?
        get() = scope.armed
        set(value) { scope.armed = value }

    private val byType get() = scope.byType

    /**
     * 元素被点时由 [ZoomOrigin.open] 调用（[routeId] 即 [AppRoute.id]）；随后那一次跳转如果正好去这个路由，就用这个起点。
     * 不对外：起点一律经元素的锚点登记，藏 / 交还才会和转场对得上。
     */
    internal fun arm(routeId: String, origin: Origin) {
        armed = routeId to origin
    }

    /**
     * [AppNavigator] 每次压栈时调用：只有紧接在格子点击之后、去同一个路由的那一次才用起点，
     * 否则把这个类型的旧起点清掉，免得从搜索进同一页时从上次那一格飞出来。
     * 上一次转场还挂着就当场收掉（不在绘制阶段，不必等下一帧换手），不和新转场交错。
     */
    fun onPush(route: AppRoute, aboveRoot: Boolean) {
        interrupt()
        val a = armed
        armed = null
        val fromOrigin = a != null && a.first == route.id
        if (fromOrigin) byType[route::class] = a.second
        else byType.remove(route::class)
        if (aboveRoot) coveredFromOriginState.value = fromOrigin
    }

    /**
     * 有新的去处顶掉了还在跑的转场（压了新页、切 tab 一路退回首页）：这一次当场收尾，不在绘制阶段，
     * 不必等下一帧换手。返回途中的那一页从此不画（[Origin.gone]）：它还在每帧上报，
     * 不标的话会被 [report] 当成新转场从全屏再缩一遍。
     */
    internal fun interrupt() {
        val current = contentState.value ?: return
        if (current.popping) current.origin.gone = true
        contentState.value = null
    }

    /**
     * 刚点的那一格没压进这个栈（交给一镜到底的独立窗口了）：只撤掉待用的起点。
     * 栈里已有页面的返回落点不动，不然从子页里开独立窗口，回来时那些子页都缩不回自己的格子。
     */
    fun disarm() {
        armed = null
    }

    /**
     * 首页的格子已经不在原来的位置了（比如切到了别的 tab），返回时不能再往那儿缩。
     * [com.xjtu.toolbox.main.AppRouter] 在一路退回首页并切 tab 时调用。
     */
    fun clear() {
        interrupt()
        armed = null
        byType.clear()
        coveredFromOriginState.value = false
    }

    /** 本次进栈有没有起点（决定该不该给这页预测式返回，#736；:app 也要读，故公开）。 */
    fun originOf(type: KClass<out AppRoute>): Origin? = byType[type]
}

/**
 * 顶栏圆钮 ↔ 整页（容器变形）：窗口从按钮的矩形一路长到全屏，页面等比缩放铺满窗口、按窗口裁切；
 * 倒着走就缩回按钮。开头一小段淡入，让按钮溶进页面。
 */
object ButtonZoom {
    private const val FADE_END = 0.05f

    /** 页面放大时，底下那页退到的比例。 */
    const val RECEDE_SCALE = 0.9f

    /**
     * 底下那页此刻该退多深（压暗、缩小都按它）。导航库给的「被盖住深度」在返回快结束时会停在 0.2 上下，
     * 转场一结束才跳回 0——整页一下子变亮、尺寸回弹，就是返回最后闪的那一下。
     * 有从起点放大的转场在跑时改跟它的进度走：飞回的那一块落地时，底下这页正好退回原样。
     */
    fun recedeDepth(navDepth: Float): Float {
        val t = ExpandOrigins.contentTransition.value ?: return navDepth
        if (t.ending) return 0f
        // 卡片：跟窗口看得见的大小走，略慢半拍。按时钟走的话卡片还没动、甚至开头卡住时，底下就先暗了
        if (!isCircle(t.origin)) return t.depth.pow(1.5f)
        return minOf(navDepth, t.depth)
    }

    /** 底下那页糊到几成：跟窗口大小走、前段快（窗口长到三成时已糊了一半）。 */
    fun blurDepth(navDepth: Float): Float {
        val t = ExpandOrigins.contentTransition.value ?: return navDepth.coerceIn(0f, 1f)
        if (t.ending) return 0f
        val left = 1f - t.depth.coerceIn(0f, 1f)
        return 1f - left * left
    }

    /**
     * 卡片还在往一页上收、那一页自己就开始退场了（返回途中又按了返回）时，它此刻该退多深：[缩放深度, 模糊深度]。
     * 和被盖着时（[recedeDepth]、[blurDepth]）同一条：卡面怎么收，这一页就怎么回到原样。没有这种情况为 null。
     */
    fun landingRecede(): Pair<Float, Float>? {
        val t = ExpandOrigins.contentTransition.value ?: return null
        if (!t.popping || t.ending) return null
        val depth = recedeDepth(1f)
        val blur = blurDepth(1f)
        return (depth to blur).takeIf { depth > 0f || blur > 0f }
    }

    /** 底下那页压暗的最大程度。 */
    const val RECEDE_DIM = 0.42f

    /** 接近匀速的时钟：节奏都在 [window] 的分段曲线里，这里不再叠一层减速。 */
    val Easing: Easing = CubicBezierEasing(0.3f, 0.15f, 0.6f, 0.95f)

    /** 起点是不是圆钮：圆钮和卡片共用几何，内容交接各自处理。 */
    fun isCircle(origin: ExpandOrigins.Origin): Boolean = origin.round

    /**
     * 移动和放大重叠进行：飞向屏幕中央的同时就开始铺开，不再「先飞到中央、再原地放大」排成两段
     * （那样前半程只是一小块在挪，打开显得慢）。尺寸是两条曲线叠加，交接处速度连续，高度比宽度晚一点撑开。
     */
    fun window(from: Rect, full: Size, u: Float, risesFromBottom: Boolean = false): Rect {
        // 返回落地的惯性（见 popProgress）：进度短暂小于 0 时在原位绕中心缩到比原件略小
        if (u < 0f) {
            val k = 1f + u
            return Rect(
                from.center.x - from.width * k / 2f, from.center.y - from.height * k / 2f,
                from.center.x + from.width * k / 2f, from.center.y + from.height * k / 2f,
            )
        }
        val p = u.coerceAtMost(1f)
        // 起步就有速度（减速曲线）：松手那一刻卡片就开始飞，不先停在原地等按压回弹，
        // 按下时的缩小和打开是同时发生的，而不是先缩、再开
        val flight = easeOut(p / FLIGHT_END)
        // 飞行时就开始长，放大速度峰值在前四分之一，之后减速铺满
        val growW = grown(p)
        val growH = 0.14f * flight + 0.86f * frontGrow((p - GROW_START_H) / (1f - GROW_START_H))
        val cx = lerp(from.center.x, full.width / 2f, flight)
        // 底栏盖在页面上层：先升到它上方、屏幕偏下处，看得见离开了底栏，再放大回到全屏中心
        val cy = if (risesFromBottom) {
            lerp(
                lerp(from.center.y, full.height * BAR_FLIGHT_TARGET, flight),
                full.height / 2f,
                smoothStep((p - GROW_START) / (1f - GROW_START)),
            )
        } else {
            lerp(from.center.y, full.height / 2f, flight)
        }
        val w = lerp(from.width, full.width, growW)
        val h = lerp(from.height, full.height, growH)
        return Rect(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
    }

    /**
     * 圆钮变成页面时，页面内容的透明度：先是按钮长成的面板，长到一定大小后内容才在面板下浮出来。
     * 进度 5% 就整页显出来的话，一按下去按钮就成了「装着整页缩略图的圆」。
     */
    fun contentAlpha(u: Float): Float = smoothStep((grown(u) - 0.09f) / 0.29f)

    /** 盖在页面上的那块按钮面板（底色 + 原大图标）的透明度，和 [contentAlpha] 交叉。 */
    fun coverAlpha(u: Float): Float = 1f - smoothStep((grown(u) - 0.14f) / 0.32f)

    /** 面板底色从按钮那种半透明长成实底，起步时看起来还是那颗按钮。 */
    fun coverFill(u: Float): Float = 0.55f + 0.45f * smoothStep(grown(u) / 0.09f)

    /**
     * 返回时的进度重映射（出栈才用，跟手和松手落定走同一条）。倒放打开的曲线会把位移和缩小挤在最后，
     * 收起显得急：这里前段先快收、飞回原位时速度归零；剩下 [POP_SETTLE] 这一段进度短暂小于 0，
     * 在原位轻轻缩一下再回正（起止速度都是 0），是落回去的惯性。
     */
    fun popProgress(p: Float): Float {
        if (p >= POP_SETTLE) return ((p - POP_SETTLE) / (1f - POP_SETTLE)).pow(1.8f)
        val s = sin(PI.toFloat() * p / POP_SETTLE)
        return -POP_SQUASH * s * s
    }

    /** 返回时最后这一段进度留给落地的惯性。 */
    internal const val POP_SETTLE = 0.18f

    /** 落地时最多缩到原件的 97%。 */
    internal const val POP_SQUASH = 0.03f

    /** 窗口宽度长到了几成（0 = 按钮，1 = 全屏）：交叉淡化按它定时，换放大曲线也不会错位。 */
    internal fun grown(u: Float): Float {
        val p = u.coerceIn(0f, 1f)
        return 0.18f * easeOut(p / FLIGHT_END) + 0.82f * frontGrow((p - GROW_START) / (1f - GROW_START))
    }

    /** 飞行段在总进度的这个位置结束（中心到屏幕中央）。 */
    internal const val FLIGHT_END = 0.5f

    /** 宽、高的主体放大从这里开始，几乎和飞行同时起步。 */
    internal const val GROW_START = 0.06f
    internal const val GROW_START_H = 0.04f

    /** 从底栏打开时，飞行段停在屏幕高度的这个位置。 */
    private const val BAR_FLIGHT_TARGET = 0.68f

    private fun smoothStep(x: Float): Float {
        val t = x.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** 首尾速度为 0、速度峰值在 25% 处的放大曲线：1 − (1−x)⁴(1+4x)。 */
    private fun frontGrow(x: Float): Float {
        val t = x.coerceIn(0f, 1f)
        val r = (1f - t) * (1f - t)
        return 1f - r * r * (1f + 4f * t)
    }

    /** 起步最快、到终点速度归零的减速曲线。 */
    private fun easeOut(x: Float): Float {
        val t = x.coerceIn(0f, 1f)
        return 1f - (1f - t) * (1f - t)
    }

    /** [progress]：0 = 按钮，1 = 全屏。[full] 是整页尺寸，[from] 与它在同一坐标系。 */
    fun apply(
        scope: GraphicsLayerScope,
        from: Rect,
        full: Size,
        progress: Float,
        endCorner: Float,
        risesFromBottom: Boolean = false,
    ) = with(scope) {
        val u = progress.coerceIn(0f, 1f)
        // 窗口吃原值：返回落地时进度会短暂小于 0（见 popProgress）
        val win = window(from, full, progress.coerceAtMost(1f), risesFromBottom)
        val width = win.width.coerceAtLeast(1f)
        val height = win.height.coerceAtLeast(1f)
        val s = maxOf(width / full.width, height / full.height).coerceIn(0.01f, 1f)
        transformOrigin = TransformOrigin(0f, 0f)
        scaleX = s
        scaleY = s
        translationX = win.left
        translationY = win.top
        // 裁切形状写在缩放前的页面坐标里
        shape = PixelRoundRectShape(Rect(0f, 0f, width / s, height / s), lerp(from.minDimension / 2f, endCorner, u) / s)
        clip = true
        // 飞行时带投影，铺满前收掉
        shadowElevation = 20.dp.toPx() * (1f - u)
        alpha = (u / FADE_END).coerceIn(0f, 1f)
    }
}

/**
 * 给类型 [type] 的页面用的转场。起点每一帧现读，所以起点被清掉以后，返回动画会自动退回普通平移。
 *
 * `relativeDepth`（= animatedTop - index，已按源码核对）：
 * - `-1..0`：这一页正在进场或退场，-1 在屏幕外，0 是停稳的栈顶；
 * - `0..1`：这一页被上面一页盖住。miuix-nav 规定被盖住那一层的样子由**上面那一页**的转场决定，
 *   所以这里也要处理 `d > 0`：从格子放大出来时首页原地不动，只靠 NavDisplayEffects 的变暗；
 *   没有起点时照搬默认转场的视差。
 *
 * @param screenCornerPx 全屏时的圆角，传屏幕的物理圆角（rememberNavSystemCornerRadius），
 *   让放大到最后和系统的圆角裁剪接上。
 */
/**
 * 挂在底栏上的子页用：那里的返回栈只有它一页，从不进出，不读首页格子的起点。
 * 读了的话，这一类页面从格子打开再返回后留下的「已退回」标记会让底栏上的它整页不画。
 */
// lazy：[ExpandMotion] 在本文件靠后声明，顶层属性按书写顺序初始化
val TabPageTransition: NavTransition by lazy { navGraphicsTransition(motion = ExpandMotion) { } }

/**
 * 有起点（放大 / 缩回）和没起点（整屏平移）的页要两种不同的时钟，转场却是按页面类型注册的一份。
 * 导航库在栈顶那一页换了之后才读 [NavTransition.motion]（压栈时 [ExpandOrigins.onPush] 已经记好起点），
 * 所以这里按此刻有没有起点现给：没起点的走 [PageSlideMotion]，和页内二级页、设置子页同一条安卓标准曲线。
 */
fun expandFromOrigin(type: KClass<out AppRoute>, screenCornerPx: Float): NavTransition {
    // 导航库这一次实际拿去跑的时钟：起点后来被清掉（切了 tab）时，返回仍按压栈那会儿的时钟画
    var clock: top.yukonga.miuix.kmp.nav.transition.NavMotion = ExpandMotion
    val base = navGraphicsTransition(motion = ExpandMotion) { scope ->
        val d = scope.relativeDepth
        val origin = ExpandOrigins.originOf(type)
        val popping = scope.change is NavChange.Pop
        // 平移页正常走的是 PageSlideMotion，曲线已经在时钟里，d 直接用。
        // 只有起点被清掉、库还在跑匀速时钟的那种返回，才在程序跳转时补一条曲线；跟手和松手后的落定保持线性
        val slideEased = clock === ExpandMotion && scope.gesture == null && scope.settle?.phase.let {
            it != top.yukonga.miuix.kmp.nav.transition.NavSettlePhase.Commit &&
                it != top.yukonga.miuix.kmp.nav.transition.NavSettlePhase.Cancel
        }
        val width = scope.layoutSize.width.toFloat()
        val rtl = scope.layoutDirection == LayoutDirection.Rtl
        // 手势是整个栈共用的一份：下面那页的返回手势按着时，已经出栈、还在退场的这一页也读得到它。
        // 那不是这一页的手势，不能当成「手指按着这一页」——否则收着的卡面会改去跟导航进度，被拉回去放大一截
        val ownGesture = scope.gesture != null && scope.role != top.yukonga.miuix.kmp.nav.transition.NavRole.Outgoing
        if (d > 0f) {
            if (origin == null) {
                // 和 NavTransitions.MiuixDefault 一样：被盖住时往前缘视差四分之一屏宽，略微变淡；
                // 程序跳转时和上面那页同一条曲线
                val covered = d.coerceIn(0f, 1f)
                // 补曲线时（见 slideEased）进场和返回在 d 上方向相反：曲线按时间先后套，返回时镜像
                val cover = when {
                    !slideEased -> covered
                    popping -> 1f - ButtonZoom.Easing.transform(1f - covered)
                    else -> ButtonZoom.Easing.transform(covered)
                }
                translationX = (if (rtl) 1f else -1f) * cover * width * 0.25f
                // 整页变淡要整层离屏合成（默认 Auto）：不能用 ModulateAlpha 把透明度逐条乘到绘制上。
                // 页里有互相叠着的层——COUI 底栏、小岱球的投影层和按外扩矩形裁出的材质贴片（Src 回填）——
                // 各乘一遍再叠，贴片边界就是一圈矩形断层，打开、返回二级页时底栏阴影被截成方块（#983）。
                // 有起点那一支给底下这页加了模糊，本来就整层离屏，这里并不更贵
                alpha = 1f - 0.1f * cover
            } else {
                // 上面那页放大时，底下这页慢慢往后退一点（压暗由主界面按深度自己画）
                recede(
                    ButtonZoom.recedeDepth(d), ButtonZoom.blurDepth(d),
                    Size(width, scope.layoutSize.height.toFloat()), screenCornerPx,
                )
            }
            // 完全被盖住：这一页不用画了
            if (d >= 1f) alpha = 0f
            return@navGraphicsTransition
        }
        if (origin == null) {
            // 默认转场的进出场：从后缘整屏滑入、滑出。取整到整像素，避免圆角边缘在小数位置上闪一条细线
            val t = (-d).coerceIn(0f, 1f)
            val offset = when {
                !slideEased -> t
                popping -> ButtonZoom.Easing.transform(t)
                else -> 1f - ButtonZoom.Easing.transform(1f - t)
            }
            translationX = kotlin.math.round((if (rtl) -1f else 1f) * offset * width)
            // 上面那张卡还在往这一页上收，这一页就开始退场了（返回途中又按了返回）：被盖着时它的后退由
            // 上面那页的转场画，换成自己的转场后接着按同一个深度画，不在换手那一帧跳回原大、清晰——
            // 卡片的落点跟着这一页一下变大，收着的卡面会被拉着反向放大
            ButtonZoom.landingRecede()?.let { (depth, blur) ->
                recede(depth, blur, Size(width, scope.layoutSize.height.toFloat()), screenCornerPx)
            }
            return@navGraphicsTransition
        }
        // 停稳在栈顶：在动的是别的页（上面刚压进来或刚退走一页），这一页原样画
        if (d >= 0f) {
            if (ExpandOrigins.atRest(origin) == ExpandOrigins.Frame.Hide) alpha = 0f
            return@navGraphicsTransition
        }
        // 已经出屏
        if (d <= -1f) {
            ExpandOrigins.offScreen(origin)
            alpha = 0f
            return@navGraphicsTransition
        }
        // 0 = 还在那一格里，1 = 全屏。时钟是线性的：卡片的节奏全在 CardZoom 的弹簧里
        val u = (1f + d).coerceIn(0f, 1f)
        // 圆钮沿用自己的分段曲线：补回那层接近匀速的时钟（跟手时不叠），返回另走一条节奏（见 popProgress）
        val p = if (!ButtonZoom.isCircle(origin)) u else {
            val eased = when {
                ownGesture -> u
                popping -> 1f - ButtonZoom.Easing.transform(1f - u)
                else -> ButtonZoom.Easing.transform(u)
            }
            if (popping) ButtonZoom.popProgress(eased) else eased
        }
        val full = Size(width, scope.layoutSize.height.toFloat())
        if (full.width <= 0f || full.height <= 0f) return@navGraphicsTransition

        // 登记进度：叠加层和「藏原件」都读它
        val frame = ExpandOrigins.report(origin, p, full, popping, running = scope.isRunning, held = ownGesture)
        if (frame == ExpandOrigins.Frame.Hide) {
            alpha = 0f
            return@navGraphicsTransition
        }

        // 从顶栏圆钮打开：页面从按钮长出来、返回时缩回按钮（见 ButtonZoom）。
        // 带图标的圆钮先由叠加层画成「按钮面板」，页面内容晚一点才浮出来（见 ButtonMorphCover）
        if (ButtonZoom.isCircle(origin)) {
            ButtonZoom.apply(this, origin.bounds, full, p, screenCornerPx)
            if (origin.snapshot != null) alpha = ButtonZoom.contentAlpha(p)
            compositingStrategy = modulateUnlessHidden(alpha)
            return@navGraphicsTransition
        }

        // 窗口在屏幕坐标里从被点的格子长到全屏。起始帧的窗口就是那一格的尺寸，
        // 页面按「铺满窗口」等比缩放，所以不会出现一张小页面浮在格子中间。
        // 内容交接和展开同时开始，不单独停在起点等待淡入。
        // 卡片的窗口由这一次转场自己的弹簧给（和叠加层读的是同一份）；没登记上（另一张卡正在飞）就按进度直线走
        val live = ExpandOrigins.contentTransition.value?.takeIf { it.origin === origin && it.motion != null }
        val window = live?.window ?: ExpandOrigins.mix(origin.bounds, Rect(0f, 0f, full.width, full.height), p)
        val grown = live?.grown ?: p
        val winWidth = window.width.coerceAtLeast(1f)
        val winHeight = window.height.coerceAtLeast(1f)
        val s = maxOf(winWidth / full.width, winHeight / full.height).coerceIn(0.05f, 1.06f)

        // 页面左上角贴着窗口左上角；以左上角为轴缩放，窗口长大时页面跟着长。
        transformOrigin = TransformOrigin(0f, 0f)
        scaleX = s
        scaleY = s
        translationX = window.left
        translationY = window.top

        // 裁剪形状定义在缩放前的页面坐标里：窗口换算回页面坐标后就是左上角的一块。
        val radius = lerp(origin.cornerPx, screenCornerPx, grown) / s
        shape = PixelRoundRectShape(Rect(0f, 0f, winWidth / s, winHeight / s), radius)
        clip = true
        // 在展开初段淡入页面内容，中段之前页面就已经完全显出来。
        // 返回时页面一直保持不透明，缩到格子前最后一刻才淡出；中段的内容交接由叠加层完成。
        // 逐条绘制指令调透明度，避免整页先进离屏缓冲再合成。
        alpha = if (origin.snapshot != null) {
            // 卡片贴近原位时是透明玻璃，页面不能垫在下面透出来：面板底色铺满后才出现（见 CardZoom）
            CardZoom.pageAlpha(grown, popping)
        } else if (popping) {
            ((p - POP_FADE_END) / (POP_FADE_START - POP_FADE_END)).coerceIn(0f, 1f)
        } else {
            val fade = (p / ORIGIN_FADE_END).coerceIn(0f, 1f)
            fade * fade * (3f - 2f * fade)
        }
        compositingStrategy = modulateUnlessHidden(alpha)
    }
    return object : NavTransition by base {
        override val motion: top.yukonga.miuix.kmp.nav.transition.NavMotion
            get() = (if (ExpandOrigins.originOf(type) == null) PageSlideMotion else ExpandMotion).also { clock = it }
    }
}

/**
 * 页面往后退：绕中心缩到 [ButtonZoom.RECEDE_SCALE]、按屏幕圆角裁、糊掉。[depth] 管缩放，[blurDepth] 管模糊（各 0..1）。
 *
 * 屏幕上的圆角恒等于物理屏幕圆角：一缩离屏幕边缘，四角就该是那个弧度，不从直角慢慢变圆。
 * 形状写在缩放前的页面坐标里，所以除以缩放（同 ButtonZoom.apply、卡片窗口那段）；不缩时正好接上物理屏幕的裁切（#976）。
 * 退到后面的同时糊掉，和上面那页拉开层次。比压暗来得早：窗口一开始长就看得出糊，退回原位时正好清晰。
 */
private fun GraphicsLayerScope.recede(depth: Float, blurDepth: Float, page: Size, screenCornerPx: Float) {
    val s = lerp(1f, ButtonZoom.RECEDE_SCALE, depth.coerceIn(0f, 1f))
    scaleX = s
    scaleY = s
    shape = PixelRoundRectShape(Rect(0f, 0f, page.width, page.height), screenCornerPx / s)
    clip = true
    val blur = RECEDE_BLUR.toPx() * blurDepth
    renderEffect = if (blur > 0.5f) BlurEffect(blur, blur, TileMode.Clamp) else null
}

/**
 * 逐条指令调透明度（ModulateAlpha）省掉整页离屏，但它只淡这一层自己的绘制指令：页面里嵌套的子图层
 * （卡片、顶栏）和这一层的投影照样画。透明度到 0 时那些东西仍会缩在起点处显出来——圆钮返回最后
 * 那团发暗的内容和外面那圈投影就是它。到 0 时改回普通合成，系统整层跳过不画。
 */
private fun modulateUnlessHidden(alpha: Float): CompositingStrategy =
    if (alpha <= 0f) CompositingStrategy.Auto else CompositingStrategy.ModulateAlpha

/** 叠加层最多等这么多帧：迟迟不来也照常演，不能卡死在起点。 */
private const val READY_WAIT_FRAMES = 10

/** 底下那页退到最深时糊多少。 */
private val RECEDE_BLUR = 30.dp

/** 进度低于它时原件显示，高于它时藏起来，和叠加层的淡入淡出同一段。 */
private const val SOURCE_HANDOFF = 0.05f

/** 页面内容在展开初段接入，不单独停留。 */
private const val ORIGIN_FADE_END = 0.08f

/** 返回时窗口缩回格子后在格子上淡出，交还给原来的格子。 */
private const val POP_FADE_START = 0.06f
private const val POP_FADE_END = 0.015f

/**
 * 子页转场（程序化跳转）的节奏：360ms，ease-in-out(0.4, 0, 0.2, 1)。
 *
 * 页面内部的二级页如果自己做滑入（比如设置里的致谢页），也用这组值，
 * 这样点进去和压栈打开子页是同一个手感。
 */
object AppPageMotion {
    const val DurationMillis = 360
    val Easing: Easing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)
}

/**
 * 格子放大 / 缩回的时钟，匀速：节奏在 [CardZoom]（卡片）和 [ButtonZoom]（圆钮）里。
 * 返回手势松手后的落定用 miuix 默认的临界阻尼弹簧，接着松手时的手指速度走：只有没有起点的滑入页能跟手返回
 * （有起点的页在 `AppNavHost.page()` 里截掉了手势），固定时长的匀速落定和手速脱节，甩得再快也慢吞吞。
 */
private val ExpandMotion = top.yukonga.miuix.kmp.nav.transition.NavMotion(
    commit = top.yukonga.miuix.kmp.nav.transition.NavSettleSpec.Spring(),
    cancel = top.yukonga.miuix.kmp.nav.transition.NavSettleSpec.Spring(),
    programmatic = top.yukonga.miuix.kmp.nav.transition.NavSettleSpec.Tween(
        durationMillis = EXPAND_DURATION_MS,
        easing = LinearEasing,
    ),
)

private const val EXPAND_DURATION_MS = 460

/**
 * 没有起点的整屏平移：安卓标准的 360ms、(0.4, 0, 0.2, 1)（[AppPageMotion]），曲线直接放在时钟里，
 * 和设置子页那些 Compose tween 一模一样。以前是 460ms 匀速时钟上再在转场里叠一条起步偏慢的 S 形，
 * 观感和页内二级页对不上。返回手势的跟手与落定照旧（和 [ExpandMotion] 同一组弹簧）。
 */
private val PageSlideMotion = top.yukonga.miuix.kmp.nav.transition.NavMotion(
    commit = top.yukonga.miuix.kmp.nav.transition.NavSettleSpec.Spring(),
    cancel = top.yukonga.miuix.kmp.nav.transition.NavSettleSpec.Spring(),
    programmatic = top.yukonga.miuix.kmp.nav.transition.NavSettleSpec.Tween(
        durationMillis = AppPageMotion.DurationMillis,
        easing = AppPageMotion.Easing,
    ),
)

/** 裁剪用的形状：页面上的一块圆角矩形，[radius] 是缩放前的像素半径。 */
private class PixelRoundRectShape(private val rect: Rect, private val radius: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(RoundRect(rect, CornerRadius(radius)))
}
