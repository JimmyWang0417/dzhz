package com.xjtu.toolbox.attendance

import io.github.dzhz.ui.lists.PageList
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.glass.GlassIconMenu
import com.xjtu.toolbox.attendance.l10n.AttendanceStrings
import com.xjtu.toolbox.attendance.l10n.AttendanceStringsTable
import com.xjtu.toolbox.platform.showBriefMessage
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import io.github.dzhz.ui.glass.GlassToolbarTextButton
import io.github.dzhz.ui.feedback.DropRefresh
import io.github.dzhz.ui.feedback.FullPageState
import androidx.compose.foundation.lazy.staggeredgrid.itemsIndexed
import io.github.dzhz.ui.motion.enterOnce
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Face
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.auth.LocalAuthExpiry
import io.github.dzhz.ui.page.AppTabPager
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.ErrorState
import com.xjtu.toolbox.cache.savedPages
import com.xjtu.toolbox.cache.savedSubtitle
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.CourseLinkAccess
import com.xjtu.toolbox.schedule.LessonReplayLink
import com.xjtu.toolbox.schedule.LessonSession
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import io.github.dzhz.ui.theme.SemanticColors
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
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
    /** 本科生正式账号才提供，进入应用内的专用核验页。 */
    onOpenFaceCheckIn: (() -> Unit)? = null,
    /** 宿主的 saved state（「上次选的学期」在进程被回收后要还在）。 */
    savedState: CreationExtras.() -> SavedStateHandle = { SavedStateHandle() },
    replayLinks: CourseLinkAccess? = null,
    onNavigate: (AppRoute) -> Unit = {},
) {
    val authExpiry = LocalAuthExpiry.current
    val vm: AttendanceViewModel = viewModel(key = "attendance") {
        AttendanceViewModel(source, savedState(), savedPages(source))
    }
    val state by vm.state.collectAsStateWithLifecycle()

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    if (onOpenFaceCheckIn != null) {
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.onCheckInResume() }
    }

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
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    PageScaffold(
        title = strings.title,
        // 副标题是页面上这份数据的学期（只读）；切换在右上角，没切成功之前这里不变
        subtitle = savedSubtitle(state.savedAt, updating = state.loading, normal = state.termName),
        onBack = onBack,
        // 大标题下面挂一排分段胶囊（#888）；页面放在 App 底栏上时也在顶栏下沿，不在底部叠两排
        bottomContent = {
            if (state.loaded) io.github.dzhz.ui.page.DockedPageTabs(
                tabs = attendanceTabs,
                selectedTabIndex = selectedTab,
                onTabSelected = { selectedTab = it },
            )
        },
        actions = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onOpenFaceCheckIn != null) {
                    GlassToolbarTextButton(strings.faceTitle, onClick = {
                        vm.leavingForCheckIn()
                        onOpenFaceCheckIn()
                    })
                }
                // 快速考勤流水（电子班牌刷卡、人脸签到）：另一个系统的打卡记录，
                // 首页不再单独放入口，改从这里进去，做法照搬成绩页右上角的「成绩报表」。
                // 少了这一档（`onOpenIclassface == null`）就不画这个图标：点了会落到降级页的
                // 按钮不摆出来（见那个参数的 KDoc）。
                onOpenIclassface?.let { open ->
                    GlassToolbarActionButton(onClick = open) {
                        Icon(Icons.Default.Face, contentDescription = strings.actionIclassfaceDesc)
                    }
                }
                // 学期在右上角切一次，三个分栏共用
                if (state.terms.size > 1) {
                    var termMenuOpen by remember { mutableStateOf(false) }
                    io.github.dzhz.ui.glass.GlassIconMenu(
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
                ) { io.github.dzhz.ui.motion.SkeletonList(Modifier.fillMaxSize(), rows = 6, rowHeight = 88.dp, slowMessage = strings.loadingSlow) }
            }
            !state.loaded -> {
                FullPageState(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = page.top)
                ) { ErrorState(message = state.error.orEmpty(), onRetry = { vm.load() }, modifier = Modifier.fillMaxSize()) }
            }
            else -> Box(Modifier.fillMaxSize()) {
                DropRefresh(
                    refreshing = state.refreshing,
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
                            0 -> RecordList(state.records, page.top, replayLinks, onNavigate)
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
        PageList(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp + topPadding)) {
            item(key = "empty") { empty(Modifier.fillParentMaxWidth().fillParentMaxHeight(0.6f)) }
        }
        return
    }
    io.github.dzhz.ui.adaptive.AdaptiveCardGrid(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp + topPadding, bottom = bottomPadding),
        spacing = 10.dp,
        content = content,
    )
}

@Composable
private fun RecordList(
    records: List<AttendanceWaterRecord>,
    topPadding: androidx.compose.ui.unit.Dp,
    replayLinks: CourseLinkAccess?,
    onNavigate: (AppRoute) -> Unit,
) {
    val strings = AttendanceStrings.current
    var selected by remember(records, replayLinks) { mutableStateOf<AttendanceWaterRecord?>(null) }
    val session = selected?.let { LessonSession.from(it) }
    var link by remember(session, replayLinks) { mutableStateOf<LessonReplayLink?>(null) }
    var loading by remember(session, replayLinks) { mutableStateOf(session != null) }
    LaunchedEffect(session, replayLinks) {
        link = session?.let { replayLinks?.lessonReplayFor(it) }
        loading = false
    }
    AttendanceListShell(
        isEmpty = records.isEmpty(),
        empty = { EmptyState(title = strings.emptyRecords, modifier = it) },
        topPadding = topPadding,
    ) {
        itemsIndexed(records.groupBy { it.date }.toList(), key = { _, day -> day.first }) { _, (date, day) ->
            Column(Modifier.enterOnce()) {
                Text(date, Modifier.padding(start = 4.dp, top = 10.dp, bottom = 8.dp), color = DzhzTheme.colors.muted, style = DzhzTheme.type.small, fontWeight = FontWeight.Medium)
                SolidCard(Modifier.fillMaxWidth()) {
                    for (record in day) {
                        val expandable = replayLinks != null && LessonSession.from(record) != null
                        val expanded = selected == record
                        ListRow(
                            record.courseName,
                            note = listOf("${record.startTime}–${record.endTime}", record.location).filter { it.isNotBlank() }.joinToString(" · "),
                            trailing = {
                                val status = record.status
                                if (status == WaterType.NORMAL) Text(status.localizedName(strings), color = DzhzTheme.colors.muted, style = DzhzTheme.type.note)
                                else Tag(status.localizedName(strings), color = if (status == WaterType.ABSENCE) DzhzTheme.colors.danger else SemanticColors.current.warning.foreground)
                            },
                            chevron = expandable,
                            onClick = { selected = if (expanded) null else record }.takeIf { expandable },
                        )
                        if (expanded) {
                            val target = link
                            val label = when {
                                loading -> strings.replayLoading
                                target?.activityId != null -> strings.lessonReplay
                                target != null -> strings.lmsCourse
                                else -> strings.lmsCourseUnavailable
                            }
                            ListRow(
                                label,
                                chevron = target != null,
                                onClick = target?.let { { onNavigate(AppRoute.Lms(it.courseId, it.activityId)) } },
                            )
                        }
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
                retrying -> io.github.dzhz.ui.motion.SkeletonList(it, rows = 4, rowHeight = 64.dp)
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
            SolidCard(Modifier.enterOnce()) {
                Row(
                    Modifier.padding(16.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stream.collectTime.ifBlank { strings.unknownTime },
                            style = DzhzTheme.type.body,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (stream.location.isNotBlank()) {
                            Text(
                                stream.location,
                                style = DzhzTheme.type.small,
                                color = DzhzTheme.colors.muted,
                            )
                        }
                    }
                    if (!stream.effective) Tag(strings.streamIneffective, color = SemanticColors.current.warning.foreground)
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
            SolidCard(Modifier.enterOnce()) {
                Column(Modifier.padding(16.dp)) {
                    Text(stat.subjectName, style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold)
                    Text(
                        strings.statSummary(stat.normalCount, stat.lateCount, stat.absenceCount, stat.leaveCount),
                        style = DzhzTheme.type.small,
                        color = DzhzTheme.colors.muted
                    )
                    // 四种状态各占多少，一眼能看出这门课有没有问题；进场时从左到右揭开
                    Spacer(Modifier.height(10.dp))
                    io.github.dzhz.ui.motion.SegmentedBar(
                        parts = listOf(
                            stat.normalCount.toFloat() to colors.success.foreground,
                            stat.lateCount.toFloat() to colors.warning.foreground,
                            stat.absenceCount.toFloat() to colors.danger.foreground,
                            stat.leaveCount.toFloat() to DzhzTheme.colors.muted.copy(alpha = 0.5f),
                        ),
                        trackColor = DzhzTheme.colors.outline.copy(alpha = 0.12f),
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
