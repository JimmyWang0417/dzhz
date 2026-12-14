package com.xjtu.toolbox.nav

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.draw
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.overlay.ElementAnchor
import com.xjtu.toolbox.ui.overlay.ElementAppearance
import com.xjtu.toolbox.ui.overlay.ElementCover
import com.xjtu.toolbox.ui.overlay.ElementTransform
import com.xjtu.toolbox.ui.overlay.PublishAppearance
import com.xjtu.toolbox.ui.overlay.rememberElementAnchor
import kotlin.math.roundToInt

/*
 * 「元素 → 整页」的起点，建在 [ElementAnchor] 上（和「元素 → 同窗口浮层」同一个锚点模型）。
 *
 * 放大转场（[ExpandOrigins]）是这个元素的接手方，它要的东西全从锚点拿：
 * - 位置：锚点的坐标。打开时记一次（圆钮就用这一次），返回时卡片每帧现读，首页滚走了也落在它现在的位置；
 * - 外观：元素交的 [ZoomFace]（自绘卡面）挂在 [ElementAnchor.appearance]；没交就画元素自己每帧录下的真实画面；
 * - 藏：点开时往锚点登记一份 [ElementCover]，藏不藏只看它，和叠加层「画不画」读同一份转场状态，一次硬切；
 *   同窗口覆盖层（首页扫一扫）用 `CoverWhile` 借走同一个锚点，元素这边的画法完全一样；
 * - 交还：返回飞到原位附近时，叠加层的替身淡掉、元素本人接着飞完最后一段（[ElementAnchor.followTransform]），
 *   角标之类的附件跟着渐显（[ElementAnchor.presence]）。
 *
 * 和只交外观的玻璃圆钮不同的一点：被藏着时元素不是「不画」，而是把此刻的真实画面录进图层，叠加层画的就是这一份
 * （同 Compose 共享元素 renderInSharedTransitionScopeOverlay 的做法），落地换回原位那一帧像素不变。
 *
 * 调用方只需要两行：
 * ```
 * val zoom = rememberZoomOrigin(12.dp)              // 形状 / 圆角从这里读，不必传 px
 * Modifier.then(zoom.modifier)                       // 挂在要长成页面的那一块上
 * onClick = { zoom.open(route) { navigate() } }      // 登记起点 + 跳转（可选交给一镜到底）
 * ```
 */

/** 放大转场认得的外观：一张能按任意尺寸画出来的卡面。元素没交的话，转场画元素自己每帧录下的真实画面。 */
@Immutable
class ZoomFace(val content: @Composable (Modifier) -> Unit) : ElementAppearance

/** 点开那一刻元素被按下去的样子：横、纵内缩的比例与压暗的透明度。打开从这个样子出发（见 [CardZoom]）。 */
@Immutable
data class ZoomPress(val shrinkX: Float = 0f, val shrinkY: Float = shrinkX, val dim: Float = 0f) {
    companion object {
        val None = ZoomPress()
    }
}

/** 一个元素的放大起点：点击时读的是**被点的这一个**，同一服务在首页出现两次也不会拿错。 */
@Stable
class ZoomOrigin internal constructor(
    /** 元素的锚点：同一个锚点也可以交给同窗口浮层（`CoverWhile`），见文件头。 */
    val anchor: ElementAnchor,
    private val layer: GraphicsLayer,
) {
    // 以下由 rememberZoomOrigin 每次组合时更新（同 rememberUpdatedState 的做法），点击时读
    internal var shape: Shape = RectangleShape
    internal var round = false
    internal var restFill: Color? = null
    internal var restShadow = true
    internal var zoomFallback = true
    internal var density: Density = Density(1f)
    internal var layoutDirection = LayoutDirection.Ltr
    internal var opener: ((AppRoute, SeamlessCardSource?) -> Unit)? = null

    internal var captureRequested by mutableStateOf(false)

    /** 这一次转场的叠加层画的是元素交的卡面（[ZoomFace]），不是录下的图层：原位就不必每帧重录，录了也没人画。 */
    internal var ownFace = false

    /**
     * 放大转场登记在锚点上的那一份「我正替它画着」：全部由进行中的转场现推，不单独存状态，
     * 转场一结束自然恢复，不会一直藏着。
     */
    internal val cover = ElementCover(
        active = {
            // 在绘制阶段读一次进度：转场每走一帧都让元素重画、重录。不读的话它所在那一页被盖着时没人
            // 触发它重画，图层里一直是点击那一刻的画面（还带着按压反馈），落地时和真元素对不上
            ExpandOrigins.contentTransition.value?.progress
            ExpandOrigins.isHidden(this)
        },
        follow = { ExpandOrigins.follow(this) },
        presence = { ExpandOrigins.presence(this) },
    )

    /** 挂在元素上的修饰符，等同 [Modifier.zoomOrigin]。 */
    val modifier: Modifier get() = Modifier.zoomOrigin(this)

    /** 这一块此刻的真实画面（被藏着期间每帧重录）：同窗口覆盖层画它。 */
    val content: @Composable (Modifier) -> Unit = { modifier ->
        Canvas(modifier) {
            val recorded = layer.size
            if (recorded.width > 0 && recorded.height > 0) {
                scale(size.width / recorded.width, size.height / recorded.height, Offset.Zero) { drawLayer(layer) }
            }
        }
    }

    /**
     * 点击瞬间读这一块在窗口里的矩形：KIT 的 Bitmap 源要它。只读已有的坐标记录，不额外挂监听；
     * 元素已脱离布局时返回 null，调用方回落普通 Compose 转场。
     */
    fun boundsInWindow(): Rect? = anchor.coordinates?.takeIf { it.isAttached }?.boundsInWindow()

    /**
     * 登记起点并打开 [routeId]（即 [AppRoute.id]）那一页：先登记 Compose 放大的起点（走一镜到底时会被清掉，
     * 回落时正好用上），再交给 [seamless]（ROM 支持金标联盟一镜到底时的入口，拿到这一块的窗口矩形）；
     * 没给或拿不到矩形时调 [fallback]（普通跳转）。元素已经脱离布局时不登记，退回普通转场。
     *
     * [face]：只这一次用的卡面（同一块面板上几条内容各自打开时，按点的那条画），盖过元素交的 [ZoomFace]。
     */
    fun open(
        routeId: String,
        press: ZoomPress = ZoomPress.None,
        seamless: ((SeamlessCardSource) -> Unit)? = null,
        face: (@Composable (Modifier) -> Unit)? = null,
        fallback: () -> Unit,
    ) {
        val bounds = boundsInWindow()
        if (zoomFallback) arm(routeId, press, face)
        if (seamless != null && bounds != null) seamless(SeamlessCardSource(bounds, cornerDp())) else fallback()
    }

    /** 同上，路由给的是 [AppRoute]。只做 Compose 放大，不问一镜到底。 */
    fun open(route: AppRoute, press: ZoomPress = ZoomPress.None, fallback: () -> Unit) {
        open(route.id, press, seamless = null, fallback = fallback)
    }

    /** 同上，并交给应用级一镜到底入口 [LocalSeamlessOpener]；这一端没有它时调 [fallback]。 */
    fun openSeamless(route: AppRoute, press: ZoomPress = ZoomPress.None, fallback: () -> Unit) {
        val opener = opener
        val seamless: ((SeamlessCardSource) -> Unit)? = opener?.let { o -> { source -> o(route, source) } }
        open(route.id, press, seamless, fallback = fallback)
    }

    /** 只登记起点：随后那一次跳转如果正好去 [routeId]，就从这一块放大出来。 */
    internal fun arm(routeId: String, press: ZoomPress, faceOverride: (@Composable (Modifier) -> Unit)? = null) {
        val c = anchor.coordinates?.takeIf { it.isAttached } ?: return
        val bounds = c.boundsInRoot()
        if (bounds.isEmpty) return
        val face = faceOverride?.let(::ZoomFace) ?: anchor.appearance as? ZoomFace
        ownFace = face != null
        // 点击那一帧先录一次，叠加层第一帧就有东西画；之后转场里每帧重录。平时直接绘制，不为每张首页卡常驻离屏渲染
        if (face == null) captureRequested = true
        // 放大转场接手这个元素（别的接手方用 CoverWhile 借走过的话，这里换回来）
        anchor.cover = cover
        ExpandOrigins.arm(
            routeId,
            ExpandOrigins.Origin(
                bounds, cornerPx(), face?.content ?: content, this,
                restFill = restFill, restShadow = restShadow,
                pressShrink = press.shrinkX, pressShrinkY = press.shrinkY, pressDim = press.dim,
                round = round,
            ),
        )
    }

    /** 元素的圆角（px）：从它的形状按此刻的尺寸现算。 */
    private fun cornerPx(): Float {
        val c = anchor.coordinates?.takeIf { it.isAttached } ?: return 0f
        return cornerRadiusOf(shape, Size(c.size.width.toFloat(), c.size.height.toFloat()), layoutDirection, density)
    }

    private fun cornerDp(): Dp = with(density) { cornerPx().toDp() }

    /** 这个元素此刻在根布局里的矩形，不按屏幕裁（滚出屏幕也照实给）；已脱离布局返回 null。 */
    internal fun liveBounds(): Rect? {
        val c = anchor.coordinates?.takeIf { it.isAttached } ?: return null
        val topLeft = c.localToRoot(Offset.Zero)
        val bottomRight = c.localToRoot(Offset(c.size.width.toFloat(), c.size.height.toFloat()))
        return Rect(topLeft, bottomRight).takeIf { it.width > 0f && it.height > 0f }
    }

    /** 元素本地尺寸（px）；已脱离布局时为 null。 */
    internal fun localSize(): Size? {
        val c = anchor.coordinates?.takeIf { it.isAttached } ?: return null
        return Size(c.size.width.toFloat(), c.size.height.toFloat()).takeIf { it.width > 0f && it.height > 0f }
    }

    /**
     * 元素的绘制：平时照常画；被接手时「挪进叠加层」——不在原位画，而是每一帧把此刻的真实画面录进图层；
     * 接手方交还、运动还没停时，元素自己画在接手方给的位置上（页面在滚、在缩都跟着）。
     */
    internal fun ContentDrawScope.drawOrigin() {
        if (captureRequested) {
            record(this)
            // 录完当帧要画一次，图层才算在用，后面还能再画
            drawLayer(layer)
            captureRequested = false
            return
        }
        val follow = anchor.followTransform
        when {
            follow != null -> drawDisplaced(follow)
            // 叠加层画的是自绘卡面：原位藏起来就行，不逐帧重录一份没人用的图层
            anchor.hidden -> if (!(ownFace && anchor.cover === cover)) record(this)
            else -> {
                val rebound = anchor.reboundTransform
                if (rebound == ElementTransform.Identity) drawContent() else drawDisplaced(rebound)
            }
        }
    }

    private fun ContentDrawScope.drawDisplaced(transform: ElementTransform) {
        withTransform({
            translate(transform.translation.x, transform.translation.y)
            scale(transform.scaleX, transform.scaleY, Offset(size.width / 2f, size.height / 2f))
        }) { this@drawDisplaced.drawContent() }
    }

    private fun record(draw: ContentDrawScope) {
        layer.record(
            density = draw,
            layoutDirection = draw.layoutDirection,
            size = IntSize(draw.size.width.roundToInt(), draw.size.height.roundToInt()),
        ) {
            // drawContent 画在 draw 自己的画布上，要临时换成录制画布，否则录到的是空的
            val recording = drawContext.canvas
            draw.draw(draw, draw.layoutDirection, recording, draw.size) { draw.drawContent() }
        }
    }
}

/**
 * @param shape 元素的形状：转场的起始圆角、一镜到底的圆角都从它按元素尺寸现算。
 * @param round 元素是一颗圆钮（走 [ButtonZoom] 的容器变形，不是卡片）。由登记的地方明说，不按尺寸猜。
 * @param restFill 圆钮自己的底色、[restShadow] 有无投影：按钮面板缩回按钮的最后一段渐变成它（见 [ButtonMorphCover]）。
 * @param face 自绘卡面（转场里画它，不录元素本身）；null = 画元素每帧的真实画面。
 * @param zoom false = 只给一镜到底用（报位置），ROM 不支持时不退回 Compose 放大，页面普通滑入。
 * @param anchor 元素已有的锚点（同一个元素还要变成同窗口浮层时传进来共用）。
 */
@Composable
fun rememberZoomOrigin(
    shape: Shape = RectangleShape,
    round: Boolean = false,
    restFill: Color? = null,
    restShadow: Boolean = true,
    zoom: Boolean = true,
    anchor: ElementAnchor = rememberElementAnchor(),
    face: (@Composable (Modifier) -> Unit)? = null,
): ZoomOrigin {
    val layer = rememberGraphicsLayer()
    val origin = remember(anchor, layer) { ZoomOrigin(anchor, layer) }
    origin.shape = shape
    origin.round = round
    origin.restFill = restFill
    origin.restShadow = restShadow
    origin.zoomFallback = zoom
    origin.density = LocalDensity.current
    origin.layoutDirection = LocalLayoutDirection.current
    origin.opener = LocalSeamlessOpener.current
    // 自绘卡面作为元素的外观交给锚点：放大转场认 ZoomFace，和浮层认玻璃外观是同一条路
    val currentFace = rememberUpdatedState(face)
    if (face != null) {
        val published = remember(anchor) { ZoomFace { m -> currentFace.value?.invoke(m) } }
        anchor.PublishAppearance(published)
    }
    return origin
}

/** 圆角矩形元素的简写：[corner] 即元素的圆角。 */
@Composable
fun rememberZoomOrigin(
    corner: Dp,
    round: Boolean = false,
    restFill: Color? = null,
    restShadow: Boolean = true,
    zoom: Boolean = true,
    face: (@Composable (Modifier) -> Unit)? = null,
): ZoomOrigin {
    val shape = remember(corner) { if (corner == 0.dp) RectangleShape else RoundedCornerShape(corner) }
    return rememberZoomOrigin(shape, round, restFill, restShadow, zoom, face = face)
}

/**
 * 挂在要长成页面的那一块上：报告位置（锚点）；放大转场接手时按锚点的状态藏起来 / 录画面 / 跟飞。
 * 只给一镜到底用的起点（`zoom = false`）只报位置。
 */
fun Modifier.zoomOrigin(origin: ZoomOrigin): Modifier {
    val anchor = origin.anchor
    // 只在换了坐标对象时写：同一节点的坐标对象不变，首页滚动时不必每帧写一次状态
    val located = onGloballyPositioned { if (anchor.coordinates !== it) anchor.coordinates = it }
    return if (!origin.zoomFallback) located else located.drawWithContent { with(origin) { drawOrigin() } }
}

/** [shape] 在 [size] 上的圆角半径（px，取左上角）：矩形与不规则形状按 0。 */
internal fun cornerRadiusOf(shape: Shape, size: Size, layoutDirection: LayoutDirection, density: Density): Float {
    if (size.width <= 0f || size.height <= 0f) return 0f
    return when (val outline = shape.createOutline(size, layoutDirection, density)) {
        is Outline.Rounded -> outline.roundRect.topLeftCornerRadius.x
        else -> 0f
    }
}

/**
 * 「先平移 [shift]、再绕左上角缩放」换成 [ElementTransform] 的「平移 + 绕中心缩放」：两者把元素上每一点画到同一处。
 * 返回落位的跟飞算的是前者（窗口左上角对齐），元素画的时候用后者（和回弹同一种形变）。
 */
internal fun pivotAtCenter(shift: Offset, scaleX: Float, scaleY: Float, size: Size): ElementTransform =
    ElementTransform(
        translation = Offset(shift.x + (scaleX - 1f) * size.width / 2f, shift.y + (scaleY - 1f) * size.height / 2f),
        scaleX = scaleX,
        scaleY = scaleY,
    )
