package com.xjtu.toolbox.calendar

import io.github.dzhz.ui.lists.PageList
import io.github.dzhz.ui.theme.TextSizes
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.StatTiles
import io.github.dzhz.ui.lists.StatItem
import io.github.dzhz.ui.lists.GroupRowShape
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.lists.Dot
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.schedule.CourseColors
import io.github.dzhz.ui.motion.AnimatedBar
import io.github.dzhz.ui.motion.SkeletonList
import io.github.dzhz.ui.lists.stableLazyListKeys
import io.github.dzhz.ui.surface.AppCardColor
import io.github.dzhz.ui.controls.BackButton
import io.github.dzhz.ui.motion.HeroMesh
import io.github.dzhz.ui.motion.RollingNumberText
import io.github.dzhz.ui.motion.enterOnce
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.glassTop
import com.xjtu.toolbox.util.todayOnCampus
import com.xjtu.toolbox.util.formatTwoDigits
import com.xjtu.toolbox.util.weekdayXingqiZh
import io.github.dzhz.ui.glass.GlassTopBarScrollBehavior
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import kotlin.math.roundToInt
import kotlinx.datetime.LocalDate

/**
 * 校历屏。
 *
 * 「完全一致」里最容易做到真一致的一屏：模型（[SchoolTerm]/[CalendarEvent]）与全部换算
 * （进度、周次、剩余天数）都在共享层，**两端跑同一份代码同一份算法**，只有取数实现不同
 * （见 [SchoolCalendarSource]）。
 *
 * @param calendarImage 学年校历原图的展示槽（平台能力，null = 本端没有原图）；
 *   槽的实现方自己知道该画哪一年的图（参数就是当前选中学期的 `yearName`）。
 */
@Composable
fun SchoolCalendarScreen(
    source: SchoolCalendarSource,
    onBack: () -> Unit,
    calendarImage: (@Composable (selectedYear: String?) -> Unit)? = null,
) {
    var terms by remember { mutableStateOf<List<SchoolTerm>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    /** 错误页「重试」：换个键让下面的加载重跑一遍（#1026）。 */
    var retryKey by remember { mutableIntStateOf(0) }
    var selectedTermIndex by remember { mutableIntStateOf(0) }

    val strings = com.xjtu.toolbox.schedule.l10n.ScheduleStrings.current
    val lang = com.xjtu.toolbox.l10n.AppLocale.current
    val today = remember { todayOnCampus() }
    com.xjtu.toolbox.ui.components.ReportToPidai(strings.schoolCalTitle, hint = strings.schoolCalPidaiHint) {
        val term = terms.getOrNull(selectedTermIndex) ?: return@ReportToPidai null
        com.xjtu.toolbox.ui.components.pidaiSnapshot {
            filter(strings.scTerm, term.termName) // l10n-ignore
            val week = term.currentWeek(today)
            note("${term.startDate} 至 ${term.endDate}，共 ${term.totalWeeks} 周" + // l10n-ignore
                if (week > 0) "；今天第 $week 周，距结束还有 ${term.daysRemaining(today)} 天" else "") // l10n-ignore
            if (term.events.isNotEmpty()) {
                section("校历安排", term.events, max = 25) { "${it.name}：${it.startDate} ~ ${it.endDate}（${it.days}天）" } // l10n-ignore
            }
        }
    }
    val scrollState = rememberLazyListState()
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    // 玻璃顶栏（经典风格下为 null，一切照旧），用法见 ui/glass/GlassTopBar.kt

    LaunchedEffect(source, retryKey) {
        errorMessage = null
        // 本机存的上一份先画出来，不等联网（#948）；联网回来再换成最新的，选中的学期按新数据重算
        val cached = runCatching { source.cachedTerms() }.getOrNull()
        if (cached != null && terms.isEmpty()) {
            terms = cached
            selectedTermIndex = defaultTermIndex(cached, today)
        }
        isLoading = cached == null
        try {
            val result = source.terms()
            // 先画的那份上用户已经换了学期就别跳回去：按学期名在新数据里找回来
            val picked = terms.getOrNull(selectedTermIndex)?.termName
            val userMoved = cached != null && selectedTermIndex != defaultTermIndex(cached, today)
            terms = result
            selectedTermIndex = result.indexOfFirst { it.termName == picked }.takeIf { userMoved && it >= 0 }
                ?: defaultTermIndex(result, today)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // 已经画着本机那份就不换成出错页
            if (cached == null) errorMessage = FriendlyError.of(e, strings.schoolCalActionLoad)
        }
        isLoading = false
    }

    PageScaffold(
        title = strings.schoolCalTitle,
        subtitle = terms.getOrNull(selectedTermIndex)?.termName.orEmpty(),
        navigationIcon = {
            BackButton(onBack)
        },
        actions = {
            if (terms.size > 1) {
                var termMenuOpen by remember { mutableStateOf(false) }
                io.github.dzhz.ui.glass.GlassIconMenu(
                    expanded = termMenuOpen,
                    onExpandedChange = { termMenuOpen = it },
                    icon = { Icon(Icons.Default.DateRange, contentDescription = strings.schoolCalSwitchTerm) },
                ) {
                    terms.forEachIndexed { index, term ->
                        option(term.termName, selected = index == selectedTermIndex) {
                            selectedTermIndex = index
                        }
                    }
                }
            }
        },
        scrollBehavior = scrollBehavior,
    ) { page ->
        Box(Modifier.fillMaxSize()) {
            when {
                isLoading -> SkeletonList(
                    Modifier.fillMaxSize().padding(top = page.top)
                        .semantics { contentDescription = strings.schoolCalLoadingCd },
                    rowHeight = 80.dp,
                )
                errorMessage != null -> {
                    io.github.dzhz.ui.feedback.ErrorState(
                        message = errorMessage!!,
                        onRetry = { retryKey++ },
                        icon = Icons.Default.CloudOff,
                        modifier = Modifier.fillMaxSize().padding(top = page.top),
                    )
                }
                terms.isEmpty() -> {
                    io.github.dzhz.ui.feedback.EmptyState(strings.schoolCalEmpty, modifier = Modifier.fillMaxSize().padding(top = page.top))
                }
                else -> {
                    val currentTerm = terms.getOrNull(selectedTermIndex) ?: terms.first()
                    TermContent(
                        currentTerm = currentTerm,
                        today = today,
                        listState = scrollState,
                        scrollBehavior = scrollBehavior,
                        glassTop = page.top,
                        calendarImage = calendarImage,
                    )
                }
            }
        }
    }
}

@Composable
private fun TermContent(
    currentTerm: SchoolTerm,
    today: LocalDate,
    listState: LazyListState,
    scrollBehavior: GlassTopBarScrollBehavior,
    glassTop: androidx.compose.ui.unit.Dp = 0.dp,
    calendarImage: (@Composable (selectedYear: String?) -> Unit)? = null,
) {
    // 动画交给 HeroCard 里的滚动数字和进度条（从 0 长上来）；以前 animateFloatAsState 的初值就是目标值，进场根本不动
    val progress = currentTerm.progress(today)
    val currentWeek = currentTerm.currentWeek(today)
    val daysRemaining = currentTerm.daysRemaining(today)
    val todayEvent = currentTerm.todayEvent(today)
    val isBeforeTerm = today < currentTerm.startDate
    val isAfterTerm = today > currentTerm.endDate

    // 宽屏两栏：左边是「这学期现在到哪了」（学期切换、状态卡、统计），右边是整学期的日程时间轴。
    // 以前整页限宽 720 居中，平板横屏左右各空一大块，时间轴还得滚过状态卡才看得到。
    val eventKeys = remember(currentTerm.id, currentTerm.events) {
        currentTerm.events.stableLazyListKeys { "calendar_event:${currentTerm.id}:${it.id}" }
    }
    // 状态区：英雄卡片（当前状态 + 进度）+ 统计信息行；学期切换在顶栏右上角
    val statusItems: androidx.compose.foundation.lazy.LazyListScope.() -> Unit = {
        // 整页依次登场：学期卡 → 统计 → 日程标题 → 时间轴前几项
        item(key = "calendar_hero") {
            Box(Modifier.enterOnce()) {
                HeroCard(
                    currentTerm = currentTerm,
                    today = today,
                    currentWeek = currentWeek,
                    todayEvent = todayEvent,
                    progress = progress,
                    daysRemaining = daysRemaining,
                    isBeforeTerm = isBeforeTerm,
                    isAfterTerm = isAfterTerm
                )
            }
        }
        item(key = "calendar_stats") {
            Box(Modifier.enterOnce()) {
                StatsRow(
                    totalWeeks = currentTerm.totalWeeks,
                    workDays = currentTerm.workDays,
                    daysRemaining = daysRemaining,
                    currentWeek = currentWeek,
                    isBeforeTerm = isBeforeTerm,
                    isAfterTerm = isAfterTerm
                )
            }
        }
        // 学期状态之后、日程之前：整学年校历原图，点开可放大、保存
        if (calendarImage != null) {
            item(key = "calendar_image") {
                calendarImage(currentTerm.yearName)
            }
        }
    }
    // ── 事件时间轴 ──────────────────────────────────
    val timelineItems: androidx.compose.foundation.lazy.LazyListScope.() -> Unit = {
        item(key = "calendar_timeline_label") {
            // 分组小标题：和设置页各组同一种（小号、次要色），不再用一行粗体大字压在列表上
            Text(
                com.xjtu.toolbox.schedule.l10n.ScheduleStrings.current.schoolCalEventsHeader(currentTerm.events.size.toString()),
                style = DzhzTheme.type.note,
                fontWeight = FontWeight.Medium,
                color = DzhzTheme.colors.muted,
                modifier = Modifier.enterOnce().padding(start = 32.dp, end = 32.dp, top = 20.dp, bottom = 8.dp),
            )
        }

        itemsIndexed(currentTerm.events, key = { index, _ -> eventKeys[index] }) { index, event ->
            val isPast = today > event.endDate
            val isCurrent = today >= event.startDate && today <= event.endDate
            EventTimelineItem(
                modifier = Modifier.enterOnce(),
                event = event,
                isPast = isPast,
                isCurrent = isCurrent,
                isFirst = index == 0,
                isLast = index == currentTerm.events.lastIndex
            )
        }
    }

    io.github.dzhz.ui.glass.ReportScrollPosition(listState, scrollBehavior)
    // 分不分两栏按本页实际宽度定：导航占掉一截后，日程栏不够 360dp 就放回状态区下面（#1040）
    io.github.dzhz.ui.adaptive.AdaptivePanes(
        paneWidth = CalendarStatusPaneWidth,
        minMainWidth = 360.dp,
        modifier = Modifier.fillMaxSize(),
    ) { wide ->
    if (!wide) {
        PageList(state = listState, contentPadding = PaddingValues(top = glassTop, bottom = 24.dp)) {
            statusItems()
            timelineItems()
        }
    } else {
        Row(Modifier.fillMaxSize()) {
            PageList(
                modifier = Modifier.width(CalendarStatusPaneWidth).fillMaxHeight(),
                contentPadding = PaddingValues(top = glassTop, bottom = 24.dp),
            ) {
                statusItems()
            }
            PageList(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                state = listState,
                contentPadding = PaddingValues(top = glassTop, bottom = 24.dp),
            ) {
                timelineItems()
            }
        }
    }
    }
}

/** 双栏时左边状态区的宽度。 */
private val CalendarStatusPaneWidth = 440.dp

@Composable
private fun HeroCard(
    currentTerm: SchoolTerm,
    today: LocalDate,
    currentWeek: Int,
    todayEvent: CalendarEvent?,
    progress: Float,
    daysRemaining: Int,
    isBeforeTerm: Boolean,
    isAfterTerm: Boolean
) {
    val primaryColor = DzhzTheme.colors.accent

    SolidCard(modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)) {
        Box(Modifier.fillMaxWidth()) {
            HeroMesh(
                base = AppCardColor,
                accent = primaryColor,
                modifier = Modifier.matchParentSize(),
            )
            Column(Modifier.padding(20.dp)) {
                // 主标题：当前状态
                val strings = com.xjtu.toolbox.schedule.l10n.ScheduleStrings.current
                val lang = com.xjtu.toolbox.l10n.AppLocale.current
                val statusTitle = when {
                    isAfterTerm -> strings.schoolCalAfterTerm
                    isBeforeTerm -> strings.schoolCalBeforeTerm((currentTerm.startDate.toEpochDays() - today.toEpochDays()).toInt())
                    todayEvent != null -> todayEvent.name
                    currentWeek > 0 -> strings.schoolCalWeekNum(currentWeek.toString())
                    else -> currentTerm.termName
                }

                Text(
                    statusTitle,
                    style = DzhzTheme.type.body,
                    fontWeight = FontWeight.Bold,
                    color = DzhzTheme.colors.ink
                )

                Text(
                    fullDateCn(today, lang),
                    style = DzhzTheme.type.small,
                    color = DzhzTheme.colors.muted,
                    modifier = Modifier.padding(top = 2.dp)
                )

                // 今日事件备注
                if (todayEvent != null && todayEvent.remark.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        todayEvent.remark,
                        style = DzhzTheme.type.small,
                        color = DzhzTheme.colors.accent,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // 学期进度条
                if (!isBeforeTerm && !isAfterTerm || isAfterTerm) {
                    Spacer(Modifier.height(16.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            monthDaySlash(currentTerm.startDate),
                            fontSize = TextSizes.Note,
                            color = DzhzTheme.colors.muted
                        )
                        RollingNumberText(
                            value = progress * 100.0,
                            format = ::percent0,
                            style = DzhzTheme.type.note,
                            fontWeight = FontWeight.Medium,
                            color = primaryColor,
                            durationMillis = 700,
                        )
                        Text(
                            monthDaySlash(currentTerm.endDate),
                            fontSize = TextSizes.Note,
                            color = DzhzTheme.colors.muted
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    // 进度条从左边长到今天的位置，端点一个柔光点标出「现在」
                    AnimatedBar(
                        progress = progress,
                        color = primaryColor,
                        height = 6.dp,
                        glowTip = !isAfterTerm,
                    )
                }
            }
        }
    }
}

@Composable
private fun StatsRow(
    totalWeeks: Int,
    workDays: Int,
    daysRemaining: Int,
    currentWeek: Int,
    isBeforeTerm: Boolean,
    isAfterTerm: Boolean
) = StatTiles(
    com.xjtu.toolbox.schedule.l10n.ScheduleStrings.current.let { strings ->
        listOf(
            StatItem(strings.schoolCalStatTotal, strings.schoolCalStatWeeks(totalWeeks.toString())),
            StatItem(strings.schoolCalStatWorkdays, strings.schoolCalStatDays(workDays.toString())),
            StatItem(strings.schoolCalStatRemaining, if (daysRemaining > 0) strings.schoolCalStatDays(daysRemaining.toString()) else strings.schoolCalStatEnded, emphasized = daysRemaining > 0),
        )
    },
    Modifier.padding(horizontal = 16.dp),
)

/**
 * 日程表的一行，整列连成一张卡（首行圆上角、末行圆下角）：
 * 左边一颗事件色圆点，中间名字和天数，右边日期右对齐成一列。
 * 进行中的那行日期用事件色、带「进行中」；过去的只把文字换成次要色，不整行半透明（半透明会透出卡片底下的东西）。
 */
@Composable
private fun EventTimelineItem(
    event: CalendarEvent,
    isPast: Boolean,
    isCurrent: Boolean,
    isFirst: Boolean,
    isLast: Boolean,
    modifier: Modifier = Modifier,
) {
    val strings = com.xjtu.toolbox.schedule.l10n.ScheduleStrings.current
    val lang = com.xjtu.toolbox.l10n.AppLocale.current
    val fallbackColor = DzhzTheme.colors.accent  // 用主题色兜底，深色主题下也有对比度
    val accentColor = remember(event.colorHex) {
        CourseColors.parseHex(event.colorHex) ?: fallbackColor
    }
    val muted = DzhzTheme.colors.muted

    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(GroupRowShape(isFirst, isLast))
            .background(AppCardColor)
    ) {
        val ink = if (isPast) muted else DzhzTheme.colors.ink
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Dot(accentColor.copy(alpha = if (isPast) 0.4f else 1f), size = 8.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        event.name,
                        style = DzhzTheme.type.body,
                        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                        color = ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (isCurrent) {
                        Spacer(Modifier.width(6.dp))
                        Tag(strings.schoolCalEventOngoing, color = accentColor)
                    }
                }
                val span = if (event.startDate == event.endDate) strings.schoolCalStatDays(event.days.toString())
                else strings.schoolCalEventSpanUntil(event.days, monthDayCn(event.endDate, lang))
                Text(
                    span,
                    style = DzhzTheme.type.note,
                    color = muted,
                    modifier = Modifier.padding(top = 2.dp)
                )
                if (event.remark.isNotEmpty() && isCurrent) {
                    Text(
                        event.remark,
                        style = DzhzTheme.type.note,
                        color = muted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    monthDayCn(event.startDate, lang),
                    style = DzhzTheme.type.small,
                    fontWeight = FontWeight.Medium,
                    color = if (isCurrent) accentColor else ink,
                )
                Text(
                    com.xjtu.toolbox.l10n.L10nFormat.weekdayFull(event.startDate.dayOfWeek, lang),
                    style = DzhzTheme.type.note,
                    color = muted,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        // 文字起点：16 边距 + 8 圆点 + 12
    }
}

// ─────────────────────────────────────────────────────────────────────
//  日期与数字的文案
//   [fullDateCn]「2026年9月1日 星期二」／ [monthDaySlash]「09/01」／ [monthDayCn]「9月1日」
//   [percent0]「42%」／ [int0]「42」
// ─────────────────────────────────────────────────────────────────────

private fun fullDateCn(date: LocalDate, lang: com.xjtu.toolbox.l10n.ResolvedLanguage): String =
    "${com.xjtu.toolbox.l10n.L10nFormat.yearMonthDay(date, lang)} ${com.xjtu.toolbox.l10n.L10nFormat.weekdayFull(date.dayOfWeek, lang)}"

private fun monthDayCn(date: LocalDate, lang: com.xjtu.toolbox.l10n.ResolvedLanguage): String =
    com.xjtu.toolbox.l10n.L10nFormat.monthDay(date, lang)

private fun monthDaySlash(date: LocalDate): String =
    "${formatTwoDigits(date.month.ordinal + 1)}/${formatTwoDigits(date.day)}"

private fun percent0(value: Float): String = "${value.roundToInt()}%"

