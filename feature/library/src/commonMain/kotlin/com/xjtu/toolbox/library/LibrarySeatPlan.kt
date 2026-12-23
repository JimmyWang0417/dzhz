package com.xjtu.toolbox.library

import com.xjtu.toolbox.ui.input.onWheelZoom
import com.xjtu.toolbox.ui.input.onSecondaryClick
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.snapshotFlow
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Path
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.vector.ImageVector
import top.yukonga.miuix.kmp.basic.Icon
import com.xjtu.toolbox.ui.components.LinearProgressIndicator
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.platform.decodeImage
import com.xjtu.toolbox.platform.decodeImageSize
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.time.Clock

/**
 * 一个区域的平面图图片。
 *
 * 学校给的是「底图 + 每种状态一张整图」：已预约、使用中、中途离开的座位各自从对应那张图上
 * 裁自己那一块贴上去，和网页版 `/seatui` 一个画法。坐标都是底图原始像素（[origWidth]×[origHeight]），
 * 解码时为省内存做过降采样，画的时候按各图自己的比例换算。
 */
class PlanImages(
    val base: ImageBitmap,
    val origWidth: Int,
    val origHeight: Int,
    /** 状态码 → 该状态的整图；缺了的状态退回纯色半透明覆盖。 */
    val tiles: Map<Int, ImageBitmap>,
) {
    /** 补上状态图（底图不重新解码）。 */
    fun withTiles(bytes: Map<Int, ByteArray>): PlanImages =
        PlanImages(base, origWidth, origHeight, tiles + decodeTiles(bytes, origWidth, origHeight))
}

private const val BASE_MAX_DIM = 2048
/** 状态图只用来裁小块，精度要求低，再压一半。 */
private const val TILE_MAX_DIM = 1024

/**
 * 解码平面图。底图失败返回 null（没底图就没法画）。
 *
 * 解码交给平台缝 [decodeImage]（Android = 全部用 `RGB_565`：JPEG 没有透明通道，内存砍半；
 * 一张 2048 的底图约 8MB），尺寸交给 [decodeImageSize]（只读文件头，不解像素）——
 * 尺寸必须在解码前拿到：它既用来判「这张图能不能用」，也是 [PlanImages.origWidth] 的来源。
 * 没有图片端点的端（Web，见 [LibrarySource.hasSeatPlan]）根本不会调到这里。
 */
fun decodePlanImages(base: ByteArray, tiles: Map<Int, ByteArray>): PlanImages? {
    val size = decodeImageSize(base) ?: return null
    val baseBmp = decodeImage(base, size, BASE_MAX_DIM) ?: return null
    return PlanImages(baseBmp, size.width, size.height, decodeTiles(tiles, size.width, size.height))
}

private fun decodeTiles(tiles: Map<Int, ByteArray>, origW: Int, origH: Int): Map<Int, ImageBitmap> =
    tiles.mapNotNull { (status, bytes) ->
        val size = decodeImageSize(bytes) ?: return@mapNotNull null
        // 尺寸对不上底图的状态图（比例不同）不能按比例裁，宁可不用
        val sameAspect = abs(size.width.toFloat() / size.height - origW.toFloat() / origH) < 0.02f
        if (!sameAspect) return@mapNotNull null
        decodeImage(bytes, size, TILE_MAX_DIM)?.let { status to it }
    }.toMap()

/**
 * 平面图的手势：
 * - 嵌在可滚动页面里（[allowSingleFingerPanAlways] = false）时，没放大时单指拖动**不吃**，交给外层列表滚动；
 * - 横屏工作台等独占主区域（[allowSingleFingerPanAlways] = true）时，单指随时可拖图；
 * - 双指捏合随时缩放，双击在该处放大 / 复位，按住不动交给 [onLongPress]。
 */
@Composable
private fun Modifier.planGestures(
    t: PlanTransform,
    key: Any?,
    allowSingleFingerPanAlways: Boolean = false,
    onLongPress: ((Offset) -> Unit)? = null,
    /** 非空时双指可以转：松手吸到 90° 的整数倍，回调吸到的朝向。 */
    onRotated: ((Int) -> Unit)? = null,
    onTap: (Offset) -> Unit,
): Modifier {
    // 手势协程只在 key 变时重启，回调要读最新的
    val latestLongPress by androidx.compose.runtime.rememberUpdatedState(onLongPress)
    val latestTap by androidx.compose.runtime.rememberUpdatedState(onTap)
    val latestAllowPan by androidx.compose.runtime.rememberUpdatedState(allowSingleFingerPanAlways)
    val latestRotated by androidx.compose.runtime.rememberUpdatedState(onRotated)
    return this
        .onWheelZoom { center, factor -> t.zoomAround(t.scale * factor, center) }
        .onSecondaryClick(enabled = onLongPress != null) { latestLongPress?.invoke(it) }
        .planGesturesInput(t, key, { latestAllowPan }, { latestLongPress }, { latestRotated }, { latestTap })
}

/** 双指转过这么多度才算要转，免得普通的捏合也带着地图晃。 */
private const val ROTATE_START_DEG = 12f

private fun Modifier.planGesturesInput(
    t: PlanTransform,
    key: Any?,
    allowPanOf: () -> Boolean,
    longPressOf: () -> ((Offset) -> Unit)?,
    rotatedOf: () -> ((Int) -> Unit)?,
    tapOf: () -> (Offset) -> Unit,
): Modifier = pointerInput(key) {
    val slop = 8.dp.toPx()
    val longPressMs = viewConfiguration.longPressTimeoutMillis
    val taps = TapTracker(t, slop)
    coroutineScope {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            // 右键归 onSecondaryClick，这里再接就成了一次点按
            if (currentEvent.buttons.isSecondaryPressed) return@awaitEachGesture
            var moved = false
            var multi = false
            var longPressed = false
            var travel = Offset.Zero
            var twist = 0f
            val longPress = longPressOf()?.let { cb ->
                launch {
                    kotlinx.coroutines.delay(longPressMs)
                    if (!moved && !multi) { longPressed = true; cb(down.position) }
                }
            }
            do {
                val event = awaitPointerEvent()
                if (event.changes.count { it.pressed } >= 2) multi = true
                if (multi) {
                    val canRotate = rotatedOf() != null
                    if (canRotate && !t.rotating) {
                        twist += event.calculateRotation()
                        if (kotlin.math.abs(twist) > ROTATE_START_DEG) t.beginFreeRotation()
                    }
                    if (t.rotating) {
                        val c = event.calculateCentroid(useCurrent = true)
                        if (c != Offset.Unspecified) t.freeGesture(c, event.calculateZoom(), event.calculateRotation(), event.calculatePan())
                    } else t.pinchPan(event)
                    moved = true
                    event.changes.forEach { it.consume() }
                } else {
                    val change = event.changes.firstOrNull() ?: break
                    travel += change.positionChange()
                    if (hypot(travel.x, travel.y) > slop) moved = true
                    if ((t.zoomedIn || allowPanOf()) && moved) {
                        t.settleSpin()
                        val d = change.positionChange()
                        t.offsetX += d.x
                        t.offsetY += d.y
                        t.clamp()
                        change.consume()
                    }
                }
            } while (event.changes.any { it.pressed })
            longPress?.cancel()
            // 松手：吸到最近的 90° 整数倍，连贯转过去
            if (t.rotating) rotatedOf()?.invoke(t.endFreeRotation())
            if (moved || multi || longPressed) return@awaitEachGesture
            taps.onTap(down.position, this@coroutineScope, tapOf())
        }
    }
}

/** 双指：绕质心缩放并跟着平移。 */
private fun PlanTransform.pinchPan(event: PointerEvent) {
    settleSpin()
    val c = event.calculateCentroid(useCurrent = true)
    if (c != Offset.Unspecified) zoomAround(scale * event.calculateZoom(), c)
    val pan = event.calculatePan()
    offsetX += pan.x
    offsetY += pan.y
    clamp()
}

/** 记住上一次点按，区分单击与双击（放大 / 复位）。 */
private class TapTracker(private val t: PlanTransform, private val slop: Float) {
    private var lastTapAt = 0L
    private var lastTapPos = Offset.Zero
    private var lastTapScale = 1f

    fun onTap(p: Offset, scope: kotlinx.coroutines.CoroutineScope, single: (Offset) -> Unit) {
        // 双击的判据是「两次点按间隔 < 300ms」：用 kotlin.time.Clock 而不是 System.currentTimeMillis
        //（:core 的公共代码里没有 java.lang.System；两者都是墙钟毫秒）
        val now = Clock.System.now().toEpochMilliseconds()
        if (now - lastTapAt < 300 && hypot(p.x - lastTapPos.x, p.y - lastTapPos.y) < slop * 4) {
            lastTapAt = 0L
            // 第一下可能已启动聚焦动画：放大还是复位按第一下之前的缩放判断
            scope.launch { t.toggleZoom(p, lastTapScale) }
        } else {
            lastTapAt = now
            lastTapPos = p
            lastTapScale = t.scale
            single(p)
        }
    }
}

/** 深色模式下把学校的白底图压暗一些，直接铺在深色页面里太刺眼。 */
@Composable
private fun rememberPlanDim(): ColorFilter? {
    val dark = com.xjtu.toolbox.ui.theme.LocalIsDarkTheme.current
    return remember(dark) { if (!dark) null else ColorFilter.colorMatrix(ColorMatrix().apply { setToScale(0.78f, 0.78f, 0.8f, 1f) }) }
}

/**
 * 可缩放拖动的座位平面图。单击选座（不直接预约，手机上座位只有几毫米，点错是常态），
 * 选中的座位由调用方持有，信息条/侧边栏里再点「预约」才真正发请求。
 * 长按已选中的座位切换收藏；长按没选中的只是选中，免得误收藏。
 */
@Composable
private fun SeatPlanView(
    layout: SeatLayout,
    /** 学校底图；有重绘标注时可以还没到（null），只在退回原图时要它。 */
    images: PlanImages?,
    /** 绑定键：同一区域补图后不重置视野，换区域才重置。 */
    planKey: Any,
    transform: PlanTransform,
    selectedSeatId: String?,
    favorites: Set<String>,
    onSelect: (PlanSeat?) -> Unit,
    onToggleFavorite: (String) -> Unit,
    /** 非空时画热力：有人的座位周围一圈红晕，空座按好坐程度从琥珀到绿，推荐的几个描边。 */
    heat: SeatHeat? = null,
    allowSingleFingerPanAlways: Boolean = false,
    /** 非空时按标注重绘（见 [PlanScene]），否则贴学校底图。 */
    scene: PlanScene? = null,
    /** 双指转过的朝向；null = 重绘图按视口方向自动摆，原图不转。 */
    manualTurns: Int? = null,
    /** 双指转完吸到的朝向。 */
    onRotated: ((Int) -> Unit)? = null,
    /** 座位状态的显出程度（0 = 无状态，1 = 实时状态）。 */
    statusFade: Float = 1f,
    /** 刷新后状态变了的座位，逐个过渡（见 [SeatStatusChanges]）。 */
    changes: SeatStatusChanges? = null,
    /** 当前区域内「我的座位」座号：优先级低于选中态，高于普通状态。 */
    mySeatId: String? = null,
    modifier: Modifier = Modifier,
) {
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    // 手势协程只在换图时重启，里面要读最新的选中和回调
    val currentSelected by androidx.compose.runtime.rememberUpdatedState(selectedSeatId)
    val toggleFavorite by androidx.compose.runtime.rememberUpdatedState(onToggleFavorite)
    val primary = MiuixTheme.colorScheme.primary
    val favColor = MiuixTheme.colorScheme.primaryVariant
    val density = LocalDensity.current
    val dim = rememberPlanDim()
    // 重绘细看时一屏上百个座位号，缓存要够大
    val measurer = androidx.compose.ui.text.rememberTextMeasurer(cacheSize = 256)
    val palette = rememberPlanPalette()
    val icons = rememberPlanIcons()
    val scope = rememberCoroutineScope()
    val turns = manualTurns ?: if (scene != null) scene.quarterTurnsFor(transform.viewport) else 0
    // 换区域才重置视野；同一区域补图（新的 PlanImages 实例）不该把用户拖好的视野拉回全览。
    // 视口尺寸变化由 onSizeChanged -> updateViewport 保持视野中心与比例。
    LaunchedEffect(planKey, transform, scene, turns) {
        if (scene != null) {
            transform.bind(planKey, scene.map.w, scene.map.h, scene.bounds, turns, clipToHome = true)
        } else if (images != null) transform.bind(
            planKey,
            images.origWidth,
            images.origHeight,
            Rect(0f, 0f, images.origWidth.toFloat(), images.origHeight.toFloat()),
            turns,
        )
    }

    // 转 90° 的连贯过渡：每帧写进度，地图按那一刻的角度真画（见 PlanTransform.spin）
    val spin = transform.spin
    LaunchedEffect(spin) {
        val sp = spin ?: return@LaunchedEffect
        androidx.compose.animation.core.animate(
            0f, 1f,
            animationSpec = androidx.compose.animation.core.tween(380, easing = androidx.compose.animation.core.FastOutSlowInEasing),
        ) { v, _ -> transform.spinProgress = v }
        transform.endSpin(sp)
    }

    val touchRadiusPx = with(density) { 18.dp.toPx() }
    // 重绘时座位按规整后的位置画，点选也按它算
    fun seatAt(p: Offset) = findSeatAt(scene?.seats ?: layout.seats, transform.toImage(p), touchRadiusPx / transform.scaleNow)

    Canvas(
        modifier
            .onSizeChanged { transform.updateViewport(it) }
            .planGestures(
                transform, images to layout,
                allowSingleFingerPanAlways = allowSingleFingerPanAlways,
                onRotated = onRotated,
                onLongPress = { p ->
                    seatAt(p)?.let { seat ->
                        if (seat.seatId == currentSelected) {
                            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                            toggleFavorite(seat.seatId)
                        } else onSelect(seat)
                    }
                },
            ) { p ->
                val seat = seatAt(p)
                // 重绘全景下座位只有几 px，点一下先放大到那张桌子，进了细看再选座；已放到最大就直接选
                val zoom = scene?.overviewTapZoom(transform, density.density)
                if (seat != null && zoom != null) {
                    scope.launch { transform.focusOn(seat.center, zoom) }
                } else onSelect(seat)
            },
    ) {
        if (scene != null) {
            drawRedrawnPlan(
                scene, transform, palette, icons, measurer, selectedSeatId, favorites, heat?.picks.orEmpty(), statusFade,
                changes = changes?.changed.orEmpty(), changeT = changes?.progress?.value ?: 1f,
                mySeatId = mySeatId,
            )
            return@Canvas
        }
        if (!transform.ready || images == null) return@Canvas
        val s = transform.scaleNow
        withTransform({ transform.applyTo(this) }) {
            drawPlanBitmap(images, dim)
            drawBitmapSeatStates(layout, images, dim, favorites, favColor, s, mySeatId, selectedSeatId, palette)
            if (heat != null) drawBitmapHeat(layout, heat, primary, measurer, s)
            layout.seats.firstOrNull { it.seatId == selectedSeatId }?.let { seat ->
                val pad = 2.dp.toPx() / s
                drawRect(
                    primary,
                    Offset(seat.left - pad, seat.top - pad),
                    Size(seat.width + pad * 2, seat.height + pad * 2),
                    style = Stroke(2.5.dp.toPx() / s),
                )
            }
        }
    }
}

private fun findSeatAt(seats: List<PlanSeat>, imagePoint: Offset, tolerance: Float): PlanSeat? {
    val (ix, iy) = imagePoint
    seats.firstOrNull { ix >= it.left && ix <= it.right && iy >= it.top && iy <= it.bottom }?.let { return it }
    // 手指比座位粗，没点正也在容差内找最近的座位。
    return seats
        .map { it to hypot(ix - (it.left + it.width / 2), iy - (it.top + it.height / 2)) }
        .filter { (seat, d) -> d <= tolerance + max(seat.width, seat.height) / 2 }
        .minByOrNull { it.second }?.first
}

private fun PlanScene.overviewTapZoom(transform: PlanTransform, density: Float): Float? {
    if (transform.atMaxZoom || lodAt(transform.scale, density) != PlanLod.Overview) return null
    return detailScale(density) / transform.homeScale
}

private fun DrawScope.drawPlanBitmap(images: PlanImages, dim: ColorFilter?) {
    drawImage(
        images.base,
        srcOffset = IntOffset.Zero,
        srcSize = IntSize(images.base.width, images.base.height),
        dstOffset = IntOffset.Zero,
        dstSize = IntSize(images.origWidth, images.origHeight),
        colorFilter = dim,
        filterQuality = FilterQuality.Medium,
    )
}

private fun DrawScope.drawBitmapSeatStates(
    layout: SeatLayout,
    images: PlanImages,
    dim: ColorFilter?,
    favorites: Set<String>,
    favColor: Color,
    s: Float,
    mySeatId: String?,
    selectedSeatId: String?,
    palette: PlanPalette,
) {
    for (seat in layout.seats) {
        val topLeft = Offset(seat.left, seat.top)
        val size = Size(seat.width, seat.height)
        val isMine = seat.seatId == mySeatId && seat.seatId != selectedSeatId
        if (isMine) {
            drawRect(palette.mineFill.copy(alpha = 0.7f), topLeft, size)
            when (seat.status) {
                PlanSeat.BOOKED -> drawRect(palette.booked, topLeft, size, style = Stroke(2.dp.toPx() / s))
                PlanSeat.LEAVE -> drawRect(
                    palette.booked, topLeft, size,
                    style = Stroke(
                        2.dp.toPx() / s,
                        pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx() / s, 3.dp.toPx() / s)),
                    ),
                )
            }
            if (seat.seatId in favorites) drawRect(favColor, topLeft, size, style = Stroke(2.dp.toPx() / s))
            continue
        }
        if (seat.available) {
            // 底图上空座本来就是绿色，不再叠色；收藏的空座描一圈，好在一片绿里找到它
            if (seat.seatId in favorites) drawRect(favColor, topLeft, size, style = Stroke(2.dp.toPx() / s))
            continue
        }
        val tile = images.tiles[seat.status]
        if (tile != null) {
            val k = tile.width.toFloat() / images.origWidth
            val sx = (seat.left * k).toInt().coerceIn(0, tile.width - 1)
            val sy = (seat.top * k).toInt().coerceIn(0, tile.height - 1)
            val sw = (seat.width * k).toInt().coerceIn(1, tile.width - sx)
            val sh = (seat.height * k).toInt().coerceIn(1, tile.height - sy)
            drawImage(
                tile,
                srcOffset = IntOffset(sx, sy), srcSize = IntSize(sw, sh),
                dstOffset = IntOffset(seat.left.toInt(), seat.top.toInt()),
                dstSize = IntSize(seat.width.toInt().coerceAtLeast(1), seat.height.toInt().coerceAtLeast(1)),
                colorFilter = dim,
                filterQuality = FilterQuality.Medium,
            )
        } else {
            drawRect(fallbackColor(seat.status).copy(alpha = 0.4f), topLeft, size)
        }
    }
}

private fun DrawScope.drawBitmapHeat(
    layout: SeatLayout, heat: SeatHeat, primary: Color, measurer: TextMeasurer, s: Float,
) {
    // 底层：按片铺上座率（越满越红），座位再密也看得出哪片空
    val radius = androidx.compose.ui.geometry.CornerRadius(6.dp.toPx() / s)
    heat.zones.forEach { z ->
        val color = androidx.compose.ui.graphics.lerp(HEAT_GOOD, HEAT_WARM, z.ratio)
        drawRoundRect(
            color.copy(alpha = 0.10f + 0.16f * z.ratio),
            Offset(z.left, z.top), Size(z.right - z.left, z.bottom - z.top), radius,
        )
    }
    // 上层只标空座：描边颜色是好坐程度，不填底，座位号不被盖住
    val edge = 1.6.dp.toPx() / s
    for (seat in layout.seats) {
        if (!seat.available) continue
        val score = heat.comfort[seat.seatId]?.score ?: continue
        val color = androidx.compose.ui.graphics.lerp(HEAT_POOR, HEAT_GOOD, score)
        drawRect(color, Offset(seat.left, seat.top), Size(seat.width, seat.height), style = Stroke(edge))
    }
    // 推荐座位：主色粗框 + 序号角标
    val pad = 3.dp.toPx() / s
    val badge = 8.dp.toPx() / s
    heat.picks.forEachIndexed { i, seat ->
        drawRect(
            primary,
            Offset(seat.left - pad, seat.top - pad),
            Size(seat.width + pad * 2, seat.height + pad * 2),
            style = Stroke(3.dp.toPx() / s),
        )
        val c = Offset(seat.right + pad, seat.top - pad)
        drawCircle(Color.White, badge + 1.5.dp.toPx() / s, c)
        drawCircle(primary, badge, c)
        val label = measurer.measure("${i + 1}", androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold))
        withTransform({ scale(1f / s, 1f / s, pivot = c) }) {
            drawText(label, topLeft = Offset(c.x - label.size.width / 2f, c.y - label.size.height / 2f))
        }
    }
}

/** 热力模式要的数据：每个座位好不好坐，和最值得坐的几个空座。 */
class SeatHeat(
    val comfort: Map<String, SeatComfort.Comfort>,
    val picks: List<PlanSeat>,
    val zones: List<SeatComfort.Zone> = emptyList(),
)

/** 热力开着时按本地评分算：描边的是分数最高的几个空座。 */
@Composable
private fun rememberSeatHeat(seats: List<PlanSeat>?, heatOn: Boolean): SeatHeat? = remember(seats, heatOn) {
    seats?.takeIf { heatOn && it.isNotEmpty() }?.let { seats ->
        val comfort = SeatComfort.of(seats)
        SeatHeat(comfort, SeatComfort.best(seats, comfort), SeatComfort.zones(seats))
    }
}

private val HEAT_WARM = Color(0xFFE5534B)
private val HEAT_POOR = Color(0xFFE3A33B)
private val HEAT_GOOD = Color(0xFF1FA86A)

private fun fallbackColor(status: Int): Color = when (status) {
    PlanSeat.BOOKED -> Color(0xFFF2A33A)
    PlanSeat.INSIDE -> Color(0xFFE5534B)
    PlanSeat.LEAVE -> Color(0xFF4F8EF7)
    else -> Color(0xFF9AA0A6)
}

internal fun planStatusLabel(status: Int): String = when (status) {
    PlanSeat.FREE -> "空闲"
    PlanSeat.BOOKED -> "已被预约"
    PlanSeat.INSIDE -> "使用中"
    PlanSeat.LEAVE -> "暂离"
    PlanSeat.CANCELLED -> "不可用"
    else -> "不可预约"
}

/**
 * 平面图的页面级 UI 状态：提升到 [LibraryScreen] 持有，
 * 刷新数据、切列表再切回来时选中座位、热力开关与视野不丢。
 */
@Stable
class SeatPlanUiState {
    val selected = mutableStateOf<String?>(null)
    val heatOn = mutableStateOf(false)
    /** 有标注的区域默认重绘；关掉看学校原图。 */
    val redraw = mutableStateOf(true)
    /** 要选中并聚焦的座位（推荐、扫码点过来的）：由平面图按画出来的位置聚焦，聚焦完清空。 */
    val focusRequest = mutableStateOf<String?>(null)
    /** 双指转过的朝向（0 / 1 / 2 / -1 个 90°）；null = 按屏幕方向自动摆。换区域回到自动。 */
    val manualTurns = mutableStateOf<Int?>(null)
    internal val transform = PlanTransform()
}

/** 底部那张卡（见 `LibraryDock`）要的平面图信息：座位、选中的那个、设施与舒适度，以及「选中并聚焦」。 */
class PlanDockContext(
    /** 座位状态是不是实时的：不是就不推荐、不给预约（状态是缓存里的旧值）。 */
    val fresh: Boolean,
    val seats: List<PlanSeat>,
    val selected: PlanSeat?,
    val hasSocket: (PlanSeat) -> Boolean,
    val comfort: Map<String, SeatComfort.Comfort>,
    /** 选中这个座位并把它移进可见区。 */
    val pick: (String) -> Unit,
)

/**
 * 平面图：地图铺满给它的整块区域。图例在左上，右上角一列圆钮（热力、刷新、原图 / 重绘、复位）；
 * 那张卡由页面经 [dock] 给（我的预约、当前区域、推荐 / 已选座位）：
 * 窄屏浮在地图底部，量出来的高度交给地图让位；宽屏（[dockAside]）放在地图右侧一栏。
 *
 * @param barModifier 卡的外边距（垫出悬浮底栏、导航条）
 */
@Composable
fun SeatPlanPanel(
    layout: SeatLayout?,
    images: PlanImages?,
    selectedArea: String,
    loading: Boolean,
    error: String?,
    onRetry: () -> Unit,
    onShowList: () -> Unit,
    favorites: Set<String>,
    onToggleFavorite: (String) -> Unit,
    onRefresh: (() -> Unit)? = null,
    state: SeatPlanUiState? = null,
    barModifier: Modifier = Modifier,
    /** 宽屏：卡放在地图右侧一栏，不再浮在地图上。 */
    dockAside: Boolean = false,
    /** [layout] 里的状态是不是实时的：不是就先画成无状态，回来再淡入（见 LibraryViewModel.planStatusFresh）。 */
    statusFresh: Boolean = true,
    /** 状态成功落地一次加一（见 LibraryViewModel.statusVersion）：数据一模一样也知道刷新回来了。 */
    statusVersion: Int = 0,
    /** 当前区域内「我的座位」座号（仅在本校区本区域匹配时传入）。 */
    mySeatId: String? = null,
    dock: @Composable (PlanDockContext) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    // 按区域记选中：刷新座位状态后选中不丢，状态按新数据重新取
    val ui = state ?: remember { SeatPlanUiState() }
    val scope = rememberCoroutineScope()
    var selected by ui.selected
    if (state == null) LaunchedEffect(selectedArea) { selected = null }
    var heatOn by ui.heatOn
    val scene = rememberPlanScene(selectedArea, layout, images, ui)
    // 热力按画出来的座位算（重绘图压过排布，位置和学校原始坐标不一样）
    val heat = rememberSeatHeat(scene?.seats ?: layout?.seats, heatOn)
    // 重绘时用规整后的座位（位置和图上一致），状态两份一样
    val seats = scene?.seats ?: layout?.seats.orEmpty()
    val selectedSeat = seats.firstOrNull { it.seatId == selected }
    val palette = rememberPlanPalette()
    // 状态淡入：换区域时立刻归零（不拿缓存里的旧状态冒充），实时状态到了再显出来
    val statusFade by androidx.compose.animation.core.animateFloatAsState(
        if (statusFresh) 1f else 0f,
        animationSpec = androidx.compose.animation.core.tween(if (statusFresh) 420 else 0),
        label = "seatStatusFade",
    )
    // 刷新回来：只有状态真变了的座位逐个过渡（旧色 → 新色、弹一下）；换区域重新记
    val statusChanges = remember(selectedArea) { SeatStatusChanges() }
    LaunchedEffect(layout, statusFresh, statusVersion) { if (statusFresh) layout?.let { statusChanges.update(it.seats) } }
    // 每进一个区域，能画了就整张淡入一次
    val canDraw = layout != null && (scene != null || images != null) && error == null
    val appear = remember(selectedArea) { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(selectedArea, canDraw) { if (canDraw) appear.animateTo(1f, androidx.compose.animation.core.tween(260)) }
    // 推荐要的舒适度不随热力开关：没开热力也能点「推荐」
    val comfort = remember(layout) { layout?.seats?.let(SeatComfort::of).orEmpty() }
    // 上面的图例、下面的卡各盖住一截：两头量出来一起交给地图，取景和拖动边界都让开
    // 尺寸回调在布局阶段，直接交给地图（不经组合：组合里读不到这两次测量）
    val insets = remember { IntArray(2) }
    // 拖到底时最后一排和底部卡之间留出的空白
    val gapPx = with(LocalDensity.current) { 24.dp.roundToPx() }
    fun applyInsets(top: Int = insets[0], bottom: Int = insets[1]) {
        insets[0] = top
        insets[1] = bottom
        ui.transform.updateInsets(top = top, bottom = bottom, gap = gapPx)
    }
    // 看学校原图时没有图例，顶上不用再让
    val legendShown = scene != null && layout != null && images != null && error == null
    LaunchedEffect(legendShown) { if (!legendShown) applyInsets(top = 0) }
    // 推荐、扫码点过来的座位：按画出来的位置（重绘后）选中并聚焦
    val focusId = ui.focusRequest.value
    LaunchedEffect(focusId, seats) {
        val id = focusId ?: return@LaunchedEffect
        val target = seats.firstOrNull { it.seatId == id } ?: return@LaunchedEffect
        selected = id
        ui.transform.focusOn(target.center)
        ui.focusRequest.value = null
    }
    // 选中的座位若被底部卡盖住，挪到可见区（缩放不变）
    LaunchedEffect(selectedSeat?.seatId) {
        val target = selectedSeat ?: return@LaunchedEffect
        kotlinx.coroutines.delay(60) // 等底部卡量出新高度
        ui.transform.reveal(target.center)
    }

    val dockContext = PlanDockContext(
        fresh = statusFresh,
        seats = seats,
        selected = selectedSeat,
        hasSocket = { seat -> scene?.hasSocket(seat) == true },
        comfort = comfort,
        pick = { seatId ->
            selected = seatId
            seats.firstOrNull { it.seatId == seatId }?.let { target -> scope.launch { ui.transform.focusOn(target.center) } }
        },
    )
    // 宽屏：卡在右侧一栏，地图底下不用让
    LaunchedEffect(dockAside) { if (dockAside) applyInsets(bottom = 0) }
    Row(modifier) {
    androidx.compose.foundation.layout.Box(Modifier.weight(1f).fillMaxHeight().clipToBounds().background(palette.outside)) {
        when {
            error != null -> PlanErrorBlock(error, onRetry, onShowList, Modifier.align(Alignment.Center).padding(24.dp))
            // 有标注的区域只等座位位置（缓存里有就不等）；没有标注的才要学校底图
            layout == null || (scene == null && images == null) -> com.xjtu.toolbox.ui.components.LoadingState(
                message = "正在加载平面图…",
                modifier = Modifier.fillMaxSize(),
            )
            else -> {
                SeatPlanView(
                    layout = layout,
                    images = images,
                    planKey = selectedArea,
                    transform = ui.transform,
                    selectedSeatId = selected,
                    favorites = favorites,
                    onSelect = { selected = it?.seatId },
                    onToggleFavorite = onToggleFavorite,
                    heat = heat,
                    scene = scene,
                    manualTurns = ui.manualTurns.value,
                    onRotated = { ui.manualTurns.value = it },
                    statusFade = statusFade,
                    changes = statusChanges,
                    mySeatId = mySeatId,
                    // 原图和重绘图四周都用同一种底色，和页面接上；每进一个区域整张图淡入一次
                    modifier = Modifier.fillMaxSize().background(palette.outside).graphicsLayer { alpha = appear.value },
                )
                Column(Modifier.align(Alignment.TopStart)) {
                    if (scene != null) PlanLegend(
                        palette,
                        Modifier.onSizeChanged { applyInsets(top = it.height) }.padding(10.dp),
                        showMine = mySeatId != null,
                    )
                    // 放大后左上角给一张缩略图：框出正在看的那块，转着看时框跟着转。
                    // 只在地图动的时候出现，停手 2 秒淡掉（像地图 App 的指南针），碰一下地图就回来，点它复位
                    val minimapAwake = rememberMinimapAwake(ui.transform)
                    androidx.compose.animation.AnimatedVisibility(
                        visible = (ui.transform.zoomedIn || ui.transform.rotating) && minimapAwake,
                        enter = fadeIn(androidx.compose.animation.core.tween(120)),
                        exit = fadeOut(androidx.compose.animation.core.tween(300)),
                    ) {
                        if (scene != null || images != null) PlanMinimap(
                            scene = scene,
                            images = images,
                            planKey = selectedArea,
                            main = ui.transform,
                            palette = palette,
                            onClick = { scope.launch { ui.transform.animateToHome() } },
                            modifier = Modifier.padding(start = 10.dp, top = if (scene != null) 0.dp else 10.dp),
                        )
                    }
                }
                Column(Modifier.align(Alignment.TopEnd).padding(6.dp), horizontalAlignment = Alignment.End) {
                    PlanCornerButton(Icons.Default.Whatshot, if (heatOn) "关掉热力图" else "热力图：看哪片空、哪里好坐", active = heatOn) {
                        heatOn = !heatOn
                    }
                    PanelCornerButtons(ui, selectedArea, onRefresh, refreshing = loading && layout != null, changes = statusChanges)
                }
            }
        }
        // 底部卡在出错、加载时也在：换区域、看预约不该被一张加载失败的图挡住
        if (!dockAside) androidx.compose.foundation.layout.Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .onSizeChanged { applyInsets(bottom = it.height) }
                .then(barModifier),
        ) { dock(dockContext) }
    }
    if (dockAside) androidx.compose.foundation.layout.Box(Modifier.width(DOCK_ASIDE_WIDTH).fillMaxHeight().then(barModifier)) {
        dock(dockContext)
    }
    }
}

/**
 * 放大时左上角的缩略图：整片区域按地图此刻的朝向缩小画出来，正在看的那块用主色框出。
 * 框是把主视口四个角映回图像坐标再画到缩略图上，所以双指转着看时它跟着转。
 */
@Composable
private fun PlanMinimap(
    scene: PlanScene?,
    images: PlanImages?,
    planKey: Any,
    main: PlanTransform,
    palette: PlanPalette,
    /** 点缩略图：整张图复位。 */
    onClick: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val mini = remember { PlanTransform() }
    val turns = main.quarterTurns
    val home = scene?.bounds ?: Rect(0f, 0f, images!!.origWidth.toFloat(), images.origHeight.toFloat())
    val w = scene?.map?.w ?: images!!.origWidth
    val h = scene?.map?.h ?: images!!.origHeight
    // 朝向转了 90° 时宽高对调；缩略图宽 120dp，高按比例夹在 64..150dp
    val ratio = if (turns % 2 != 0) home.width / home.height else home.height / home.width
    val width = 120.dp
    val height = (width * ratio).coerceIn(64.dp, 150.dp)
    LaunchedEffect(planKey, scene, turns) { mini.bind(planKey to turns, w, h, home, turns, clipToHome = true) }
    val primary = MiuixTheme.colorScheme.primary
    val dim = rememberPlanDim()
    val shape = RoundedCornerShape(10.dp)
    Canvas(
        modifier.size(width, height).shadow(3.dp, shape).clip(shape).background(palette.outside)
            .clickable(onClickLabel = "复位视野", onClick = onClick)
            .onSizeChanged { mini.updateViewport(it) },
    ) {
        if (scene != null) drawPlanOverview(scene, mini, palette)
        else if (mini.ready && images != null) withTransform({ mini.applyTo(this) }) { drawPlanBitmap(images, dim) }
        if (!mini.ready || !main.ready) return@Canvas
        val vp = main.viewport
        val corners = listOf(
            Offset(0f, 0f), Offset(vp.width.toFloat(), 0f),
            Offset(vp.width.toFloat(), vp.height.toFloat()), Offset(0f, vp.height.toFloat()),
        ).map { mini.toScreen(main.toImage(it)) }
        val path = Path().apply {
            moveTo(corners[0].x, corners[0].y)
            corners.drop(1).forEach { lineTo(it.x, it.y) }
            close()
        }
        drawPath(path, primary.copy(alpha = 0.14f))
        drawPath(path, primary, style = Stroke(1.5.dp.toPx()))
    }
}

/** 宽屏右侧那一栏的宽度。 */
internal val DOCK_ASIDE_WIDTH = 380.dp

/** 加载失败：错误文案 + 「重试」「看列表」。 */
@Composable
private fun PlanErrorBlock(
    error: String,
    onRetry: () -> Unit,
    onShowList: () -> Unit,
    modifier: Modifier,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
) {
    Column(
        modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = verticalArrangement,
    ) {
        Text(error, color = MiuixTheme.colorScheme.error, style = MiuixTheme.textStyles.body2)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onRetry, colors = ButtonDefaults.buttonColorsPrimary()) { Text("重试", color = MiuixTheme.colorScheme.onPrimary) }
            Button(onClick = onShowList, colors = com.xjtu.toolbox.ui.components.appTonalButtonColors()) { Text("看列表") }
        }
    }
}

/** 当前区域的重绘场景：有标注且开着重绘才有，否则 null（退回原图）。 */
@Composable
private fun rememberPlanScene(area: String, layout: SeatLayout?, images: PlanImages?, ui: SeatPlanUiState): PlanScene? {
    val on = ui.redraw.value
    return remember(area, layout, images, on) { if (on && layout != null) planSceneOf(area, layout, images) else null }
}

/**
 * 刷新钮：拉状态时图标一直转，回来时转完当前这一圈再停；这次一个座位都没变，就闪一下勾（「已是最新」）。
 */
@Composable
private fun RefreshCornerButton(refreshing: Boolean, changes: SeatStatusChanges?, onRefresh: () -> Unit) {
    val angle = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(refreshing) {
        if (refreshing) {
            while (true) {
                angle.animateTo(angle.value + 360f, androidx.compose.animation.core.tween(800, easing = androidx.compose.animation.core.LinearEasing))
            }
        } else {
            // 转完这一圈落在正位，不卡在半截
            val target = kotlin.math.ceil(angle.value / 360f) * 360f
            if (target != angle.value) angle.animateTo(target, androidx.compose.animation.core.tween(((target - angle.value) / 360f * 800).toInt()))
            angle.snapTo(0f)
        }
    }
    var showCheck by remember { mutableStateOf(false) }
    val settled = changes?.settled ?: 0
    LaunchedEffect(settled) {
        if (settled > 0 && changes?.lastCount == 0) {
            showCheck = true
            try {
                kotlinx.coroutines.delay(900)
            } finally {
                // 900ms 内又刷新了一次（取消了这里）也要复位，勾不能一直挂着
                showCheck = false
            }
        } else showCheck = false
    }
    PlanCornerButton(
        if (showCheck && !refreshing) Icons.Default.Check else Icons.Default.Refresh,
        if (refreshing) "正在刷新座位状态" else "刷新座位状态",
        iconModifier = Modifier.graphicsLayer { rotationZ = angle.value },
        onClick = onRefresh,
    )
}

/** 叠在图角上的小圆按钮。 */
@Composable
private fun PlanCornerButton(
    icon: ImageVector,
    description: String,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    iconModifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    // 浅底圆钮：重绘图是浅色的，压一圈黑太重；学校原图上也看得清
    androidx.compose.foundation.layout.Box(
        modifier
            .padding(4.dp)
            .size(38.dp)
            .shadow(3.dp, CircleShape)
            .clip(CircleShape)
            .background(if (active) HEAT_GOOD else com.xjtu.toolbox.ui.components.AppCardColor)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon, contentDescription = description, modifier = iconModifier.size(20.dp),
            tint = if (active) Color.White else MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

/** 矩形合起来的外接框，四周留 6% 的边，看得出是在楼里哪个位置。 */
internal fun paddedBounds(areas: List<PlanSeat>): Rect {
    val l = areas.minOf { it.left }
    val t = areas.minOf { it.top }
    val r = areas.maxOf { it.right }
    val b = areas.maxOf { it.bottom }
    val pad = max(r - l, b - t) * 0.06f
    return Rect(l - pad, t - pad, r + pad, b + pad)
}

/**
 * 整层的平面图：学校 `/qseatuist?sp=楼层码` 给的是这一层每个矩形（区域、楼梯、出口），底图是 `楼层码.jpg`。
 * 点哪个区域就进哪个区域，比一排区域名好认得多——同学记的是「靠东边那片」，不是区域全名。
 * 学校的楼层图四周大片留白，进来时框住全部矩形那一块，捏合 / 双击随意缩放。
 */
@Composable
internal fun FloorPlanView(
    layout: SeatLayout,
    images: PlanImages,
    bounds: Rect,
    pickable: Set<String>,
    selectedArea: String?,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val primary = MiuixTheme.colorScheme.primary
    val density = LocalDensity.current
    val dim = rememberPlanDim()
    val t = remember { PlanTransform() }
    LaunchedEffect(images, bounds) { t.bind(images, images.origWidth, images.origHeight, bounds) }
    val areas = remember(layout, pickable) { layout.seats.filter { it.seatId in pickable } }

    fun areaAt(p: Offset): PlanSeat? {
        val (ix, iy) = t.toImage(p)
        fun dist(a: PlanSeat) = hypot(ix - (a.left + a.width / 2), iy - (a.top + a.height / 2))
        // 区域框之间有缝，点在缝里就取最近的那个
        return areas.firstOrNull { ix >= it.left && ix <= it.right && iy >= it.top && iy <= it.bottom }
            ?: areas.minByOrNull(::dist)?.takeIf { dist(it) < max(it.width, it.height) / 2 + with(density) { 24.dp.toPx() } / t.scale }
    }

    Canvas(
        modifier
            .onSizeChanged { t.updateViewport(it) }
            .clipToBounds()
            .planGestures(t, layout to images) { p -> areaAt(p)?.let { onPick(it.seatId) } },
    ) {
        // 超出图片的部分铺白，和学校楼层图的白底接上
        drawRect(Color.White, colorFilter = dim)
        if (!t.ready) return@Canvas
        val s = t.scale
        withTransform({
            translate(t.offsetX, t.offsetY)
            scale(s, s, pivot = Offset.Zero)
        }) {
            drawImage(
                images.base,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(images.base.width, images.base.height),
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(images.origWidth, images.origHeight),
                colorFilter = dim,
                filterQuality = FilterQuality.Medium,
            )
            // 能点的区域描一道淡边，看得出哪些块能进
            for (a in areas) drawRect(primary, Offset(a.left, a.top), Size(a.width, a.height), alpha = 0.35f, style = Stroke(1.dp.toPx() / s))
            areas.firstOrNull { it.seatId == selectedArea }?.let { a ->
                drawRect(primary.copy(alpha = 0.22f), Offset(a.left, a.top), Size(a.width, a.height))
                drawRect(primary, Offset(a.left, a.top), Size(a.width, a.height), style = Stroke(2.dp.toPx() / s))
            }
        }
    }
}


/** 缩略图停手多久后淡掉。 */
private const val MINIMAP_IDLE_MS = 2000L

/**
 * 缩略图醒着没有：地图一动（拖、缩放、转、程序聚焦）就醒，停手 [MINIMAP_IDLE_MS] 后睡。
 * 只看视野本身的变化，不管是手势还是动画带来的。
 */
@Composable
private fun rememberMinimapAwake(t: PlanTransform): Boolean {
    var awake by remember { mutableStateOf(true) }
    LaunchedEffect(t) {
        snapshotFlow { listOf(t.scaleNow, t.offsetX, t.offsetY, t.angleNow, t.spinProgress) }
            .collectLatest {
                awake = true
                kotlinx.coroutines.delay(MINIMAP_IDLE_MS)
                awake = false
            }
    }
    return awake
}

/**
 * 一个区域的座位状态变化：每次实时状态回来和上一次比，变了的记下旧状态，[progress] 从 0 走到 1——
 * 图上这些座位旧色过渡到新色、轻轻弹一下，一眼看出「哪里变了」；没变的不动。
 * [settled] 每回来一次就加一，[lastCount] 是这次变了几个：一个都没变时刷新按钮闪一下勾。
 */
@androidx.compose.runtime.Stable
class SeatStatusChanges {
    private var last: Map<String, Int>? = null
    var changed by mutableStateOf<Map<String, Int>>(emptyMap())
        private set
    val progress = androidx.compose.animation.core.Animatable(1f)
    var settled by mutableStateOf(0)
        private set
    var lastCount = 0
        private set

    suspend fun update(seats: List<PlanSeat>) {
        val now = seats.associate { it.seatId to it.status }
        val before = last
        last = now
        // 第一次（刚进区域）没有可比的，整体淡入已经交代了
        if (before == null) return
        val diff = now.mapNotNullValues { (id, status) -> before[id]?.takeIf { it != status } }
        lastCount = diff.size
        settled++
        if (diff.isEmpty()) {
            // 上一段过渡被这次刷新打断时也要收尾，不留下半截的混色和放大
            changed = emptyMap()
            progress.snapTo(1f)
            return
        }
        changed = diff
        try {
            progress.snapTo(0f)
            progress.animateTo(1f, androidx.compose.animation.core.tween(650, easing = androidx.compose.animation.core.FastOutSlowInEasing))
        } finally {
            // 被下一次刷新取消也走到这里：清掉旧过渡（changed 为空就不画过渡；这里不能再调挂起函数）
            changed = emptyMap()
        }
    }

    private inline fun <K, V, R : Any> Map<K, V>.mapNotNullValues(f: (Map.Entry<K, V>) -> R?): Map<K, R> =
        buildMap { for (e in this@mapNotNullValues) f(e)?.let { put(e.key, it) } }
}

/** 地图右上角热力下面那颗：刷新。 */
@Composable
private fun PanelCornerButtons(
    ui: SeatPlanUiState,
    selectedArea: String,
    onRefresh: (() -> Unit)?,
    /** 正在拉状态：刷新按钮自己转，这就是「在刷新」的唯一提示。 */
    refreshing: Boolean = false,
    changes: SeatStatusChanges? = null,
) {
    // 原图 / 重绘在顶栏 ⋯ 里，复位视野是点左上角缩略图：地图角上只留热力和刷新
    if (onRefresh != null) RefreshCornerButton(refreshing, changes, onRefresh)
}
