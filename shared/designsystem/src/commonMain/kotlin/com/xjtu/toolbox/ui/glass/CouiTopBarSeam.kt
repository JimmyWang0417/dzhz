package com.xjtu.toolbox.ui.glass

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.unit.dp

/**
 * 页面级 COUI 采样源：一页正文（背景 + 滚动内容）录成的一层，供 COUI 顶栏的渐变模糊与按钮材质采样。
 *
 * 对应 COUI-Kit 的 `CouiBackdrop`，包一层接口，页面不直接碰 COUI 的类型。
 * 设备画不出玻璃时没有采样源（null），顶栏退回不模糊的实底。
 */
interface CouiPageBackdrop {
    /** Wrap this page layer as the shell source. Pages used only for headers need no bar. */
    fun createBarBackdrop(): CouiGlassBarBackdrop? = null

    /** 把采样层挂到页面正文节点上。同一子树只能挂一次。 */
    fun recordInto(modifier: Modifier): Modifier

    /** 静态内容源（如全局壁纸）开启 0.5x 离屏共享快照，避免每个子页重复重放。 */
    fun setStaticSnapshot(enabled: Boolean) {}

    /**
     * 采样前先铺的底色，只进采样、不上屏。页面底色画在采样层外面、正文自己又不透底时
     * （如底栏的「我的」页），不补的话顶栏模糊和圆钮采到的是透明像素，按钮发灰、模糊散不开（#980）。
     */
    fun setBase(color: Color) {}
}

/** 页面顶栏读取本页采样源用；由页面内容层（[glassSource] / 首页背景层）提供。 */
val LocalCouiPageBackdrop = staticCompositionLocalOf<CouiPageBackdrop?> { null }

/**
 * 容器顶边被容器自己的控件占住的高度（半屏面板顶上的把手）。
 *
 * 屏幕顶边让给状态栏，靠系统 WindowInsets；面板这类不贴屏顶的容器把状态栏那份消费掉，
 * 自己顶上那一截通过它给出。页面顶栏的内容让开它，材质照样铺到容器顶边——和整页时顶栏铺到
 * 状态栏下面是同一回事：容器里只有一层材质，把手浮在材质上，没有接缝（#982）。
 * 没有顶栏的页面自己在正文外面让出这一截（不放进滚动内容，正文不从把手底下滚过）。
 */
val LocalContainerTopInset = staticCompositionLocalOf { 0.dp }

/**
 * COUI 自己的折叠顶栏滚动行为。
 *
 * 里面是 COUI-Kit 的 `CouiTopAppBarScrollBehavior`（持有 `CouiCollapsingAppBarState`：
 * 正负滚动增量、临界阻尼弹簧、松手吸附、`contentPadding` 修正全在原厂代码里），
 * 本接口只把 `nestedScrollConnection` 交给页面接 `Modifier.nestedScroll`。
 */
interface CouiTopBarScrollBehavior {
    /** 挂到滚动容器祖先上的连接；行为语义见 COUI `CouiCollapsingAppBarState`。 */
    val nestedScrollConnection: NestedScrollConnection

    /**
     * 正文是不是滚到顶栏下面了（按钮据此从纯图标切成玻璃钮，折叠状态据此摆正）。一般由连接自己从滚动事件里判断；
     * 不经过嵌套滚动的程序化滚动（聊天自动滚到底等）由页面用这里补报。
     */
    fun reportScrolled(scrolled: Boolean) {}

    /**
     * 同 [reportScrolled]，报的是正文滚过的像素：顶栏背景按它跟手淡入，钻进去多少雾就多浓。
     * 报负数 = 这块正文根本到不了顶栏下面（上面隔着钉住的横幅、自己又裁在视口里），怎么滚、怎么回弹都不起雾。
     */
    fun reportScrollOffset(px: Float) {}

    /**
     * [pulled] 为真时不折叠：下拉刷新已经拉出来了，这时上滑该先把下拉收回去，轮不到顶栏收起。
     * 传 null 撤掉；[owner] 区分同一顶栏下的几块下拉刷新。
     */
    fun holdCollapse(owner: Any, pulled: (() -> Boolean)?) {}

    /** 有页面开始 / 停止往这里报真实位置；挂着上报时连接不再自己估滚动量，撤掉时位置归零。 */
    fun reporterAttached(attached: Boolean) {}

    /** 此刻看得见的那块正文，鼠标停在顶栏上滚滚轮时滚它；没有就是 null。 */
    var wheelTarget: androidx.compose.foundation.gestures.ScrollableState?
        get() = null
        set(_) {}
}

/**
 * 外层容器交给里面玻璃件（COUI 圆钮、浮层、小岱球）的整体变换：缩放与透明度，绘制阶段读（#992）。
 *
 * **规矩：玻璃件的祖先上，比它投影范围小的容器不做透明度、缩放、模糊、裁切；要做就经这里交给玻璃件。**
 * COUI 玻璃件的投影画在自身边界外 20–30dp，内部还是几层分开合成的（投影、按外扩矩形裁出的
 * `Src` 材质贴片、焦散），外层做整体效果只有两种结局，都不对：
 * - 整层离屏（透明度 < 1 的默认合成、`RenderEffect`、混合模式、`clip`）：离屏图只有容器那么大，
 *   投影被裁成矩形——进出首页编辑态时右上角圆钮、悬浮小岱球贴边都栽过；
 * - `ModulateAlpha` 逐层乘透明度：不裁了，但投影和贴片分别变淡再叠，贴片边界露出矩形断层（#983）。
 * 缩放还多一个毛病：采样位置要等位置回调才更新，比屏幕晚一帧，差值在光晕范围里露出来。
 *
 * 交给这里以后，渲染器把缩放和透明度乘进每个主体，投影、材质、焦散、内容在着色器里按同一份
 * 透明度画，不经离屏图；采样位置与形变同一帧算。没有渲染器的兜底件（经典风格、没有显卡加速）
 * 没有画在边界外的投影，用 [glassHostLayer] 整体套图层即可。
 * 整页大小的离屏（导航转场让底下整页变淡）不受这条限制：投影本来就在屏幕内，裁不到。
 */
@Stable
class GlassHostTransform internal constructor(
    /** 整体缩放，1 = 原大；以各主体自己的中心为轴。 */
    val scale: () -> Float,
    /** 整体不透明度，0..1。 */
    val alpha: () -> Float,
)

/** 当前作用域的宿主变换；null = 外层没有要求。嵌套的 [ProvideGlassHostTransform] 逐层相乘。 */
val LocalGlassHostTransform = androidx.compose.runtime.compositionLocalOf<GlassHostTransform?> { null }

/**
 * 让 [content] 里的玻璃件整体缩放、变淡，代替在外面套 `graphicsLayer` / `fadeIn` / `Modifier.alpha`。
 * 和外层已有的宿主变换相乘；两个值都在绘制阶段读，动画每帧变化不触发重组。
 */
@Composable
fun ProvideGlassHostTransform(
    scale: () -> Float = { 1f },
    alpha: () -> Float = { 1f },
    content: @Composable () -> Unit,
) {
    val outer = LocalGlassHostTransform.current
    val currentScale by rememberUpdatedState(scale)
    val currentAlpha by rememberUpdatedState(alpha)
    val transform = remember(outer) {
        GlassHostTransform(
            scale = { (outer?.scale?.invoke() ?: 1f) * currentScale() },
            alpha = { (outer?.alpha?.invoke() ?: 1f) * currentAlpha().coerceIn(0f, 1f) },
        )
    }
    CompositionLocalProvider(LocalGlassHostTransform provides transform, content = content)
}

/**
 * 没有 COUI 渲染器的兜底件照宿主变换整体缩放、变淡。只给兜底件用：它们没有画在边界外的投影，
 * 套图层透明度裁不到什么；COUI 玻璃件不要用它，宿主变换由渲染器读。
 */
fun Modifier.glassHostLayer(transform: GlassHostTransform?): Modifier =
    if (transform == null) this
    else graphicsLayer {
        val k = transform.scale()
        scaleX = k
        scaleY = k
        alpha = transform.alpha()
    }
