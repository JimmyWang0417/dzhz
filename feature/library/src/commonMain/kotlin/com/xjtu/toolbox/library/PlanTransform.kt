package com.xjtu.toolbox.library

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.DrawTransform
import androidx.compose.ui.unit.IntSize
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 平面图的缩放与平移：屏幕 = 视图坐标 × [scale] + offset。整层图和区域座位图共用这一份。
 *
 * 视图坐标 = 图像像素按 [quarterTurns] 转过 90° 后的坐标（不转时两者相同）：重绘的长图在竖屏上转成纵向。
 * 对外的 [toImage] / [toScreen] / [focusOn] 一律收发图像坐标，[offsetX] / [offsetY] / [scale] 是视图空间的。
 *
 * 进来时和双击复位时框住 [reset] 给的那块（home）；最多能缩到整张图放下或 home 放下（取小的），
 * 最多放大到 home 的 8 倍。平移范围是「整张图 ∪ home」（`clipToHome` 时只有 home），所以区域框超出图片时也拖得到。
 *
 * **可见区**：底部浮层（图例、选座条）盖住的那一截由 [updateInsets] 告知。地图照样画满整个视口（浮层下面也有图），
 * 但取景、居中、拖动边界和聚焦都按可见区算：图的下边缘最多拖到浮层上沿，最底下一排座位永远拖得出来。
 *
 * **连贯旋转**：转 90°（[quarterTurns] 变了）时不是一下跳过去，而是以视野中心为轴、角度 / 缩放 / 中心一起
 * 连续过渡（[spin]），每一帧都按那一刻的角度真画：[applyTo]、[toScreen]、[toImage] 在过渡中走任意角度的那套映射，
 * 所以墙、桌、座位跟着转，屏幕空间的座位号和图标跟着走、字保持正立。过渡由页面的动画驱动（[spinProgress]），
 * 中途一碰屏幕就 [settleSpin] 落到终态。
 *
 * 视口尺寸变化（横竖屏切换、折叠/展开侧边栏、桌面改窗口大小）走 [updateViewport]：
 * - 之前处于默认全览态（未放大）：重新框住 home 铺满新视口；
 * - 之前已放大查看局部：保持视口中心对准的图像像素与物理缩放比例不变，多出的空间自然向四周展开。
 */
@Stable
internal class PlanTransform {
    var viewport by mutableStateOf(IntSize.Zero)
        private set
    var scale by mutableFloatStateOf(1f)
    var offsetX by mutableFloatStateOf(0f)
    var offsetY by mutableFloatStateOf(0f)
    internal var homeScale = 1f
        private set
    internal var minScale = 1f
        private set
    /** 视口顶上 / 底下被浮层盖住的像素（见 [updateInsets]）。 */
    private var insetTop = 0
    private var insetBottom = 0
    /** 可见区上下再各让出的一截留白：拖到底时最后一排和浮层之间隔着它，不贴边。 */
    private var gap = 0
    /** 可见区的上下沿（视口像素）。 */
    private val safeTop: Float get() = (insetTop + gap).coerceAtMost(viewport.height / 2).toFloat()
    private val safeBottom: Float get() = (viewport.height - insetBottom - gap).toFloat().coerceAtLeast(safeTop + viewport.height / 4f)
    private val safeHeight: Float get() = safeBottom - safeTop
    private val safeCenterY: Float get() = (safeTop + safeBottom) / 2f
    /** 0 不转；1 顺时针 90°；2 转 180°；-1 逆时针 90°。 */
    var quarterTurns by mutableStateOf(0)
        private set

    // 是 state：绘制里 ready 为假就提前返回、读不到 scale/offset，得靠它在 reset / resize 后触发重绘
    private var home by mutableStateOf(Rect.Zero)
    private var homeImage = Rect.Zero
    private var extent = Rect.Zero
    private var clipToHome = false
    private var imageW = 0
    private var imageH = 0
    private var initialized = false
    private var boundKey: Any? = null

    /**
     * 一次 90° 转动的过渡：角度（度，视图相对图像的总转角）、缩放、视野中心（图像坐标）从起点连续变到终点。
     * 终点就是离散态（[quarterTurns] / [scale] / offset）此刻的样子，过渡结束后直接交还给离散态。
     */
    class Spin internal constructor(
        val fromAngle: Float, val toAngle: Float,
        val fromScale: Float, val toScale: Float,
        val fromCenter: Offset, val toCenter: Offset,
    )

    /** 正在进行的转动；null = 没在转。 */
    var spin by mutableStateOf<Spin?>(null)
        private set

    /** 转动进度 0..1，由页面的动画写。 */
    var spinProgress by mutableFloatStateOf(0f)

    /** 转动中一碰屏幕、或视野要另作他用时：直接落到终态。 */
    fun settleSpin() {
        spin = null
        if (free != null) endFreeRotation().also { spin = null }
    }

    /** 过渡结束：只结束自己那一次（期间又起了新的转动就不动它）。 */
    fun endSpin(which: Spin) {
        if (spin === which) spin = null
    }

    /**
     * 双指自由旋转中的视野：屏幕 = [t] + [s]·R([angle])·图像坐标（角度任意）。松手由 [endFreeRotation] 吸到 90° 的整数倍。
     */
    class Free internal constructor(val angle: Float, val s: Float, val t: Offset)

    var free by mutableStateOf<Free?>(null)
        private set

    val rotating: Boolean get() = free != null

    /** 此刻画面的总转角（度）：自由旋转 / 过渡中是连续值，否则是 90° × [quarterTurns]。 */
    val angleNow: Float
        get() = free?.angle ?: spin?.let { it.fromAngle + (it.toAngle - it.fromAngle) * spinProgress } ?: (90f * quarterTurns)

    /** 从此刻的样子进入自由旋转（转动过渡中也接得上）。 */
    fun beginFreeRotation() {
        if (!ready || free != null) return
        animationToken++
        val f = Free(angleNow, scaleNow, toScreen(Offset.Zero))
        spin = null
        free = f
    }

    /** 双指一帧：绕质心 [c] 缩放 [zoom]、转 [rotation] 度、平移 [pan]。缩放夹在能缩到的范围里。 */
    fun freeGesture(c: Offset, zoom: Float, rotation: Float, pan: Offset) {
        val f = free ?: return
        val s2 = (f.s * zoom).coerceIn(minScale, maxScale)
        val z = s2 / f.s
        val a = rotation * PI.toFloat() / 180f
        val d = f.t - c
        val rotated = Offset(d.x * cos(a) - d.y * sin(a), d.x * sin(a) + d.y * cos(a)) * z
        free = Free(f.angle + rotation, s2, c + pan + rotated)
    }

    /**
     * 松手：吸到最近的 90° 整数倍，从此刻的样子连贯转过去（缩放和视野中心保持）。返回吸到的 [quarterTurns]。
     */
    fun endFreeRotation(): Int {
        val f = free ?: return quarterTurns
        val pivotImage = freeToImage(f, pivot)
        var k = kotlin.math.round(f.angle / 90f).toInt() % 4
        if (k < 0) k += 4
        val turns = if (k == 3) -1 else k
        free = null
        quarterTurns = turns
        rebuildGeometry()
        if (initialized) {
            fitScales()
            scale = f.s.coerceIn(minScale, maxScale)
            val v = toView(pivotImage)
            offsetX = viewport.width / 2f - v.x * scale
            offsetY = safeCenterY - v.y * scale
            clamp()
            var to = 90f * turns
            while (to - f.angle > 180f) to -= 360f
            while (to - f.angle < -180f) to += 360f
            spinProgress = 0f
            spin = Spin(f.angle, to, f.s, scale, pivotImage, viewCenterInImage)
        }
        return turns
    }

    private fun freeToImage(f: Free, p: Offset): Offset {
        val a = f.angle * PI.toFloat() / 180f
        val d = (p - f.t) / f.s
        return Offset(d.x * cos(a) + d.y * sin(a), -d.x * sin(a) + d.y * cos(a))
    }

    /** 此刻真画用的缩放（转动中是过渡值）：线宽、细节分档都按它。 */
    val scaleNow: Float get() = free?.s ?: spin?.let { it.fromScale + (it.toScale - it.fromScale) * spinProgress } ?: scale

    private fun spinAngleRad(sp: Spin) = (sp.fromAngle + (sp.toAngle - sp.fromAngle) * spinProgress) * PI.toFloat() / 180f
    private fun spinCenter(sp: Spin) = sp.fromCenter + (sp.toCenter - sp.fromCenter) * spinProgress
    private val pivot get() = Offset(viewport.width / 2f, safeCenterY)

    /** 每次视口变化 +1：动画帧据此判断自己是不是已经过期。 */
    private var animationToken = 0

    val zoomedIn: Boolean get() = ready && scale > homeScale * 1.02f
    val maxScale: Float get() = homeScale * 8f
    val atMaxZoom: Boolean get() = scale >= maxScale * 0.98f
    val ready: Boolean get() = viewport.width > 0 && viewport.height > 0 && home.width > 0f && initialized

    /** 当前视口正中心对应的图像原始像素坐标。 */
    val viewCenterInImage: Offset
        get() = if (!ready) homeImage.center else toImage(Offset(viewport.width / 2f, safeCenterY))

    /**
     * 绑定一张平面图：同一张图重复调用不重置视野；只换朝向时保留已放大的视野；换区域（[key] 变化）重置为默认全览。
     */
    fun bind(key: Any, imageW: Int, imageH: Int, home: Rect, quarterTurns: Int = 0, clipToHome: Boolean = false) {
        // 用内容相等而不是引用相等：绑定键是区域码（String），同一区域同一张图重复绑定要保留视野
        val sameMap = boundKey == key && initialized && this.imageW == imageW && this.imageH == imageH &&
            homeImage == home && this.clipToHome == clipToHome
        if (sameMap && this.quarterTurns == quarterTurns) return
        // 只换朝向：从此刻的样子连贯转过去（起点记下来，终点按下面算好的离散态）
        val from = if (sameMap && ready) Triple(angleNow, scaleNow, viewCenterInImage) else null
        free = null
        settleSpin()
        // 转 90° 不改变像素到屏幕的比例：记下视口中心对着的图像点和缩放，换朝向后照原样摆回去
        val keep = if (sameMap && zoomedIn) viewCenterInImage to scale else null
        boundKey = key
        reset(imageW, imageH, home, quarterTurns, clipToHome)
        if (keep != null && initialized) {
            val (center, s) = keep
            scale = s.coerceIn(minScale, maxScale)
            val v = toView(center)
            offsetX = viewport.width / 2f - v.x * scale
            offsetY = safeCenterY - v.y * scale
            clamp()
        }
        if (from != null && initialized) {
            val (fromAngle, fromScale, fromCenter) = from
            // 走近的那一边：-90° → 90° 是转半圈，0 → ±90° 是一刻
            var to = 90f * quarterTurns
            while (to - fromAngle > 180f) to -= 360f
            while (to - fromAngle < -180f) to += 360f
            spinProgress = 0f
            spin = Spin(fromAngle, to, fromScale, scale, fromCenter, viewCenterInImage)
        }
    }

    fun reset(imageW: Int, imageH: Int, homeRect: Rect, quarterTurns: Int = 0, clipToHome: Boolean = false) {
        // 真重置了：进行中的聚焦/复位动画的后续帧不能再用旧目标盖掉新区域的视野
        animationToken++
        settleSpin()
        this.imageW = imageW
        this.imageH = imageH
        this.quarterTurns = quarterTurns
        this.clipToHome = clipToHome
        homeImage = homeRect
        rebuildGeometry()
        if (viewport.width <= 0 || viewport.height <= 0 || home.width <= 0f || home.height <= 0f) {
            initialized = false
            return
        }
        fitScales()
        goHome()
        initialized = true
    }

    /** 按当前朝向算 home 与可拖动范围（视图坐标）。 */
    private fun rebuildGeometry() {
        val home = toView(homeImage)
        this.home = home
        val img = toView(Rect(0f, 0f, imageW.toFloat(), imageH.toFloat()))
        this.extent = if (clipToHome) home else Rect(min(img.left, home.left), min(img.top, home.top), max(img.right, home.right), max(img.bottom, home.bottom))
    }

    /** 按当前视口和可见区重算 home / 最小缩放。 */
    private fun fitScales() {
        homeScale = min(viewport.width / home.width, safeHeight / home.height)
        minScale = min(homeScale, min(viewport.width / extent.width, safeHeight / extent.height))
    }

    private fun homeOffsetX(s: Float) = viewport.width / 2f - home.center.x * s
    private fun homeOffsetY(s: Float) = safeCenterY - home.center.y * s

    private fun goHome() {
        scale = homeScale
        offsetX = homeOffsetX(homeScale)
        offsetY = homeOffsetY(homeScale)
    }

    /**
     * 底部 / 顶部浮层的高度变了（选座条出现、收起）。没放大时重新框住 home；放大时视野不动，只更新拖动边界。
     */
    fun updateInsets(top: Int, bottom: Int, gap: Int = this.gap) {
        if (top == insetTop && bottom == insetBottom && gap == this.gap) return
        settleSpin()
        val atHome = ready && !zoomedIn
        insetTop = top
        insetBottom = bottom
        this.gap = gap
        if (!initialized || viewport.width <= 0 || viewport.height <= 0 || home.width <= 0f) return
        animationToken++
        fitScales()
        if (atHome) goHome() else clamp()
    }

    /** 图像上这一点被浮层盖住（或在视口外）时，平移到可见区正中；缩放不变。 */
    suspend fun reveal(imagePoint: Offset) {
        if (!ready) return
        val p = toScreen(imagePoint)
        val margin = 24f
        if (p.y in (safeTop + margin)..(safeBottom - margin) && p.x in margin..(viewport.width - margin)) return
        val v = toView(imagePoint)
        animateTo(scale, clampX(viewport.width / 2f - v.x * scale, scale), clampY(safeCenterY - v.y * scale, scale))
    }

    /**
     * 视口尺寸变化时调用：保持当前视野中心与缩放感，不粗暴重置。
     */
    fun updateViewport(newViewport: IntSize) {
        if (newViewport == viewport) return
        // 视口变了：正在跑的复位/聚焦/双击动画按旧目标算的帧不能再生效，否则会把新拟合比例覆盖掉
        animationToken++
        settleSpin()
        val oldViewport = viewport
        val wasReady = initialized && oldViewport.width > 0 && oldViewport.height > 0 && home.width > 0f && home.height > 0f
        val wasZoomedIn = wasReady && scale > homeScale * 1.02f
        val prevCenter = if (wasReady) viewCenterInImage else homeImage.center
        val prevScale = scale

        viewport = newViewport
        if (newViewport.width <= 0 || newViewport.height <= 0 || home.width <= 0f || home.height <= 0f) return

        if (!wasReady) {
            reset(imageW, imageH, homeImage, quarterTurns, clipToHome)
            return
        }
        val center = toView(prevCenter)

        fitScales()
        if (!wasZoomedIn) {
            goHome()
        } else {
            val targetScale = prevScale.coerceIn(minScale, maxScale)
            if (targetScale <= homeScale * 1.02f) {
                goHome()
            } else {
                scale = targetScale
                offsetX = newViewport.width / 2f - center.x * targetScale
                offsetY = safeCenterY - center.y * targetScale
                clamp()
            }
        }
    }

    fun toImage(p: Offset): Offset {
        free?.let { return freeToImage(it, p) }
        val sp = spin ?: return fromView(Offset((p.x - offsetX) / scale, (p.y - offsetY) / scale))
        // 转动中：屏幕 = 轴心 + R(θ)·(图像 − 中心)·s，反过来解
        val a = spinAngleRad(sp)
        val s = scaleNow
        val d = (p - pivot) / s
        return spinCenter(sp) + Offset(d.x * cos(a) + d.y * sin(a), -d.x * sin(a) + d.y * cos(a))
    }

    fun toScreen(p: Offset): Offset {
        free?.let { f ->
            val a = f.angle * PI.toFloat() / 180f
            return f.t + Offset(p.x * cos(a) - p.y * sin(a), p.x * sin(a) + p.y * cos(a)) * f.s
        }
        val sp = spin ?: return toView(p).let { Offset(it.x * scale + offsetX, it.y * scale + offsetY) }
        val a = spinAngleRad(sp)
        val d = (p - spinCenter(sp)) * scaleNow
        return pivot + Offset(d.x * cos(a) - d.y * sin(a), d.x * sin(a) + d.y * cos(a))
    }

    private fun toView(p: Offset) = when (quarterTurns) {
        1 -> Offset(imageH - p.y, p.x)
        2 -> Offset(imageW - p.x, imageH - p.y)
        -1 -> Offset(p.y, imageW - p.x)
        else -> p
    }

    private fun fromView(v: Offset) = when (quarterTurns) {
        1 -> Offset(v.y, imageH - v.x)
        2 -> Offset(imageW - v.x, imageH - v.y)
        -1 -> Offset(imageW - v.y, v.x)
        else -> v
    }

    private fun toView(r: Rect): Rect {
        val a = toView(r.topLeft)
        val b = toView(r.bottomRight)
        return Rect(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y))
    }

    /** 在 `withTransform` 里调用：把之后按图像坐标画的东西摆到屏幕上。 */
    fun applyTo(t: DrawTransform) {
        free?.let { f ->
            t.translate(f.t.x, f.t.y)
            t.rotate(f.angle, pivot = Offset.Zero)
            t.scale(f.s, f.s, pivot = Offset.Zero)
            return
        }
        spin?.let { sp ->
            val c = spinCenter(sp)
            val s = scaleNow
            t.translate(pivot.x, pivot.y)
            t.rotate(spinAngleRad(sp) * 180f / PI.toFloat(), pivot = Offset.Zero)
            t.scale(s, s, pivot = Offset.Zero)
            t.translate(-c.x, -c.y)
            return
        }
        t.translate(offsetX, offsetY)
        t.scale(scale, scale, pivot = Offset.Zero)
        when (quarterTurns) {
            1 -> { t.translate(imageH.toFloat(), 0f); t.rotate(90f, pivot = Offset.Zero) }
            2 -> { t.translate(imageW.toFloat(), imageH.toFloat()); t.rotate(180f, pivot = Offset.Zero) }
            -1 -> { t.translate(0f, imageW.toFloat()); t.rotate(-90f, pivot = Offset.Zero) }
        }
    }

    fun clamp() {
        if (viewport.width <= 0 || viewport.height <= 0) return
        offsetX = clampX(offsetX, scale)
        offsetY = clampY(offsetY, scale)
    }

    private fun clampX(offset: Float, s: Float) = clampAxis(offset, extent.left, extent.right, 0f, viewport.width.toFloat(), s)

    /** 竖直方向按可见区夹：图的上下沿最多到浮层边上。 */
    private fun clampY(offset: Float, s: Float) = clampAxis(offset, extent.top, extent.bottom, safeTop, safeBottom, s)

    /** 内容 [lo, hi]（视图坐标）在屏幕区间 [start, end] 里：放得下就居中，放不下时边缘不进区间。 */
    private fun clampAxis(offset: Float, lo: Float, hi: Float, start: Float, end: Float, s: Float): Float {
        // 放不放得下直接看这两个边界：另算一遍长度来判断，刚好铺满时会因为舍入差最后一位，下限反而比上限大（#1252）
        val lower = end - hi * s
        val upper = start - lo * s
        return if (lower >= upper) (start + end - (hi - lo) * s) / 2f - lo * s
        else offset.coerceIn(lower, upper)
    }

    /** 以屏幕点 [c] 为中心缩放到 [target]。 */
    fun zoomAround(target: Float, c: Offset) {
        if (!ready) return
        settleSpin()
        val to = target.coerceIn(minScale, maxScale)
        offsetX = c.x - (c.x - offsetX) * (to / scale)
        offsetY = c.y - (c.y - offsetY) * (to / scale)
        scale = to
        clamp()
    }

    /** 平滑复位到默认全览视野。 */
    suspend fun animateToHome() {
        if (!ready) return
        animateTo(homeScale, homeOffsetX(homeScale), homeOffsetY(homeScale))
    }

    /** 平滑聚焦到图像上的某个点（例如点击推荐座或收藏座）。 */
    suspend fun focusOn(imagePoint: Offset, minZoomFactor: Float = 2.2f) {
        if (!ready) return
        val v = toView(imagePoint)
        val toS = max(scale, (homeScale * minZoomFactor).coerceAtMost(maxScale))
        animateTo(toS, clampX(viewport.width / 2f - v.x * toS, toS), clampY(safeCenterY - v.y * toS, toS))
    }

    /** 双击：[startScale]（第一下点按前的缩放）已放大就回到 home，否则在 [c] 处放大。 */
    suspend fun toggleZoom(c: Offset, startScale: Float = scale) {
        if (!ready) return
        val toS: Float
        val toX: Float
        val toY: Float
        if (startScale > homeScale * 1.3f) {
            toS = homeScale
            toX = homeOffsetX(homeScale)
            toY = homeOffsetY(homeScale)
        } else {
            toS = (startScale * 2.5f).coerceAtMost(maxScale).coerceAtLeast(scale)
            val rawX = c.x - (c.x - offsetX) * (toS / scale)
            val rawY = c.y - (c.y - offsetY) * (toS / scale)
            toX = clampX(rawX, toS)
            toY = clampY(rawY, toS)
        }
        animateTo(toS, toX, toY)
    }

    private suspend fun animateTo(toS: Float, toX: Float, toY: Float) {
        settleSpin()
        val token = ++animationToken
        val fromS = scale
        val fromX = offsetX
        val fromY = offsetY
        animate(0f, 1f, animationSpec = tween(320, easing = FastOutSlowInEasing)) { v, _ ->
            // 视口在动画期间变过：后面的帧一律不写，视野以 `updateViewport` 算出的为准
            if (token != animationToken) return@animate
            scale = fromS + (toS - fromS) * v
            offsetX = fromX + (toX - fromX) * v
            offsetY = fromY + (toY - fromY) * v
        }
        if (token == animationToken) clamp()
    }
}
