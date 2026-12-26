package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.ui.components.LocalFrostedWallpaper
import com.xjtu.toolbox.ui.components.LocalPageWallpaper
import com.xjtu.toolbox.ui.components.PageWallpaper
import com.xjtu.toolbox.ui.components.hasUserWallpaper
import com.xjtu.toolbox.ui.components.pageSummaryColor
import com.xjtu.toolbox.ui.glass.LocalGlassStyle
import com.xjtu.toolbox.ui.components.LocalReducedEffects
import com.xjtu.toolbox.ui.components.frostedCardFinish
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.graphicsLayer
import com.xjtu.toolbox.ui.components.LocalWallpaperGlass
import com.xjtu.toolbox.ui.components.liquidGlass
import com.xjtu.toolbox.ui.components.softGlass
import com.xjtu.toolbox.ui.components.rememberWallpaperGlassLight
import com.xjtu.toolbox.ui.components.wallpaperGlassFill
import com.xjtu.toolbox.ui.components.wallpaperGlassRimAlpha
import com.xjtu.toolbox.ui.components.wallpaperGlassSupported
import com.xjtu.toolbox.util.formatTwoDigits
import kotlinx.datetime.LocalDate

import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import com.xjtu.toolbox.ui.components.overScrollVertical
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.luminance
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import com.xjtu.toolbox.ui.glass.CouiMenuScope
import com.xjtu.toolbox.ui.overlay.LocalMorphViewport
import com.xjtu.toolbox.ui.overlay.PreviewMenu
import com.xjtu.toolbox.ui.overlay.Publish
import com.xjtu.toolbox.ui.overlay.morphSource
import com.xjtu.toolbox.ui.overlay.morphViewport
import com.xjtu.toolbox.ui.overlay.previewMenuAnchor
import com.xjtu.toolbox.ui.overlay.rememberMorphSource
import com.xjtu.toolbox.ui.overlay.rememberMorphSharedText
import com.xjtu.toolbox.ui.overlay.rememberMorphViewport
import com.xjtu.toolbox.ui.overlay.rememberPreviewMenu
import com.xjtu.toolbox.ui.theme.CompactTypography
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import com.xjtu.toolbox.ui.theme.SemanticColors
import com.xjtu.toolbox.ui.theme.readableOn
import kotlin.math.ceil
import kotlin.math.floor

// ── 共享常量 ──────────────────────────────

val DAY_HEADERS = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
private val SECTION_HEIGHT: Dp = 50.dp
/** 一节课多少分钟：时段带放开时按「这么多分钟 = 一个节次行高」的比例。 */
private const val SECTION_MINUTES = 50f
/** 时段带里有条目的部分最多画多高，再长就按比例压。 */
private const val BAND_MAX_SECTIONS = 3
private val LEFT_COL_WIDTH: Dp = 56.dp
/** 跨作息那一周左轴要多标一行「冬14:00-14:50」，放宽一点才放得下。 */
private val LEFT_COL_WIDTH_MIXED: Dp = 68.dp
/** 空着的时段带（早间 / 夜间）的高度；带上有条目时按钟点比例放开，见 [ScheduleGrid]。 */
private val REST_HEIGHT: Dp = 22.dp
/** 课程块在格子里的内缩（格间距）。 */
private val CELL_GAP: Dp = 3.dp
/** 好友课的圆角，与课程卡片一致，虚线框才贴得住。 */
private val FRIEND_CORNER: Dp = 12.dp

/** 叠加对比的好友课：包一层只为在排好的条目里认出它。节次课，起止按作息表查。 */
private class FriendSlot(val course: CourseItem) : ScheduleSlot by course

/**
 * 一格的身份：课程号 + 课名 + 星期 + 起止（节次和钟点）+ 周次。数据刷新后同一门课的格子还是这个键，
 * 课格的状态（锚点、按压）跟着课走，不会换到别的格子上（点开的详情弹层收起时缩回的还是它）。
 */
internal fun slotKey(slot: ScheduleSlot): String {
    val course = (slot as? FriendSlot)?.course ?: slot as? CourseItem
    return buildString {
        if (slot is FriendSlot) append("friend:")
        append(course?.courseCode.orEmpty()).append('|')
        append(slot.slotName).append('|')
        append(slot.slotDayOfWeek).append('|')
        append(slot.slotStartSection).append('-').append(slot.slotEndSection)
        if (course != null) {
            append('|').append(course.startMinuteOfDay).append('-').append(course.endMinuteOfDay)
            append('|').append(course.weekBits)
            append('|').append(course.courseType)
        }
    }
}

/** 一组格子各自的键；完全相同的两格（重复的数据）按出现次序补一个序号，键仍然两两不同（翻页要求唯一）。 */
internal fun slotKeys(slots: List<ScheduleSlot>): List<String> {
    val seen = HashMap<String, Int>()
    return slots.map { slot ->
        val key = slotKey(slot)
        val n = seen[key] ?: 0
        seen[key] = n + 1
        if (n == 0) key else "$key#$n"
    }
}

/**
 * 压在课格上面、但不是课格自己画的那一层（好友课虚线框、当前时间线）：网格画它，
 * 课格交给详情弹层的样子里也带着压在自己身上的那一截（按课格在网格里的位置平移过去画），
 * 弹层在课格那一端画出来和屏幕上逐像素一样。
 */
private class GridDecor {
    /** 网格主体的坐标（装饰按它画）。 */
    var grid: LayoutCoordinates? = null
    var draw: DrawScope.() -> Unit = {}

    /** 按 [cell] 自己的坐标画网格装饰（课格左上角为原点）。 */
    val overCell: DrawScope.(LayoutCoordinates) -> Unit = { cell ->
        val g = grid?.takeIf { it.isAttached }
        if (g != null && cell.isAttached) {
            val offset = g.localPositionOf(cell, Offset.Zero)
            translate(-offset.x, -offset.y) { draw() }
        }
    }
}

// 纵轴按节次排版（节号与起止时间画在左轴，大空档插成「午休」「晚休」带），条目按真实钟点落位，
// 见 WeekGridLayout。
//
// ⚠️ 小时常量与课程色在 schedule/CourseItems.kt、schedule/CourseColorMap.kt，别在本文件再声明一份。

// ── 周选择器（左右箭头式）────────────────

// ── 日程网格（绝对定位，完美对齐）────────

@Composable
fun ScheduleGrid(
    slots: List<ScheduleSlot>,
    allCourseNames: List<String>,
    showWeeks: Boolean = false,
    isCurrentWeek: Boolean = false,  // 是否显示当前时间线
    weekDates: List<LocalDate>? = null,
    holidayNames: Map<LocalDate, String> = emptyMap(),
    /** 系统日历的全天日程：标在那一天的列头日期下面。 */
    allDayEvents: Map<LocalDate, List<String>> = emptyMap(),
    bottomPadding: androidx.compose.ui.unit.Dp = 0.dp,
    /** 顶部留白，放在纵向滚动里面：顶栏是玻璃时，星期头和网格要能从它下面滚过去。 */
    topPadding: androidx.compose.ui.unit.Dp = 0.dp,
    /** 排在星期头上面、跟着网格一起滚的一段（页面的提示与入口）。 */
    header: (@Composable () -> Unit)? = null,
    /**
     * 这一格右上角要不要点标记，null = 不点。
     *
     * 做成回调是因为网格是通用组件，不该知道考勤这回事。调用方必须保证它纯读内存——
     * 它在每一格的组合里被调用，做 IO 就等于把课表渲染绑在别的站点上。
     */
    slotBadge: (ScheduleSlot) -> SlotMark? = { null },
    /** 叠加对比的好友课：只画不参与冲突分组，见下面「好友课」两层。 */
    overlaySlots: List<CourseItem> = emptyList(),
    onOverlayClick: (CourseItem) -> Unit = {},
    /** 纵向滚动位置。各周和全学期共用一份时，切周不会跳回顶上。 */
    scrollState: androidx.compose.foundation.ScrollState = rememberScrollState(),
    /** 长按一格出的预览和菜单，null = 这一格不响应长按。 */
    slotMenu: (ScheduleSlot) -> SlotMenu? = { null },
    onSlotClick: (ScheduleSlot) -> Unit = {}
) {
    // 周网格按实际滚动位置告诉顶栏要不要起雾。顶部留白为 0 = 网格上面隔着钉住的横幅、自己裁在视口里，
    // 根本到不了顶栏下面：报负数，滚动和回弹都不起雾
    val underBar = topPadding > 0.dp
    com.xjtu.toolbox.ui.glass.ReportScrollOffset({ if (underBar) scrollState.value.toFloat() else -1f })
    val courseColors = rememberCourseColors(allCourseNames)
    // 左轴标哪一套作息：默认跟这一周自己的令时；这一周跨了令时切换（5/1 起夏秋、10/1 起冬春）就按
    // "今天"所在令时标，另一套时间不同的节次在下面补一行。课块各按自己那天的作息对齐（见 WeekGridLayout）。
    val todaySummer = XjtuTime.isSummerTime()
    val weekSeasons = weekDates?.map { XjtuTime.isSummerTime(it.monthNumber) }?.distinct()
    val mixedWeek = (weekSeasons?.size ?: 1) > 1
    val axisSummer = if (mixedWeek) todaySummer else (weekSeasons?.firstOrNull() ?: todaySummer)

    // 好友课一起参与排行（早课、第 11 节也要放开行），分组和画法与自己的课分开
    val layout = remember(slots, overlaySlots, weekDates, axisSummer) {
        layoutWeekGrid(slots + overlaySlots.map(::FriendSlot)) { day ->
            weekDates?.getOrNull(day - 1)?.let { XjtuTime.isSummerTime(it.monthNumber) } ?: axisSummer
        }
    }
    val rows = layout.rows
    val axisTimes = layout.times(axisSummer)
    val otherTimes = layout.times(!axisSummer)
    val density = LocalDensity.current
    val compactLineHeight = with(density) { CompactTypography.lineHeight.toDp() }
    val sectionNumberLineHeight = 18.sp
    val sectionNumberHeight = with(density) { sectionNumberLineHeight.toDp() }
    // 节号和两行时间在大字号下仍要放进同一行高。
    val sectionHeight = maxOf(SECTION_HEIGHT, sectionNumberHeight + compactLineHeight * 2 + 4.dp)
    val restHeight = maxOf(REST_HEIGHT, compactLineHeight + 4.dp)
    // 左轴随字号加宽，给手机上的七列课程留出空间。
    val leftColWidth = (if (mixedWeek) LEFT_COL_WIDTH_MIXED else LEFT_COL_WIDTH) *
        density.fontScale.coerceIn(1f, 1.4f)
    // 行高：节次行一律全高（没课的也不再压扁，左轴照常写节号和起止时间）。时段带里被条目占着的
    // 几段按时长画（一节 50 分钟 = 一行高），空着的几段合起来收成一条窄带；两节之间的无名空档
    // （午休 / 晚休）空着时高度为 0，等于没有这一行。
    val bandPieces: List<List<Pair<WeekGridLayout.Piece, Dp>>?> = rows.indices.map { i ->
        if (rows[i].section != null || !layout.isOccupied(i)) return@map null
        val pieces = layout.pieces(i)
        val occupiedLength = pieces.filter { it.occupied }.sumOf { (it.to - it.from).toDouble() }.toFloat()
        val freeLength = 1f - occupiedLength
        // 占着的部分按时长画，但一条带最多放开到三个节次行高（屁岱能建 0:00 起的日程，早间带足有 8 小时）
        val perRow = sectionHeight * ((axisTimes[i].second - axisTimes[i].first) / SECTION_MINUTES)
        val occupiedPerRow = minOf(perRow, sectionHeight * BAND_MAX_SECTIONS / occupiedLength)
        pieces.map { p ->
            p to if (p.occupied) occupiedPerRow * (p.to - p.from) else restHeight * ((p.to - p.from) / freeLength)
        }
    }
    val targetHeights = rows.mapIndexed { i, row ->
        when {
            row.section != null -> sectionHeight
            // 无名的空档（午休 / 晚休）空着时不占高度；早间 / 夜间这类有名的带留一条窄带
            else -> bandPieces[i]?.fold(0.dp) { sum, (_, h) -> sum + h }
                ?: if (row.label.isBlank()) 0.dp else restHeight
        }
    }
    val rowHeights = rows.mapIndexed { i, row ->
        // 直接朝目标高度做动画；按行的身份记状态，时段带出现、消失时别的行不会串动画
        key(row) {
            animateDpAsState(targetHeights[i], tween(durationMillis = 380), label = "gridRow").value
        }
    }
    val rowTops = rowHeights.runningFold(0.dp) { top, h -> top + h }
    val gridHeight = rowTops.last()

    /** 行刻度 → 纵坐标：节次行内按比例插值，时段带按各段的高度分段插值。 */
    fun yOf(pos: Float): Dp {
        val i = floor(pos).toInt()
        if (i < 0) return 0.dp
        if (i >= rows.size) return gridHeight
        val f = pos - i
        val pieces = bandPieces[i] ?: return rowTops[i] + rowHeights[i] * f
        val scale = if (targetHeights[i] > 0.dp) rowHeights[i] / targetHeights[i] else 0f
        var y = 0.dp
        for ((p, h) in pieces) {
            if (f >= p.to) { y += h; continue }
            y += h * ((f - p.from) / (p.to - p.from))
            break
        }
        return rowTops[i] + y * scale
    }

    val timeLineColor = SemanticColors.current.danger.foreground
    // 共享壁纸的遮罩按正文色计算。日期和两套作息的小字直接画在壁纸上，不再额外压淡。
    val colors = MiuixTheme.colorScheme
    val onWallpaper = hasUserWallpaper
    val axisTextColor = pageSummaryColor
    val otherTimeColor = if (onWallpaper) axisTextColor else axisTextColor.copy(alpha = 0.75f)
    val dayTint = colors.primary.copy(alpha = 0.10f)
    val dayHighlight = if (onWallpaper) dayTint.compositeOver(colors.surfaceContainer) else dayTint
    val todayInk = if (onWallpaper) readableOn(dayHighlight, preferred = colors.primary) else colors.primary
    val campusNow = com.xjtu.toolbox.ui.rememberCampusNow()
    // 当前时间线位置计算（仅在当前周激活），每分钟及恢复前台时校准。
    val timeLineInfo = if (isCurrentWeek) {
        val now = campusNow.time
        val todayDow = campusNow.date.dayOfWeek.ordinal + 1  // 1=Mon...7=Sun
        Pair(todayDow, layout.positionOf(now.hour * 60 + now.minute, todaySummer))
    } else null
    // 课格长成详情弹层时只接手露在外面的那截：顶栏、底栏压着的那截仍由课格自己画（见 MorphSheet）
    val viewport = rememberMorphViewport()
    val decor = remember { GridDecor() }
    Column(
        Modifier
            .fillMaxSize()
            .morphViewport(viewport, top = topPadding, bottom = bottomPadding)
            .overScrollVertical()
            .verticalScroll(scrollState)
    ) {
        if (topPadding > 0.dp) Spacer(Modifier.height(topPadding))
        header?.invoke()
        // ── 星期头 ──
        Row(Modifier.fillMaxWidth().padding(bottom = 2.dp)) {
            Spacer(Modifier.width(leftColWidth))
            DAY_HEADERS.forEachIndexed { idx, day ->
                val todayDow = campusNow.date.dayOfWeek.ordinal + 1
                val isToday = isCurrentWeek && (idx + 1) == todayDow
                val date = weekDates?.getOrNull(idx)
                val holidayName = if (date != null) holidayNames[date] else null

                Column(
                    Modifier
                        .weight(1f)
                        .padding(horizontal = 2.dp)
                        .background(if (isToday) dayHighlight else Color.Transparent, RoundedCornerShape(8.dp))
                        .padding(vertical = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        day, fontSize = 12.sp,
                        fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium,
                        color = if (isToday) todayInk else colors.onSurface
                    )
                    if (holidayName != null) {
                        Text(
                            holidayName,
                            fontSize = CompactTypography.fontSize,
                            lineHeight = CompactTypography.lineHeight,
                            color = if (onWallpaper) colors.onSurface else colors.error,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                    } else if (date != null) {
                        Text(
                            "${date.monthNumber}/${date.dayOfMonth}",
                            fontSize = CompactTypography.fontSize,
                            lineHeight = CompactTypography.lineHeight,
                            color = if (isToday) todayInk else axisTextColor,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
        if (weekDates != null) AllDayStrip(weekDates, allDayEvents, leftColWidth, onWallpaper, axisTextColor)

        // ── 网格主体：BoxWithConstraints 精确定位 ──
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .height(gridHeight)
                .onPlaced { decor.grid = it }
        ) {
            val dayWidth = (maxWidth - leftColWidth) / 7

            // 背景层：左轴（节号 + 起止时间）+ 时段通栏带。
            Column(Modifier.fillMaxSize()) {
                rows.forEachIndexed { i, row ->
                    val startText = formatMinuteOfDay(axisTimes[i].first)
                    val endText = formatMinuteOfDay(axisTimes[i].second)
                    // 跨作息那一周，另一套作息时间不同的节次补一行（冬令 / 夏令各自的起止）
                    val otherText = if (mixedWeek && otherTimes[i] != axisTimes[i]) {
                        (if (axisSummer) "冬" else "夏") +
                            "${formatMinuteOfDay(otherTimes[i].first)}-${formatMinuteOfDay(otherTimes[i].second)}"
                    } else null
                    if (row.section == null) {
                        // 时段带：空着的「早间 / 夜间」留一条通栏窄带写名字；两节之间的大空档
                        // （午休 / 晚休）高度为 0，不画。有条目落进来的带只标起止时间，不写名字。
                        if (bandPieces[i] == null) {
                            if (row.label.isNotBlank()) {
                                Box(
                                    Modifier.fillMaxWidth().height(rowHeights[i]),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(row.label, fontSize = CompactTypography.fontSize, lineHeight = CompactTypography.lineHeight, color = axisTextColor)
                                }
                            }
                        } else {
                            Column(
                                Modifier.width(leftColWidth).height(rowHeights[i]),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                if (row.label.isNotBlank()) {
                                    Text(row.label, fontSize = CompactTypography.fontSize, lineHeight = CompactTypography.lineHeight, fontWeight = FontWeight.Bold, color = axisTextColor)
                                }
                                ScheduleAxisTime("$startText-$endText", color = axisTextColor)
                                if (otherText != null) ScheduleAxisTime(otherText, color = otherTimeColor)
                            }
                        }
                    } else {
                        Box(Modifier.fillMaxWidth().height(rowHeights[i])) {
                            Column(
                                Modifier.width(leftColWidth).fillMaxHeight(),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    "${row.section}",
                                    fontSize = 15.sp,
                                    lineHeight = sectionNumberLineHeight,
                                    fontWeight = FontWeight.Bold,
                                    color = MiuixTheme.colorScheme.onSurface,
                                )
                                if (otherText != null) {
                                    ScheduleAxisTime("$startText-$endText", color = axisTextColor)
                                    ScheduleAxisTime(otherText, color = otherTimeColor)
                                } else {
                                    ScheduleAxisTime(startText, color = axisTextColor)
                                    ScheduleAxisTime(endText, color = axisTextColor)
                                }
                            }
                        }
                    }
                }
            }

            // 好友课底层：浅底加课名，压在自己的课下面，只在自己空着的格子里露出来
            val friendPlaced = remember(layout) { layout.slots.filter { it.slot is FriendSlot } }
            val friendInk = colors.onSurfaceVariantSummary
            val friendTint = friendInk.copy(alpha = 0.10f)
            val friendFill = if (onWallpaper) friendTint.compositeOver(colors.surfaceContainer) else friendTint
            fun Modifier.friendCell(placed: PlacedSlot): Modifier {
                val top = yOf(placed.start)
                return offset(x = leftColWidth + dayWidth * (placed.slot.slotDayOfWeek - 1), y = top)
                    .width(dayWidth)
                    .height(yOf(placed.end) - top)
                    .padding(CELL_GAP)
            }
            val friendKeys = remember(friendPlaced) { slotKeys(friendPlaced.map { it.slot }) }
            friendPlaced.forEachIndexed { i, placed -> key(friendKeys[i]) {
                val course = (placed.slot as FriendSlot).course
                Column(
                    Modifier
                        .friendCell(placed)
                        .clip(RoundedCornerShape(FRIEND_CORNER))
                        .background(friendFill)
                        .clickable { onOverlayClick(course) }
                        .padding(4.dp),
                ) {
                    Text(
                        course.courseName,
                        fontSize = CompactTypography.fontSize,
                        lineHeight = CompactTypography.lineHeight,
                        color = axisTextColor,
                        maxLines = 4, overflow = TextOverflow.Ellipsis,
                    )
                    if (course.location.isNotBlank()) {
                        Text(
                            course.location,
                            fontSize = CompactTypography.fontSize,
                            lineHeight = CompactTypography.lineHeight,
                            color = axisTextColor,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } }

            // 前景层：课程卡片（冲突课程翻页显示）
            val conflictGroups = remember(layout) { buildConflictGroups(layout.slots.filter { it.slot !is FriendSlot }) }

            // 按课认格子（不是按排在第几个）：数据刷新后锚点、按压态不会落到别的格子上
            val groupKeys = remember(conflictGroups) { conflictGroups.map { g -> slotKeys(g.slots.map { it.slot }).joinToString("/") } }
            CompositionLocalProvider(LocalMorphViewport provides viewport) {
                conflictGroups.forEachIndexed { gi, group -> key(groupKeys[gi]) {
                    val topOffset = yOf(group.start)
                    val cellHeight = yOf(group.end) - topOffset
                    val dayLeft = leftColWidth + dayWidth * (group.dayOfWeek - 1)

                    Box(
                        Modifier
                            .offset(x = dayLeft, y = topOffset)
                            .width(dayWidth)
                            .height(cellHeight)
                            // 和背景那层灰格子同一份内缩，课程块才正好盖在格子上
                            .padding(CELL_GAP)
                    ) {
                        if (group.slots.size == 1) {
                            val placed = group.slots[0]
                            val slot = placed.slot
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .offset(y = yOf(placed.start) - topOffset)
                                    .height(yOf(placed.end) - yOf(placed.start) - CELL_GAP * 2)
                            ) {
                                CourseCell(
                                    name = slot.slotName,
                                    location = slot.slotLocation,
                                    weekInfo = formatWeekInfo(slot, showWeeks),
                                    spanSections = ceil(placed.end - placed.start).toInt().coerceAtLeast(1),
                                    color = slotColor(slot, courseColors),
                                    tag = slotTag(slot),
                                    badge = slotBadge(slot),
                                    decoration = decor.overCell,
                                    menu = slotMenu(slot),
                                    onClick = { onSlotClick(slot) }
                                )
                            }
                        } else {
                            FlippableCourseCell(
                                slots = group.slots,
                                groupStart = group.start,
                                yOf = ::yOf,
                                courseColors = courseColors,
                                showWeeks = showWeeks,
                                slotBadge = slotBadge,
                                decoration = decor.overCell,
                                slotMenu = slotMenu,
                                onSlotClick = onSlotClick
                            )
                        }
                    }
                } }
            }

            // 压在课格上面的一层，画成一张（见 GridDecor）：课格交给详情弹层的样子里也带着压在它身上的那一截。
            // 好友课顶层：只描虚线框，压在自己的课上就是两人这时都有课。不接点击，点到的仍是自己的课。
            // 位置照原来那几个 offset / width / height / padding 修饰符的取整算，画出来和它们逐像素一样
            val friendFrames = friendPlaced.map { placed ->
                val top = yOf(placed.start)
                Triple(leftColWidth + dayWidth * (placed.slot.slotDayOfWeek - 1), top, yOf(placed.end) - top)
            }
            // 当前时间线（虚线 + 实线 + 圆点）。不画「现在」两字：左轴已经被节次和时间占满，
            // 再塞红字只会让人去读它，而那条线本身已经够说明位置了。
            val timeLine = timeLineInfo?.let { (todayDow, yFrac) -> todayDow to with(density) { yOf(yFrac).toPx() } }
            val leftColPx = with(density) { leftColWidth.toPx() }
            val dayWidthPx = with(density) { dayWidth.toPx() }
            val gridWidthPx = constraints.maxWidth.toFloat()
            val drawDecor: DrawScope.() -> Unit = {
                val gap = CELL_GAP.roundToPx()
                for ((x, y, h) in friendFrames) {
                    val w = dayWidth.roundToPx() - gap * 2
                    val frameHeight = h.roundToPx() - gap * 2
                    if (w <= 0 || frameHeight <= 0) continue
                    drawRoundRect(
                        color = friendInk,
                        topLeft = Offset((x.roundToPx() + gap).toFloat(), (y.roundToPx() + gap).toFloat()),
                        size = androidx.compose.ui.geometry.Size(w.toFloat(), frameHeight.toFloat()),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(FRIEND_CORNER.toPx()),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(
                            width = 1.5.dp.toPx(),
                            pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())),
                        ),
                    )
                }
                if (timeLine != null) {
                    val (todayDow, yPos) = timeLine
                    // 虚线横跨整行（淡色）
                    drawLine(
                        color = timeLineColor.copy(alpha = 0.4f),
                        start = Offset(leftColPx, yPos),
                        end = Offset(gridWidthPx, yPos),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(
                            floatArrayOf(6.dp.toPx(), 3.dp.toPx())
                        )
                    )
                    // 今日列：加粗实线
                    val dayLeft = leftColPx + dayWidthPx * (todayDow - 1)
                    drawLine(
                        color = timeLineColor,
                        start = Offset(dayLeft, yPos),
                        end = Offset(dayLeft + dayWidthPx, yPos),
                        strokeWidth = 2.dp.toPx()
                    )
                    // 左侧圆点
                    drawCircle(
                        color = timeLineColor,
                        radius = 4.dp.toPx(),
                        center = Offset(dayLeft, yPos)
                    )
                }
            }
            decor.draw = drawDecor
            if (friendFrames.isNotEmpty() || timeLine != null) Box(Modifier.fillMaxSize().drawBehind(drawDecor))
        }
        if (bottomPadding > 0.dp) Spacer(Modifier.height(bottomPadding))
    }
}

private fun formatWeekInfo(slot: ScheduleSlot, showWeeks: Boolean): String {
    if (!showWeeks) return ""
    val weeks = (slot as? CourseItem)?.getWeeks().orEmpty()
    return if (weeks.isEmpty()) "" else TermWeeks.formatRanges(weeks) + "周"
}

private fun formatMinuteOfDay(minute: Int): String =
    "${formatTwoDigits(minute / 60)}:${formatTwoDigits(minute % 60)}"

/** 格子颜色：考试红、系统日历一个固定色，其余按课名配色。 */
@Composable
private fun slotColor(slot: ScheduleSlot, courseColors: Map<String, Color>): Color {
    val course = slot as? CourseItem
    return when {
        course?.isExam == true -> MiuixTheme.colorScheme.error
        course?.isSystemCalendar == true -> SystemCalendarAccent
        else -> courseColors.colorOf(slot.slotName)
    }
}

private fun slotTag(slot: ScheduleSlot): String? = (slot as? CourseItem)?.let {
    if (it.isExam) "考试" else if (it.isSystemCalendar) "日历" else null
}

// ── 冲突课程翻页卡片 ──

@Composable
private fun FlippableCourseCell(
    slots: List<PlacedSlot>,
    groupStart: Float,
    yOf: (Float) -> Dp,
    courseColors: Map<String, Color>,
    showWeeks: Boolean,
    slotBadge: (ScheduleSlot) -> SlotMark? = { null },
    decoration: (DrawScope.(LayoutCoordinates) -> Unit)? = null,
    slotMenu: (ScheduleSlot) -> SlotMenu?,
    onSlotClick: (ScheduleSlot) -> Unit
) {
    val pagerState = rememberPagerState(pageCount = { slots.size })
    // 每一页按课认：数据刷新后页里的课格（锚点、按压态）跟着课走
    val pageKeys = remember(slots) { slotKeys(slots.map { it.slot }) }
    val groupY = yOf(groupStart)
    // 这一格的横划只管这一格：翻到最后一张还继续划时，剩下的位移与惯性在边界上被吞掉，
    // 不再冒到外层「横滑切周」那一层去（#724：划的是同时间的两门课，动的却是整张课表）。
    // 还能翻的时候一律让开，内层翻页的手感一点不变。单张的格子（slots.size == 1）两头都到头，
    // 这里的横向手势整片不接——那种格子里的横划本来就该交给外层的周翻页。
    //
    // 方向要按 RTL 折算：横向位移的正负在镜像排版下语义是反的，写死 LTR 会让首页 / 末页划不动。
    // 排版方向是本页的组合期常量（运行中变它必然整体重组），直接进 remember 的 key 就行
    val layoutDirection = LocalLayoutDirection.current
    val swipeGuard = remember(pagerState, slots.size, layoutDirection) {
        HorizontalSwipeGuard(
            canForward = { pagerState.canScrollForward },
            canBackward = { pagerState.canScrollBackward },
            layoutDirection = { layoutDirection },
        )
    }

    // 翻页指示器：贴着当前这门课的下沿。同组的课长短不一时钉在整组底下，会离课块很远
    val current = slots[pagerState.currentPage.coerceIn(0, slots.lastIndex)]
    val currentBottom by animateDpAsState(yOf(current.end) - groupY - CELL_GAP * 2, label = "flipDots")
    // 指示器压在课格上面：课格长成详情弹层时它也算课格此刻样子的一部分，和网格装饰一起交出去
    val groupCoordinates = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val latestDecoration by rememberUpdatedState(decoration)
    val pageDecoration: DrawScope.(LayoutCoordinates) -> Unit = remember(pagerState, slots.size) {
        { cell ->
            val group = groupCoordinates[0]?.takeIf { it.isAttached }
            if (group != null && cell.isAttached) {
                val offset = group.localPositionOf(cell, Offset.Zero)
                translate(-offset.x, -offset.y) {
                    drawFlipDots(slots.size, pagerState.currentPage, group.size.width.toFloat(), currentBottom.toPx())
                }
            }
            latestDecoration?.invoke(this, cell)
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .onPlaced { groupCoordinates[0] = it }
            .then(if (slots.size > 1) Modifier.nestedScroll(swipeGuard) else Modifier)
    ) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            key = { page -> pageKeys.getOrElse(page) { "page:$page" } },
        ) { page ->
            val placed = slots[page]
            val slot = placed.slot

            Box(Modifier.fillMaxSize()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .offset(y = yOf(placed.start) - groupY)
                        .height(yOf(placed.end) - yOf(placed.start) - CELL_GAP * 2)
                ) {
                    CourseCell(
                        name = slot.slotName,
                        location = slot.slotLocation,
                        weekInfo = formatWeekInfo(slot, showWeeks),
                        spanSections = ceil(placed.end - placed.start).toInt().coerceAtLeast(1),
                        color = slotColor(slot, courseColors),
                        tag = slotTag(slot),
                        badge = slotBadge(slot),
                        decoration = pageDecoration,
                        menu = slotMenu(slot),
                        onClick = { onSlotClick(slot) }
                    )
                }
            }
        }

        Spacer(
            Modifier
                .matchParentSize()
                .drawBehind { drawFlipDots(slots.size, pagerState.currentPage, size.width, currentBottom.toPx()) },
        )
    }
}

/**
 * 翻页指示器：半透明黑底的小胶囊，里面一排小圆点（当前页实白），横向居中、下沿离 [bottom] 2dp（这一组自己的坐标）。
 * 画成一笔而不是一排小方块：课格交给详情弹层的样子里要带上压在它身上的这一截，两边画的是同一笔。
 */
private fun DrawScope.drawFlipDots(count: Int, current: Int, width: Float, bottom: Float) {
    if (count <= 1) return
    val dot = 4.dp.roundToPx().toFloat()
    val gap = 2.dp.roundToPx().toFloat()
    val padH = 3.dp.roundToPx().toFloat()
    val padV = 1.5.dp.toPx()
    val pillWidth = padH * 2 + dot * count + gap * (count - 1)
    val pillHeight = padV * 2 + dot
    val left = floor((width - pillWidth) / 2f)
    val top = bottom - 2.dp.roundToPx() - pillHeight
    drawRoundRect(
        Color.Black.copy(alpha = 0.35f),
        topLeft = Offset(left, top),
        size = androidx.compose.ui.geometry.Size(pillWidth, pillHeight),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()),
    )
    for (i in 0 until count) {
        drawCircle(
            if (i == current) Color.White else Color.White.copy(alpha = 0.4f),
            radius = dot / 2f,
            center = Offset(left + padH + i * (dot + gap) + dot / 2f, top + padV + dot / 2f),
        )
    }
}

/**
 * 课格右上角的标记。[color] 为 null = 中性，由课格挑一个跟底色对比的颜色；
 * 给了颜色就是警示，按给的画。网格不知道点代表什么，含义由调用方定义。
 */
data class SlotMark(val color: Color? = null)

/**
 * 长按一格：[preview] 是浮起来的那张大一点的（参数是这一格的颜色），[items] 是菜单。
 * [items] 的参数等同于点这一格，详情照样从这一格长出来。
 */
class SlotMenu(val preview: @Composable (Color) -> Unit, val items: CouiMenuScope.(openDetail: () -> Unit) -> Unit)

/** 「经典」、无壁纸、主题自带背景都沿用普通卡片。 */
@Composable
internal fun scheduleGlassWallpaper(): PageWallpaper? =
    if (LocalGlassStyle.current) LocalPageWallpaper.current?.takeIf { it.skin == null } else null

/** 顶部横幅和课格共用同一份壁纸快照。色底叠在玻璃上，保留考试临近时的警示色。 */
@Composable
internal fun ScheduleBannerSurface(
    modifier: Modifier,
    radius: Dp,
    color: Color,
    content: @Composable () -> Unit,
) {
    val backing = scheduleCardBacking(radius, MiuixTheme.colorScheme.surfaceContainer.copy(alpha = 0.68f))
    Surface(
        modifier = modifier.then(backing ?: Modifier),
        shape = RoundedCornerShape(radius),
        color = color,
    ) { content() }
}

/** 系统壁纸不能采样，只画柔光描边。无壁纸或主题自带背景时沿用各自的普通底色。 */
@Composable
internal fun scheduleCardBacking(radius: Dp, systemFill: Color): Modifier? {
    val wallpaper = scheduleGlassWallpaper() ?: return null
    val dark = LocalIsDarkTheme.current
    val reduced = LocalReducedEffects.current
    if (wallpaper.system) {
        return if (reduced) null else Modifier.frostedCardFinish(radius, systemFill, rememberWallpaperGlassLight(dark), dark)
    }
    val frost = LocalFrostedWallpaper.current
    val fill = if (frost != null) wallpaperGlassFill(dark) else Color.Transparent
    val glass = LocalWallpaperGlass.current
    return if (wallpaper.cardRefraction && !reduced && frost != null && glass != null && glass.ready && wallpaperGlassSupported) {
        Modifier.liquidGlass(glass, radius, fill, wallpaperGlassRimAlpha(dark))
    } else {
        Modifier.softGlass(frost, radius, fill, rememberWallpaperGlassLight(dark), dark, reduced)
    }
}

// ── 课程卡片 ──

@Composable
fun CourseCell(
    name: String,
    location: String,
    weekInfo: String = "",
    spanSections: Int,
    color: Color,
    /** 顶部轻量角标文字（如「考试」），null = 不显示。 */
    tag: String? = null,
    /** 右上角小圆点，null = 不画。见 [SlotMark]。 */
    badge: SlotMark? = null,
    /**
     * 压在课格上面、不是课格自己画的那一层（网格的当前时间线、好友课虚线框），按课格自己的坐标画（参数是课格的坐标）。
     * 课格长成详情弹层时它跟课格的内容一起交出去，弹层在课格那一端画出来和屏幕上一样。null = 没有。
     */
    decoration: (DrawScope.(LayoutCoordinates) -> Unit)? = null,
    menu: SlotMenu? = null,
    onClick: () -> Unit = {}
) {
    val isDark = LocalIsDarkTheme.current
    val radius = 12.dp
    val shape = RoundedCornerShape(radius)
    val colors = MiuixTheme.colorScheme
    val wallpaper = scheduleGlassWallpaper()
    val customWallpaper = wallpaper != null && !wallpaper.system
    val glassFill = if (customWallpaper && LocalFrostedWallpaper.current != null) wallpaperGlassFill(isDark) else Color.Transparent
    // 自定义壁纸下课格的课程色（#963：原来 0.19 / 0.24 在玻璃上太淡，认不出是哪门课）
    val courseTint = color.copy(alpha = if (isDark) 0.34f else 0.30f)
    val fillColor = when {
        wallpaper == null -> color.copy(alpha = 0.85f)
        customWallpaper -> courseTint
        else -> lerp(colors.surfaceContainer, color, if (isDark) 0.34f else 0.22f).copy(alpha = 0.68f)
    }
    val effectiveBg = fillColor.compositeOver(glassFill.compositeOver(colors.surface))
    // 壁纸已经盖到主题字色看得清（见 WallpaperCover）：格子底按主题底色算，不看壁纸
    val textColor = readableOn(effectiveBg, preferred = if (wallpaper == null) Color.White else colors.onSurface)
    val borderColor = if (isDark) Color.White.copy(alpha = 0.18f) else Color.Black.copy(alpha = 0.08f)
    val flat = Modifier.background(fillColor).border(0.5.dp, borderColor, shape)
    val look = CourseCellLook(
        name = name, location = location, weekInfo = weekInfo, spanSections = spanSections, tag = tag, badge = badge,
        textColor = textColor, customWallpaper = customWallpaper, flat = flat, radius = radius, fillColor = fillColor,
    )
    // 课格能长成课程详情弹层（手机上，见 MorphSheet）：底和内容拆成两份，课格自己用这两份画，
    // 交给弹层的也是这两份——弹层在课格那一端画出来和课格逐像素一样，长大时底跟着块重排、内容淡去、课名一路飞到色块标题。
    // 按压缩放是课格自己的手感，值由 source 持有，原样交给弹层；压在课格上的网格装饰也一起交出去
    val source = rememberMorphSource(pressedScale = 0.96f)
    val latestLook = rememberUpdatedState(look)
    val latestDecoration = rememberUpdatedState(decoration)
    val cellCoordinates = remember { arrayOfNulls<LayoutCoordinates>(1) }
    // 交出去的几份只读 latest*：课格重组时它们不换实例，弹层那一端不跟着重组
    val decorationPart: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit = remember(source) {
        {
            val cell = cellCoordinates[0]
            val draw = latestDecoration.value
            if (cell != null && draw != null) draw(cell)
        }
    }
    val backgroundPart: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit =
        remember(source) { { CourseCellBackground(latestLook.value) } }
    val contentPart: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit =
        remember(source) { { CourseCellContent(latestLook.value) } }
    source.Publish(cornerRadius = radius, decoration = decorationPart, background = backgroundPart, content = contentPart)
    val preview = rememberPreviewMenu()
    if (menu != null) {
        PreviewMenu(preview, cornerRadius = radius, sourceColor = effectiveBg, preview = { menu.preview(color) }) { menu.items(this, source.clickHandler(onClick)) }
    }
    // 玻璃单独重画，滚动时可以复用课格的文字层。
    Box(
        Modifier
            .fillMaxSize()
            .previewMenuAnchor(preview)
            // 课格在网格里的位置（按压缩放之外）：网格装饰按它平移过来画
            .onPlaced { cellCoordinates[0] = it }
            .morphSource(source, onLongClick = if (menu == null) null else preview::open, onClick = onClick)
            .clip(shape),
    ) {
        CourseCellBackground(look)
        CourseCellContent(look)
    }
}

/** 课格这一次的样子：自己画、交给弹层画都用它。 */
private class CourseCellLook(
    val name: String,
    val location: String,
    val weekInfo: String,
    val spanSections: Int,
    val tag: String?,
    val badge: SlotMark?,
    val textColor: Color,
    val customWallpaper: Boolean,
    /** 没有壁纸玻璃时的实色底 + 描边。 */
    val flat: Modifier,
    val radius: Dp,
    val fillColor: Color,
)

/** 课格的底（铺满父级、不裁圆角，外框由课格或弹层裁）。 */
@Composable
private fun BoxScope.CourseCellBackground(look: CourseCellLook) {
    // 课格与转场各组合一次玻璃底，分别记录自己的 LayoutCoordinates。
    val backing = scheduleCardBacking(look.radius, look.fillColor)
    if (backing == null) {
        Spacer(Modifier.matchParentSize().then(look.flat))
    } else {
        Spacer(Modifier.matchParentSize().graphicsLayer().then(backing))
        if (look.customWallpaper) Spacer(Modifier.matchParentSize().background(look.fillColor))
    }
}

/** 课格上的字和角标（透明底）。 */
@Composable
private fun BoxScope.CourseCellContent(look: CourseCellLook) {
    val name = look.name
    val location = look.location
    val weekInfo = look.weekInfo
    val spanSections = look.spanSections
    val tag = look.tag
    val badge = look.badge
    val textColor = look.textColor
    val customWallpaper = look.customWallpaper
    // 课名是和详情弹层色块标题共享的那一行字（见 MorphSheet）
    val sharedName = rememberMorphSharedText()
    Box(Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 3.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (!tag.isNullOrBlank()) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(textColor.copy(alpha = 0.2f))
                        .padding(horizontal = 4.dp, vertical = 0.5.dp),
                ) {
                    Text(
                        tag,
                        fontSize = CompactTypography.fontSize,
                        lineHeight = CompactTypography.lineHeight,
                        fontWeight = FontWeight.Bold,
                        color = textColor,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.height(1.dp))
            }
            Text(
                name,
                modifier = sharedName.modifier,
                fontSize = CompactTypography.fontSize,
                lineHeight = CompactTypography.lineHeight,
                fontWeight = FontWeight.Bold,
                color = textColor,
                textAlign = TextAlign.Center,
                maxLines = when {
                    spanSections >= 4 -> 5
                    spanSections >= 3 -> 4
                    else -> 2
                },
                overflow = TextOverflow.Ellipsis,
                onTextLayout = sharedName.onTextLayout,
            )
            if (spanSections >= 2 && location.isNotEmpty()) {
                Spacer(Modifier.height(1.dp))
                Text(
                    "@$location",
                    fontSize = CompactTypography.fontSize,
                    lineHeight = CompactTypography.lineHeight,
                    color = if (customWallpaper) textColor else textColor.copy(alpha = 0.85f),
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (weekInfo.isNotEmpty() && spanSections >= 2) {
                Text(
                    weekInfo,
                    fontSize = CompactTypography.fontSize,
                    lineHeight = CompactTypography.lineHeight,
                    color = if (customWallpaper) textColor else textColor.copy(alpha = 0.72f),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    // 叠在最上层不占布局，格子已经很挤。描一圈免得跟课程色撞在一起。
    badge?.let { mark ->
        // 中性标记用课格自己的文字色：深浅底都看得见，又不抢眼。
        val dot = mark.color ?: textColor.copy(alpha = 0.9f)
        val ring = if (mark.color == null) {
            if (textColor == Color.White) Color.Black.copy(alpha = 0.35f)
            else Color.White.copy(alpha = 0.55f)
        } else {
            textColor.copy(alpha = 0.55f)
        }
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(3.dp)
                .size(if (mark.color == null) 6.dp else 7.dp)
                .background(ring, CircleShape)
                .padding(1.dp)
                .background(dot, CircleShape)
        )
    }
}

/** 全天日程在周里的一根横条：[start]..[end] 是周内列号（含两端），[lane] 是第几行。 */
internal data class AllDayBar(val title: String, val start: Int, val end: Int, val lane: Int)

/** 同名事件连续几天并成一根横条，再按起始列贪心排行（不重叠的共用一行）。 */
internal fun allDayBars(weekDates: List<LocalDate>, events: Map<LocalDate, List<String>>): List<AllDayBar> {
    val spans = mutableListOf<Triple<String, Int, Int>>()
    weekDates.forEachIndexed { i, date ->
        for (title in events[date].orEmpty().distinct()) {
            val prev = weekDates.getOrNull(i - 1)
            if (prev != null && title in events[prev].orEmpty()) continue
            var end = i
            while (end + 1 < weekDates.size && title in events[weekDates[end + 1]].orEmpty()) end++
            spans += Triple(title, i, end)
        }
    }
    val laneEnds = mutableListOf<Int>()
    return spans.sortedWith(compareBy({ it.second }, { -it.third })).map { (title, start, end) ->
        val lane = laneEnds.indexOfFirst { it < start }.takeIf { it >= 0 } ?: laneEnds.size.also { laneEnds += -1 }
        laneEnds[lane] = end
        AllDayBar(title, start, end, lane)
    }
}

@Composable
private fun ScheduleAxisTime(text: String, color: Color) {
    Text(
        text,
        fontSize = CompactTypography.fontSize,
        lineHeight = CompactTypography.lineHeight,
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

private const val ALL_DAY_MAX_LANES = 2
private val ALL_DAY_BAR_HEIGHT = 18.dp

/** 星期头下面的「全天」一栏；这周没有全天日程就不占地方。超出两行的折成「+n」。 */
@Composable
private fun AllDayStrip(
    weekDates: List<LocalDate>,
    events: Map<LocalDate, List<String>>,
    leftColWidth: Dp,
    onWallpaper: Boolean,
    axisTextColor: Color,
) {
    val bars = remember(weekDates, events) { allDayBars(weekDates, events) }
    if (bars.isEmpty()) return
    val shown = bars.filter { it.lane < ALL_DAY_MAX_LANES }
    val hidden = (0 until weekDates.size).associateWith { col -> bars.count { it.lane >= ALL_DAY_MAX_LANES && col in it.start..it.end } }
        .filterValues { it > 0 }
    val lanes = (shown.maxOf { it.lane } + 1) + (if (hidden.isNotEmpty()) 1 else 0)
    val barHeight = maxOf(ALL_DAY_BAR_HEIGHT, with(LocalDensity.current) { CompactTypography.lineHeight.toDp() } + 4.dp)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = 4.dp).height(barHeight * lanes + 2.dp * (lanes - 1))) {
        val dayWidth = (maxWidth - leftColWidth) / weekDates.size
        Text(
            "全天",
            fontSize = CompactTypography.fontSize,
            lineHeight = CompactTypography.lineHeight,
            color = axisTextColor,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(leftColWidth).height(barHeight).wrapContentHeight(),
        )
        for (bar in shown) {
            val barAccent = if (bar.title.startsWith(ExamSchedule.ALL_DAY_EXAM_PREFIX)) {
                MiuixTheme.colorScheme.error
            } else {
                SystemCalendarAccent
            }
            // 全天条很窄，不单独采样；用不透明的色底保留日历与考试的区分。
            val tint = barAccent.copy(alpha = 0.18f)
            val colors = MiuixTheme.colorScheme
            val fill = if (onWallpaper) tint.compositeOver(colors.surfaceContainer) else tint
            Box(
                Modifier
                    .offset(x = leftColWidth + dayWidth * bar.start, y = (barHeight + 2.dp) * bar.lane)
                    .width(dayWidth * (bar.end - bar.start + 1))
                    .height(barHeight)
                    .padding(horizontal = 1.5.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(fill),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    bar.title,
                    fontSize = CompactTypography.fontSize,
                    lineHeight = CompactTypography.lineHeight,
                    fontWeight = FontWeight.Medium,
                    color = if (onWallpaper) readableOn(fill, preferred = colors.onSurface) else barAccent,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
        for ((col, n) in hidden) {
            Text(
                "+$n",
                fontSize = CompactTypography.fontSize,
                lineHeight = CompactTypography.lineHeight,
                color = axisTextColor,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .offset(x = leftColWidth + dayWidth * col, y = (barHeight + 2.dp) * ALL_DAY_MAX_LANES)
                    .width(dayWidth).height(barHeight).wrapContentHeight(),
            )
        }
    }
}
