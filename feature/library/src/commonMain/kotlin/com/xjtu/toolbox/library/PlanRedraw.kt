package com.xjtu.toolbox.library

import com.xjtu.toolbox.ui.theme.AppFontFamily
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocalDrink
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.DoorFront
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Wc
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.VectorPainter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/** 重绘平面图的配色：浅色 / 深色各一套，状态色和 App 主色一致。 */
@Immutable
internal class PlanPalette(
    val outside: Color,
    val room: Color,
    val roomLine: Color,
    val voidFill: Color,
    val table: Color,
    val tableLine: Color,
    val free: Color,
    val used: Color,
    val booked: Color,
    val bookedFill: Color,
    val mineFill: Color,
    val mineText: Color,
    val shelf: Color,
    val shelfLine: Color,
    val pillar: Color,
    val sofa: Color,
    val sofaLine: Color,
    val wall: Color,
    val window: Color,
    val heatLow: Color,
    val heatHigh: Color,
    val badge: Color,
    val text: Color,
    val muted: Color,
    val seatText: Color,
    val seatTextDim: Color,
    val primary: Color,
    val star: Color,
    val socket: Color,
)

@Composable
internal fun rememberPlanPalette(): PlanPalette {
    val dark = com.xjtu.toolbox.ui.theme.LocalIsDarkTheme.current
    val primary = MiuixTheme.colorScheme.primary
    return remember(dark, primary) {
        if (!dark) PlanPalette(
            outside = Color(0xFFF2F3F5), room = Color.White, roomLine = Color(0xFFDDE0E6), voidFill = Color(0xFFE9EBEF),
            table = Color(0xFFEEE6D8), tableLine = Color(0xFFDCCFB9),
            free = Color(0xFF2EBD6B), used = Color(0xFFC9CDD4), booked = Color(0xFFF5A623), bookedFill = Color(0xFFFFF3DC),
            mineFill = Color(0xFFFFD54F), mineText = Color(0xFF1F1A00),
            shelf = Color(0xFFE9EBEF), shelfLine = Color(0xFFD3D7DE), pillar = Color(0xFFB9BEC7),
            sofa = Color(0xFFF1EEF7), sofaLine = Color(0xFFDAD3E8), wall = Color(0xFFB0B5BE), window = Color(0xFF8EC5FF),
            heatLow = Color(0xFFDDF4E6), heatHigh = Color(0xFFFADBD5),
            badge = Color.White, text = Color(0xFF1A1A1A), muted = Color(0xFF8A8A8E),
            seatText = Color.White, seatTextDim = Color(0xFF5F646C),
            primary = primary, star = Color(0xFFFFB400), socket = Color(0xFFF5A623),
        ) else PlanPalette(
            outside = Color(0xFF0E0E10), room = Color(0xFF1C1C1E), roomLine = Color(0xFF303034), voidFill = Color(0xFF151517),
            table = Color(0xFF35312B), tableLine = Color(0xFF443E35),
            free = Color(0xFF2BB765), used = Color(0xFF45454A), booked = Color(0xFFE79B1E), bookedFill = Color(0xFF3A2E17),
            mineFill = Color(0xFFE6B800), mineText = Color(0xFF1F1A00),
            shelf = Color(0xFF2A2A2D), shelfLine = Color(0xFF3A3A3E), pillar = Color(0xFF5A5A60),
            sofa = Color(0xFF2B2833), sofaLine = Color(0xFF3A3546), wall = Color(0xFF55555B), window = Color(0xFF3D79B8),
            heatLow = Color(0xFF173726), heatHigh = Color(0xFF4A2520),
            badge = Color(0xFF2C2C2E), text = Color(0xFFF2F2F7), muted = Color(0xFF8E8E93),
            seatText = Color.White, seatTextDim = Color(0xFFA0A0A6),
            primary = primary, star = Color(0xFFFFC233), socket = Color(0xFFE79B1E),
        )
    }
}

/** 地图上不画的设施点（数据保留）。 */
private val UNMARKED_POIS = setOf("stairs", "elevator")

/**
 * 设施图标：在 Composable 里取好 painter，画的时候直接用。设施只画图标、不写字，所以几种图标要一眼分得开：
 * 入口是「箭头进门」（不用 MeetingRoom——那是 App 里「空闲教室」的图标），侧门是一扇门。
 */
internal class PlanIcons(
    val entrance: VectorPainter,
    val door: VectorPainter,
    val toilet: VectorPainter,
    val water: VectorPainter,
    val other: VectorPainter,
)

@Composable
internal fun rememberPlanIcons() = PlanIcons(
    rememberVectorPainter(Icons.AutoMirrored.Filled.Login),
    rememberVectorPainter(Icons.Default.DoorFront),
    rememberVectorPainter(Icons.Default.Wc),
    rememberVectorPainter(Icons.Default.LocalDrink),
    rememberVectorPainter(Icons.Default.Place),
)

private fun PlanIcons.of(kind: String) = when (kind) {
    "entrance" -> entrance
    "door" -> door
    "toilet" -> toilet
    "water" -> water
    else -> other
}

/** 缩放分层：按座位在屏幕上的实际大小切，不按缩放倍数，各区域底图分辨率不同也一致。 */
internal enum class PlanLod { Overview, Mid, Detail }

internal fun PlanScene.lodAt(scale: Float, density: Float): PlanLod {
    val seatPx = unit * 0.8f * scale
    return when {
        seatPx >= 18f * density -> PlanLod.Detail
        seatPx >= 8f * density -> PlanLod.Mid
        else -> PlanLod.Overview
    }
}

/** 进入 [PlanLod.Detail] 所需的缩放比（全景下点击时放大到这里）。 */
internal fun PlanScene.detailScale(density: Float): Float = 20f * density / (unit * 0.8f)

/**
 * 画重绘的平面图。图形层（房间 → 墙窗 → 物件 → 桌 → 座位）随 [t] 缩放旋转；
 * 文字、设施图标、推荐气泡这些在屏幕空间画，大小恒定、始终正向。
 */
internal fun DrawScope.drawRedrawnPlan(
    scene: PlanScene,
    t: PlanTransform,
    pal: PlanPalette,
    icons: PlanIcons,
    measurer: TextMeasurer,
    selectedSeatId: String?,
    favorites: Set<String>,
    picks: List<PlanSeat>,
    /** 座位状态的显出程度：0 = 状态还没回来（画成无状态），1 = 实时状态。 */
    statusFade: Float = 1f,
    /** 这次刷新状态变了的座位（座号 → 旧状态）与过渡进度：旧色过渡到新色，同时轻轻弹一下。 */
    changes: Map<String, Int> = emptyMap(),
    changeT: Float = 1f,
    /** 当前区域内「我的预约 / 使用中 / 暂离」座位号：优先级低于选中态，高于普通状态。 */
    mySeatId: String? = null,
) {
    drawRect(pal.outside)
    if (!t.ready) return
    val px = 1f / t.scaleNow
    val lod = scene.lodAt(t.scaleNow, density)
    withTransform({ t.applyTo(this) }) {
        drawPlanStructure(scene, pal, px)
        drawPlanFurniture(scene, pal, lod, px)
        drawPlanSeats(scene, pal, lod, px, selectedSeatId, statusFade, changes, changeT, mySeatId)
    }
    drawPlanLabels(scene, t, pal, lod, measurer, selectedSeatId, statusFade, mySeatId)
    drawPlanMarkers(scene, t, pal, lod, icons, measurer, selectedSeatId, favorites, picks)
}

/** 缩略图：只画房间、墙、桌和座位点（全景那一档），不画字和图标；[t] 是缩略图自己的变换。 */
internal fun DrawScope.drawPlanOverview(scene: PlanScene, t: PlanTransform, pal: PlanPalette) {
    if (!t.ready) return
    val px = 1f / t.scaleNow
    withTransform({ t.applyTo(this) }) {
        drawPlanStructure(scene, pal, px)
        drawPlanFurniture(scene, pal, PlanLod.Overview, px)
        drawPlanSeats(scene, pal, PlanLod.Overview, px, null)
    }
}

private fun DrawScope.drawPlanStructure(scene: PlanScene, pal: PlanPalette, px: Float) {
    for (room in scene.rooms) {
        val path = room.toPath()
        drawPath(path, pal.room)
        drawPath(path, pal.roomLine, style = Stroke(1.5f * density * px, join = StrokeJoin.Round))
    }
    for (v in scene.voids) drawPath(v.toPath(), pal.voidFill)
    for (w in scene.map.windows) if (w.size >= 4) {
        drawLine(pal.window, Offset(w[0], w[1]), Offset(w[2], w[3]), 3f * density * px, StrokeCap.Round)
    }
    for (w in scene.map.walls) {
        val pts = w.chunked(2).filter { it.size == 2 }.map { (x, y) -> Offset(x, y) }
        for (i in 0 until pts.size - 1) drawLine(pal.wall, pts[i], pts[i + 1], 2.5f * density * px, StrokeCap.Round)
    }
}

private fun DrawScope.drawPlanFurniture(scene: PlanScene, pal: PlanPalette, lod: PlanLod, px: Float) {
    scene.map.objects.forEachIndexed { i, o ->
        val poly = scene.objects[i]
        if (poly.size < 3) return@forEachIndexed
        val (fill, line) = when (o.k) {
            "pillar" -> pal.pillar to pal.pillar
            "sofa" -> pal.sofa to pal.sofaLine
            else -> pal.shelf to pal.shelfLine
        }
        val path = poly.toPath()
        drawPath(path, fill)
        drawPath(path, line, style = Stroke(1f * density * px, join = StrokeJoin.Round))
    }
    // 桌子：细看时统一木色，远看按上座率从绿到红，哪片空一眼就知道
    scene.tables.forEachIndexed { i, poly ->
        if (poly.size < 3) return@forEachIndexed
        val path = poly.toPath()
        val fill = if (lod == PlanLod.Detail) pal.table else lerp(pal.heatLow, pal.heatHigh, scene.occupancy(i))
        drawPath(path, fill)
        if (lod == PlanLod.Detail) drawPath(path, pal.tableLine, style = Stroke(1f * density * px, join = StrokeJoin.Round))
    }
}

private fun DrawScope.drawPlanSeats(
    scene: PlanScene, pal: PlanPalette, lod: PlanLod, px: Float, selectedSeatId: String?, fade: Float = 1f,
    changes: Map<String, Int> = emptyMap(), changeT: Float = 1f, mySeatId: String? = null,
) {
    val u = scene.unit
    for (seat in scene.seats) {
        val c = seat.center
        val selected = seat.seatId == selectedSeatId
        val isMine = !selected && seat.seatId == mySeatId
        val old = if (changeT < 1f && !selected) changes[seat.seatId] else null
        // 变了的座位弹一下：放大到 1.25 倍再落回
        val bump = if (old != null) 1f + 0.25f * sin(PI.toFloat() * changeT) else 1f
        val side = (if (lod == PlanLod.Overview) u * 0.5f else u * 0.8f) * bump
        val corner = CornerRadius(if (lod == PlanLod.Overview) side / 2 else side * 0.28f)
        val angle = scene.seatAngle[seat.seatId] ?: 0f
        withTransform({ if (angle != 0f) rotate(angle, c) }) {
            val tl = Offset(c.x - side / 2, c.y - side / 2)
            // 状态还没回来：先画一层无状态的灰座，实时状态在上面淡入
            if (fade < 1f && !selected) drawRoundRect(pal.used.copy(alpha = 0.4f * (1f - fade)), tl, Size(side, side), corner)
            // 状态刚变：旧状态淡出、新状态淡入
            if (old != null) drawSeatMark(old, tl, Size(side, side), corner, density * px, pal, cross = lod != PlanLod.Overview, alpha = fade * (1f - changeT), isMine = isMine)
            if (fade > 0f || selected || isMine) drawSeatMark(
                if (selected) null else seat.status, tl, Size(side, side), corner,
                density * px, pal, cross = lod != PlanLod.Overview,
                alpha = if (selected) 1f else if (isMine && fade <= 0f) 1f else fade * if (old != null) changeT else 1f,
                isMine = isMine,
            )
        }
        // 椅背：背离桌子一侧的短横条，看得出朝哪边坐
        if (lod == PlanLod.Detail) scene.backrest[seat.seatId]?.let { b ->
            val bc = c + b * (side * 0.64f)
            val n = Offset(-b.y, b.x) * (side * 0.32f)
            val col = when {
                selected -> pal.primary
                isMine -> pal.mineFill
                seat.status == PlanSeat.FREE -> pal.free
                seat.status == PlanSeat.BOOKED -> pal.booked
                else -> pal.used
            }
            drawLine(lerp(pal.used, col, if (selected || isMine) 1f else fade).copy(alpha = 0.55f), bc - n, bc + n, side * 0.16f, StrokeCap.Round)
        }
    }
}

private fun DrawScope.drawPlanLabels(
    scene: PlanScene, t: PlanTransform, pal: PlanPalette, lod: PlanLod, measurer: TextMeasurer, selectedSeatId: String?,
    fade: Float = 1f, mySeatId: String? = null,
) {
    val s = t.scaleNow
    val u = scene.unit
    // ── 屏幕空间 ──
    val view = Rect(0f, 0f, size.width, size.height)
    val labelStyle = TextStyle(fontFamily = AppFontFamily, fontWeight = FontWeight.SemiBold)
    if (lod != PlanLod.Overview) scene.map.objects.forEachIndexed { i, o ->
        val label = o.label ?: return@forEachIndexed
        // 同一处还放了设施图标：图标就代表它，不再写字（图标会盖住居中的字）
        if (scene.map.pois.any { p -> p.k == o.k && p.k !in UNMARKED_POIS && inPolygon(Offset(p.x, p.y), scene.objects[i]) }) return@forEachIndexed
        val poly = scene.objects[i]
        if (poly.isEmpty()) return@forEachIndexed
        val box = poly.map { t.toScreen(it) }.let { pts ->
            Rect(pts.minOf { it.x }, pts.minOf { it.y }, pts.maxOf { it.x }, pts.maxOf { it.y })
        }
        if (!view.overlaps(box)) return@forEachIndexed
        val m = measurer.measure(label, labelStyle.copy(color = pal.muted, fontSize = 11.sp))
        // 写不进物件里（窄书架、小柱子）就不写，免得一排标签叠在一起
        if (m.size.width > box.width - 4f * density || m.size.height > box.height) return@forEachIndexed
        val c = box.center
        drawText(m, topLeft = Offset(c.x - m.size.width / 2f, c.y - m.size.height / 2f))
    }
    if (lod == PlanLod.Detail) {
        val side = u * 0.8f * s
        val fs = min(side * 0.42f, 13f * density)
        for (seat in scene.seats) {
            val c = t.toScreen(seat.center)
            if (c.x < -side || c.y < -side || c.x > size.width + side || c.y > size.height + side) continue
            val isSelected = seat.seatId == selectedSeatId
            val isMine = !isSelected && seat.seatId == mySeatId
            // 状态没回来时座号一律按暗字写，免得在灰座上看着像空座
            val textColor = when {
                isSelected -> pal.seatText
                isMine -> pal.mineText
                seat.status == PlanSeat.FREE && fade > 0.5f -> pal.seatText
                else -> pal.seatTextDim
            }
            val m = measurer.measure(
                scene.shortIds[seat.seatId] ?: seat.seatId,
                labelStyle.copy(color = textColor, fontSize = fs.toSp()),
            )
            drawText(m, topLeft = Offset(c.x - m.size.width / 2f, c.y - m.size.height / 2f))
        }
        scene.map.tables.forEachIndexed { i, shape ->
            if (!scene.tableHasSocket(i)) return@forEachIndexed
            shape.socketAnchors(u).forEach { a -> drawSocket(t.toScreen(a), pal) }
        }
    }
}

private fun DrawScope.drawPlanMarkers(
    scene: PlanScene, t: PlanTransform, pal: PlanPalette, lod: PlanLod, icons: PlanIcons,
    measurer: TextMeasurer, selectedSeatId: String?, favorites: Set<String>, picks: List<PlanSeat>,
) {
    val s = t.scaleNow
    val u = scene.unit
    if (lod != PlanLod.Overview) {
        val side = u * 0.8f * s
        for (seat in scene.seats) if (seat.seatId in favorites) {
            val c = t.toScreen(seat.center)
            drawStar(Offset(c.x + side * 0.45f, c.y - side * 0.45f), 5.5f * density, pal)
        }
    }
    scene.seats.firstOrNull { it.seatId == selectedSeatId }?.let { seat ->
        val c = t.toScreen(seat.center)
        val r = u * (if (lod == PlanLod.Overview) 0.5f else 0.8f) * s / 2 + 5f * density
        drawCircle(pal.primary, r, c, style = Stroke(2.5f * density))
    }
    // 楼梯、电梯不标：选座用不上，只有一枚图标时还容易被当成入口
    for (poi in scene.map.pois) if (poi.k !in UNMARKED_POIS) drawPoi(poi, t, pal, icons, measurer)
    picks.forEachIndexed { i, seat -> drawPin(t.toScreen(seat.center), i + 1, pal, measurer) }
}

/**
 * 一个座位的状态标记，地图和图例共用：[status] 为 null 表示选中。[k] 是线宽单位（屏幕上 1dp 对应的绘制长度）。
 * 预约实线描边、暂离虚线描边、不可用淡灰加 ×（[cross] 为假时不画，全景点太小）。
 */
private fun DrawScope.drawSeatMark(
    status: Int?, tl: Offset, sz: Size, corner: CornerRadius, k: Float, pal: PlanPalette, cross: Boolean,
    /** 整个标记的不透明度（状态淡入用）。 */
    alpha: Float = 1f,
    /** 是否为当前账号自己预约/入座/暂离的座位（仅在非选中态生效：黄色实心填充，保留原有实线/虚线橙框）。 */
    isMine: Boolean = false,
) {
    fun Color.a() = copy(alpha = this.alpha * alpha)
    val base = when {
        status == null -> pal.primary
        isMine -> pal.mineFill
        status == PlanSeat.FREE -> pal.free
        status == PlanSeat.BOOKED -> pal.bookedFill
        status == PlanSeat.CANCELLED -> pal.used.copy(alpha = 0.45f)
        else -> pal.used
    }
    drawRoundRect(base.a(), tl, sz, corner)
    when (status) {
        PlanSeat.BOOKED -> drawRoundRect(pal.booked.a(), tl, sz, corner, style = Stroke(1.4f * k))
        PlanSeat.LEAVE -> drawRoundRect(
            pal.booked.a(), tl, sz, corner,
            style = Stroke(1.4f * k, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f * k, 2f * k))),
        )
        PlanSeat.CANCELLED -> if (cross) {
            val i = sz.minDimension * 0.25f
            val br = Offset(tl.x + sz.width, tl.y + sz.height)
            drawLine(pal.used.a(), Offset(tl.x + i, tl.y + i), Offset(br.x - i, br.y - i), 1.4f * k, StrokeCap.Round)
            drawLine(pal.used.a(), Offset(br.x - i, tl.y + i), Offset(tl.x + i, br.y - i), 1.4f * k, StrokeCap.Round)
        }
    }
}

private fun List<Offset>.toPath() = Path().apply {
    if (isEmpty()) return@apply
    moveTo(first().x, first().y)
    for (i in 1 until size) lineTo(this@toPath[i].x, this@toPath[i].y)
    close()
}

private fun DrawScope.drawSocket(c: Offset, pal: PlanPalette) {
    val r = 7f * density
    drawCircle(pal.badge, r, c)
    drawCircle(pal.socket, r, c, style = Stroke(1.2f * density))
    val k = density
    val bolt = Path().apply {
        moveTo(c.x + 1f * k, c.y - 4.5f * k)
        lineTo(c.x - 2.6f * k, c.y + 0.6f * k)
        lineTo(c.x - 0.2f * k, c.y + 0.6f * k)
        lineTo(c.x - 1f * k, c.y + 4.5f * k)
        lineTo(c.x + 2.6f * k, c.y - 0.8f * k)
        lineTo(c.x + 0.2f * k, c.y - 0.8f * k)
        close()
    }
    drawPath(bolt, pal.socket)
}

private fun DrawScope.drawStar(c: Offset, r: Float, pal: PlanPalette) {
    val path = Path()
    for (i in 0 until 10) {
        val rr = if (i % 2 == 1) r * 0.45f else r
        val a = -kotlin.math.PI / 2 + i * kotlin.math.PI / 5
        val p = Offset(c.x + rr * kotlin.math.cos(a).toFloat(), c.y + rr * kotlin.math.sin(a).toFloat())
        if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
    }
    path.close()
    drawPath(path, pal.star)
    drawPath(path, pal.room, style = Stroke(1.2f * density, join = StrokeJoin.Round))
}

/** 推荐气泡：水滴形，尖端指着座位。 */
private fun DrawScope.drawPin(tip: Offset, n: Int, pal: PlanPalette, measurer: TextMeasurer) {
    val k = density
    val r = 11f * k
    val c = Offset(tip.x, tip.y - 21f * k)
    val path = Path().apply {
        moveTo(tip.x, tip.y)
        cubicTo(tip.x - 3f * k, tip.y - 8f * k, c.x - r, c.y + 9f * k, c.x - r, c.y)
        arcTo(Rect(c, r), 180f, 180f, false)
        cubicTo(c.x + r, c.y + 9f * k, tip.x + 3f * k, tip.y - 8f * k, tip.x, tip.y)
        close()
    }
    drawPath(path, pal.primary)
    drawPath(path, Color.White, style = Stroke(2f * k))
    val m = measurer.measure("$n", TextStyle(fontFamily = AppFontFamily, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold))
    drawText(m, topLeft = Offset(c.x - m.size.width / 2f, c.y - m.size.height / 2f))
}

private fun turnDir(dir: String?, turns: Int): String? {
    val order = listOf("up", "right", "down", "left")
    val i = order.indexOf(dir).takeIf { it >= 0 } ?: return null
    return order[(i + turns + 4) % 4]
}

/** 设施点：只画图标，不写「入口」「卫生间」这类字（图标本身就够认）。 */
private fun DrawScope.drawPoi(poi: PlanPoi, t: PlanTransform, pal: PlanPalette, icons: PlanIcons, measurer: TextMeasurer) {
    val k = density
    var c = t.toScreen(Offset(poi.x, poi.y))
    if (poi.off) {
        // 图外设施：箭头 + 图标的小胶囊贴在视口边上，跟着旋转换方向；标注里写了「开水间」的再带一个饮水图标
        val dir = turnDir(poi.dir, t.quarterTurns)
        val arrow = when (dir) { "left" -> "←"; "right" -> "→"; "up" -> "↑"; "down" -> "↓"; else -> "" }
        val m = measurer.measure(arrow, TextStyle(fontFamily = AppFontFamily, color = pal.primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold))
        val kinds = listOfNotNull(poi.k, "water".takeIf { poi.k != "water" && poi.label?.let { "开水" in it || "饮水" in it } == true })
        val iconSize = 15f * k
        val gap = 3f * k
        val w = m.size.width + kinds.size * (iconSize + gap) + 18f * k
        val h = 26f * k
        // 顶上留出地图角按钮那一行；视口放不下就不画
        val minX = w / 2 + 6f * k
        val maxX = size.width - w / 2 - 6f * k
        val minY = h / 2 + 52f * k
        val maxY = size.height - h / 2 - 6f * k
        if (minX > maxX || minY > maxY) return
        c = Offset(c.x.coerceIn(minX, maxX), c.y.coerceIn(minY, maxY))
        val tl = Offset(c.x - w / 2, c.y - h / 2)
        drawRoundRect(pal.badge, tl, Size(w, h), CornerRadius(h / 2))
        drawRoundRect(pal.primary.copy(alpha = 0.35f), tl, Size(w, h), CornerRadius(h / 2), style = Stroke(1f * k))
        var x = tl.x + 9f * k
        drawText(m, topLeft = Offset(x, c.y - m.size.height / 2f))
        x += m.size.width + gap
        for (kind in kinds) {
            translate(x, c.y - iconSize / 2) {
                with(icons.of(kind)) { draw(Size(iconSize, iconSize), colorFilter = ColorFilter.tint(pal.primary)) }
            }
            x += iconSize + gap
        }
        return
    }
    if (c.x < -20f * k || c.y < -20f * k || c.x > size.width + 20f * k || c.y > size.height + 20f * k) return
    val r = 14f * k
    drawCircle(pal.badge, r, c)
    drawCircle(pal.primary.copy(alpha = 0.35f), r, c, style = Stroke(1f * k))
    val painter = icons.of(poi.k)
    val iconSize = 16f * k
    translate(c.x - iconSize / 2, c.y - iconSize / 2) {
        with(painter) { draw(Size(iconSize, iconSize), colorFilter = ColorFilter.tint(pal.primary)) }
    }
}

/** 图例：重绘后没有学校底图上那排图例了，在地图角上补一行。 */
@Composable
internal fun PlanLegend(pal: PlanPalette, modifier: Modifier = Modifier, showMine: Boolean = false) {
    Row(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(pal.badge.copy(alpha = 0.92f))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LegendItem("空闲", PlanSeat.FREE, pal)
        LegendItem("在用", PlanSeat.INSIDE, pal)
        LegendItem("预约", PlanSeat.BOOKED, pal)
        LegendItem("暂离", PlanSeat.LEAVE, pal)
        if (showMine) LegendItem("我的", PlanSeat.INSIDE, pal, isMine = true)
        LegendItem("不可用", PlanSeat.CANCELLED, pal)
    }
}

@Composable
private fun LegendItem(label: String, status: Int, pal: PlanPalette, isMine: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(11.dp)) {
            val k = density
            drawSeatMark(status, Offset(k, k), Size(size.width - 2 * k, size.height - 2 * k), CornerRadius(3f * k), k, pal, cross = true, isMine = isMine)
        }
        Spacer(Modifier.size(3.dp))
        Text(label, fontSize = 10.sp, color = pal.muted)
    }
}
