package com.xjtu.toolbox.ui.overlay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.toSize

/*
 * 「元素变成别的东西」的通用锚点（参考 MIUIX GlassPopupAnchor）。
 *
 * 一个元素（顶栏圆钮、小岱球、课格、首页卡片……）要变成浮层 / 整页时，接手的一方需要它的三样东西：
 * 1. 位置：元素外框和可见表面的窗口矩形（[ElementAnchor.boundsInWindow] / [ElementAnchor.surfaceBoundsInWindow]）；
 * 2. 外观：元素把自己的材质、采样源、阴影、形状、内容、此刻的跟手形变交出来（[ElementAppearance]），
 *    接手方在元素那一端照着画，画出来和元素是同一张图；
 * 3. 藏起来：接手方替元素画着的这段时间元素自己不画（[ElementAnchor.CoverWhile]）。
 *    元素有一截压在玻璃顶栏 / 底栏下面时，接手方可以只接手露在外面的那一块（CoverWhile 带 region 的那一版），
 *    压着的那截仍由元素自己画、顶栏照常把它糊开。
 *
 * 藏与显只切一次、不淡：接手方「是否在画」和元素「是否藏着」读的是同一份状态，
 * 两边又在同一个窗口里（见 :shared:designsystem 的 `OverlayHost`），同一帧里一个出现一个消失，不会有两份叠着或一份都没有的帧。
 * 收起后如果接手方还带着速度，可以把剩下的回弹交给元素自己演完（[ElementAnchor.rebound]）。
 *
 * 同一个锚点既能驱动「元素 → 同窗口浮层」（顶栏圆钮变菜单、扫一扫覆盖层），也能驱动「元素 → 整页」
 * （首页格子放大成功能页，见 `com.xjtu.toolbox.nav.ZoomOrigin`）。两种接手方用的是同一套东西：
 * - 位置：都读这里的坐标；
 * - 外观：浮层认 `GlassAnchorSurface` 之类，整页放大认 `ZoomFace`（卡面），都挂在 [ElementAnchor.appearance]；
 * - 藏：都是登记一份 [ElementCover]，「藏」只读它的 active，一次硬切；
 * - 交还：接手方收回时元素还没到原位的那一段，有两种接法，元素画的时候取同一个偏移：
 *   接手方自己的运动还在跑、由它逐帧给出元素该在哪（[ElementAnchor.followTransform]，整页放大的返回落位用它），
 *   或者接手方已经停了、把剩下的冲劲交给元素自己弹回去（[ElementAnchor.rebound]）。
 * 角标这类跟着元素一起藏、一起回来的附件读 [ElementAnchor.presence]（见 [anchorCompanion]）。
 *
 * 文件放在 :shared:navigation（包名仍是 ui.overlay，老的 import 不用改）：设计系统依赖导航、反过来不行，
 * 而整页放大的转场在导航里，两种接手方都得看得见这个锚点。
 */

/**
 * 元素交出来的外观（材质 / 采样源 / 阴影 / 形状 / 内容）。具体类型由平台和组件决定，
 * 例如 Android 顶栏玻璃圆钮交出的是 `com.xjtu.toolbox.ui.glass.overlay.GlassAnchorSurface`。
 * 接手方按自己认得的类型取用，不认得就退回自己的画法。
 */
interface ElementAppearance

/**
 * 元素此刻相对自己原位的形变（跟手、按压、回弹、交还时的跟飞）。
 * 平移是元素本地像素（祖先没被缩放时就是窗口像素），缩放绕元素中心。
 */
@Immutable
data class ElementTransform(
    val translation: Offset = Offset.Zero,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
) {
    companion object {
        val Identity = ElementTransform()
    }
}

/**
 * 接手方登记的「我正替它画着」。三个读数都在绘制 / 图层阶段读，接手方用自己的动画状态现算：
 * - [active]：此刻元素该不该藏（为真时接手方在画它）；
 * - [follow]：接手方没在替它画、但运动还没停，元素自己画在偏离原位的这个形变上；null = 就在原位；
 * - [presence]：跟着元素一起藏的附件（角标）显示几成；null = 藏着为 0、没藏为 1。
 */
internal class ElementCover(
    val active: () -> Boolean,
    val follow: () -> ElementTransform? = { null },
    val presence: (() -> Float)? = null,
    /**
     * 只接手元素的一块（窗口坐标）：[active] 为真时元素只藏这一块，块外照常画。
     * null（或返回 null）= 整块藏起来。见 [ElementAnchor.CoverWhile] 带 region 的那一版。
     */
    val region: (() -> Rect?)? = null,
)

@Stable
class ElementAnchor {
    internal var coordinates: LayoutCoordinates? by mutableStateOf(null, neverEqualPolicy())
    internal var surfaceCoordinates: LayoutCoordinates? by mutableStateOf(null, neverEqualPolicy())

    /** 元素交出来的外观；元素没有可复刻的表面（实色兜底按钮之类）时为 null。 */
    var appearance: ElementAppearance? by mutableStateOf(null)
        internal set

    internal var cover: ElementCover? by mutableStateOf(null)

    /** 元素外框（含触控留白）的窗口矩形。按位置加尺寸算，不被父级裁剪截短。 */
    val boundsInWindow: Rect? get() = coordinates.windowRect()

    /** 元素可见表面（发布外观的那个节点）的窗口矩形；元素没报告时为 null，调用方退回 [boundsInWindow]。 */
    val surfaceBoundsInWindow: Rect? get() = surfaceCoordinates.windowRect()

    /** 此刻是否藏着（整块或其中一块）。在绘制 / 图层阶段读，和接手方读的是同一份状态。 */
    val hidden: Boolean get() = cover?.active?.invoke() == true

    /**
     * 此刻只藏着的那一块（窗口坐标）；没藏、或整块藏着时为 null。
     * 接手方只接手元素露在外面的那一截时用（例如压在玻璃顶栏、底栏下面的那一截仍由元素自己画，顶栏照常把它糊开）。
     */
    val hiddenRegionInWindow: Rect?
        get() {
            val c = cover ?: return null
            if (!c.active()) return null
            return c.region?.invoke()
        }

    /**
     * 接手方交还了、但它的运动还没停：元素此刻该画在偏离原位的哪儿（由接手方逐帧给）。null = 原位。
     * 和 [reboundTransform] 是同一件事的两种接法，元素画的时候先取这个，没有再取回弹。
     */
    val followTransform: ElementTransform? get() = cover?.follow?.invoke()

    /** 跟着元素一起藏的附件（角标气泡）此刻显示几成：藏着时 0，交还途中由接手方给出渐显。 */
    val presence: Float
        get() {
            val c = cover ?: return 1f
            return c.presence?.invoke() ?: if (c.active()) 0f else 1f
        }

    private val reboundProgress = Animatable(0f)
    private var reboundFrom by mutableStateOf(ElementTransform.Identity)

    /** 收起回弹接力里元素此刻的形变；没有回弹时是 [ElementTransform.Identity]。 */
    val reboundTransform: ElementTransform
        get() {
            val p = reboundProgress.value
            if (p == 0f) return ElementTransform.Identity
            val from = reboundFrom
            return ElementTransform(
                translation = from.translation * p,
                scaleX = 1f + (from.scaleX - 1f) * p,
                scaleY = 1f + (from.scaleY - 1f) * p,
            )
        }

    /**
     * 回弹接力：接手方收回到元素上、交还元素的那一帧，如果还带着冲劲（越过了原位或仍有速度），
     * 把此刻相对原位的形变 [from] 交给元素，由元素自己弹回原位。[velocity] 是进度（1 → 0）每秒的变化量。
     * 在接手方的协程里调用；元素再次被接手时用 [cancelRebound] 打断。
     */
    suspend fun rebound(
        from: ElementTransform,
        velocity: Float = 0f,
        spec: AnimationSpec<Float> = spring(dampingRatio = 1f, stiffness = 500f, visibilityThreshold = 0.001f),
    ) {
        reboundFrom = from
        reboundProgress.snapTo(1f)
        reboundProgress.animateTo(0f, spec, initialVelocity = velocity)
    }

    suspend fun cancelRebound() {
        reboundProgress.snapTo(0f)
    }
}

private fun LayoutCoordinates?.windowRect(): Rect? {
    val layout = this?.takeIf { it.isAttached } ?: return null
    val origin = layout.positionInWindow()
    if (!origin.isFinite || layout.size.width <= 0 || layout.size.height <= 0) return null
    return Rect(origin, layout.size.toSize())
}

/** 发布外观的组件从这里找到要把外观交给谁；不在任何锚点下时为 null，组件照常画、什么都不交。 */
val LocalElementAnchor = staticCompositionLocalOf<ElementAnchor?> { null }

@Composable
fun rememberElementAnchor(): ElementAnchor = remember { ElementAnchor() }

/**
 * 挂在元素最外层：报告元素外框的位置；被接手时整块不画（透明度 0），交还时立刻回到 1。
 *
 * 只有 0 和 1 两个值：玻璃按钮半透明时投影不画、到 1 才整片冒出来，所以不能用淡入淡出交接。
 * 接手方只接手一块时（[ElementAnchor.hiddenRegionInWindow]）透明度不变，只把那一块裁掉不画，块外照常画。
 */
fun Modifier.elementAnchor(anchor: ElementAnchor): Modifier =
    onGloballyPositioned { anchor.coordinates = it }
        .graphicsLayer {
            val hidden = anchor.hidden
            alpha = if (hidden && anchor.hiddenRegionInWindow == null) 0f else 1f
            if (!hidden) {
                val handBack = anchor.followTransform ?: anchor.reboundTransform
                translationX = handBack.translation.x
                translationY = handBack.translation.y
                scaleX = handBack.scaleX
                scaleY = handBack.scaleY
            }
        }
        .drawWithContent {
            // 没被接手（绝大多数帧）时只读 cover，不读位置：滚动时不因为位置变了把每个元素都重画一遍
            val region = anchor.hiddenRegionInWindow
            val layout = if (region == null) null else anchor.coordinates?.takeIf { it.isAttached }
            if (region == null || layout == null) {
                drawContent()
                return@drawWithContent
            }
            // 窗口坐标换回元素自己的坐标（祖先的平移 / 缩放都算上），这一块不画
            val local = Rect(layout.windowToLocal(region.topLeft), layout.windowToLocal(region.bottomRight))
            clipRect(local.left, local.top, local.right, local.bottom, ClipOp.Difference) {
                this@drawWithContent.drawContent()
            }
        }

/** 跟着元素一起藏、一起回来的附件（角标气泡）：透明度跟 [ElementAnchor.presence] 走，不在交还那一帧突然冒出来。 */
fun Modifier.anchorCompanion(anchor: ElementAnchor): Modifier = graphicsLayer { alpha = anchor.presence }

/** 挂在元素可见表面的节点上（发布外观的组件内部用），报告表面的窗口位置。[anchor] 为 null 时什么都不做。 */
fun Modifier.elementAnchorSurface(anchor: ElementAnchor?): Modifier =
    if (anchor == null) this else onGloballyPositioned { anchor.surfaceCoordinates = it }

/** 组件把自己的外观交给 [ElementAnchor]；离开组合或外观换了时自动撤回旧的。 */
@Composable
fun ElementAnchor.PublishAppearance(appearance: ElementAppearance) {
    val anchor = this
    DisposableEffect(anchor, appearance) {
        anchor.appearance = appearance
        onDispose { if (anchor.appearance === appearance) anchor.appearance = null }
    }
}

/**
 * 接手方调用：[active] 为真的这段时间元素藏起来。
 *
 * [active] 必须和接手方「是否在画元素那一端」读同一份状态（例如变形动画的 `coversElement`），
 * 这样藏与画在同一帧切换。接手方离开组合时自动放回元素（页面被切走时不留一块藏着的空位）。
 */
@Composable
fun ElementAnchor.CoverWhile(active: () -> Boolean) {
    CoverWhile(active, region = null)
}

/**
 * 同 [CoverWhile]，但接手方可以只接手元素的一块：[region] 给出此刻要藏的那一块（窗口坐标），
 * 元素只把这一块裁掉不画，块外照常画（例如压在玻璃顶栏 / 底栏下面的那一截，顶栏照常把它糊开）。
 * [region] 为 null 或返回 null 时整块藏起来，和不带 region 的那一版一样。
 *
 * [region] 在绘制阶段读，必须和接手方此刻画在哪一块读同一份状态（例如接手方自己的裁剪框），
 * 这样每个像素在任一帧要么元素画、要么接手方画，不会两份都画或都不画。
 */
@Composable
fun ElementAnchor.CoverWhile(active: () -> Boolean, region: (() -> Rect?)?) {
    val anchor = this
    val current = rememberUpdatedState(active)
    val currentRegion = rememberUpdatedState(region)
    val cover = remember(anchor) {
        ElementCover(active = { current.value() }, region = { currentRegion.value?.invoke() })
    }
    DisposableEffect(anchor, cover) {
        anchor.cover = cover
        onDispose { if (anchor.cover === cover) anchor.cover = null }
    }
}
