package com.xjtu.toolbox.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.EventSeat
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Dp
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
    onTap: (Offset) -> Unit,
): Modifier {
    // 手势协程只在 key 变时重启，回调要读最新的
    val latestLongPress by androidx.compose.runtime.rememberUpdatedState(onLongPress)
    val latestTap by androidx.compose.runtime.rememberUpdatedState(onTap)
    val latestAllowPan by androidx.compose.runtime.rememberUpdatedState(allowSingleFingerPanAlways)
    return planGesturesInput(t, key, { latestAllowPan }, { latestLongPress }, { latestTap })
}

private fun Modifier.planGesturesInput(
    t: PlanTransform,
    key: Any?,
    allowPanOf: () -> Boolean,
    longPressOf: () -> ((Offset) -> Unit)?,
    tapOf: () -> (Offset) -> Unit,
): Modifier = pointerInput(key) {
    val slop = 8.dp.toPx()
    val longPressMs = viewConfiguration.longPressTimeoutMillis
    val taps = TapTracker(t, slop)
    coroutineScope {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var moved = false
            var multi = false
            var longPressed = false
            var travel = Offset.Zero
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
                    t.pinchPan(event)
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
    images: PlanImages,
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
    /** 重绘时允许按视口方向转 90°。 */
    allowRotate: Boolean = true,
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
    val turns = if (scene != null && allowRotate) scene.quarterTurnsFor(transform.viewport) else 0
    // 换区域才重置视野；同一区域补图（新的 PlanImages 实例）不该把用户拖好的视野拉回全览。
    // 视口尺寸变化由 onSizeChanged -> updateViewport 保持视野中心与比例。
    LaunchedEffect(planKey, transform, scene, turns) {
        if (scene != null) {
            transform.bind(planKey, scene.map.w, scene.map.h, scene.bounds, turns, clipToHome = true)
        } else transform.bind(
            planKey,
            images.origWidth,
            images.origHeight,
            Rect(0f, 0f, images.origWidth.toFloat(), images.origHeight.toFloat()),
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
            drawRedrawnPlan(scene, transform, palette, icons, measurer, selectedSeatId, favorites, heat?.picks.orEmpty())
            return@Canvas
        }
        if (!transform.ready) return@Canvas
        val s = transform.scaleNow
        withTransform({ transform.applyTo(this) }) {
            drawPlanBitmap(images, dim)
            drawBitmapSeatStates(layout, images, dim, favorites, favColor, s)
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
    layout: SeatLayout, images: PlanImages, dim: ColorFilter?, favorites: Set<String>, favColor: Color, s: Float,
) {
    for (seat in layout.seats) {
        val topLeft = Offset(seat.left, seat.top)
        val size = Size(seat.width, seat.height)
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
private fun rememberSeatHeat(layout: SeatLayout?, heatOn: Boolean): SeatHeat? = remember(layout, heatOn) {
    layout?.takeIf { heatOn }?.seats?.let { seats ->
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
 * 平面图对手机屏幕方向的期望；平板 / 桌面端无需锁方向，宿主忽略。
 */
enum class PlanOrientation {
    /** 恢复应用默认方向策略（例如切回列表视图或页面不可见时）。 */
    Default,
    /** 遵循系统自动旋转开关：手机横拿自动进入横屏工作台。 */
    Auto,
    /** 用户手动点「横屏」按钮：强制横屏。 */
    ForceLandscape,
    /** 用户在横屏下手动点「竖屏」按钮：切回竖屏。 */
    ForcePortrait,
}

/**
 * 平面图的页面级 UI 状态：提升到 [LibraryScreen] 持有，
 * 保证横竖屏切换、折叠侧边栏、数据刷新时选中座位、热力开关与相机视野不丢失。
 */
@Stable
class SeatPlanUiState {
    val selected = mutableStateOf<String?>(null)
    val heatOn = mutableStateOf(false)
    /** 手机端手动点的方向覆盖；null 表示跟随系统自动旋转（[PlanOrientation.Auto]）。 */
    val orientationOverride = mutableStateOf<PlanOrientation?>(null)
    /** 横屏工作台右侧边栏是否收起。 */
    val sidebarCollapsed = mutableStateOf(false)
    /** 兼容旧预览调用，工作台本身不再使用独立 Dialog。 */
    val fullscreen = mutableStateOf(false)
    /** 有标注的区域默认重绘；关掉看学校原图。 */
    val redraw = mutableStateOf(true)
    /** 关掉重绘图的自动转 90°。 */
    val rotateOff = mutableStateOf(false)
    /** 与视口无关的相机变换：竖屏卡片与横屏工作台共用同一份实例。 */
    internal val transform = PlanTransform()
}

/** 底部那张卡（见 `LibraryDock`）要的平面图信息：座位、选中的那个、设施与舒适度，以及「选中并聚焦」。 */
class PlanDockContext(
    val seats: List<PlanSeat>,
    val selected: PlanSeat?,
    val hasSocket: (PlanSeat) -> Boolean,
    val comfort: Map<String, SeatComfort.Comfort>,
    /** 选中这个座位并把它移进可见区。 */
    val pick: (String) -> Unit,
)

/**
 * 竖屏平面图：地图铺满给它的整块区域。图例在左上，右上角一列圆钮（热力、刷新、原图 / 重绘、横屏）；
 * 底部那张卡由页面经 [dock] 给（我的预约、当前区域、推荐 / 已选座位），量出来的高度交给地图让位。
 *
 * @param barModifier 底部浮层的外边距（垫出悬浮底栏、导航条）
 * @param onRequestLandscape 非空时右上角给「横屏」按钮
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
    onRequestLandscape: (() -> Unit)? = null,
    state: SeatPlanUiState? = null,
    barModifier: Modifier = Modifier,
    dock: @Composable (PlanDockContext) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    // 按区域记选中：刷新座位状态后选中不丢，状态按新数据重新取
    val ui = state ?: remember { SeatPlanUiState() }
    val scope = rememberCoroutineScope()
    var selected by ui.selected
    if (state == null) LaunchedEffect(selectedArea) { selected = null }
    var heatOn by ui.heatOn
    val heat = rememberSeatHeat(layout, heatOn)
    val scene = rememberPlanScene(selectedArea, layout, images, ui)
    // 重绘时用规整后的座位（位置和图上一致），状态两份一样
    val seats = scene?.seats ?: layout?.seats.orEmpty()
    val selectedSeat = seats.firstOrNull { it.seatId == selected }
    val palette = rememberPlanPalette()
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
    // 选中的座位若被底部卡盖住，挪到可见区（缩放不变）
    LaunchedEffect(selectedSeat?.seatId) {
        val target = selectedSeat ?: return@LaunchedEffect
        kotlinx.coroutines.delay(60) // 等底部卡量出新高度
        ui.transform.reveal(target.center)
    }

    androidx.compose.foundation.layout.Box(modifier.clipToBounds().background(palette.outside)) {
        when {
            error != null -> PlanErrorBlock(error, onRetry, onShowList, Modifier.align(Alignment.Center).padding(24.dp))
            layout == null || images == null -> com.xjtu.toolbox.ui.components.LoadingState(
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
                    allowRotate = !ui.rotateOff.value,
                    // 原图和重绘图四周都用同一种底色，和页面接上
                    modifier = Modifier.fillMaxSize().background(palette.outside),
                )
                if (scene != null) PlanLegend(
                    palette,
                    Modifier.align(Alignment.TopStart).onSizeChanged { applyInsets(top = it.height) }.padding(10.dp),
                )
                Column(Modifier.align(Alignment.TopEnd).padding(6.dp), horizontalAlignment = Alignment.End) {
                    PlanCornerButton(Icons.Default.Whatshot, if (heatOn) "关掉热力图" else "热力图：看哪片空、哪里好坐", active = heatOn) {
                        heatOn = !heatOn
                    }
                    PanelCornerButtons(ui, selectedArea, onRefresh, onRequestLandscape)
                }
            }
        }
        // 已有图时的静默刷新（换区域、刷新状态）：顶上一道细进度线，不清空图
        if (loading && layout != null && error == null) LinearProgressIndicator(
            progress = null,
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
            height = 2.dp,
        )
        // 底部卡在出错、加载时也在：换区域、看预约不该被一张加载失败的图挡住
        androidx.compose.foundation.layout.Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .onSizeChanged { applyInsets(bottom = it.height) }
                .then(barModifier),
        ) {
            dock(
                PlanDockContext(
                    seats = seats,
                    selected = selectedSeat,
                    hasSocket = { seat -> scene?.hasSocket(seat) == true },
                    comfort = comfort,
                    pick = { seatId ->
                        selected = seatId
                        seats.firstOrNull { it.seatId == seatId }?.let { target -> scope.launch { ui.transform.focusOn(target.center) } }
                    },
                ),
            )
        }
    }
}

/**
 * 横屏工作台：座位图铺满主区域，筛选（楼层 / 区域 / 整层图 / 菜单）、当前预约与已选座位放在右侧边栏。
 * 直接渲染在 [LibraryScreen] 的 Scaffold 内（不再起独立 Dialog 窗口），换座确认弹窗和结果条都能正常浮在最上层。
 * 与竖屏 [SeatPlanPanel] 共用 [SeatPlanUiState.transform]，横竖屏切换与侧边栏折叠时视野保持不变。
 */
@Composable
fun SeatPlanLandscapeWorkspace(
    state: SeatPlanUiState,
    floors: List<Pair<String, String>>,
    selectedFloorCode: String,
    onSelectFloor: (String) -> Unit,
    floor: Pair<SeatLayout, PlanImages>?,
    pickableAreas: Set<String>,
    areaNames: Map<String, String>,
    selectedAreaCode: String,
    areaName: String,
    freeText: String?,
    onPickArea: (String) -> Unit,
    layout: SeatLayout?,
    images: PlanImages?,
    loading: Boolean,
    error: String?,
    onRetry: () -> Unit,
    onShowList: () -> Unit,
    favorites: Set<String>,
    onToggleFavorite: (String) -> Unit,
    canBook: Boolean,
    hasExistingBooking: Boolean,
    isBooking: Boolean,
    onBook: (String) -> Unit,
    myBooking: MyBookingInfo? = null,
    isExpiredBooking: Boolean = false,
    onBookingAction: ((label: String, url: String) -> Unit)? = null,
    onExitLandscape: (() -> Unit)? = null,
    sidebarHeaderActions: (@Composable RowScope.() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var selected by state.selected
    val heatOn by state.heatOn
    val collapsed by state.sidebarCollapsed
    val seat = layout?.seats?.firstOrNull { it.seatId == selected }
    val heat = rememberSeatHeat(layout, heatOn)
    val favoriteFreeSeats = remember(layout, favorites) {
        layout?.seats?.filter { it.available && it.seatId in favorites }.orEmpty()
    }
    val floorBounds = remember(floor) { floor?.first?.seats?.takeIf { it.isNotEmpty() }?.let(::paddedBounds) }
    val scene = rememberPlanScene(selectedAreaCode, layout, images, state)
    val switchable = pickableAreas.size > 1
    var areaOpen by remember { mutableStateOf(false) }

    fun focusSeat(seatId: String) {
        selected = seatId
        layout?.seats?.firstOrNull { it.seatId == seatId }?.let { target ->
            scope.launch {
                state.transform.focusOn(Offset(target.left + target.width / 2f, target.top + target.height / 2f))
            }
        }
    }

    BoxWithConstraints(modifier.fillMaxSize().background(com.xjtu.toolbox.ui.components.AppCardColor)) {
        // 侧栏贴着右边缘：只让右侧（挖孔 / 三键导航）和上下的系统区，左侧挖孔与它无关
        val endInsets = WindowInsets.displayCutout.union(WindowInsets.navigationBars).only(WindowInsetsSides.End)
        val endInset = endInsets.asPaddingValues().calculateEndPadding(LocalLayoutDirection.current)
        val sidebarWidth = (maxWidth * 0.32f).coerceIn(240.dp, 320.dp) + endInset
        Row(Modifier.fillMaxSize()) {
            LandscapeMapPane(
                state, layout, images, error, onRetry, onShowList, selectedAreaCode, areaName,
                favorites, onToggleFavorite, heat, scene, endInset, onExitLandscape,
            )

            // ── 右侧边栏：筛选 + 当前预约 / 已选座位 + 预约主按钮 ──
            AnimatedVisibility(
                visible = !collapsed,
                enter = expandHorizontally(expandFrom = Alignment.End) + fadeIn(),
                exit = shrinkHorizontally(shrinkTowards = Alignment.End) + fadeOut(),
            ) {
                Row(Modifier.width(sidebarWidth).fillMaxHeight()) {
                    androidx.compose.foundation.layout.Box(
                        Modifier
                            .width(1.dp)
                            .fillMaxHeight()
                            .background(MiuixTheme.colorScheme.outline.copy(alpha = 0.15f)),
                    )
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .background(com.xjtu.toolbox.ui.components.AppCardColor)
                            .statusBarsPadding()
                            .windowInsetsPadding(
                                WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Vertical),
                            )
                            .padding(end = endInset),
                    ) {
                        // 1. 顶部筛选区：空闲数 + 工具图标、区域名（独占一行）、楼层胶囊
                        LandscapeSidebarHeader(
                            freeText = freeText,
                            sidebarHeaderActions = sidebarHeaderActions,
                            areaName = areaName,
                            switchable = switchable,
                            areaOpen = areaOpen,
                            onToggleArea = { areaOpen = !areaOpen },
                            floors = floors,
                            selectedFloorCode = selectedFloorCode,
                            onSelectFloor = {
                                areaOpen = false
                                onSelectFloor(it)
                            },
                        )

                        if (loading && layout != null) {
                            LinearProgressIndicator(progress = null, modifier = Modifier.fillMaxWidth(), height = 2.dp)
                        } else {
                            androidx.compose.foundation.layout.Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(MiuixTheme.colorScheme.outline.copy(alpha = 0.15f)),
                            )
                        }

                        // 2. 中部滚动区：已选座位详情，或当前预约 + 收藏空座 + 热力推荐
                        Column(
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            // 换区域：先列名字，再给整层小图；放在滚动区里，矮屏也能全看到
                            if (areaOpen && switchable) {
                                LandscapeAreaPicker(
                                    floor, floorBounds, pickableAreas, areaNames, selectedAreaCode,
                                    onPick = { areaOpen = false; onPickArea(it) },
                                )
                            }
                            if (seat != null) {
                                LandscapeSeatDetail(
                                    seat, favorites, onToggleFavorite, { selected = null },
                                    heat, hasExistingBooking, canBook, myBooking,
                                )
                            } else {
                                LandscapeIdleHints(
                                    myBooking, isExpiredBooking, canBook, isBooking, onBookingAction,
                                    favoriteFreeSeats, heat, ::focusSeat,
                                )
                            }
                        }

                        // 3. 底部固定操作区
                        if (seat != null && seat.available && canBook) {
                            androidx.compose.foundation.layout.Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                            ) {
                                Button(
                                    onClick = { onBook(seat.seatId) },
                                    enabled = !isBooking && !loading,
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColorsPrimary(),
                                ) {
                                    val label = when {
                                        isBooking -> "提交中…"
                                        hasExistingBooking -> "换座"
                                        else -> "预约"
                                    }
                                    Text(label, color = MiuixTheme.colorScheme.onPrimary)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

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

/** 横屏工作台左侧主区域：座位图铺满，叠热力开关、右上角按钮组。 */
@Composable
private fun RowScope.LandscapeMapPane(
    state: SeatPlanUiState,
    layout: SeatLayout?,
    images: PlanImages?,
    error: String?,
    onRetry: () -> Unit,
    onShowList: () -> Unit,
    selectedAreaCode: String,
    areaName: String,
    favorites: Set<String>,
    onToggleFavorite: (String) -> Unit,
    heat: SeatHeat?,
    scene: PlanScene?,
    endInset: Dp,
    onExitLandscape: (() -> Unit)?,
) {
    val scope = rememberCoroutineScope()
    var selected by state.selected
    var heatOn by state.heatOn
    var collapsed by state.sidebarCollapsed
    androidx.compose.foundation.layout.Box(
        Modifier
            .weight(1f)
            .fillMaxHeight()
            .background(Color(0xFF8A6A45)),
    ) {
        when {
            error != null -> PlanErrorBlock(
                error, onRetry, onShowList,
                Modifier
                    .fillMaxSize()
                    .background(com.xjtu.toolbox.ui.components.AppCardColor)
                    .padding(24.dp),
                Arrangement.Center,
            )
            layout == null || images == null -> com.xjtu.toolbox.ui.components.LoadingState(
                message = "正在加载平面图…",
                modifier = Modifier.fillMaxSize().background(com.xjtu.toolbox.ui.components.AppCardColor),
            )
            else -> {
                SeatPlanView(
                    layout = layout,
                    images = images,
                    planKey = selectedAreaCode,
                    transform = state.transform,
                    selectedSeatId = selected,
                    favorites = favorites,
                    onSelect = { picked ->
                        selected = picked?.seatId
                        // 侧栏收起时点到座位自动展开，方便立刻看详情与预约
                        if (picked != null && collapsed) collapsed = false
                    },
                    onToggleFavorite = onToggleFavorite,
                    heat = heat,
                    allowSingleFingerPanAlways = true,
                    scene = scene,
                    allowRotate = !state.rotateOff.value,
                    modifier = Modifier.fillMaxSize().clipToBounds(),
                )
                if (scene != null) PlanLegend(
                    rememberPlanPalette(),
                    Modifier
                        .align(Alignment.BottomStart)
                        .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Start + WindowInsetsSides.Bottom))
                        .padding(10.dp),
                )
                // 左上角：热力图开关（避开挖孔与状态栏）；侧栏收起时把区域名补在旁边
                Row(
                    Modifier
                        .align(Alignment.TopStart)
                        .statusBarsPadding()
                        .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Start))
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HeatToggle(on = heatOn, onImage = true) { heatOn = !heatOn }
                    if (collapsed && areaName.isNotBlank()) Text(
                        areaName,
                        style = MiuixTheme.textStyles.footnote1,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.Black.copy(alpha = 0.38f))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }

        // 右上角浮层按钮组：复位、折叠/展开侧栏、切回竖屏（仅手机端）
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(end = if (collapsed) endInset else 0.dp)
                .padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (layout != null && images != null && state.transform.zoomedIn) {
                PlanCornerButton(Icons.Default.CenterFocusStrong, "复位视野") {
                    scope.launch { state.transform.animateToHome() }
                }
            }
            if (layout != null && images != null) RedrawCornerButtons(state, selectedAreaCode)
            PlanCornerButton(
                icon = if (collapsed) Icons.Default.ChevronLeft else Icons.Default.ChevronRight,
                description = if (collapsed) "展开侧边栏" else "收起侧边栏",
            ) {
                collapsed = !collapsed
            }
            if (onExitLandscape != null) {
                PlanCornerButton(Icons.Default.FullscreenExit, "切回竖屏") {
                    onExitLandscape()
                }
            }
        }
    }
}

/** 侧栏顶部：空闲数 + 工具图标、区域名（能换就带 ▾）、楼层胶囊。 */
@Composable
private fun LandscapeSidebarHeader(
    freeText: String?,
    sidebarHeaderActions: (@Composable RowScope.() -> Unit)?,
    areaName: String,
    switchable: Boolean,
    areaOpen: Boolean,
    onToggleArea: () -> Unit,
    floors: List<Pair<String, String>>,
    selectedFloorCode: String,
    onSelectFloor: (String) -> Unit,
) {
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val primary = MiuixTheme.colorScheme.primary
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        if (freeText != null || sidebarHeaderActions != null) Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 「空闲 128 / 260」拆两行：旁边三颗按钮占去大半宽度
            Text(
                freeText.orEmpty().replaceFirst(' ', '\n'),
                style = MiuixTheme.textStyles.footnote1,
                color = muted,
                maxLines = 2,
                softWrap = false,
                modifier = Modifier.weight(1f),
            )
            sidebarHeaderActions?.invoke(this)
        }
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable(enabled = switchable, onClick = onToggleArea)
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                areaName.ifBlank { "选择区域" },
                style = MiuixTheme.textStyles.body1,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (switchable) {
                val turn by androidx.compose.animation.core.animateFloatAsState(
                    if (areaOpen) 180f else 0f,
                    label = "landscapeAreaChevron",
                )
                Icon(
                    Icons.Default.ExpandMore,
                    contentDescription = if (areaOpen) "收起" else "换区域",
                    tint = primary,
                    modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = turn },
                )
            }
        }

        // 楼层横向胶囊切换
        if (floors.size > 1) {
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                floors.forEach { (code, label) ->
                    val active = code == selectedFloorCode
                    Text(
                        label,
                        style = MiuixTheme.textStyles.footnote1,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        color = if (active) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (active) primary else MiuixTheme.colorScheme.onSurface.copy(alpha = 0.06f))
                            .clickable { if (!active) onSelectFloor(code) }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
        }
    }
}

/** 换区域：先列名字，再给整层小图。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LandscapeAreaPicker(
    floor: Pair<SeatLayout, PlanImages>?,
    floorBounds: Rect?,
    pickableAreas: Set<String>,
    areaNames: Map<String, String>,
    selectedAreaCode: String,
    onPick: (String) -> Unit,
) {
    val primary = MiuixTheme.colorScheme.primary
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        pickableAreas.forEach { code ->
            val active = code == selectedAreaCode
            Text(
                areaNames[code] ?: code,
                style = MiuixTheme.textStyles.footnote1,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                color = if (active) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSurface,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (active) primary else MiuixTheme.colorScheme.onSurface.copy(alpha = 0.06f))
                    .clickable { onPick(code) }
                    .padding(horizontal = 10.dp, vertical = 7.dp),
            )
        }
    }
    if (floor != null && floorBounds != null) FloorPlanView(
        layout = floor.first,
        images = floor.second,
        bounds = floorBounds,
        pickable = pickableAreas,
        selectedArea = selectedAreaCode,
        onPick = onPick,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .height(140.dp),
    )
}

/** 侧栏里已选座位的详情：座位号 + 收藏 / 取消选中、状态、好坐程度、已有预约提示。 */
@Composable
private fun LandscapeSeatDetail(
    seat: PlanSeat,
    favorites: Set<String>,
    onToggleFavorite: (String) -> Unit,
    onClear: () -> Unit,
    heat: SeatHeat?,
    hasExistingBooking: Boolean,
    canBook: Boolean,
    myBooking: MyBookingInfo?,
) {
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val isFav = seat.seatId in favorites
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            seat.seatId,
            style = MiuixTheme.textStyles.title2,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(
            onClick = {
                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                onToggleFavorite(seat.seatId)
            },
            modifier = Modifier.size(34.dp),
        ) {
            Icon(
                if (isFav) Icons.Default.Star else Icons.Default.StarBorder,
                contentDescription = if (isFav) "取消收藏" else "收藏座位",
                tint = if (isFav) MiuixTheme.colorScheme.primaryVariant else muted,
                modifier = Modifier.size(20.dp),
            )
        }
        IconButton(
            onClick = onClear,
            modifier = Modifier.size(32.dp),
        ) {
            Icon(
                Icons.Default.Close,
                contentDescription = "取消选中",
                tint = muted,
                modifier = Modifier.size(18.dp),
            )
        }
    }
    Text(
        planStatusLabel(seat.status),
        style = MiuixTheme.textStyles.body2,
        color = if (seat.available) MiuixTheme.colorScheme.primary else muted,
        fontWeight = FontWeight.Medium,
    )
    heat?.comfort?.get(seat.seatId)?.takeIf { seat.available }?.let {
        Text(it.label, style = MiuixTheme.textStyles.footnote1, color = HEAT_GOOD)
    }
    if (hasExistingBooking && seat.available && canBook) {
        val bookedSeat = myBooking?.seatId
        Text(
            if (bookedSeat != null) "当前已预约 $bookedSeat" else "当前已有预约",
            style = MiuixTheme.textStyles.footnote2,
            color = muted,
        )
    }
}

/** 没选座时侧栏里的内容：当前预约卡、本区收藏空座、热力推荐座，都没有就给操作提示。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LandscapeIdleHints(
    myBooking: MyBookingInfo?,
    isExpiredBooking: Boolean,
    canBook: Boolean,
    isBooking: Boolean,
    onBookingAction: ((label: String, url: String) -> Unit)?,
    favoriteFreeSeats: List<PlanSeat>,
    heat: SeatHeat?,
    focusSeat: (String) -> Unit,
) {
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    // 当前预约紧凑卡
    if (myBooking != null) {
        CompactBookingCard(
            booking = myBooking,
            isExpired = isExpiredBooking,
            canBook = canBook,
            isBooking = isBooking,
            onAction = onBookingAction,
        )
    }
    // 本区收藏空座快捷定位
    if (favoriteFreeSeats.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "本区收藏空座",
                style = MiuixTheme.textStyles.footnote1,
                color = muted,
                fontWeight = FontWeight.Medium,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                favoriteFreeSeats.take(6).forEach { fav ->
                    Text(
                        "★ ${fav.seatId}",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.primaryVariant,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(MiuixTheme.colorScheme.primaryVariant.copy(alpha = 0.14f))
                            .clickable { focusSeat(fav.seatId) }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
    // 热力推荐座
    val picks = heat?.picks?.take(3).orEmpty()
    if (picks.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "推荐空座",
                style = MiuixTheme.textStyles.footnote1,
                color = muted,
                fontWeight = FontWeight.Medium,
            )
            picks.forEach { pick ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(HEAT_GOOD.copy(alpha = 0.10f))
                        .clickable { focusSeat(pick.seatId) }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Text("推荐 ${pick.seatId}", style = MiuixTheme.textStyles.body2, color = HEAT_GOOD, fontWeight = FontWeight.Bold)
                    heat?.comfort?.get(pick.seatId)?.let {
                        Text(it.label, style = MiuixTheme.textStyles.footnote2, color = muted)
                    }
                }
            }
        }
    } else if (myBooking == null && favoriteFreeSeats.isEmpty()) {
        Text("点选座位", style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.Bold)
        Text("双指缩放或拖动地图，点按空座即可预约", style = MiuixTheme.textStyles.footnote1, color = muted)
    }
}

/** 侧边栏里的紧凑当前预约卡片。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompactBookingCard(
    booking: MyBookingInfo,
    isExpired: Boolean,
    canBook: Boolean,
    isBooking: Boolean,
    onAction: ((label: String, url: String) -> Unit)?,
) {
    val active = !isExpired
    val accent = if (active) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantSummary
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(accent.copy(alpha = if (active) 0.10f else 0.06f))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Default.EventSeat, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    buildString { append("当前预约"); booking.seatId?.let { append(" $it") } },
                    style = MiuixTheme.textStyles.body2,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                val sub = buildString {
                    booking.area?.let { append(it) }
                    booking.statusText?.let { if (isNotEmpty()) append(" · "); append(it) }
                }
                if (sub.isNotBlank()) {
                    Text(sub, style = MiuixTheme.textStyles.footnote2, color = muted, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
            }
        }
        val actions = if (isExpired) null else booking.actionUrls
        if (canBook && !actions.isNullOrEmpty() && onAction != null) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                actions.filter { (label, _) -> "换座" !in label }.forEach { (label, url) ->
                    Button(
                        onClick = { onAction(label, url) },
                        enabled = !isBooking,
                        colors = ButtonDefaults.buttonColors(
                            color = if ("取消" in label) MiuixTheme.colorScheme.errorContainer
                            else MiuixTheme.colorScheme.primary.copy(alpha = 0.15f),
                        ),
                        insideMargin = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(28.dp),
                    ) {
                        Text(label, style = MiuixTheme.textStyles.footnote2)
                    }
                }
            }
        }
    }
}

/** 兼容现有桌面截图预览（`RenderCampusExperience`）：直接委托给 [SeatPlanLandscapeWorkspace]。 */
@Composable
fun SeatPlanFullscreenContent(
    state: SeatPlanUiState,
    layout: SeatLayout,
    images: PlanImages,
    areaName: String,
    freeText: String?,
    favorites: Set<String>,
    canBook: Boolean,
    isBooking: Boolean,
    loading: Boolean,
    onBook: (String) -> Unit,
    onToggleFavorite: (String) -> Unit,
) {
    SeatPlanLandscapeWorkspace(
        state = state,
        floors = emptyList(),
        selectedFloorCode = "",
        onSelectFloor = {},
        floor = null,
        pickableAreas = emptySet(),
        areaNames = emptyMap(),
        selectedAreaCode = "",
        areaName = areaName,
        freeText = freeText,
        onPickArea = {},
        layout = layout,
        images = images,
        loading = loading,
        error = null,
        onRetry = {},
        onShowList = {},
        favorites = favorites,
        onToggleFavorite = onToggleFavorite,
        canBook = canBook,
        hasExistingBooking = false,
        isBooking = isBooking,
        onBook = onBook,
        onExitLandscape = { state.fullscreen.value = false },
    )
}

/**
 * 热力图开关：一枚带字的胶囊，放在座位卡顶上最显眼的位置。关着是描边，开着是实心绿；
 * 浮在图上时（横屏工作台）关着的底色换成半透明黑，压得住图。
 */
@Composable
private fun HeatToggle(
    on: Boolean,
    modifier: Modifier = Modifier,
    onImage: Boolean = false,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(50)
    val offBg = if (onImage) Color.Black.copy(alpha = 0.4f) else Color.Transparent
    val bg by androidx.compose.animation.animateColorAsState(if (on) HEAT_GOOD else offBg, label = "heatToggleBg")
    val fg = if (on || onImage) Color.White else HEAT_GOOD
    Row(
        modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, if (on || onImage) Color.Transparent else HEAT_GOOD.copy(alpha = 0.75f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Whatshot, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
        Spacer(Modifier.size(4.dp))
        Text(
            if (on) "热力图已开" else "热力图",
            color = fg,
            style = MiuixTheme.textStyles.footnote1,
            fontWeight = FontWeight.Bold,
        )
    }
}

/** 当前区域的重绘场景：有标注且开着重绘才有，否则 null（退回原图）。 */
@Composable
private fun rememberPlanScene(area: String, layout: SeatLayout?, images: PlanImages?, ui: SeatPlanUiState): PlanScene? {
    val on = ui.redraw.value
    return remember(area, layout, images, on) { if (on && layout != null) planSceneOf(area, layout, images) else null }
}

/** 有标注的区域：「原图 / 重绘」切换；重绘转了 90° 时再给一个「转回原方向」。 */
@Composable
private fun RedrawCornerButtons(ui: SeatPlanUiState, area: String) {
    if (planMapOf(area) == null) return
    var redraw by ui.redraw
    var rotateOff by ui.rotateOff
    if (redraw && (ui.transform.quarterTurns != 0 || rotateOff)) {
        PlanCornerButton(
            Icons.Default.ScreenRotation,
            if (rotateOff) "按屏幕方向自动旋转" else "转回原方向",
            active = rotateOff,
        ) { rotateOff = !rotateOff }
    }
    PlanCornerButton(
        if (redraw) Icons.Default.Image else Icons.Default.Map,
        if (redraw) "看学校原图" else "看重绘图",
    ) { redraw = !redraw }
}

/** 叠在图角上的小圆按钮。 */
@Composable
private fun PlanCornerButton(
    icon: ImageVector,
    description: String,
    modifier: Modifier = Modifier,
    active: Boolean = false,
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
            icon, contentDescription = description, modifier = Modifier.size(20.dp),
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


/** 竖屏地图右上角那一列：复位视野、原图 / 重绘、横屏查看、刷新。 */
@Composable
private fun PanelCornerButtons(
    ui: SeatPlanUiState,
    selectedArea: String,
    onRefresh: (() -> Unit)?,
    onRequestLandscape: (() -> Unit)?,
) {
    val scope = rememberCoroutineScope()
    Column {
        if (onRefresh != null) PlanCornerButton(Icons.Default.Refresh, "刷新座位状态", onClick = onRefresh)
        RedrawCornerButtons(ui, selectedArea)
        if (onRequestLandscape != null) {
            // 已经强制横屏但窗口太窄、工作台没起来时，这个按钮要能切回竖屏
            val forcedLandscape = ui.orientationOverride.value == PlanOrientation.ForceLandscape
            PlanCornerButton(
                if (forcedLandscape) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                if (forcedLandscape) "退出横屏" else "横屏查看",
            ) { onRequestLandscape() }
        }
        if (ui.transform.zoomedIn) {
            PlanCornerButton(Icons.Default.CenterFocusStrong, "复位视野") {
                scope.launch { ui.transform.animateToHome() }
            }
        }
    }
}
