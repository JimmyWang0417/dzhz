package com.xjtu.toolbox.attendance

import com.xjtu.toolbox.attendance.l10n.AttendanceStrings
import com.xjtu.toolbox.attendance.l10n.AttendanceStringsTable
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.ui.glass.PageScaffold
import com.xjtu.toolbox.ui.glass.CouiToolbarActionButton
import com.xjtu.toolbox.ui.glass.tabContentPadding
import com.xjtu.toolbox.ui.glass.tabContentBottomPadding
import com.xjtu.toolbox.ui.components.AppPullToRefresh
import com.xjtu.toolbox.ui.components.ArrowPreference
import com.xjtu.toolbox.ui.components.FullPageState
import com.xjtu.toolbox.ui.adaptive.fullLineItem
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.itemsIndexed
import com.xjtu.toolbox.ui.components.enterOnce
import com.xjtu.toolbox.ui.glass.*
import com.xjtu.toolbox.platform.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Face
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.AppDatePickerDialog
import com.xjtu.toolbox.ui.components.AppSegmentedTabs
import com.xjtu.toolbox.ui.components.AppTabPager
import com.xjtu.toolbox.ui.components.EmptyState
import com.xjtu.toolbox.ui.components.ErrorState
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.OverlaySpinnerPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.SinkFeedback
import com.xjtu.toolbox.ui.components.overScrollVertical
import kotlin.time.Clock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.cache.savedPages
import com.xjtu.toolbox.cache.savedSubtitle
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.util.todayOnCampus
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.glass.rememberCouiTopAppBarScrollBehavior
import com.xjtu.toolbox.ui.theme.SemanticColors
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel

@Composable
fun AttendanceScreen(
    /** 本端的取数（Android / 桌面 = `:data` 的 `AppAttendanceSource`；serve 模式 = `:shared:network` 的 `CampusAttendanceApi`，三栏拿不到）。 */
    source: AttendanceSource,
    onBack: () -> Unit,
    /** 「快速考勤流水」（`AppRoute.Iclassface`）那一屏的入口。 */
    onOpenIclassface: (() -> Unit)? = null,
    /** 宿主的 saved state（「上次选的学期」在进程被回收后要还在）。 */
    savedState: CreationExtras.() -> SavedStateHandle = { SavedStateHandle() },
) {
    val authExpiry = LocalAuthExpiry.current
    val vm: AttendanceViewModel = viewModel(key = "attendance") {
        AttendanceViewModel(source, savedState(), savedPages(source))
    }
    val state by vm.state.collectAsStateWithLifecycle()

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    fun expired() = authExpiry.onAuthExpired(AppRoute.Attendance, onBack)
    LaunchedEffect(vm) {
        vm.events.collect { event ->
            when (event) {
                AttendanceEvent.AuthExpired -> expired()
                is AttendanceEvent.Message -> showBriefMessage(event.text)
            }
        }
    }

    val strings = AttendanceStrings.current
    val attendanceTabs = listOf(strings.tabRecords, strings.tabStreams, strings.tabStats)
    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
    PageScaffold(
        title = strings.title,
        // 副标题是页面上这份数据的学期（只读）；切换在右上角，没切成功之前这里不变
        subtitle = savedSubtitle(state.savedAt, updating = state.loading, normal = state.termName),
        onBack = onBack,
        // 大标题下面挂一排分段胶囊（#888）；页面放在 App 底栏上时也在顶栏下沿，不在底部叠两排
        bottomContent = {
            com.xjtu.toolbox.ui.components.DockedPageTabs(
                tabs = attendanceTabs,
                selectedTabIndex = selectedTab,
                onTabSelected = { selectedTab = it },
                visible = state.loaded,
            )
        },
        actions = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 快速考勤流水（电子班牌刷卡、人脸签到）：另一个系统的打卡记录，
                // 首页不再单独放入口，改从这里进去，做法照搬成绩页右上角的「成绩报表」。
                // 少了这一档（`onOpenIclassface == null`）就不画这个图标：点了会落到降级页的
                // 按钮不摆出来（见那个参数的 KDoc）。
                onOpenIclassface?.let { open ->
                    CouiToolbarActionButton(onClick = open) {
                        Icon(Icons.Default.Face, contentDescription = strings.actionIclassfaceDesc)
                    }
                }
                // 学期在右上角切一次，三个分栏共用
                if (state.terms.size > 1) {
                    var termMenuOpen by remember { mutableStateOf(false) }
                    com.xjtu.toolbox.ui.glass.CouiIconMenu(
                        expanded = termMenuOpen,
                        onExpandedChange = { termMenuOpen = it },
                        icon = { Icon(Icons.Default.DateRange, contentDescription = strings.actionSwitchTermDesc) },
                    ) {
                        state.terms.forEach { term ->
                            option(term.name, selected = term.bh == state.menuTermBh) { vm.selectTerm(term.bh) }
                        }
                    }
                }
            }
        },
        scrollBehavior = scrollBehavior,
        // 底部让位骨架统一加过了，这里再加一次会让提示条在底栏之上再多抬一段
    ) { page ->
        // 内容铺到顶栏下面；各列表自己把 page.top 放进 contentPadding
        when {
            !state.loaded && state.error == null -> {
                FullPageState(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = page.top)
                ) { com.xjtu.toolbox.ui.components.SkeletonList(Modifier.fillMaxSize(), rows = 6, rowHeight = 88.dp, slowMessage = strings.loadingSlow) }
            }
            !state.loaded -> {
                FullPageState(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = page.top)
                ) { ErrorState(message = state.error.orEmpty(), onRetry = { vm.load() }, modifier = Modifier.fillMaxSize()) }
            }
            else -> com.xjtu.toolbox.ui.components.PageBottomTabsHost(
                tabs = attendanceTabs,
                selectedTabIndex = selectedTab,
                onTabSelected = { selectedTab = it },
                modifier = Modifier.fillMaxSize(),
            ) {
                AppPullToRefresh(
                    isRefreshing = state.refreshing,
                    onRefresh = { vm.load(fromPull = true) },
                    scrollBehavior = scrollBehavior,
                    topPadding = page.top,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    // 宽屏记录分两三列铺开（见 AdaptiveCardGrid）
                    AppTabPager(
                        pageCount = 3,
                        selectedTabIndex = selectedTab,
                        onTabSelected = { selectedTab = it },
                        modifier = Modifier.fillMaxSize(),
                    ) { tab ->
                        when (tab) {
                            0 -> RecordList(state.records, page.top)
                            1 -> StreamList(
                                streams = state.streams,
                                supported = source.capabilities.streams,
                                error = state.streamsError,
                                retrying = state.streamsLoading,
                                onRetry = vm::retryStreams,
                                topPadding = page.top,
                            )
                            else -> StatList(state.stats, source.capabilities.stats, page.top)
                        }
                    }
                }
            }
        }
    }
}

/** 各分栏共用的列表外壳：[topPadding]（玻璃顶栏连同标签行的高度）放进列表顶部留白。 */
@Composable
private fun AttendanceListShell(
    isEmpty: Boolean,
    empty: @Composable (Modifier) -> Unit,
    topPadding: androidx.compose.ui.unit.Dp,
    bottomPadding: androidx.compose.ui.unit.Dp = 16.dp,
    content: androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope.() -> Unit,
) {
    if (isEmpty) {
        // 空态也报位置：不报的话顶栏退回按滚动事件累计，回弹时按钮轮廓会误亮
        LazyColumn(
            Modifier.fillMaxSize().overScrollVertical(),
            state = com.xjtu.toolbox.ui.glass.rememberReportedLazyListState(),
            contentPadding = tabContentPadding(PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp + topPadding)),
        ) {
            item(key = "empty") { empty(Modifier.fillParentMaxWidth().fillParentMaxHeight(0.6f)) }
        }
        return
    }
    com.xjtu.toolbox.ui.adaptive.AdaptiveCardGrid(
        modifier = Modifier.fillMaxSize().overScrollVertical(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp + topPadding, bottom = bottomPadding),
        spacing = 10.dp,
        content = content,
    )
}

@Composable
private fun RecordList(
    records: List<AttendanceWaterRecord>,
    topPadding: androidx.compose.ui.unit.Dp,
) {
    val strings = AttendanceStrings.current
    AttendanceListShell(
        isEmpty = records.isEmpty(),
        empty = { EmptyState(title = strings.emptyRecords, modifier = it) },
        topPadding = topPadding,
    ) {
        itemsIndexed(records, key = { _, it -> it.sbh }) { i, record ->
            Card(modifier = Modifier.enterOnce(i + 1), colors = CardDefaults.defaultColors(color = AppCardColor)) {
                Column(Modifier.padding(16.dp)) {
                    Text(record.courseName, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.SemiBold)
                    Text(
                        strings.recordDetail(record.date, record.startTime, record.endTime, record.status.localizedName(strings)),
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                    )
                    if (record.location.isNotBlank()) {
                        Text(
                            record.location,
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                        )
                    }
                }
            }
        }
    }
}

/**
 * 打卡流水：原始刷卡记录，跟"流水"（考勤结果）不是一回事——这里没有课程、
 * 没有考勤状态，只有"什么时候在哪台设备刷了一下、这次刷卡算不算数"。
 */
@Composable
private fun StreamList(
    streams: List<AttendanceStream>,
    /** 本端这一份取数真拿得到打卡流水吗（见 [AttendanceCapabilities.streams]）。 */
    supported: Boolean,
    /** 这一栏单独没拉到（其余两栏正常）：显示失败和重试，不能说成「暂无」。 */
    error: String?,
    retrying: Boolean,
    onRetry: () -> Unit,
    topPadding: androidx.compose.ui.unit.Dp,
) {
    val strings = AttendanceStrings.current
    AttendanceListShell(
        isEmpty = streams.isEmpty(),
        empty = {
            when {
                retrying -> com.xjtu.toolbox.ui.components.SkeletonList(it, rows = 4, rowHeight = 64.dp)
                error != null -> ErrorState(message = error, onRetry = onRetry, modifier = it)
                else -> EmptyState(
                    title = if (supported) strings.emptyStreams else strings.unsupportedStreamsTitle,
                    subtitle = if (supported) "" else strings.unsupportedStreamsSubtitle,
                    modifier = it,
                )
            }
        },
        topPadding = topPadding,
    ) {
        // 不给 key：id 可能缺失，同一台设备同一秒刷两次时拼出来的 key 会重复，Compose 直接崩。
        itemsIndexed(streams) { i, stream ->
            Card(modifier = Modifier.enterOnce(i + 1), colors = CardDefaults.defaultColors(color = AppCardColor)) {
                Row(
                    Modifier.padding(16.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stream.collectTime.ifBlank { strings.unknownTime },
                            style = MiuixTheme.textStyles.body1,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (stream.location.isNotBlank()) {
                            Text(
                                stream.location,
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                    Text(
                        if (stream.effective) strings.streamEffective else strings.streamIneffective,
                        style = MiuixTheme.textStyles.body2,
                        color = if (stream.effective) {
                            MiuixTheme.colorScheme.primary
                        } else {
                            MiuixTheme.colorScheme.onSurfaceVariantSummary
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun StatList(
    stats: List<CourseAttendanceStat>,
    /** 本端这一份取数真拿得到统计吗（见 [AttendanceCapabilities.stats]）。 */
    supported: Boolean,
    topPadding: androidx.compose.ui.unit.Dp,
) {
    val strings = AttendanceStrings.current
    AttendanceListShell(
        isEmpty = stats.isEmpty(),
        empty = {
            EmptyState(
                title = if (supported) strings.emptyStats else strings.unsupportedStatsTitle,
                subtitle = if (supported) "" else strings.unsupportedStatsSubtitle,
                modifier = it,
            )
        },
        topPadding = topPadding,
    ) {
        itemsIndexed(stats, key = { _, it -> it.subjectName + it.subjectCode }) { i, stat ->
            val colors = SemanticColors.current
            Card(modifier = Modifier.enterOnce(i + 1), colors = CardDefaults.defaultColors(color = AppCardColor)) {
                Column(Modifier.padding(16.dp)) {
                    Text(stat.subjectName, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.SemiBold)
                    Text(
                        strings.statSummary(stat.normalCount, stat.lateCount, stat.absenceCount, stat.leaveCount),
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                    )
                    // 四种状态各占多少，一眼能看出这门课有没有问题；进场时从左到右揭开
                    Spacer(Modifier.height(10.dp))
                    com.xjtu.toolbox.ui.components.SegmentedBar(
                        parts = listOf(
                            stat.normalCount.toFloat() to colors.success.foreground,
                            stat.lateCount.toFloat() to colors.warning.foreground,
                            stat.absenceCount.toFloat() to colors.danger.foreground,
                            stat.leaveCount.toFloat() to MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.5f),
                        ),
                        trackColor = MiuixTheme.colorScheme.outline.copy(alpha = 0.12f),
                        height = 6.dp,
                        delayMillis = 120,
                    )
                }
            }
        }
    }
}

internal fun WaterType.localizedName(strings: AttendanceStringsTable): String = when (this) {
    WaterType.NORMAL -> strings.statusNormal
    WaterType.LATE -> strings.statusLate
    WaterType.ABSENCE -> strings.statusAbsence
    WaterType.LEAVE -> strings.statusLeave
    WaterType.UNKNOWN -> strings.statusUnknown
}
