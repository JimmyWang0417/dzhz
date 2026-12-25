package com.xjtu.toolbox.ui.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.layout
import kotlin.math.roundToInt
import androidx.compose.ui.unit.Velocity
import com.xjtu.toolbox.ui.glass.coui.CouiBackdrop
import com.xjtu.toolbox.ui.glass.coui.CouiCollapsingAppBarState
import com.xjtu.toolbox.ui.glass.coui.rememberCouiCollapsingAppBarState
import com.xjtu.toolbox.ui.glass.coui.CouiTextKind
import com.xjtu.toolbox.ui.glass.coui.CouiTopAppBarColors
import com.xjtu.toolbox.ui.glass.coui.CouiTopAppBarDefaults
import com.xjtu.toolbox.ui.glass.coui.CouiTopAppBarScrollBehavior
import com.xjtu.toolbox.ui.glass.coui.LargeTopAppBar
import com.xjtu.toolbox.ui.glass.coui.LocalCouiTextStyle
import com.xjtu.toolbox.ui.glass.coui.Text
import com.xjtu.toolbox.ui.glass.coui.TopAppBar
import com.xjtu.toolbox.ui.glass.coui.couiBackdrop
import com.xjtu.toolbox.ui.glass.coui.rememberCouiBackdrop
import com.xjtu.toolbox.ui.glass.coui.rememberCouiSystemTextStyle
import com.xjtu.toolbox.ui.input.forwardWheel
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import com.xjtu.toolbox.ui.components.tabTitleSwipe
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * [CouiTopBarScrollBehavior] 的实现：里面就是 COUI-Kit 原版 [CouiTopAppBarScrollBehavior]。
 *
 * 折叠不是缓动曲线，也不读 MIUIX 的 `collapsedFraction`：正负滚动增量、临界阻尼
 * `SpringAnimation`（收起响应 .2s / 展开 .1s）、松手吸附、`contentPadding` 修正全部由
 * COUI 的 `CouiCollapsingAppBarState` 处理，这里只把它的 `nestedScrollConnection` 转出去。
 *
 * [pinned] 为真（页面顶栏钉死成收起态，二级页统一这么用）时连接不再把滚动喂给折叠状态：
 * 顶栏本来就不折叠，正文也不该先被吃掉 58dp 才开始滚。
 */
private class CouiFoldingScrollBehavior(
    val behavior: CouiTopAppBarScrollBehavior,
    private val scrolledUnderPx: Float,
    private val alignPx: Float,
    /** 正文滚过这么多才开始起雾：这一段只是把正文和顶栏之间的缝走完，还没有东西钻进去。 */
    private val deadPx: Float,
    /** 回弹的死区：轻轻一拉、马上弹回的不起雾。 */
    private val bounceDeadPx: Float,
) : CouiTopBarScrollBehavior {
    var pinned: Boolean = false

    /** 正文滚过的量（上报的像素，或没有上报时的估算）；顶栏背景按它淡入，钻进去多少雾就多浓。 */
    private var contentScrollPx by mutableFloatStateOf(0f)
    /**
     * 回弹把正文带上去的量：内容不满一屏（或已经到底）时上拉，列表没滚、正文却被回弹带到顶栏下面。
     * 松手即清零，回弹归位时背景跟着退。
     */
    private var bouncePx by mutableFloatStateOf(0f)
    /** 正文到不了顶栏下面（见 [reportScrollOffset] 的负数）：滚动、回弹都不起雾。 */
    private var shielded by mutableStateOf(false)
    val backgroundFraction: Float
        get() = if (shielded) 0f
            else (maxOf(contentScrollPx - deadPx, bouncePx - bounceDeadPx) / scrolledUnderPx).coerceIn(0f, 1f)

    // 这一次拖动：手指走过的量、起手时列表的位置。两者之差就是被回弹吃掉的那部分
    private var dragging = false
    private var dragRawPx = 0f
    private var dragStartPx = 0f
    private var reportedPx = 0f

    /** 位置只有「到没到顶」两档（[reportScrolled]）：背景要靠慢弹簧拉成过渡；有像素时跟手。 */
    var stepped by mutableStateOf(false)
        private set
    private var aligned: Boolean? = null

    /**
     * 当前挂着几个上报：挂着时只信上报。嵌套滚动里「消费」的量含回弹：内容不满一屏时上拉被回弹吃掉，
     * 估算会记成滚过了，回弹的动画却不走嵌套滚动、减不回来，松手后背景就一直留着。
     * 按「挂着」而不是「报过」算：同一顶栏下切到没接上报的视图（日程周视图）时还得靠估算。
     */
    private var reporters = 0

    override var wheelTarget: ScrollableState? = null

    override fun reporterAttached(attached: Boolean) {
        reporters = (reporters + if (attached) 1 else -1).coerceAtLeast(0)
        if (!attached) {
            // 只收背景，不动折叠状态：接手的列表（切周、切分栏）多半也在顶上，大标题不该为此弹开
            stepped = true
            shielded = false
            contentScrollPx = 0f
            aligned = null
        }
    }

    /**
     * 页面把正文的实际位置报进来时，顺带把折叠状态摆正：程序化滚动（换会话、自动滚到底、恢复位置）
     * 不经过嵌套滚动，顶栏不会自己收；正文已经滚开却还展开着、或回到顶部却还收着，就用它对齐。
     * 上报也校正 [backgroundFraction]。
     */
    override fun reportScrolled(scrolled: Boolean) {
        stepped = true
        shielded = false
        reportedPx = if (scrolled) Float.MAX_VALUE else 0f
        contentScrollPx = if (scrolled) deadPx + scrolledUnderPx else 0f
        if (scrolled != aligned) align(scrolled)
    }

    override fun reportScrollOffset(px: Float) {
        stepped = false
        shielded = px < 0f
        reportedPx = px.coerceAtLeast(0f)
        contentScrollPx = px.coerceIn(0f, deadPx + scrolledUnderPx)
        val scrolled = px > alignPx
        if (scrolled != aligned) align(scrolled)
    }

    /**
     * 正文在「滚开 / 回到顶部」之间换边时把折叠状态摆正。第一次报「在顶部」不算换边：
     * 大标题收着、正文停在顶上是手势能走到的正常状态，新接手的列表不该把它弹开。
     */
    private fun align(scrolled: Boolean) {
        val first = aligned == null
        aligned = scrolled
        if (!pinned && (!first || scrolled)) behavior.state.alignToContent(scrolled)
    }

    private val holds = HashMap<Any, () -> Boolean>()

    override fun holdCollapse(owner: Any, pulled: (() -> Boolean)?) {
        if (pulled == null) holds.remove(owner) else holds[owner] = pulled
    }

    private val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
            if (pinned || (available.y < 0f && holds.values.any { it() })) Offset.Zero
            else behavior.nestedScrollConnection.onPreScroll(available, source)

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (reporters == 0) {
                stepped = false
                // 估算计数不再封顶，只在计算 backgroundFraction 时截断，避免滚深后往回滑一点就被误判回顶撤雾
                contentScrollPx = (contentScrollPx - consumed.y).coerceAtLeast(0f)
            } else if (source == NestedScrollSource.UserInput) {
                if (!dragging) {
                    dragging = true
                    dragRawPx = 0f
                    dragStartPx = reportedPx
                }
                dragRawPx = (dragRawPx - consumed.y).coerceAtLeast(0f)
                // 子级消费的量里，列表真滚掉的那部分已经报上来了，剩下的是回弹；回弹有阻尼，位移只有手指的一部分
                val scrolled = (reportedPx - dragStartPx).coerceAtLeast(0f)
                bouncePx = ((dragRawPx - scrolled).coerceAtLeast(0f) * BounceTravel).coerceAtMost(bounceDeadPx + scrolledUnderPx)
            }
            return if (pinned) Offset.Zero else behavior.nestedScrollConnection.onPostScroll(consumed, available, source)
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            dragging = false
            bouncePx = 0f
            return if (pinned) Velocity.Zero else behavior.nestedScrollConnection.onPostFling(consumed, available)
        }
    }

    override val nestedScrollConnection: NestedScrollConnection get() = connection
}

/** 背景从 0 到满所需的正文滚动距离。 */
private val BackgroundRamp = 56.dp
private val BackgroundDead = 8.dp
/** 回弹要把正文带上去这么多才起雾：内容刚好满屏、只有一丁点可滚时，随手一拉不该闪一下雾。 */
private val BounceDead = 48.dp

/** 回弹时正文位移与手指位移之比（实测约 0.7）。 */
private const val BounceTravel = 0.7f

/**
 * 顶栏背景的不透明度：停在顶部为 0，正文钻到顶栏下面多少就淡入多少。没有 behavior 的页判断不了，常显。
 * 有像素时弹簧只抹平抖动；只有「到没到顶」两档时用慢弹簧拉成约半秒的过渡。
 */
@Composable
fun CouiTopBarScrollBehavior?.backgroundAlphaState(): State<Float> {
    val reporter = this as? CouiFoldingScrollBehavior
    return animateFloatAsState(
        targetValue = reporter?.backgroundFraction ?: 1f,
        animationSpec = spring(dampingRatio = 1f, stiffness = if (reporter?.stepped == true) 120f else 400f),
        label = "topBarBackground",
    )
}

/** 每页（或每个 tab）一份 COUI 折叠状态；与 COUI `CouiTopAppBarDefaults.exitUntilCollapsedScrollBehavior` 等价。 */
@Composable
fun rememberCouiTopAppBarScrollBehavior(): CouiTopBarScrollBehavior =
    rememberCouiTopAppBarScrollBehavior(rememberCouiCollapsingAppBarState())

/** 页面自己持有折叠状态时用这个：位置上报与其它页同一套。 */
@Composable
fun rememberCouiTopAppBarScrollBehavior(state: CouiCollapsingAppBarState): CouiTopBarScrollBehavior {
    val threshold = with(LocalDensity.current) { BackgroundRamp.toPx() }
    val density = LocalDensity.current
    val align = with(density) { ScrolledUnderThreshold.toPx() }
    val dead = with(density) { BackgroundDead.toPx() }
    val bounceDead = with(density) { BounceDead.toPx() }
    return remember(state, threshold, align, dead, bounceDead) {
        CouiFoldingScrollBehavior(CouiTopAppBarScrollBehavior(state), threshold, align, dead, bounceDead)
    }
}

/**
 * 双轨滚动：顶栏可见高度由弹簧追逻辑滚动，快速滑动时慢半拍。对外报的高度按逻辑位置算
 *（可见高度 + `contentTranslationY`），页面按它排正文，正文跟手、顶栏自己追。挂在顶栏最外层。
 */
fun Modifier.couiContentTrack(state: CouiCollapsingAppBarState?): Modifier =
    if (state == null) this else layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        val height = (placeable.height + state.contentTranslationY.roundToInt()).coerceAtLeast(0)
        layout(placeable.width, height) { placeable.place(0, 0) }
    }

/**
 * 二级页 / 主界面 tab 的 COUI 顶栏，就是 COUI-Kit 的组件本身，没有一行自写版式或弹簧：
 * - `pinned = true` → 原版 `TopAppBar`（52dp 小标题）。二级页统一用它，标题不随上滑变小，
 *   [scrollBehavior] 的连接也不再吃掉滚动；
 * - 否则 → 原版 `LargeTopAppBar`（110dp → 52dp、原版 `AppBarLayout` 测量 + 原版
 *   `CouiTopAppBarSurface` 底色渐隐 + `CouiCollapsingAppBarState` 弹簧），一级页用；
 * - 折叠进度由 [CouiTopBarScrollBehavior] 驱动，页面把它接到滚动容器祖先的 `nestedScroll`。
 *
 * 集成侧的三个包装：
 * - `bottomContent`：COUI 顶栏没有底部槽位，集成侧给原版组件加了一个，排在标题行下面、同一块表面里；
 * - `subtitle`：COUI 没有副标题槽位，放进 `title` 槽、在原版标题下面多渲一行小字；
 * - `color`：玻璃页传进来的是 Transparent（表面自己铺页面底色渐隐）；
 *   经典风格传进来的是不透明底色，正好就是它的背景色。
 *
 * [pageBackdrop] 为 null（经典风格 / 没有显卡加速）时保留实色底兜底：COUI 组件照原版排版，
 * 但模糊层空采样（`CouiBackdrop` 未录制时本来就不画），背后垫一层实色。
 */
@Composable
fun CouiPageTopAppBar(
    title: String,
    largeTitle: String = title,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    scrollBehavior: CouiTopBarScrollBehavior? = null,
    pageBackdrop: CouiPageBackdrop? = null,
    /** 大字下面的小字，对应 MIUIX `TopAppBar` 的 `subtitle`；刚展开时可见，收起时淡出。 */
    subtitle: String? = null,
    /** 覆盖标题文字色；Unspecified 时用 Miuix 主题的 onSurface。 */
    titleColor: Color = Color.Unspecified,
    /** 直接按收起态画（钉死的小标题），不再跟随滚动进度。二级页统一用它。 */
    pinned: Boolean = false,
    /**
     * 只为标题那一小块挂东西（主界面底栏的「标题上左右滑切模块」，见
     * `Modifier.titleSwipeToSwitch`）。挂在标题槽上而不是 [modifier]（整条顶栏）上：
     * 顶栏右半边是圆钮、下面是搜索框/分段控件，它们的手势不该被这一档抢走。
     */
    titleModifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    bottomContent: @Composable () -> Unit = {},
    /**
     * 标题式的页面标签（`TitleTabs`）：给了它就没有大标题，顶栏钉成一行，标签居中当标题。
     * 顶栏因此始终只有一行，渐变模糊下面不压控件。
     */
    titleTabs: (@Composable () -> Unit)? = null,
    /**
     * 覆盖标题字号；null = 各版式自己的默认值。
     * 钉死小标题想让字号和「大标题收起后」一致时传 `CouiTopAppBarDefaults.titleOnlyCollapsedSize`。
     */
    titleSize: TextUnit? = null,
) {
    // 标签当标题的页没有大标题：顶栏钉成一行，标签居中
    val pinned = pinned || titleTabs != null
    val dark = LocalIsDarkTheme.current
    val backdrop = pageBackdrop.couiSource()
    val behavior = (scrollBehavior as? CouiFoldingScrollBehavior)?.behavior
    // 钉死小标题：页面照旧把 behavior 的连接挂在正文滚动上，但顶栏不折叠时不该再吃那 58dp。
    // 页内顶栏要么都钉死、要么都折叠，同一份 behavior 不会被两种顶栏同时用。
    (scrollBehavior as? CouiFoldingScrollBehavior)?.pinned = pinned
    // 双轨滚动挂在最外层，经典与玻璃两个分支都吃到
    val trackedModifier = Modifier.couiContentTrack(behavior?.state.takeUnless { pinned })
        .forwardWheel { scrollBehavior?.wheelTarget }.then(modifier)
    val resolvedTitle = if (pinned) title.ifBlank { largeTitle } else largeTitle.ifBlank { title }
    val resolvedSubtitle = subtitle?.takeIf { it.isNotBlank() }
    val resolvedTitleColor = titleColor.takeOrElse { MiuixTheme.colorScheme.onSurface }
    // 底栏上那一格才挂标题手势（判据见 `Modifier.tabTitleSwipe`）：原生四格与用户从首页挑进底栏的
    // 任意子页都走同一个顶栏，所以这一条写在组件内部，调用方不必（也无法）逐个记得接。
    val resolvedTitleModifier = titleModifier.tabTitleSwipe()
    val backgroundAlpha by scrollBehavior.backgroundAlphaState()
    val subtitleColor = MiuixTheme.colorScheme.onSurfaceVariantSummary
    // 顶栏底色：玻璃页传进来的 color 是 Transparent（表面自己铺模糊 + 叠色），经典风格是不透明底色。
    val scrimColor = if (color == Color.Unspecified || color.alpha == 0f) {
        MiuixTheme.colorScheme.surface
    } else {
        color
    }
    val titleSlot: @Composable () -> Unit = {
        CouiPageTitle(
            title = resolvedTitle,
            subtitle = resolvedSubtitle,
            subtitleColor = subtitleColor,
            fontSize = titleSize,
            collapsedFraction = { if (pinned) 0f else behavior?.state?.collapsedFraction ?: 0f },
            modifier = resolvedTitleModifier,
        )
    }
    // 副标题在大标题下面占一行：展开高度跟着加高，不然会压到正文上
    val expandedHeight = CouiTopAppBarDefaults.expandedHeight + if (resolvedSubtitle != null) SubtitleRoom else 0.dp
    if (backdrop == null) {
        // 经典风格：没有页面采样源。COUI 组件照原版排版与折叠，只是背景换成实色。
        // 顶栏按钮仍然需要一层采样源（COUI 原版 `TopAppBarButton` 会 checkNotNull），
        // 所以把这块实色底也录进采样层：材质照原版画，只是采到的是顶栏底色而不是背后的画面
        // （和首页经典风格的 `CouiHomeTopBarSurface` 同一个做法）。
        val solidBackdrop = rememberCouiBackdrop()
        // 经典风格 = 兜底：纯白 / 纯黑实底，不跟主题表面色走（和玻璃关掉时同一种观感）。
        val sampleColor = if (dark) Color.Black else Color.White
        val solidColors = CouiTopAppBarDefaults.colors(
            backgroundColor = Color.Transparent,
            titleColor = resolvedTitleColor,
            dark = dark,
        )
        Box(trackedModifier.fillMaxWidth()) {
            // 只录这一层实色底，不录顶栏自己的内容（避免按钮采样到旁边的图标）
            Box(Modifier.matchParentSize().couiBackdrop(solidBackdrop).background(sampleColor))
            CouiPageBar(
                pinned = pinned,
                backdrop = solidBackdrop,
                colors = solidColors,
                behavior = behavior,
                dark = dark,
                expandedHeight = expandedHeight,
                title = titleSlot,
                navigationIcon = navigationIcon,
                actions = actions,
                bottomContent = bottomContent,
                titleTabs = titleTabs,
            )
        }
        return
    }
    CouiPageBar(
        pinned = pinned,
        backdrop = backdrop,
        backgroundAlpha = { backgroundAlpha },
        colors = CouiTopAppBarDefaults.colors(
            backgroundColor = scrimColor,
            titleColor = resolvedTitleColor,
            dark = dark,
        ),
        behavior = behavior,
        dark = dark,
        modifier = trackedModifier,
        expandedHeight = expandedHeight,
        title = titleSlot,
        navigationIcon = navigationIcon,
        actions = actions,
        bottomContent = bottomContent,
        titleTabs = titleTabs,
    )
}

/**
 * 原版 COUI 顶栏 + 集成侧槽位。两个分支都直接调用 COUI-Kit 的组件，不在这里做任何测量或动画。
 */
@Composable
private fun CouiPageBar(
    pinned: Boolean,
    backdrop: CouiBackdrop,
    colors: CouiTopAppBarColors,
    behavior: CouiTopAppBarScrollBehavior?,
    dark: Boolean,
    modifier: Modifier = Modifier,
    expandedHeight: Dp = CouiTopAppBarDefaults.expandedHeight,
    title: @Composable () -> Unit,
    navigationIcon: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    bottomContent: @Composable () -> Unit,
    titleTabs: (@Composable () -> Unit)? = null,
    backgroundAlpha: () -> Float = { 1f },
) {
    // bottomContent（分段控件、分类胶囊）放进 COUI 表面里：底色从标题一直铺到它下沿再淡出，
    // 它采的是顶栏那层背景（和顶栏圆钮同一个源），和标题是一整块。放在表面外面的话，
    // 渐隐在标题行下沿就到头了，切换条底下直接是清晰的正文，像单独浮着的一块。
    // 安全区 = 系统那份 + 容器自己顶上那一截（见 LocalContainerTopInset）。面板消费掉了状态栏，
    // 扣完剩下的正好是把手高度；整页时容器那截为 0，和原版默认值一样
    val windowInsets = CouiTopAppBarDefaults.windowInsets.add(WindowInsets(top = LocalContainerTopInset.current))
    if (pinned) {
        TopAppBar(
            modifier = modifier,
            title = titleTabs ?: title,
            centerTitle = titleTabs != null,
            navigationIcon = navigationIcon,
            actions = actions,
            dark = dark,
            colors = colors,
            windowInsets = windowInsets,
            backdrop = backdrop,
            bottomContent = bottomContent,
            backgroundAlpha = backgroundAlpha,
        )
    } else {
        LargeTopAppBar(
            modifier = modifier,
            title = title,
            navigationIcon = navigationIcon,
            actions = actions,
            scrollBehavior = behavior,
            dark = dark,
            colors = colors,
            windowInsets = windowInsets,
            expandedHeight = expandedHeight,
            backdrop = backdrop,
            bottomContent = bottomContent,
            backgroundAlpha = backgroundAlpha,
        )
    }
}

/** 副标题一行要让出的高度。 */
private val SubtitleRoom = 24.dp

/**
 * 标题槽：原版 COUI `AppBarLayout` 通过 `ProvideCouiContent` 提供展开/收起用的标题样式，
 * 按 COUI 的约定「title 槽位须继承组件提供的样式」直接消费 [LocalCouiTextStyle]，
 * 字号、字重、行高、颜色全部来自原厂（含展开 40sp → 收起缩放的基准）。
 * 副标题是集成侧补的一行小字，用原版 `CouiTextKind.ItemSummary` 的语义排版。
 */
@Composable
private fun CouiPageTitle(
    title: String,
    subtitle: String?,
    subtitleColor: Color,
    fontSize: TextUnit? = null,
    /** 顶栏折叠进度：副标题随它淡出并收起高度，收起后只剩居中的小标题（布局阶段读）。 */
    collapsedFraction: () -> Float = { 0f },
    /** 挂在这一块标题上的手势（主界面「标题上左右滑切模块」），默认不动 → 版式与从前一致。 */
    modifier: Modifier = Modifier,
) {
    // 覆盖字号时按 COUI 的 HomeTitle 排版重新算一遍（字号变了行高要跟着变），
    // 这样和「大标题收起后」的标题字形、字重完全一致。
    //
    // 重新算出来的样式**不带颜色**（COUI 的排版预设只管字形），而标题色是顶栏通过
    // `LocalCouiTextStyle` 交下来的原厂 `titleColor`。漏掉这一步，BasicText 会退回默认黑字：
    // 浅色下碰巧是对的，暗色下「日程」这种钉死小标题就一直是黑的。把颜色补回去。
    val providedStyle = LocalCouiTextStyle.current
    val titleStyle = if (fontSize == null) {
        providedStyle
    } else {
        rememberCouiSystemTextStyle(CouiTextKind.HomeTitle, size = fontSize.value).let { style ->
            if (providedStyle.color.isSpecified) style.copy(color = providedStyle.color) else style
        }
    }
    // 长标题（课程名等）先缩字号塞进一行，缩到六成还放不下才省略。
    // 宽度上限是顶栏给的固定值（展开、收起两端都放得下），折叠过程中不变，字号不会逐帧跳。
    val maxSize = titleStyle.fontSize
    val autoSize = if (maxSize.isSp) {
        TextAutoSize.StepBased(minFontSize = (maxSize.value * 0.6f).sp, maxFontSize = maxSize, stepSize = 1.sp)
    } else null
    val titleText: @Composable () -> Unit = {
        BasicText(
            text = title,
            style = titleStyle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            autoSize = autoSize,
        )
    }
    if (subtitle == null) {
        // 手势挂在这一层、并且铺满顶栏分给标题的那一条：划的落点和看得见的标题对得上，
        // 也不至于只剩一个字的宽度能划到（外层的测量只按标题区给约束，不会变宽）
        Box(Modifier.then(modifier).fillMaxWidth()) { titleText() }
        return
    }
    Column(Modifier.then(modifier)) {
        titleText()
        // 副标题不跟着标题一起缩小（那样收起后是一行看不清的小字）：折叠前半程淡掉，高度同步收起
        Box(
            Modifier.layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                val f = collapsedFraction().coerceIn(0f, 1f)
                layout(placeable.width, (placeable.height * (1f - f)).roundToInt()) {
                    placeable.placeWithLayer(0, 0) { alpha = (1f - 2f * f).coerceAtLeast(0f) }
                }
            },
        ) {
            Text(
                text = subtitle,
                kind = CouiTextKind.ItemSummary,
                color = subtitleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Start,
            )
        }
    }
}
