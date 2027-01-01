package com.xjtu.toolbox.schedule


import io.github.dzhz.ui.lists.EntryCard
import io.github.dzhz.ui.lists.PageList
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.theme.strong
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.Dot
import io.github.dzhz.ui.controls.AppIconButton
import io.github.dzhz.ui.feedback.ProgressLine
import io.github.dzhz.ui.surface.WallpaperPanel
import io.github.dzhz.ui.schedule.WeekPreview
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.controls.NumberGrid
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.lists.VerticalSectionDivider
import androidx.compose.foundation.layout.Box
import io.github.dzhz.ui.surface.SolidCard
import com.xjtu.toolbox.platform.rememberCopyText
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.ContentCopy
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.background.pageBackgroundColor
import androidx.lifecycle.repeatOnLifecycle
import io.github.dzhz.ui.feedback.DropRefresh
import androidx.compose.foundation.layout.height
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import io.github.dzhz.ui.overlay.RoundDialog
import kotlinx.coroutines.delay
import com.xjtu.toolbox.auth.LocalAuthExpiry
import io.github.dzhz.ui.platform.BackHandler
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.schedule.l10n.ScheduleStrings
import com.xjtu.toolbox.util.WEEKDAY_CHARS_ZH
import com.xjtu.toolbox.util.minuteOfDayText
import com.xjtu.toolbox.util.todayOnCampus
import io.github.dzhz.ui.page.AppPageScaffold
import io.github.dzhz.ui.overlay.RoundSheet
import io.github.dzhz.ui.feedback.overScrollVertical
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.DisposableEffect
import kotlinx.coroutines.flow.drop
import androidx.compose.ui.draw.alpha

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.outlined.EventAvailable
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.selection.SelectionContainer
import io.github.dzhz.ui.controls.AppSegmentedTabs
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.motion.SkeletonList
import io.github.dzhz.ui.feedback.ErrorState
import com.xjtu.toolbox.ui.components.GapNote
import io.github.dzhz.ui.theme.SemanticColors
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.plus
import com.xjtu.toolbox.nav.AppRoute
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.util.campusTimeHint
import com.xjtu.toolbox.inbox.SelfTodoStore
import io.github.dzhz.ui.overlay.ElementAnchor
import io.github.dzhz.ui.overlay.LocalMorphSourceTracker
import io.github.dzhz.ui.overlay.ElementSheet
import io.github.dzhz.ui.overlay.MorphSourceTracker
import io.github.dzhz.ui.background.pageMutedColor

private val scheduleSidePaneWidth = 360.dp

/**
 * 常驻右栏时周表至少要留的宽度：56dp 时间轴加七列，每列约 55dp，课名还能看清两三个字。
 * 放不下就不常驻右栏，点课弹详情（#1040）。
 */
private val scheduleMinWeekWidth = 440.dp

@Composable
fun ScheduleScreen(
    /** 宿主槽位（见 [ScheduleHost]）：本地落盘、教务会话、分享面板，以及考勤 / 思源学堂 / 教室座位数那几档「只有某些端才有」的能力。 */
    host: ScheduleHost,
    onBack: () -> Unit = {},  // 用于 catch AuthExpired 时退出
    onActionsChange: ((@Composable androidx.compose.foundation.layout.RowScope.() -> Unit)?) -> Unit = {},
    onBottomContentChange: ((@Composable () -> Unit)?) -> Unit = {},
    contentBottomPadding: androidx.compose.ui.unit.Dp = 0.dp,
    /**
     * 顶栏盖在内容上面时（首页日程 tab 的玻璃顶栏，plan2 Y2）顶栏的总高度。
     * 各栏的滚动内容把它当作顶部留白，从顶栏下面穿过；0 = 顶栏不盖内容，和原来一样。
     */
    contentTopPadding: androidx.compose.ui.unit.Dp = 0.dp,
    /** 首页日程 tab 的顶栏折叠行为（顶栏在 MainScreen 里），交给各栏的下拉刷新协调。 */
    topAppBarScrollBehavior: io.github.dzhz.ui.glass.GlassTopBarScrollBehavior? = null,
    /** 课程详情面板里的下钻入口（教材全文 / 课程回放 / 考勤）要能跳到别的功能页。 */
    onNavigate: (AppRoute) -> Unit = {},
    /** 课表壁纸取景页（只有能设壁纸的端传）：参数是全部课程、要画的周次和关闭回调。 */
    wallpaperEditor: (@Composable (courses: List<CourseItem>, week: Int, onDismiss: () -> Unit) -> Unit)? = null,
    /** 系统日历开关与 ICS 导入面板（只有能读系统日历的端传）：选中的 ICS 正文交给 [onIcs]。 */
    systemCalendarPanel: (@Composable (onIcs: (String) -> Unit, onExport: (() -> Unit)?, onDismiss: () -> Unit) -> Unit)? = null,
    /** 外部（例如插件 `cap.custom_schedule_draft`）送来的待确认日程草稿；收到后会打开编辑弹窗并回调 [onConsumeCustomDraft]。 */
    pendingCustomDraft: CustomCourseDraft? = null,
    onConsumeCustomDraft: (() -> Unit)? = null,
) {
    // 常驻右栏与否按课表实际拿到的宽度定（见下面 AdaptivePanes），这里只拿窗口的结论当第一帧的初值
    val windowWide = io.github.dzhz.ui.adaptive.isWideLayout()
    // 「会话过期」走 :core 既有的那条缝（`:app` 在 AppRoot 顶层注入过一次），本屏不另造一格。
    val authExpiry = LocalAuthExpiry.current
    val campusNow = com.xjtu.toolbox.ui.rememberCampusNow()
    val scope = rememberCoroutineScope()
    val haptics = io.github.dzhz.ui.rememberHaptics()
    val vm: ScheduleViewModel = viewModel(key = "schedule") { ScheduleViewModel(host) }
    LaunchedEffect(campusNow.date, vm.startOfTerm, vm.totalWeeks) { vm.refreshClock(campusNow.date) }
    // 系统日历（设置里打开才有）：进页面、跨天时重读；从设置或日历 App 回来时 onResume 也会重读
    LaunchedEffect(campusNow.date) { vm.refreshSystemCalendar(campusNow.date) }
    LaunchedEffect(vm) {
        vm.events.collect { event ->
            when (event) {
                ScheduleEvent.AuthExpired -> authExpiry.onAuthExpired(AppRoute.Schedule, onBack)
                ScheduleEvent.Loaded -> haptics.success()
                is ScheduleEvent.Message -> showBriefMessage(event.text)
            }
        }
    }
    LaunchedEffect(host.login.accountId, host.session.source, host.login.studentId) { vm.bind() }
    LaunchedEffect(vm.activeSource, host.login.hasCredentials) { vm.autoLoginIfNeeded() }
    // 从设置页回来时检查课表来源有没有换
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) vm.onResume()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // 默认落在今日（设置里打开「默认打开周视图」则落在周视图，#610）；本次会话里切走再回来还停在自己选的那栏
    val selectedTabState = rememberSaveable { mutableIntStateOf(if (host.openWeekViewByDefault) 1 else 0) }
    val s = remember(vm, host) {
        ScheduleScreenState(vm, host, scope, selectedTabState).also { it.twoPane = windowWide }
    }
    SchedulePendingDraftEffect(pendingCustomDraft, vm, s, onConsumeCustomDraft)
    ScheduleChangeFocusEffect(host, vm, s)
    // 系统日历：页面在前台时监听日历库（日历 App 里增删改、账户同步完），变了就重读；退到后台即注销
    LaunchedEffect(vm, lifecycleOwner, s.calendarWatch) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) { vm.watchSystemCalendar() }
    }
    LaunchedEffect(vm.accountId, host.systemCalendarWriter) {
        s.calendarSync.refreshPreferences()
    }
    // 课表数据更新、节假日重算或切换学期时触发自动同步（不依赖 ContentObserver，避免自触发回环）
    // 当前学期也是 key：它常比课表晚知道，落定后要补触发一次
    LaunchedEffect(
        vm.teachingSyncRevision, vm.selectedTermCode, vm.confirmedTermCode, vm.accountId, host.systemCalendarWriter,
    ) {
        if (host.systemCalendarWriter == null) return@LaunchedEffect
        kotlinx.coroutines.delay(600)
        s.calendarSync.runAutoSyncIfNeeded()
    }

    LaunchedEffect(s.firstTab) { if (s.selectedTab < s.firstTab) s.selectedTab = s.firstTab }
    val d = rememberScheduleData(s, campusNow)

    ScheduleDialogs(s, campusNow.date, icsExportAction(s, d.courses), systemCalendarPanel, onNavigate)
    ReportSchedulePidai(s, d)
    if (s.showWallpaper) wallpaperEditor?.invoke(d.courses, vm.currentWeek) { s.showWallpaper = false }

    // 学期栏要教材：没加载过就拉；教务会话晚到时随 api 变化补上
    LaunchedEffect(s.selectedTab, vm.selectedTermCode, vm.textbooksLoaded, vm.activeSource) {
        if (s.contentOf(s.selectedTab) == "semester") vm.ensureTextbooks()
    }

    // 注入 TopAppBar actions：[+] [⋮] 两个独立按钮
    val headerActionsContent: (@Composable androidx.compose.foundation.layout.RowScope.() -> Unit) = {
        ScheduleHeaderActions(
            s,
            d,
            hasWallpaper = wallpaperEditor != null,
            hasCalendarPanel = host.systemCalendarWriter != null || systemCalendarPanel != null,
        )
    }
    // 今日 / 周 / 学期三格分段条，挂在可折叠大标题顶栏下方
    val headerBottomContent: (@Composable () -> Unit) = {
        // 顶栏横跨整个页面，日程分段条和选周菜单只占课表栏。
        val detailsWidth = if (s.twoPane) scheduleSidePaneWidth + 0.75.dp else 0.dp
        ScheduleTabStrip(s, d, Modifier.padding(end = detailsWidth))
    }

    // 顶栏按钮、标签行交给外层顶栏去画。交出去的是固定的转发，转发时读本页最新那一版：
    // 直接交出闭包的话，外层拿着的是交出那一刻的值（currentContent、vm.api 之类都是旧的）。
    // 最新版变了只让外层读它的那块重画，不回头重组本页
    val latestActions by rememberUpdatedState(headerActionsContent)
    val latestBottom by rememberUpdatedState(headerBottomContent)
    DisposableEffect(Unit) {
        onActionsChange { latestActions(this) }
        onBottomContentChange { latestBottom() }
        onDispose {
            onActionsChange(null)
            onBottomContentChange(null)
        }
    }

    AppPageScaffold(
    ) { _ ->
        // 手机上点课弹详情：课格、时间轴卡片、学期列表卡片点下去时登记自己，详情弹层从它长出来（见 ElementSheet）。
        // 宽屏详情在常驻右栏，不弹层，元素也就不用报位置
        io.github.dzhz.ui.adaptive.AdaptivePanes(
            paneWidth = scheduleSidePaneWidth,
            minMainWidth = scheduleMinWeekWidth,
            modifier = Modifier.fillMaxSize(),
        ) { twoPane ->
            // 顶栏的选周条、弹层也跟着这一个结论走
            SideEffect { s.twoPane = twoPane }
            CompositionLocalProvider(LocalMorphSourceTracker provides s.morphTracker.takeIf { !twoPane }) {
                ScheduleBody(s, d, contentBottomPadding, contentTopPadding, topAppBarScrollBehavior, onNavigate, twoPane)
            }
        }
    }

    // 宽屏选中的课长在常驻右栏里，不算一层页面：返回直接走页面自己的返回逻辑，
    // 不先清选中（和教师主页同一个约定）。

    // 今日 / 学期两级点课打开的详情，用的是跟周视图完全同一个弹窗——
    // 下钻能力不能因为从哪一级点进来而不同。
    // 宽屏不走这一支：右栏已经在展示同一份选中，再弹一次就是两份。
    // 一张在收起（缩回自己的元素）时又点了另一门课：两张各自对着自己的元素，旧的收完再移出（见 DetailSheets）
    if (!s.twoPane) {
        ScheduleUnifiedDetailSheets(host, vm, s, d, onNavigate)
    }
}

@Composable
private fun SchedulePendingDraftEffect(
    pendingCustomDraft: CustomCourseDraft?,
    vm: ScheduleViewModel,
    s: ScheduleScreenState,
    onConsumeCustomDraft: (() -> Unit)?,
) {
    LaunchedEffect(pendingCustomDraft, vm.selectedTermCode, vm.isLoading, vm.isSwitching) {
        val draft = pendingCustomDraft ?: return@LaunchedEffect
        if (vm.isLoading || vm.isSwitching) return@LaunchedEffect
        if (!vm.ensureTermForAdd()) return@LaunchedEffect
        vm.addScheduleDraft = draft
        s.showAddCourseDialog = true
        onConsumeCustomDraft?.invoke()
    }
}

@Composable
private fun ScheduleChangeFocusEffect(
    host: ScheduleHost,
    vm: ScheduleViewModel,
    s: ScheduleScreenState,
) {
    val request by ScheduleChangeFocus.requests.collectAsState()
    LaunchedEffect(request, vm.accountId, vm.selectedTermCode, vm.isLoading, vm.isSwitching, vm.initialLoadPending) {
        val focus = request ?: return@LaunchedEffect
        if (vm.isLoading || vm.isSwitching || vm.selectedTermCode.isBlank()) return@LaunchedEffect
        val owner = vm.accountId
        val target = if (host.trackScheduleSource) withContext(host.io) {
            ScheduleDiff.history(scheduleDiffStore(owner.ifEmpty { null })).firstOrNull { it.matches(focus.key) }
        } else null
        // 缓存先上屏时，当前学期仍可能被教务查询结果修正。
        if (target == null && vm.initialLoadPending) return@LaunchedEffect
        if (owner != vm.accountId || !ScheduleChangeFocus.consume(focus)) return@LaunchedEffect
        s.unifiedSelectedCourse = null
        s.unifiedSheets.close { true }
        if (target != null) {
            s.historyFocus = target.time
            s.showChangeHistory = true
        } else {
            // 旧消息或超出本地保留期限时，仍能查看教务提供的本学期记录。
            val term = vm.currentTermCode.ifBlank { vm.selectedTermCode }
            s.selectedTab = 2
            s.changeFocus = term
            if (term != vm.selectedTermCode) vm.switchTerm(term)
        }
    }
}

@Composable
private fun ScheduleUnifiedDetailSheets(
    host: ScheduleHost,
    vm: ScheduleViewModel,
    s: ScheduleScreenState,
    d: ScheduleData,
    onNavigate: (AppRoute) -> Unit,
) {
    s.unifiedSheets.entries.forEach { entry ->
        key(entry) {
            CourseDetailDialog(
                host = host,
                show = entry.show,
                course = entry.item.course,
                anchor = entry.anchor,
                allCourseNames = d.allCourseNames,
                onDismiss = {
                    s.unifiedSheets.remove(entry)
                    if (s.unifiedSheets.entries.isEmpty()) s.unifiedSelectedCourse = null
                },
                textbooks = vm.textbooks,
                textbooksProblem = vm.textbooksBackgroundError,
                credits = vm.credits,
                termCode = vm.selectedTermCode,
                occurrence = entry.item.occurrence,
                onRequestTextbooks = vm::requestTextbooksInBackground,
                onNavigate = onNavigate,
            )
        }
    }
}

/** 本屏的 UI 状态（弹窗开关、选中项、当前栏）和各块 UI 都要用到的依赖。 */
@Stable
private class ScheduleScreenState(
    val vm: ScheduleViewModel,
    val host: ScheduleHost,
    val scope: kotlinx.coroutines.CoroutineScope,
    selectedTabState: MutableIntState,
) {
    var selectedTab by selectedTabState
    var changeFocus by mutableStateOf<String?>(null)
    var historyFocus by mutableStateOf<Long?>(null)
    var showAddCourseDialog by mutableStateOf(false)
    var editingCourse by mutableStateOf<CustomCourse?>(null)
    /** 今日 / 学期两级点课后要弹的详情。周视图有自己那份，见 ScheduleTabContent。 */
    var unifiedSelectedCourse by mutableStateOf<CourseItem?>(null)
    /** 今日那一级点课时带上今天；学期那一级说不出是哪一次，保持 null。 */
    var unifiedOccurrence by mutableStateOf<Occurrence?>(null)
    /** 手机上今日 / 学期两级点开的详情弹层（各自从点开它的元素长出来）；宽屏不弹层，不往里放。 */
    val unifiedSheets = DetailSheets<CourseOpen>()
    /** 今日那一级点开的考试详情（从时间轴的考试卡长出来）。 */
    val examSheets = DetailSheets<ExamItem>()
    /** 点开的系统日历日程（从日历格 / 时间轴卡片长出来；全天那一行、「接下来」里的从底边滑上来）。 */
    val calendarSheets = DetailSheets<SystemCalendarEvent>()
    /** 详情在常驻右栏，不弹层。按课表实际宽度算（见 [io.github.dzhz.ui.adaptive.AdaptivePanes]）。 */
    var twoPane by mutableStateOf(false)
    private val wide get() = twoPane
    /** 手机上点课时元素在这里登记自己（见 MorphSourceTracker）。 */
    val morphTracker = MorphSourceTracker()
    var showWeekPicker by mutableStateOf(false)
    var showExportMenu by mutableStateOf(false)
    var showChangeHistory by mutableStateOf(false)
    var showCalendarPanel by mutableStateOf(false)
    val calendarSync = ScheduleCalendarSync(host, vm, scope)
    var calendarWatch by mutableIntStateOf(0)
    var showWallpaper by mutableStateOf(false)

    fun selectCourse(course: CourseItem, occurrence: Occurrence?) {
        val custom = vm.customCourses.firstOrNull { it.toCourseItem().courseCode == course.courseCode }
        if (custom != null) editingCourse = custom
        else {
            unifiedOccurrence = occurrence
            unifiedSelectedCourse = course
            if (!wide) unifiedSheets.open(CourseOpen(course, occurrence), morphTracker.tapping)
        }
    }

    /** 点开一场考试 / 一条系统日历日程：从刚点的元素长出来（宽屏没有登记，从底边滑上来）。 */
    fun openExam(exam: ExamItem) = examSheets.open(exam, morphTracker.tapping.takeIf { !wide })
    fun openEvent(event: SystemCalendarEvent) = calendarSheets.open(event, morphTracker.tapping.takeIf { !wide })

    /** tab 序号 → 这一页放什么：固定今日 / 周视图 / 学期三格。 */
    fun contentOf(tab: Int): String = when (tab) { 0 -> "today"; 1 -> "week"; else -> "semester" }

    // 看的不是本学期时没有「今日」：标签与翻页都从周视图开始，[selectedTab] 仍按三格计
    val viewingCurrentTerm get() = vm.selectedTermCode.isEmpty() || vm.selectedTermCode == vm.currentTermCode
    val firstTab get() = if (viewingCurrentTerm) 0 else 1
    val weekTabIndex get() = 1 - firstTab
    val currentContent get() = contentOf(selectedTab.coerceAtLeast(firstTab))
}

/** 各栏共用的派生数据：合并过节假日的课程、接下来、考勤、好友叠加。 */
private class ScheduleData(
    val now: kotlinx.datetime.LocalDateTime,
    val courses: List<CourseItem>,
    val pageWeeks: Int,
    val allCourseNames: List<String>,
    val calendarEvents: List<SystemCalendarEvent>,
    val upcomingItems: List<UpcomingItem>,
    val dueHomeworkGap: String?,
    val nextExam: ExamCountdown.Next?,
    val attendanceMarks: AttendanceMarks?,
    val attendanceFailed: Boolean,
    val friends: List<com.xjtu.toolbox.social.FriendTimetable>,
    val overlayFriend: com.xjtu.toolbox.social.FriendTimetable?,
    val friendCourses: List<CourseItem>,
)

@Composable
private fun rememberScheduleData(s: ScheduleScreenState, campusNow: kotlinx.datetime.LocalDateTime): ScheduleData {
    val vm = s.vm
    val host = s.host
    // 教务课程 + 自定义日程，剔除命中法定节假日的周次
    val mergedCourses = remember(vm.courses, vm.customCourses) { vm.courses + vm.customCourses.map { it.toCourseItem() } }
    val filteredMergedCourses = remember(mergedCourses, vm.startOfTerm, vm.holidayDates) {
        ScheduleCache.filterByHolidays(mergedCourses, vm.startOfTerm, vm.holidayDates)
    }
    // 考试周可能落在教务课表周数之外（考试周排在第 N+1 周），页数要能翻到那一周。
    val pageWeeks = maxOf(
        vm.totalWeeks,
        filteredMergedCourses.maxOfOrNull { it.weekBits.length } ?: 0,
        ExamSchedule.maxWeekOf(vm.exams, vm.startOfTerm),
    ).takeIf { it > 0 }
        ?: TermWeeks.DEFAULT_TOTAL_WEEKS
    // 配色按整学期（不滤假期）分，和桌面课表卡片同一批课名（见 termCourseColorNames）
    val allCourseNames = remember(mergedCourses) { termCourseColorNames(mergedCourses) }
    // 「接下来」：今日两处 TodayTimeline（窄屏 tab、宽屏常驻栏）共用
    // 取 dev 那一份（它把 `campusNow` 带进了 buildUpcoming / ExamCountdown），
    // 并保留 parity 那一条新加的「作业截止没接就带一句缺口说明」
    val calendarEvents = remember(vm.systemCalendarEvents, vm.customCourses, vm.startOfTerm) {
        vm.systemCalendarEvents.withoutSaved(vm.customCourses, vm.startOfTerm)
    }
    val todoRevision = SelfTodoStore.revision
    val upcomingItems = remember(vm.exams, vm.homeworkDue, calendarEvents, todoRevision, campusNow.date, campusNow.hour, campusNow.minute) {
        buildUpcoming(vm.exams, vm.homeworkDue, campusNow, calendarEvents, SelfTodoStore.open())
    }
    // 作业截止这一档没接的端，「接下来」里永远没有作业；把宿主的那一句带到时间轴底下。
    val dueHomeworkGap = remember(host) {
        if (ScheduleCapability.DUE_HOMEWORK in host.honored) null else host.gapNote(ScheduleCapability.DUE_HOMEWORK)
    }
    val nextExam = remember(vm.exams, campusNow.date, campusNow.hour, campusNow.minute) { ExamCountdown.next(vm.exams, campusNow) }

    // 考勤状态（周视图角标 + 今日已上课文字状态共用）：默认开、旁路加载，课表先出、考勤后补。
    val attendanceBadgeEnabled = ScheduleCapability.ATTENDANCE in host.honored && host.attendanceBadgeEnabled
    var attendanceState by remember { mutableStateOf<AttendanceLoadState?>(null) }
    // 键里带账号：两个账号的学期、开学日往往一样，不带的话换了账号还留着上一个人的考勤
    LaunchedEffect(attendanceBadgeEnabled, vm.accountId, vm.selectedTermCode, vm.startOfTerm, vm.totalWeeks) {
        val links = host.courseLinks
        if (!attendanceBadgeEnabled || links == null) {
            attendanceState = null
            return@LaunchedEffect
        }
        attendanceState = AttendanceLoadState.Loading
        val loaded = links.attendanceMarks(
            termCode = vm.selectedTermCode,
            finishedTerms = listOfNotNull(
                vm.selectedTermCode.takeIf {
                    ScheduleCache.isFinishedByDate(vm.startOfTerm, vm.totalWeeks)
                },
            ),
        )
        attendanceState = if (loaded != null) {
            AttendanceLoadState.Ready(loaded)
        } else {
            AttendanceLoadState.Failed
        }
    }

    // 好友课表（匹配页存下的）：周视图可以挑一位叠上去，只叠同一学期的
    // 读存储 + 反序列化全部好友课表放到后台：日程常是启动页，不该在首次组合里同步做
    val friendStore = host.friendTimetables
    val friends by androidx.compose.runtime.produceState(
        emptyList<com.xjtu.toolbox.social.FriendTimetable>(),
        friendStore?.revision,
        host.login.accountId,
    ) { value = withContext(kotlinx.coroutines.Dispatchers.Default) { friendStore?.all().orEmpty() } }
    val overlayFriend = remember(friends, friendStore?.overlayId) { friendStore?.overlayId?.let { id -> friends.firstOrNull { it.id == id } } }
    val friendCourses = remember(overlayFriend, vm.selectedTermCode, vm.startOfTerm, vm.holidayDates) {
        overlayFriend?.takeIf { it.term == vm.selectedTermCode }
            ?.let { ScheduleCache.filterByHolidays(it.courses, vm.startOfTerm, vm.holidayDates) }
            .orEmpty()
    }
    return ScheduleData(
        now = campusNow,
        courses = filteredMergedCourses,
        pageWeeks = pageWeeks,
        allCourseNames = allCourseNames,
        calendarEvents = calendarEvents,
        upcomingItems = upcomingItems,
        dueHomeworkGap = dueHomeworkGap,
        nextExam = nextExam,
        attendanceMarks = (attendanceState as? AttendanceLoadState.Ready)?.marks,
        attendanceFailed = attendanceState is AttendanceLoadState.Failed,
        friends = friends,
        overlayFriend = overlayFriend,
        friendCourses = friendCourses,
    )
}

/** 本屏的各个弹窗：时间冲突、系统日历日程、ICS 导入预览、新增 / 编辑自定义日程。 */
@Composable
private fun ScheduleDialogs(
    s: ScheduleScreenState,
    today: LocalDate,
    onExportIcs: (() -> Unit)?,
    systemCalendarPanel: (@Composable (onIcs: (String) -> Unit, onExport: (() -> Unit)?, onDismiss: () -> Unit) -> Unit)?,
    onNavigate: (AppRoute) -> Unit,
) {
    val vm = s.vm
    val host = s.host
    ConflictDialog(vm) { s.showAddCourseDialog = true }
    if (s.showChangeHistory && host.trackScheduleSource) {
        key(vm.accountId, s.historyFocus) {
            val strings = ScheduleStrings.current
            val account = vm.accountId
            val focusTime = s.historyFocus
            val records by produceState<List<ScheduleDiff.Record>?>(null, vm.teachingSyncRevision, focusTime) {
                value = kotlinx.coroutines.withContext(host.io) {
                    ScheduleDiff.history(scheduleDiffStore(account.ifEmpty { null }))
                        .sortedByDescending { it.time == focusTime }
                }
            }
            BackHandler(enabled = true) { s.showChangeHistory = false }
            RoundSheet(
                show = true,
                title = strings.diffHistoryTitle,
                onDismissRequest = { s.showChangeHistory = false },
            ) {
                val entries = records
                when {
                    entries == null -> io.github.dzhz.ui.feedback.LoadingState(
                        message = strings.diffHistoryLoading,
                        compact = true,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    )
                    entries.isEmpty() -> io.github.dzhz.ui.feedback.EmptyState(
                        title = strings.diffHistoryEmpty,
                        compact = true,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    )
                    else -> PageList(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        entries.forEach { record ->
                            item {
                                val time = kotlin.time.Instant.fromEpochMilliseconds(record.time)
                                    .toLocalDateTime(com.xjtu.toolbox.util.CampusTimeZone)
                                val minute = time.minute.toString().padStart(2, '0')
                                SolidCard(
                                    modifier = Modifier.fillMaxWidth(),
                                    padding = PaddingValues(14.dp),
                                ) {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Text(
                                                "${time.date} ${time.hour}:$minute · ${record.term}",
                                                modifier = Modifier.weight(1f),
                                                style = DzhzTheme.type.note,
                                                color = DzhzTheme.colors.muted,
                                            )
                                            Tag(
                                                record.changes.size.toString(),
                                                color = DzhzTheme.colors.accent,
                                            )
                                        }
                                        io.github.dzhz.ui.lists.SectionDivider(0.dp, 0.dp)
                                        record.changes.forEach { change ->
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Dot(DzhzTheme.colors.accent, size = 6.dp)
                                                Text(
                                                    change.line(strings),
                                                    modifier = Modifier.weight(1f),
                                                    style = DzhzTheme.type.body,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }


    // 系统日历的日程：从日历格 / 时间轴卡片长出来（见 DetailSheets）
    s.calendarSheets.entries.forEach { entry ->
        key(entry) {
            val event = entry.item
            SystemCalendarEventSheet(
                entry = entry,
                onOpen = {
                    when (event.origin) {
                        CalendarEventOrigin.SYSTEM ->
                            if (!host.openSystemCalendar(event)) showBriefMessage(ScheduleStrings.current.calendarOpenFailed)
                        CalendarEventOrigin.VENUE -> onNavigate(AppRoute.Venue)
                        CalendarEventOrigin.BUS -> onNavigate(AppRoute.CampusBus)
                    }
                },
                // 存成自建日程要接着弹编辑框：弹层不演收起，当场移出（元素同时放回来）
                onSave = {
                    s.calendarSheets.remove(entry)
                    if (vm.draftFromCalendar(event)) s.showAddCourseDialog = true
                    else showBriefMessage(ScheduleStrings.current.calendarSaveUnsupported)
                }.takeIf { ScheduleCapability.CUSTOM_COURSE_EDIT in host.honored && !event.allDay && event.origin == CalendarEventOrigin.SYSTEM },
                // 移出后时间轴上那张卡就没了，弹层照常收起
                onRemove = {
                    vm.leaveBus(event)
                    entry.show.value = false
                }.takeIf { event.origin == CalendarEventOrigin.BUS },
                onDismiss = { s.calendarSheets.remove(entry) },
            )
        }
    }
    if (s.showCalendarPanel) {
        ScheduleCalendarSheet(
            sync = s.calendarSync,
            onDismiss = {
                s.showCalendarPanel = false
                // 面板里可能刚打开开关、换了要显示的日历：重读，并重新挂上监听
                vm.refreshSystemCalendar(today)
                s.calendarWatch++
            },
            onExport = onExportIcs,
            platformContent = systemCalendarPanel?.let { panel ->
                { closeSheet -> panel(vm::previewIcs, onExportIcs, closeSheet) }
            },
        )
    }
    IcsPreviewDialog(vm)
    ScheduleTermCalendarSyncDialog(s.calendarSync)
    ScheduleCalendarSyncDialog(s.calendarSync)

    // 自定义日程弹窗
    if (s.showAddCourseDialog) {
        val showAddCourseState = remember { mutableStateOf(true) }
        CustomCourseDialog(
            show = showAddCourseState,
            termCode = vm.selectedTermCode,
            totalWeeks = vm.editableWeeks(),
            draft = vm.addScheduleDraft,
            onAutoSave = { vm.addScheduleDraft = it },
            onSave = vm::saveCustomCourses,
            onDismiss = { s.showAddCourseDialog = false }
        )
    }
    s.editingCourse?.let { entity ->
        val showEditCourseState = remember { mutableStateOf(true) }
        CustomCourseDialog(
            show = showEditCourseState,
            existing = entity,
            termCode = vm.selectedTermCode,
            totalWeeks = vm.editableWeeks(),
            onSave = vm::saveCustomCourses,
            onDelete = vm::deleteCustomCourse,
            onDismiss = { s.editingCourse = null }
        )
    }
}

/** 新增的自定义日程和已有日程时间冲突：都保留 / 替换 / 取消。 */
@Composable
private fun ConflictDialog(vm: ScheduleViewModel, onReviseBatch: () -> Unit) {
    vm.pendingSave?.let { submission ->
        val (courses, conflicts, overlaps) = submission
        val strings = ScheduleStrings.current
        val lines = conflicts.joinToString("\n") { other ->
            val weeks = courses.filter { course ->
                CustomCourseConflicts.conflicts(course.toCourseItem(), other.toCourseItem(), sameTerm = course.termCode == other.termCode)
            }.flatMap { CustomCourseConflicts.sharedWeeks(it.weekBits, other.weekBits) }.distinct().sorted()
            strings.conflictLine(other.courseName, CustomCourseConflicts.describeWeeks(weeks, strings))
        }
        val summary = buildList {
            if (overlaps.isNotEmpty()) {
                add(overlaps.joinToString("\n", prefix = strings.conflictBatchPrefix) { overlap ->
                    val weeks = CustomCourseConflicts.describeWeeks(overlap.weeks, strings)
                    val first = courseDetailTime(courses[overlap.firstIndex].toCourseItem(), null, isAgenda = true, strings = strings)
                    val second = courseDetailTime(courses[overlap.secondIndex].toCourseItem(), null, isAgenda = true, strings = strings)
                    strings.conflictBatchPair(first, second, weeks)
                })
            }
            if (conflicts.isNotEmpty()) {
                add(strings.conflictExistingHeader(courses.first().courseName, lines))
            }
        }.joinToString("\n\n")
        // Window* 自带窗口，不依赖外层 Scaffold 宿主
        BackHandler { vm.pendingSave = null }
        RoundDialog(
            show = true,
            title = strings.conflictTitle,
            onDismissRequest = { vm.pendingSave = null },
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = summary,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .heightIn(max = 200.dp)
                        .verticalScroll(rememberScrollState()),
                    style = DzhzTheme.type.small,
                    color = DzhzTheme.colors.muted,
                )
                PillButton(
                    text = if (overlaps.isEmpty()) strings.conflictKeepBoth else strings.conflictKeepOverlaps,
                    onClick = { vm.commitCustomCourses(submission, replaceExisting = false) },
                    modifier = Modifier.fillMaxWidth(),
                    primary = true,
                )
                if (conflicts.isNotEmpty()) {
                    PillButton(
                        text = if (overlaps.isEmpty()) strings.conflictReplace else strings.conflictKeepAndReplace,
                        onClick = { vm.commitCustomCourses(submission, replaceExisting = true) },
                        modifier = Modifier.fillMaxWidth(),
                        primary = true, tonal = true,
                    )
                }
                PillButton(
                    text = if (overlaps.isEmpty()) strings.customActionCancel else strings.conflictBackEdit,
                    onClick = {
                        vm.pendingSave = null
                        if (overlaps.isNotEmpty()) onReviseBatch()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun IcsPreviewDialog(vm: ScheduleViewModel) {
    vm.icsPreview?.let { preview ->
        val dismiss = { vm.icsPreview = null }
        BackHandler(onBack = dismiss)
        val strings = ScheduleStrings.current
        RoundDialog(
            show = true,
            title = strings.icsPreviewTitle(preview.courses.size),
            summary = preview.courses.take(6).joinToString("\n") { "· ${it.courseName}" } +
                (if (preview.courses.size > 6) "\n…" else "") +
                if (preview.skipped > 0) strings.icsPreviewSkipped(preview.skipped) else "",
            onDismissRequest = dismiss,
        ) {
            DialogButtons(strings.icsPreviewImportBtn, vm::importIcs, cancel = strings.customActionCancel, onCancel = dismiss)
        }
    }
}

/** 把当前视图交给小岱：视图、学期、周次，加上这一栏正在看的课程 / 考试。 */
@Composable
private fun ReportSchedulePidai(s: ScheduleScreenState, d: ScheduleData) {
    val vm = s.vm
    val currentContent = s.currentContent
    val pidaiScheduleState = androidx.compose.runtime.rememberUpdatedState(
        listOf(currentContent, d.courses, d.upcomingItems, d.nextExam, d.overlayFriend, s.unifiedSelectedCourse, d.now.date),
    )
    com.xjtu.toolbox.ui.components.ReportToPidai(ScheduleStrings.current.pidaiScheduleTitle, hint = ScheduleStrings.current.pidaiScheduleHint) {
        pidaiScheduleState.value
        if (vm.isLoading) return@ReportToPidai null
        val dowNames = listOf("", "一", "二", "三", "四", "五", "六", "日") // l10n-ignore
        fun courseLine(c: CourseItem): String {
            val day = dowNames.getOrNull(c.dayOfWeek)?.let { "周$it " }.orEmpty() // l10n-ignore
            val sec = if (c.startSection > 0) "${c.startSection}-${c.endSection}节" else "" // l10n-ignore
            val loc = c.location.takeIf { it.isNotBlank() }?.let { " @ $it" }.orEmpty()
            return "$day$sec ${c.courseName}$loc"
        }
        com.xjtu.toolbox.ui.components.pidaiSnapshot {
            val tabName = when (currentContent) { "today" -> "今日"; "week" -> "周视图"; else -> "学期" } // l10n-ignore
            filter("视图", tabName) // l10n-ignore
            filter("学期", vm.termLabel(vm.selectedTermCode).takeIf { it.isNotBlank() }) // l10n-ignore
            filter("周次", if (vm.showAllWeeks) "全学期" else "第${vm.currentWeek}周") // l10n-ignore
            d.nextExam?.let { note("最近考试：${it.exam.courseName}（${it.label}，${it.exam.examDate} ${it.exam.examTime} ${it.exam.location}）") } // l10n-ignore
            s.unifiedSelectedCourse?.let { note("正在看课程详情：${courseLine(it)}") } // l10n-ignore
            when (currentContent) {
                "today" -> {
                    val todayDow = d.now.date.dayOfWeek.ordinal + 1
                    val todayList = d.courses
                        .filter { it.isInWeek(vm.realCurrentWeek) && it.dayOfWeek == todayDow }
                        .sortedBy { it.startSection }
                    section("今日课程（第${vm.realCurrentWeek}周）", todayList, max = 20, line = ::courseLine) // l10n-ignore
                    if (d.upcomingItems.isNotEmpty()) {
                        section("接下来", d.upcomingItems, max = 15) { "${it.title}｜${it.subtitle}" } // l10n-ignore
                    }
                    if (vm.homeworkDue.isNotEmpty()) {
                        section("待交作业", vm.homeworkDue, max = 15) { "${it.courseName}：${it.title}（截止 ${it.deadline}）" } // l10n-ignore
                    }
                }
                "week" -> {
                    d.overlayFriend?.let { note("叠加好友课表：${it.name}") } // l10n-ignore
                    val weekCourses = (if (vm.showAllWeeks) d.courses else d.courses.filter { it.isInWeek(vm.currentWeek) })
                        .sortedWith(compareBy({ it.dayOfWeek }, { it.startSection }))
                    section(if (vm.showAllWeeks) "全学期课程" else "第${vm.currentWeek}周课程", weekCourses, max = 40, line = ::courseLine) // l10n-ignore
                }
                else -> {
                    val distinct = d.courses.distinctBy { it.courseCode.ifBlank { it.courseName } }
                    section("本学期课程", distinct, max = 35) { // l10n-ignore
                        listOfNotNull(it.courseName, it.teacher.takeIf(String::isNotBlank), it.location.takeIf(String::isNotBlank)).joinToString("｜")
                    }
                    if (vm.exams.isNotEmpty()) {
                        section("考试安排", vm.exams, max = 20) { "${it.courseName}｜${it.examDate} ${it.examTime}｜${it.location}" } // l10n-ignore
                    }
                }
            }
        }
    }
}

/** 顶栏右侧按钮：[+] 添加日程（周视图）、[⋮] 主菜单。 */
@Composable
private fun ScheduleHeaderActions(s: ScheduleScreenState, d: ScheduleData, hasWallpaper: Boolean, hasCalendarPanel: Boolean) {
    val vm = s.vm
    val host = s.host
    val friendStore = host.friendTimetables
    androidx.compose.foundation.layout.Row(
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(2.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        // 添加日程（独立按钮）
        if (s.currentContent == "week" && ScheduleCapability.CUSTOM_COURSE_EDIT in host.honored) {
            // 一直可点。学期代码还没拿到时（教务接口失败、首装无缓存）别灰掉——用户
            // 只看到一个按不动的加号，不知道为什么；先按日期推一个学期，实在推不出再说明。
            GlassToolbarActionButton(
                onClick = {
                    if (vm.ensureTermForAdd()) {
                        s.showAddCourseDialog = true
                    } else {
                        showBriefMessage(ScheduleStrings.current.errNeedTermBeforeAdd)
                    }
                },
            ) {
                Icon(Icons.Default.Add, contentDescription = ScheduleStrings.current.actionAddEvent)
            }
        }
        // 周视图/全部周叠加的切换在标签行「第 N 周」那一格的选周里，
        // 这里不再放一个意思含糊的按钮。
        Box {
            val strings = ScheduleStrings.current
            // 主菜单
            io.github.dzhz.ui.glass.GlassIconMenu(
                expanded = s.showExportMenu,
                onExpandedChange = { s.showExportMenu = it },
                icon = { Icon(Icons.Default.MoreVert, contentDescription = strings.actionMore) },
            ) {
                // 视图切换已经提到工具栏上了，这里不再重复一份——
                // 同一个开关两个入口，用户按了哪个都得再确认一次状态。
                if (host.trackScheduleSource) {
                    option(strings.diffHistoryMenu, icon = Icons.Default.Event) {
                        s.historyFocus = null
                        s.showChangeHistory = true
                    }
                }
                // 课表壁纸：先进取景页预览，再设锁屏 / 桌面或存相册
                if (hasWallpaper) {
                    option(strings.wallpaperEditorTitle, icon = Icons.Default.Schedule) { s.showWallpaper = true }
                }
                if (d.friends.isNotEmpty()) {
                    submenu(title = strings.menuFriendSchedule, icon = Icons.Default.Group) {
                        option(text = strings.menuFriendNone, selected = d.overlayFriend == null) { friendStore?.overlayId = null }
                        d.friends.forEach { f ->
                            val label = if (f.term == vm.selectedTermCode) f.name else strings.menuFriendOtherTerm(f.name, vm.termLabel(f.term))
                            option(text = label, selected = f.id == d.overlayFriend?.id) {
                                friendStore?.overlayId = f.id
                                s.selectedTab = 1
                            }
                        }
                    }
                }
                if (hasCalendarPanel) {
                    option(strings.menuCalendarIo, icon = Icons.Default.Event) { s.showCalendarPanel = true }
                }
                val syncChoices = s.calendarSync.choices()
                if (syncChoices.isNotEmpty()) {
                    submenu(strings.menuSyncWeekCustom(vm.currentWeek.toString()), icon = Icons.Default.Event) {
                        syncChoices.forEach { occurrence ->
                            option("${calendarSyncDateTime(occurrence.fields.startMs)} · ${occurrence.fields.title}") {
                                s.calendarSync.prepare(occurrence)
                            }
                        }
                    }
                }
                // 上课自动勿扰：开 / 关直接用菜单项的「选中」样式表示（高亮 + 主题色），
                // 不再在标题后面写「已开启 / 已关闭」。没授权时点它是去系统权限页。
                host.autoDnd?.takeIf { ScheduleCapability.AUTO_DND in host.honored }?.let { dnd ->
                    option(
                        text = strings.menuAutoDnd,
                        selected = dnd.granted && dnd.enabled,
                        icon = Icons.Default.Notifications,
                    ) {
                        if (dnd.granted) dnd.setEnabled(!dnd.enabled) else dnd.openAccessSettings()
                    }
                }
                // 有日历面板的端，导出和导入一起放在面板里；没有面板的端仍在这里
                if (!hasCalendarPanel) icsExportAction(s, d.courses)?.let { export ->
                    option(strings.menuExportIcs, icon = Icons.Default.Event, onClick = export)
                }
                // 切换学期放在最后一行：当前学期在子项里有勾选，标题只写「切换学期」四个字，
                // 不再在标题后面拼「· <学年学期>」那一长串。
                // 只列入学以后的学期（#940）；正在看的那个学期总留着
                val terms = com.xjtu.toolbox.util.TermYears.sinceEnroll(vm.termList, host.enrollYear()) { it }
                    .let { if (vm.selectedTermCode in vm.termList && vm.selectedTermCode !in it) it + vm.selectedTermCode else it }
                if (terms.isNotEmpty()) {
                    submenu(
                        title = strings.menuSwitchTerm,
                        icon = Icons.Default.SwapHoriz,
                    ) {
                        terms.forEach { term ->
                            option(text = vm.termLabel(term), selected = term == vm.selectedTermCode) {
                                vm.switchTerm(term)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 点「导出日历」做什么；本端交不出文件（见 ScheduleCapability.SHARE_FILE）时只说明缺什么，没有说明就是 null。 */
private fun icsExportAction(s: ScheduleScreenState, courses: List<CourseItem>): (() -> Unit)? {
    if (ScheduleCapability.SHARE_FILE in s.host.honored) return { exportIcs(s, courses) }
    val gap = s.host.gapNote(ScheduleCapability.SHARE_FILE) ?: return null
    return { showBriefMessage(gap) }
}

/** 导出 ICS 并交给分享面板；节假日取不到时退回按普通课表导出。 */
private fun exportIcs(s: ScheduleScreenState, courses: List<CourseItem>) {
    val vm = s.vm
    val host = s.host
    val term = vm.selectedTermCode
    val error = vm.errorMessage
    if (error != null && courses.isEmpty()) {
        showBriefMessage(error)
        return
    }
    val st = vm.startOfTerm
    val strings = ScheduleStrings.current
    if (st == null) {
        showBriefMessage(strings.icsExportNeedStart)
        return
    }
    s.scope.launch {
        showBriefMessage(strings.icsExporting)
        try {
            val holidays = host.holidays
                .refresh(host.cache(host.login.accountId.ifEmpty { null })).keys
            val ics = ScheduleExport.generateIcs(courses, st, term, holidays)
            host.shareFile(ics, strings.icsExportFileName(term), "text/calendar")
        } catch (e: Exception) {
            showBriefMessage(strings.icsExportHolidayFailed)
            val ics = ScheduleExport.generateIcs(courses, st, term, emptySet())
            host.shareFile(ics, strings.icsExportFileName(term), "text/calendar")
        }
    }
}

/** 标签行：今日 / 周 / 学期三格分段条，已选中周格时再点弹出选周。 */
@Composable
private fun ScheduleTabStrip(s: ScheduleScreenState, d: ScheduleData, modifier: Modifier) {
    val vm = s.vm
    val strings = ScheduleStrings.current
    val haptics = io.github.dzhz.ui.rememberHaptics()
    val firstTab = s.firstTab
    // 中间一格直接写看的是哪一周；已选中时再点弹出选周，不另占位置
    val weekLabel = if (vm.showAllWeeks) strings.tabAllTerms else strings.tabWeekN(vm.currentWeek.toString())
    Box(modifier.fillMaxWidth()) {
        AppSegmentedTabs(
            // 今日 / 周 / 学期三格；非本学期去掉今日
            tabs = listOf(strings.tabToday, if (s.selectedTab == 1) "$weekLabel ▾" else weekLabel, strings.tabSemester).drop(firstTab),
            selectedTabIndex = (s.selectedTab - firstTab).coerceAtLeast(0),
            // 原版分段控件不重复回调已选中项；选周要靠「第 N 周」二次点击，这里打开
            reselectable = true,
            onTabSelected = { index ->
                val tab = index + firstTab
                if (tab == s.selectedTab) {
                    // 已经在这一格：再点才弹选周（其它格没有二次动作）
                    if (tab == 1) s.showWeekPicker = true
                    return@AppSegmentedTabs
                }
                s.selectedTab = tab
                // 学期栏第一次打开时才加载教材，别的栏用不上。
                if (tab == 2) vm.ensureTextbooks(requireApi = false)
            },
        )
        RoundDialog(show = s.showWeekPicker, title = strings.weekPickerTitle, onDismissRequest = { s.showWeekPicker = false }) {
            WeekPicker(
                totalWeeks = d.pageWeeks,
                selectedWeek = vm.currentWeek.takeUnless { vm.showAllWeeks },
                thisWeek = vm.realCurrentWeek.takeIf { s.viewingCurrentTerm && it in 1..d.pageWeeks },
                hasCourse = { week ->
                    d.courses.any { it.isInWeek(week) } ||
                        ExamSchedule.hasExamInWeek(vm.exams, vm.startOfTerm, week)
                },
                onPickWeek = { week ->
                    haptics.tick()
                    vm.showAllWeeks = false
                    vm.currentWeek = week
                    s.showWeekPicker = false
                },
                onOverview = {
                    haptics.tick()
                    vm.showAllWeeks = true
                    s.showWeekPicker = false
                },
            )
        }
    }
}

/** 脚手架内容：左边课表区；宽屏右侧再挂一栏常驻详情。窄屏时 Row 里只剩一个 weight(1f) 的孩子。 */
@Composable
private fun ScheduleBody(
    s: ScheduleScreenState,
    d: ScheduleData,
    contentBottomPadding: androidx.compose.ui.unit.Dp,
    contentTopPadding: androidx.compose.ui.unit.Dp,
    topAppBarScrollBehavior: io.github.dzhz.ui.glass.GlassTopBarScrollBehavior?,
    onNavigate: (AppRoute) -> Unit,
    isWideLayout: Boolean,
) {
    // 顶栏在宿主 MainScreen 里，这里不吃 Scaffold 的 padding
    Row(
        Modifier
            .fillMaxSize()
            .background(pageBackgroundColor)
    ) {
        Column(Modifier.weight(1f).fillMaxHeight()) {
            ScheduleMainContent(s, d, contentBottomPadding, contentTopPadding, topAppBarScrollBehavior, onNavigate, isWideLayout)
        }

        // 宽屏常驻详情栏。选中的课来自周视图 / 今日 / 学期三个入口的**同一份**状态，
        // 没选中时展示「今天的课」，点一下就是选中。
        if (isWideLayout) {
            VerticalSectionDivider()
            ScheduleSidePane(s, d, contentBottomPadding, contentTopPadding, onNavigate)
        }
    }
}

/** 课表区：加载骨架 / 出错 / 三栏翻页，以及顶部的提示与入口。 */
@Composable
private fun ScheduleMainContent(
    s: ScheduleScreenState,
    d: ScheduleData,
    contentBottomPadding: androidx.compose.ui.unit.Dp,
    contentTopPadding: androidx.compose.ui.unit.Dp,
    topAppBarScrollBehavior: io.github.dzhz.ui.glass.GlassTopBarScrollBehavior?,
    onNavigate: (AppRoute) -> Unit,
    isWideLayout: Boolean,
) {
    val vm = s.vm
    val host = s.host
    val dndPrompt = host.autoDnd?.takeIf {
        ScheduleCapability.AUTO_DND in host.honored && d.courses.isNotEmpty() && it.shouldPrompt()
    }
    val ready = !vm.isLoading && vm.errorMessage == null
    val showStale = vm.showingStaleData && !vm.isLoading
    val showSwitching = ready && s.currentContent == "week" && vm.isSwitching
    val examBanner = d.nextExam?.takeIf { ready }
    val unscheduled = vm.pendingUnscheduled.takeIf { ready && it.isNotEmpty() }
    // 人不在学校那个时区时的一句提示
    val timeHint = campusTimeHint()
    // 钉在顶栏下面的只剩切周进度条。其余提示与入口是每一栏内容的第一段，跟着内容滚走
    val staticHeaderShown = showSwitching
    if (staticHeaderShown && contentTopPadding > 0.dp) Spacer(Modifier.height(contentTopPadding))
    val listTopPadding = if (staticHeaderShown) 0.dp else contentTopPadding
    if (vm.isLoading) {
        // 和真实列表一样让出玻璃顶栏（#845）：骨架屏以前直接铺满，画到了标题和导航栏底下
        SkeletonList(
            Modifier.fillMaxSize().padding(top = listTopPadding).semantics { contentDescription = ScheduleStrings.current.loadingScheduleCd },
        )
    } else if (vm.loginRequired) {
        EmptyState(
            title = vm.errorMessage.orEmpty(),
            icon = Icons.Filled.CalendarMonth,
            modifier = Modifier.fillMaxSize().padding(top = listTopPadding, bottom = contentBottomPadding),
        ) {
            PillButton(ScheduleStrings.current.actionGoLogin, { onNavigate(AppRoute.Accounts) }, primary = true)
        }
    } else if (vm.errorMessage != null) {
        ErrorState(
            message = vm.errorMessage!!,
            onRetry = vm::retry,
            modifier = Modifier.fillMaxSize()
        )
    } else {
        if (showSwitching) {
            ProgressLine(
                progress = null,
                modifier = Modifier.fillMaxWidth(),
                height = 2.dp
            )
        }
        var showExamSheet by remember { mutableStateOf(false) }
        LaunchedEffect(vm.selectedTermCode, vm.isLoading) { if (!vm.isLoading) vm.loadUnscheduled() }
        // 学分跟着课程列表走：切到没缓存的学期时课表是后到的，后台刷新也可能多出新课
        // 加载状态也算进去：先显示缓存课表时教务数据源可能还没就绪，联网刷完（课表没变也一样）再补查一次
        LaunchedEffect(vm.selectedTermCode, vm.courses, vm.pendingUnscheduled, vm.isLoading) {
            if (!vm.isLoading && (vm.courses.isNotEmpty() || vm.pendingUnscheduled.isNotEmpty())) vm.loadCredits()
        }
        // 每一栏内容最上面的那一段；什么都没有时不占位
        val pageHeader: (@Composable () -> Unit)? = if (timeHint == null && dndPrompt == null && !showStale &&
            examBanner == null && unscheduled == null
        ) null else {
            {
                SchedulePageHeader(s, timeHint, dndPrompt, showStale, examBanner, unscheduled) { showExamSheet = true }
            }
        }
        if (showExamSheet) {
            val examSheetShow = remember { mutableStateOf(true) }
            ExamListSheet(
                show = examSheetShow,
                exams = vm.exams,
                onDismiss = { showExamSheet = false },
            )
        }
        // 今日那一级点开的考试详情（从时间轴的考试卡长出来）
        s.examSheets.entries.forEach { entry ->
            key(entry) {
                ExamDetailSheet(
                    entry,
                    canOpenList = vm.exams.size > 1,
                    onDismiss = { s.examSheets.remove(entry) },
                    onOpenExamList = { showExamSheet = true },
                )
            }
        }
        // 周视图把横向手势留给切周，点击顶栏标签仍可切栏。
        io.github.dzhz.ui.page.AppTabPager(
            pageCount = 3 - s.firstTab,
            selectedTabIndex = (s.selectedTab - s.firstTab).coerceAtLeast(0),
            onTabSelected = { index ->
                val tab = index + s.firstTab
                s.selectedTab = tab
                // 学期栏第一次打开时才加载教材，别的栏用不上（和点标签行的逻辑一致）
                if (tab == 2) vm.ensureTextbooks(requireApi = false)
            },
            modifier = Modifier.fillMaxSize(),
            swipeDisabledPage = s.weekTabIndex,
        ) { page ->
            val refresh = PageRefresh(topAppBarScrollBehavior, listTopPadding, contentBottomPadding)
            when (s.contentOf(page + s.firstTab)) {
                "week" -> WeekPage(s, d, pageHeader, refresh, onNavigate, isWideLayout) { showExamSheet = true }
                "today" -> TodayPage(s, d, pageHeader, refresh, onNavigate)
                "semester" -> SemesterPage(s, d, pageHeader, refresh)
            }
        }
    }
}

/** 各栏下拉刷新容器共用的几项：顶栏折叠行为、顶部让出的高度、底部垫高。 */
private class PageRefresh(
    val scrollBehavior: io.github.dzhz.ui.glass.GlassTopBarScrollBehavior?,
    val topPadding: androidx.compose.ui.unit.Dp,
    val bottomPadding: androidx.compose.ui.unit.Dp,
)

/** 每一栏内容最上面的提示与入口：时区提示、自动勿扰、缓存提示、考试倒计时、没排时间的课。 */
@Composable
private fun SchedulePageHeader(
    s: ScheduleScreenState,
    timeHint: String?,
    dndPrompt: AutoDndAccess?,
    showStale: Boolean,
    examBanner: ExamCountdown.Next?,
    unscheduled: List<UnscheduledCourse>?,
    onOpenExams: () -> Unit,
) {
    val vm = s.vm
    Column {
        timeHint?.let {
            Text(
                it,
                style = DzhzTheme.type.note,
                color = pageMutedColor,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            )
        }
        dndPrompt?.let {
            AutoDndPromptCard(it, onDismissed = { showBriefMessage(ScheduleStrings.current.dndDismissedMsg) })
        }
        // 刷新失败但有缓存时告知「这可能是旧数据」
        if (showStale) {
            NoticeBar(ScheduleStrings.current.staleBannerText, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), trailing = { PillButton(ScheduleStrings.current.actionRetry, { vm.refreshSchedule() }, small = true) })
        }
        // 没有独立的「考试」tab，改成横幅，点开是完整考试列表
        examBanner?.let { n ->
            ExamCountdownBanner(n, onOpenExams, Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
        }
        unscheduled?.let { pending ->
            UnscheduledBanner(
                pending,
                onIgnore = {
                    vm.ignoreUnscheduled(it.id)
                    showBriefMessage(ScheduleStrings.current.unscheduledIgnoredToast)
                },
                onFill = if (ScheduleCapability.CUSTOM_COURSE_EDIT in s.host.honored) {
                    { vm.draftFromUnscheduled(it); s.showAddCourseDialog = true }
                } else null,
                credits = vm.credits,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun WeekPage(
    s: ScheduleScreenState,
    d: ScheduleData,
    pageHeader: (@Composable () -> Unit)?,
    refresh: PageRefresh,
    onNavigate: (AppRoute) -> Unit,
    isWideLayout: Boolean,
    onOpenExamList: () -> Unit,
) {
    val vm = s.vm
    val friendStore = s.host.friendTimetables
    val overlayFriend = d.overlayFriend
    DropRefresh(
        refreshing = vm.isRefreshingFromNetwork,
        // 打开页面先画缓存、后台联网那一轮不弹刷新圈，免得一进来就滑不动（#1055）
        showLoading = false,
        // 考试倒计时横幅在每个 tab 上都常驻，下拉刷新时顺带把它也刷了。
        onRefresh = { vm.refreshSchedule(); vm.refreshExams() },
        scrollBehavior = refresh.scrollBehavior,
        topPadding = refresh.topPadding,
        modifier = Modifier.fillMaxSize(),
    ) {
        ScheduleTabContent(
            host = s.host,
            courses = d.courses,
            exams = vm.exams,
            currentWeek = vm.currentWeek,
            totalWeeks = vm.totalWeeks,
            pageWeeks = d.pageWeeks,
            showAllWeeks = vm.showAllWeeks,
            weekNote = vm.weekNote,
            realCurrentWeek = vm.realCurrentWeek,
            selectedTermCode = vm.selectedTermCode,
            startOfTerm = vm.startOfTerm,
            currentTermCode = vm.currentTermCode,
            onWeekChange = { vm.currentWeek = it },
            onOpenExamList = onOpenExamList,
            holidayDates = vm.holidayDates,
            customCourses = vm.customCourses,
            friendName = overlayFriend?.name,
            friendCourses = d.friendCourses,
            friendOtherTerm = overlayFriend != null && overlayFriend.term != vm.selectedTermCode,
            onClearFriend = { friendStore?.overlayId = null },
            onEditCustomCourse = { s.editingCourse = it },
            bottomPadding = refresh.bottomPadding,
            topPadding = refresh.topPadding,
            header = pageHeader,
            textbooks = vm.textbooks,
            textbooksProblem = vm.textbooksBackgroundError,
            credits = vm.credits,
            onRequestTextbooks = vm::requestTextbooksInBackground,
            onNavigate = onNavigate,
            calendarRevision = vm.calendarRevision,
            onCalendarClick = s::openEvent,
            attendanceMarks = d.attendanceMarks,
            // 宽屏：周视图点课不再弹窗，写进与今日 / 学期两级同一份选中状态，
            // 由右栏展示。三个入口一个面板。
            onCourseSelected = if (isWideLayout) {
                { course, occurrence ->
                    s.selectCourse(course, occurrence)
                }
            } else {
                null
            },
        )
    }
}

@Composable
private fun TodayPage(
    s: ScheduleScreenState,
    d: ScheduleData,
    pageHeader: (@Composable () -> Unit)?,
    refresh: PageRefresh,
    onNavigate: (AppRoute) -> Unit,
) {
    val vm = s.vm
    DropRefresh(
        refreshing = vm.isRefreshingFromNetwork,
        // 打开页面先画缓存、后台联网那一轮不弹刷新圈，免得一进来就滑不动（#1055）
        showLoading = false,
        onRefresh = { vm.refreshSchedule(); vm.refreshExams() },
        scrollBehavior = refresh.scrollBehavior,
        topPadding = refresh.topPadding,
        modifier = Modifier.fillMaxSize(),
    ) {
        TodayTimeline(
            courses = remember(d.courses, vm.realCurrentWeek) {
                d.courses.filter { it.isInWeek(vm.realCurrentWeek) }
            },
            exams = vm.exams,
            today = d.now.date,
            allCourseNames = d.allCourseNames,
            onCourseClick = {
                s.selectCourse(it, Occurrence(d.now.date, vm.realCurrentWeek))
            },
            bottomPadding = refresh.bottomPadding,
            topPadding = refresh.topPadding,
            header = pageHeader,
            upcoming = d.upcomingItems,
            todayHomework = vm.homeworkDue,
            dueHomeworkGap = d.dueHomeworkGap,
            onAddPlan = vm::addPlanItems.takeIf { ScheduleCapability.CUSTOM_COURSE_EDIT in s.host.honored },
            onNavigate = onNavigate,
            calendarEvents = d.calendarEvents,
            onCalendarClick = s::openEvent,
            onExamClick = s::openExam,
            currentWeek = vm.realCurrentWeek,
            attendanceMarks = d.attendanceMarks,
            attendanceFailed = d.attendanceFailed,
        )
    }
}

@Composable
private fun SemesterPage(
    s: ScheduleScreenState,
    d: ScheduleData,
    pageHeader: (@Composable () -> Unit)?,
    refresh: PageRefresh,
) {
    val vm = s.vm
    DropRefresh(
        refreshing = vm.textbooksRefreshing,
        onRefresh = {
            vm.refreshExams()
            vm.reloadTextbooks()
        },
        scrollBehavior = refresh.scrollBehavior,
        topPadding = refresh.topPadding,
        modifier = Modifier.fillMaxSize(),
    ) {
        val term = vm.selectedTermCode
        val changes = remember(s.host, vm.accountId, term, vm.teachingSyncRevision, vm.isSwitching, s.changeFocus) {
            s.host.session.changeEvents(term).asReversed()
        }
        SemesterCourseList(
            courses = d.courses,
            term = term,
            changes = changes,
            ignored = vm.ignoredUnscheduled,
            onRestore = { vm.restoreUnscheduled(it.id) },
            focus = s.changeFocus == term && s.currentContent == "semester",
            onFocused = { s.changeFocus = null },
            textbooks = vm.textbooks,
            // 分级布局没有独立的「考试」页，整学期的考试就落在这一级——
            // 「这学期还有哪些考试」本来就是学期尺度的问题。
            exams = vm.exams,
            // 学期一级一行代表整学期，说不出是哪一次课，
            // 所以不给回放也不给本次考勤。
            onCourseClick = {
                s.selectCourse(it, null)
            },
            // 只有看本学期时才分得出哪些课已经上完
            currentWeek = if (s.viewingCurrentTerm) vm.realCurrentWeek else 0,
            bottomPadding = refresh.bottomPadding,
            topPadding = refresh.topPadding,
            header = pageHeader,
        )
    }
}

/** 宽屏右侧常驻详情栏：选中的课详情；没选时今日栏给本周概览，其余栏给「今天的课」。 */
@Composable
private fun ScheduleSidePane(
    s: ScheduleScreenState,
    d: ScheduleData,
    contentBottomPadding: androidx.compose.ui.unit.Dp,
    contentTopPadding: androidx.compose.ui.unit.Dp,
    onNavigate: (AppRoute) -> Unit,
) {
    val vm = s.vm
    val campusNow = d.now
    Column(
        Modifier
            .width(scheduleSidePaneWidth)
            .fillMaxHeight()
            .background(pageBackgroundColor)
            .padding(top = contentTopPadding),
    ) {
        // 「今日」栏左边已经是今天的时间轴，右栏再放一遍「今天的课」就是纯重复。
        // 这时右栏自动选中现在或下一节课、直接给出它的详情（教材、考勤、回放入口）；
        // 今天的课都上完了或者今天没课，就给本周概览。「周视图」「学期」两栏照旧：右栏放今天的课是补充。
        val weekCourses = remember(d.courses, vm.realCurrentWeek) {
            d.courses.filter { it.isInWeek(vm.realCurrentWeek) }
        }
        val onTodayTab = s.currentContent == "today"
        val todayFocus = if (s.unifiedSelectedCourse == null && onTodayTab) {
            remember(weekCourses, campusNow.date, campusNow.hour, campusNow.minute) { focusCourseOf(weekCourses, campusNow.date, campusNow.time) }
        } else {
            null
        }
        val picked = s.unifiedSelectedCourse ?: todayFocus?.course
        if (picked != null) {
            Column(
                Modifier
                    .fillMaxSize()
                    .overScrollVertical()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                if (todayFocus != null) {
                    Text(
                        if (todayFocus.ongoing) ScheduleStrings.current.sidePaneOngoing else ScheduleStrings.current.sidePaneNext,
                        style = DzhzTheme.type.note,
                        fontWeight = FontWeight.Bold,
                        color = schedulePageInk(DzhzTheme.colors.accent),
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
                CourseDetailContent(
                    host = s.host,
                    course = picked,
                    allCourseNames = d.allCourseNames,
                    textbooks = vm.textbooks,
                    textbooksProblem = vm.textbooksBackgroundError,
                    credits = vm.credits,
                    termCode = vm.selectedTermCode,
                    occurrence = if (todayFocus != null) {
                        Occurrence(campusNow.date, vm.realCurrentWeek)
                    } else {
                        s.unifiedOccurrence
                    },
                    onRequestTextbooks = vm::requestTextbooksInBackground,
                    onNavigate = onNavigate,
                )
            }
        } else if (onTodayTab) {
            WeekGlance(courses = weekCourses, today = campusNow.date)
        } else if (!s.viewingCurrentTerm) {
            Text(
                ScheduleStrings.current.sidePanePickHint,
                style = DzhzTheme.type.small,
                color = pageMutedColor,
                modifier = Modifier.padding(16.dp),
            )
        } else {
            Text(
                ScheduleStrings.current.sidePaneTodayClasses,
                style = DzhzTheme.type.small.strong,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
            TodayTimeline(
                courses = weekCourses,
                exams = vm.exams,
                today = campusNow.date,
                allCourseNames = d.allCourseNames,
                onCourseClick = {
                    s.selectCourse(it, Occurrence(campusNow.date, vm.realCurrentWeek))
                },
                bottomPadding = contentBottomPadding,
                upcoming = d.upcomingItems,
                todayHomework = vm.homeworkDue,
                dueHomeworkGap = d.dueHomeworkGap,
                onAddPlan = vm::addPlanItems.takeIf { ScheduleCapability.CUSTOM_COURSE_EDIT in s.host.honored },
                onNavigate = onNavigate,
                calendarEvents = d.calendarEvents,
                onCalendarClick = s::openEvent,
                onExamClick = s::openExam,
                currentWeek = vm.realCurrentWeek,
                attendanceMarks = d.attendanceMarks,
                attendanceFailed = d.attendanceFailed,
            )
        }
    }
}

/** 没有独立的「考试」tab，全列表从倒计时横幅点开。用的是与学期栏同一套卡片和排序（ExamList.kt）。 */
@Composable
private fun ExamListSheet(
    show: MutableState<Boolean>,
    exams: List<ExamItem>,
    onDismiss: () -> Unit,
) {
    BackHandler(enabled = show.value) { show.value = false; onDismiss() }
    val examData = remember(exams) { sortExamsForList(exams) }
    var endedExpanded by rememberSaveable { mutableStateOf(false) }
    RoundSheet(
        show = show.value,
        title = ScheduleStrings.current.examSheetTitle,
        onDismissRequest = { show.value = false; onDismiss() },
    ) {
        Box(Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
            if (examData.total == 0) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        Icons.Outlined.EventAvailable, contentDescription = null,
                        modifier = Modifier.size(56.dp),
                        tint = DzhzTheme.colors.muted.copy(alpha = 0.5f),
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        ScheduleStrings.current.examSheetEmpty,
                        style = DzhzTheme.type.body,
                        color = DzhzTheme.colors.muted,
                    )
                }
            } else {
                PageList(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    examListItems(examData, endedExpanded, { endedExpanded = !endedExpanded })
                }
            }
        }
    }
}

/** 考勤索引旁路加载状态：区分「加载中 / 成功（含无记录）/ 拉取失败」。 */
private sealed interface AttendanceLoadState {
    data object Loading : AttendanceLoadState
    data class Ready(val marks: AttendanceMarks) : AttendanceLoadState
    data object Failed : AttendanceLoadState
}

@Composable
private fun ScheduleTabContent(
    /** 宿主槽位：考勤角标那一档从它来（见 ScheduleCapability.ATTENDANCE）。 */
    host: ScheduleHost,
    courses: List<CourseItem>, currentWeek: Int, totalWeeks: Int, pageWeeks: Int,
    showAllWeeks: Boolean, weekNote: String? = null,
    realCurrentWeek: Int = 0, selectedTermCode: String = "", startOfTerm: LocalDate? = null, currentTermCode: String = "",
    onWeekChange: (Int) -> Unit,
    exams: List<ExamItem> = emptyList(),
    onOpenExamList: () -> Unit = {},
    customCourses: List<CustomCourse> = emptyList(),
    holidayDates: Map<LocalDate, String> = emptyMap(),
    /** 叠加对比的好友：null = 不叠。[friendCourses] 已按学期和节假日筛过。 */
    friendName: String? = null,
    friendCourses: List<CourseItem> = emptyList(),
    /** 选的好友课表是别的学期的，叠不上。 */
    friendOtherTerm: Boolean = false,
    onClearFriend: () -> Unit = {},
    onEditCustomCourse: (CustomCourse) -> Unit = {},
    bottomPadding: androidx.compose.ui.unit.Dp = 0.dp,
    topPadding: androidx.compose.ui.unit.Dp = 0.dp,
    /** 页面的提示与入口：排在这一栏内容的最上面，跟着内容滚走；null = 没有。 */
    header: (@Composable () -> Unit)? = null,
    textbooks: List<TextbookItem> = emptyList(),
    /** 教材没取到时的原因，null 表示没问题。见 CourseLinkSections。 */
    textbooksProblem: String? = null,
    /** 课程号 → 学分（见 ScheduleViewModel.credits）。 */
    credits: Map<String, Double> = emptyMap(),
    onRequestTextbooks: () -> Unit = {},
    onNavigate: (AppRoute) -> Unit = {},
    /**
     * 宽屏：点课不再弹详情，而是把选中送给课表右侧的常驻详情栏（由调用方持有）。
     * 窄屏传 null，走下面的本地选中 + 弹窗，行为与改造前一致。
     */
    onCourseSelected: ((CourseItem, Occurrence?) -> Unit)? = null,
    /** 系统日历每重读一次就换一个值：变了周视图就重读正在看的那一周。 */
    calendarRevision: Int = 0,
    onCalendarClick: (SystemCalendarEvent) -> Unit = {},
    attendanceMarks: AttendanceMarks? = null,
) {
    val allNames = remember(courses) { courses.map { it.courseName }.distinct().sorted() }
    /** 点开的课程 / 考试详情弹层（各自从点开它的格子长出来），见 DetailSheets。 */
    val sheets = remember { DetailSheets<CourseOpen>() }
    val examSheets = remember { DetailSheets<ExamItem>() }
    val morphTracker = LocalMorphSourceTracker.current
    // PR T：这是独立于 ScheduleScreen 的私有 Composable，haptics 不能从外层直接闭包过来，本地再取一份。
    val haptics = io.github.dzhz.ui.rememberHaptics()
    /** 两个点击入口共用：宽屏交给右栏，窄屏落回本地状态。 */
    fun selectCourse(course: CourseItem, occurrence: Occurrence?) {
        if (onCourseSelected != null) {
            onCourseSelected(course, occurrence)
        } else {
            sheets.open(CourseOpen(course, occurrence), morphTracker?.tapping)
        }
    }
    val badgeOf = rememberSlotBadge(attendanceMarks)
    val copy = rememberCopyText()
    var recolor by remember { mutableStateOf<CourseItem?>(null) }
    recolor?.let { course ->
        CourseColorDialog(
            course.courseName, rememberCourseColors(allNames).colorOf(course.courseName), agenda = course.courseType == "日程", // l10n-ignore
        ) { recolor = null }
    }
    fun menuOf(slot: ScheduleSlot, occurrence: Occurrence?): SlotMenu? {
        val course = slot as? CourseItem ?: return null
        return SlotMenu(preview = { SlotPreview(course, it, occurrence) }) { openDetail ->
            option(ScheduleStrings.current.menuViewDetail, icon = Icons.Outlined.Info, onClick = openDetail)
            // 考试固定红色、系统日历固定一个色，改不了
            if (host.rememberCourseNames && !course.isExam && !course.isSystemCalendar) {
                option(ScheduleStrings.current.menuChangeColor, icon = Icons.Outlined.Palette) { recolor = course }
            }
            if (course.location.isNotBlank()) option(ScheduleStrings.current.menuCopyLocation, icon = Icons.Outlined.ContentCopy) { copy(course.location) }
        }
    }

    // 顶栏是玻璃、盖在内容上时：叠看好友课表的那一条钉在顶栏下面，由它先让出顶栏高度，
    // 网格不再重复留；没有它时，留白交给网格的纵向滚动，网格才能从顶栏下面滚过去。
    val friendBar = friendName?.takeIf { !showAllWeeks }
    val hasBanner = friendBar != null
    val gridTopPadding = if (hasBanner) 0.dp else topPadding
    // 各周和全学期共用一份纵向位置：切周、切总览时课表不跳回顶上，顶栏也不跟着展开
    val gridScroll = rememberScrollState()
    val gridHeader = gridHeaderOf(header, weekNote)
    Column(Modifier.fillMaxSize().overScrollVertical()) {
        if (hasBanner && topPadding > 0.dp) Spacer(Modifier.height(topPadding))
        friendBar?.let { FriendOverlayBar(it, friendOtherTerm, onClearFriend) }

        // 一节课都没有（暑假、还没选课）。0 页 Pager 会崩，20 页空网格是原来的毛病。
        // 判的是 courses（含自定义日程）而不是 totalWeeks：后者只数教务课表，
        // 教务为空时用户自己加的日程也会被这一句挡住，加了等于没加。
        // 知道开学日期时照样按周翻：系统日历的日程要按周画上去（#462），没课的周由下面的「这周没课」兜底。
        // 总览里的考试块：按周拼好，weekBits 标出是哪一周
        val termExam = remember(exams, startOfTerm) { ExamSchedule.termExams(exams, startOfTerm) }
        val nothingToShow = courses.isEmpty() &&
            if (showAllWeeks) termExam.slots.isEmpty() else exams.isEmpty() && startOfTerm == null
        if (nothingToShow) {
            EmptyScrollNotice(ScheduleStrings.current.emptyTermTitle, ScheduleStrings.current.emptyTermSubtitle, gridHeader, gridTopPadding, bottomPadding)
            return@Column
        }
        // 主体：每周用 Pager 横滑切周；总览单页
        if (!showAllWeeks) {
            key(selectedTermCode, realCurrentWeek) {
                val targetPage = (currentWeek - 1).coerceIn(0, pageWeeks - 1)
                val pagerState = rememberPagerState(initialPage = targetPage, pageCount = { pageWeeks })
                val selectWeek by rememberUpdatedState(onWeekChange)
                // 最近一次由翻页自己写回的页：周次跟着它变时不是外面要跳，不能再去拽 Pager。
                // 不是 State，只在两个副作用之间传话
                val swiped = remember(pagerState) { intArrayOf(targetPage) }
                val dragging by pagerState.interactionSource.collectIsDraggedAsState()
                LaunchedEffect(pagerState) {
                    // 周名不等停稳：手指按着拖时跟离中间最近的那一页（过半就换），松手惯性滑时直接报要落到的那一页。
                    // 连着快滑也一路跟上，不死守上一周。收集不随周次重启：重启时连滑的下一下可能已经在拖了
                    snapshotFlow { if (dragging) pagerState.currentPage else pagerState.targetPage }
                        .drop(1)
                        .collect { page ->
                            // 箭头、选周菜单定位过来的那一页：周次已经是它，也不再震一下
                            if (page == swiped[0]) return@collect
                            swiped[0] = page
                            haptics.tick()
                            selectWeek(page + 1)
                        }
                }
                LaunchedEffect(pagerState, targetPage, pageWeeks) {
                    // 箭头和选周菜单立即定位。周次是刚才滑出来的就不动：连着快滑时上一页刚停稳、
                    // 下一下已经按上去，这时 scrollToPage 会掐断正在拖的那一下，把页面拽回去
                    if (targetPage == swiped[0]) return@LaunchedEffect
                    swiped[0] = targetPage
                    if (pagerState.currentPage != targetPage || pagerState.isScrollInProgress) {
                        pagerState.scrollToPage(targetPage)
                    }
                }
                io.github.dzhz.ui.input.HorizontalArrowKeys { step ->
                    (targetPage + step in 0 until pageWeeks).also { if (it) selectWeek(targetPage + step + 1) }
                }
                HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
                    val weekN = page + 1
                    val w = rememberWeekData(host, weekN, courses, friendCourses, startOfTerm, exams, customCourses, calendarRevision)
                    if (w.slots.isEmpty() && w.friend.isEmpty() && w.allDay.isEmpty()) {
                        EmptyScrollNotice(ScheduleStrings.current.emptyWeekTitle, ScheduleStrings.current.emptyWeekSubtitle(weekN.toString()), gridHeader, gridTopPadding, bottomPadding)
                    } else {
                        ScheduleGrid(
                            w.slots, allNames,
                            isCurrentWeek = weekN == realCurrentWeek && selectedTermCode == currentTermCode,
                            weekDates = w.dates,
                            holidayNames = holidayDates,
                            allDayEvents = w.allDay,
                            bottomPadding = bottomPadding,
                            topPadding = gridTopPadding,
                            header = gridHeader,
                            scrollState = gridScroll,
                            slotBadge = { badgeOf(it, weekN) },
                            overlaySlots = w.friend,
                            onOverlayClick = { c ->
                                showBriefMessage("$friendName：${c.courseName}" + c.location.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty())
                            },
                            slotMenu = { slot -> menuOf(slot, w.dates?.getOrNull(slot.slotDayOfWeek - 1)?.let { Occurrence(it, weekN) }) },
                            onSlotClick = { item ->
                                dispatchSlotClick(
                                    item, w.exam.slotToExam, w.cal.events, customCourses,
                                    onExam = { examSheets.open(it, morphTracker?.tapping) },
                                    onCalendar = onCalendarClick,
                                    onEditCustom = onEditCustomCourse,
                                ) { course ->
                                    // 周视图知道是第几周、哪一天，详情面板据此只给这一次的数据。
                                    selectCourse(
                                        course,
                                        w.dates?.getOrNull(course.dayOfWeek - 1)
                                            ?.let { Occurrence(it, weekN) },
                                    )
                                }
                            }
                        )
                    }
                }
            }
        } else {
            // 整学期的系统日历一次读完，同一格的合在一起
            val termCal by produceState(WeekCalendar(emptyList(), emptyMap()), startOfTerm, pageWeeks, calendarRevision, customCourses) {
                value = if (startOfTerm == null) WeekCalendar(emptyList(), emptyMap()) else {
                    val (from, to) = SystemCalendarRules.queryWindow(TermWeeks.dateOf(startOfTerm, 1, 1), pageWeeks * 7)
                    try {
                        kotlinx.coroutines.withContext(host.io) {
                            termCalendar(startOfTerm, pageWeeks, host.outsideEvents(from, to).withoutSaved(customCourses, startOfTerm))
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        WeekCalendar(emptyList(), emptyMap())
                    }
                }
            }
            val overviewSlots = remember(courses, termExam, termCal) { courses + termExam.slots + termCal.slots }
            ScheduleGrid(
                overviewSlots, allNames,
                showWeeks = true,
                bottomPadding = bottomPadding,
                topPadding = gridTopPadding,
                header = gridHeader,
                scrollState = gridScroll,
                slotMenu = { menuOf(it, null) },
                onSlotClick = { item ->
                    dispatchSlotClick(
                        item, termExam.slotToExam, termCal.events, customCourses,
                        onExam = { examSheets.open(it, morphTracker?.tapping) },
                        onCalendar = onCalendarClick,
                        onEditCustom = onEditCustomCourse,
                    ) { course ->
                        // 全部周叠加一格代表很多周，说不出是哪一次。
                        selectCourse(course, null)
                    }
                }
            )
        }

    }

    // 课程详情弹窗（仅普通课程；自定义课程已在点击时分流到编辑弹窗）
    // 课格在翻页里：收起时那一页要是已经被回收（翻走了），弹层就滑下去，不往空处缩（见 ElementSheet）。
    // 一张在收起时又点了另一格：两张各自对着自己的课格，旧的收完再移出
    sheets.entries.forEach { entry ->
        key(entry) {
            CourseDetailDialog(
                host = host,
                show = entry.show,
                course = entry.item.course,
                anchor = entry.anchor,
                allCourseNames = allNames,
                onDismiss = { sheets.remove(entry) },
                textbooks = textbooks,
                textbooksProblem = textbooksProblem,
                credits = credits,
                termCode = selectedTermCode,
                occurrence = entry.item.occurrence,
                onRequestTextbooks = onRequestTextbooks,
                onNavigate = onNavigate,
            )
        }
    }

    // 考试详情（从周视图 / 总览的考试格长出来，和课格同一套）
    examSheets.entries.forEach { entry ->
        key(entry) {
            ExamDetailSheet(entry, canOpenList = exams.size > 1, onDismiss = { examSheets.remove(entry) }, onOpenExamList = onOpenExamList)
        }
    }
}

/** 考勤角标。三条约束都是"别因为考勤把课表拖坏"：默认开、旁路加载、失败即无角标。 */
@Composable
private fun rememberSlotBadge(attendanceMarks: AttendanceMarks?): (ScheduleSlot, Int) -> SlotMark? {
    val attendanceColors = SemanticColors.current
    val neutralAttendanceColor = DzhzTheme.colors.muted
    fun badgeOf(slot: ScheduleSlot, week: Int): SlotMark? {
        if ((slot as? CourseItem)?.isExam == true) return null
        val idx = attendanceMarks ?: return null
        // 带上是哪门课：同一时间两门课时，各自只认自己的考勤
        val code = (slot as? CourseItem)?.courseCode.orEmpty()
        return when (idx.statusOf(week, slot.slotDayOfWeek, slot.slotStartSection, slot.slotName, code)) {
            com.xjtu.toolbox.attendance.WaterType.ABSENCE -> SlotMark(attendanceColors.danger.foreground)
            com.xjtu.toolbox.attendance.WaterType.LATE -> SlotMark(attendanceColors.warning.foreground)
            com.xjtu.toolbox.attendance.WaterType.LEAVE -> SlotMark(neutralAttendanceColor)
            // 正常出勤也标，用中性色。只标异常的话，全勤的人整学期一个点都看不到；
            // 而这个点本身有信息——这节课已经上过且记了考勤，没点的就是还没上。
            com.xjtu.toolbox.attendance.WaterType.NORMAL -> SlotMark()
            // 未识别状态：标出来但不判定好坏，用中性色提示"有记录但看不懂"。
            com.xjtu.toolbox.attendance.WaterType.UNKNOWN -> SlotMark(neutralAttendanceColor)
            // 查无此格（未来的课、或没有考勤的课）不标。
            null -> null
        }
    }
    return { slot, week -> badgeOf(slot, week) }
}

/** 网格上面跟着滚的那一段：页面的提示，加上学期状态（未开学 / 已结束）；两者都没有就是 null。 */
private fun gridHeaderOf(header: (@Composable () -> Unit)?, weekNote: String?): (@Composable () -> Unit)? =
    if (header == null && weekNote == null) null else {
        {
            Column {
                header?.invoke()
                if (weekNote != null) {
                    NoticeBar(weekNote, Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                }
            }
        }
    }

/**
 * 空状态也要能下拉刷新（副文案就是这么引导的）：PullToRefresh 的拖动量
 * 全靠嵌套滚动分发，内容不满一屏又没有滚动容器时手势根本传不到它，
 * 垫一层 verticalScroll 只为建立滚动链，内容没有可滚的距离、视觉无变化。
 */
@Composable
private fun EmptyScrollNotice(
    title: String,
    subtitle: String,
    gridHeader: (@Composable () -> Unit)?,
    topPadding: androidx.compose.ui.unit.Dp,
    bottomPadding: androidx.compose.ui.unit.Dp,
) {
    val emptyScroll = rememberScrollState()
    io.github.dzhz.ui.glass.ReportScrollPosition(emptyScroll)
    Column(Modifier.fillMaxSize().verticalScroll(emptyScroll).padding(top = topPadding, bottom = bottomPadding)) {
        gridHeader?.invoke()
        EmptyState(title = title, subtitle = subtitle, modifier = Modifier.fillMaxWidth())
    }
}

/** 周视图一页的数据：这周的好友叠加、日期、系统日历、考试，以及合在一起的格子和全天栏。 */
private class WeekData(
    val friend: List<CourseItem>,
    val dates: List<LocalDate>?,
    val cal: WeekCalendar,
    val exam: WeekExams,
    val allDay: Map<LocalDate, List<String>>,
    val slots: List<CourseItem>,
)

@Composable
private fun rememberWeekData(
    host: ScheduleHost,
    weekN: Int,
    courses: List<CourseItem>,
    friendCourses: List<CourseItem>,
    startOfTerm: LocalDate?,
    exams: List<ExamItem>,
    customCourses: List<CustomCourse>,
    calendarRevision: Int,
): WeekData {
    val weekCourses = remember(courses, weekN) { courses.filter { it.isInWeek(weekN) } }
    val weekFriend = remember(friendCourses, weekN) { friendCourses.filter { it.isInWeek(weekN) } }
    val weekDates = remember(startOfTerm, weekN) {
        if (startOfTerm != null && weekN > 0) {
            // 第 1 周的周一是开学那一周的周一（与 TermWeeks.dateOf 同一个锚点）
            val monday = startOfTerm.plus((weekN - 1) * 7L, DateTimeUnit.DAY)
            (0..6).map { monday.plus(it, DateTimeUnit.DAY) }
        } else null
    }
    // 系统日历（#462）：按这一周去读，翻到哪周读哪周；日历库变了（calendarRevision 换了）也重读
    val weekEvents by produceState(emptyList<SystemCalendarEvent>(), weekDates, calendarRevision) {
        val days = weekDates
        value = if (days == null) emptyList() else {
            val (from, to) = SystemCalendarRules.queryWindow(days.first(), 7)
            try {
                kotlinx.coroutines.withContext(host.io) { host.outsideEvents(from, to) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        }
    }
    val weekCal = remember(weekEvents, weekDates, weekN, customCourses, startOfTerm) {
        weekDates?.let { weekCalendar(it, weekN, weekEvents.withoutSaved(customCourses, startOfTerm)) }
            ?: WeekCalendar(emptyList(), emptyMap())
    }
    val weekExam = remember(exams, weekDates, weekN) {
        weekDates?.let { ExamSchedule.weekExams(it, weekN, exams) }
            ?: WeekExams(emptyList(), emptyMap(), emptyMap())
    }
    val weekAllDay = remember(weekCal.allDay, weekExam.allDay) {
        if (weekExam.allDay.isEmpty()) weekCal.allDay
        else if (weekCal.allDay.isEmpty()) weekExam.allDay
        else buildMap {
            (weekCal.allDay.keys + weekExam.allDay.keys).forEach { day ->
                put(day, weekExam.allDay[day].orEmpty() + weekCal.allDay[day].orEmpty())
            }
        }
    }
    val weekSlots = remember(weekCourses, weekCal, weekExam) { weekCourses + weekCal.slots + weekExam.slots }
    return WeekData(weekFriend, weekDates, weekCal, weekExam, weekAllDay, weekSlots)
}

/** 网格格子点击的分流：考试、系统日历、自建日程各走各的，其余是普通课程交给 [onCourse]。 */
private fun dispatchSlotClick(
    item: ScheduleSlot,
    slotToExam: Map<String, ExamItem>,
    events: Map<String, SystemCalendarEvent>,
    customCourses: List<CustomCourse>,
    onExam: (ExamItem) -> Unit,
    onCalendar: (SystemCalendarEvent) -> Unit,
    onEditCustom: (CustomCourse) -> Unit,
    onCourse: (CourseItem) -> Unit,
) {
    val course = item as? CourseItem ?: return
    // 考试条目：弹出考试详情卡片，不走课程详情或自定义日程编辑
    if (course.isExam) {
        slotToExam[course.courseCode]?.let(onExam)
        return
    }
    if (course.isSystemCalendar) {
        events[course.courseCode]?.let(onCalendar)
        return
    }
    val customEntity = customCourses.find { it.toCourseItem().courseCode == course.courseCode }
    if (customEntity != null) onEditCustom(customEntity) else onCourse(course)
}

/** 叠着好友课表时网格上方那一条：说清怎么读，随手能关。 */
@Composable
private fun FriendOverlayBar(name: String, otherTerm: Boolean, onClear: () -> Unit) = NoticeBar(
    if (otherTerm) ScheduleStrings.current.friendOverlayOtherTerm(name) else ScheduleStrings.current.friendOverlayActive(name),
    Modifier.padding(horizontal = 12.dp, vertical = 2.dp), onClose = onClear,
)

/** 选周：周按六列排，选中的实心，本周浅底，没课的周变淡；下面是全学期总览。 */
@Composable
private fun WeekPicker(
    totalWeeks: Int,
    selectedWeek: Int?,
    thisWeek: Int?,
    hasCourse: (Int) -> Boolean,
    onPickWeek: (Int) -> Unit,
    onOverview: () -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        NumberGrid(
            List(totalWeeks) { "${it + 1}" }, { it + 1 == selectedWeek }, { onPickWeek(it + 1) }, columns = 6, single = true,
            marked = (thisWeek ?: 0) - 1, faded = { !hasCourse(it + 1) },
        )
        PillButton(ScheduleStrings.current.weekPickerOverview, onOverview, Modifier.fillMaxWidth(), primary = selectedWeek == null)
    }
}

/**
 * 课表有内容、还没开自动勿扰时在顶部提示一次。开启是说明文字末尾的一个链接，不再占一行按钮；
 * 右上角 ✕ 即「不再提示」，关掉后由 [onDismissed] 告诉用户以后去哪儿找。
 */
@Composable
private fun AutoDndPromptCard(dnd: AutoDndAccess, onDismissed: () -> Unit) {
    var hidden by remember { mutableStateOf(false) }
    val strings = ScheduleStrings.current
    val window = strings.dndWindowDesc
    NoticeBar(
        if (dnd.granted) "$window." else strings.dndPermNeededDesc(window),
        Modifier.padding(horizontal = 16.dp, vertical = 6.dp), visible = !hidden, title = strings.dndPromptTitle,
        onClose = { dnd.dismissPrompt(); hidden = true; onDismissed() },
        trailing = {
            PillButton(if (dnd.granted) strings.dndBtnEnable else strings.dndBtnAuthorize, { if (dnd.granted) dnd.setEnabled(true) else dnd.openAccessSettings(); hidden = true }, small = true, tonal = true)
        },
    )
}

/**
 * 课程详情的**内容**，不含容器。
 *
 * 宽屏下直接长在课表右侧的常驻详情栏里。手机上的弹层（[CourseDetailDialog]）不用它的标题行，
 * 换成课程色块（元素长成的那一块），下面接同一份 [CourseDetailBody]。
 *
 * 不再有底部的「知道了」：弹窗下滑、点外面、返回键都能关，多一颗按钮只占高度。
 */
@Composable
private fun CourseDetailContent(
    /** 宿主槽位：教室座位数与下钻区都从它来。 */
    host: ScheduleHost,
    course: CourseItem,
    /** 同屏全部课程名，默认配色按它排序取色。 */
    allCourseNames: List<String>,
    textbooks: List<TextbookItem> = emptyList(),
    /** 教材没取到时的原因，null 表示没问题。 */
    textbooksProblem: String? = null,
    /** 课程号 → 学分（课表接口不给，另外查的；查不到就不显示）。 */
    credits: Map<String, Double> = emptyMap(),
    termCode: String = "",
    /** 这一次课是哪天、第几周；学期总览给不出，传 null。 */
    occurrence: Occurrence? = null,
    onRequestTextbooks: () -> Unit = {},
    onNavigate: (AppRoute) -> Unit = {},
) {
    val isAgenda = course.courseType == "日程" // l10n-ignore
        // 标题一段、信息一块、下钻一块。原来是所有行平铺、统一 8dp，
        // 标题、地点、时间、教材、回放一视同仁地排下来，看不出哪些是一组的。
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        course.courseName,
                        style = DzhzTheme.type.body,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    var pickColor by remember { mutableStateOf(false) }
                    val color = rememberCourseColors(allCourseNames).colorOf(course.courseName)
                    if (host.rememberCourseNames) {
                        AppIconButton({ pickColor = true }, Modifier.semantics { contentDescription = ScheduleStrings.current.cdCourseColor }) { Dot(color, size = 26.dp) }
                    } else Dot(color, size = 26.dp)
                    if (pickColor) CourseColorDialog(course.courseName, color, agenda = isAgenda) { pickColor = false }
                }
                // 课名下面一行：学分 · 课程性质（有哪个写哪个）
                courseDetailSubtitle(course, credits, isAgenda)?.let {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        it,
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted,
                    )
                }
            }
            CourseDetailBody(host, course, textbooks, textbooksProblem, termCode, occurrence, onRequestTextbooks, onNavigate)
        }
        Spacer(Modifier.height(16.dp))
        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
}

/** 课名下面那一行：学分 · 课程性质（有哪个写哪个）；都没有时为 null。 */
private fun courseDetailSubtitle(course: CourseItem, credits: Map<String, Double>, isAgenda: Boolean): String? {
    val credit = credits[course.courseCode]?.takeIf { !isAgenda }
    return listOfNotNull(
        credit?.takeIf { it.isFinite() }?.let { c -> ScheduleStrings.current.creditLabel(formatCreditValue(c)) },
        course.courseType.takeIf { it.isNotBlank() && !isAgenda },
    ).joinToString(" · ").takeIf { it.isNotEmpty() }
}

/** 课程详情的信息卡与下钻区（不含标题）：宽屏右栏和手机弹层共用。 */
@Composable
private fun CourseDetailBody(
    host: ScheduleHost,
    course: CourseItem,
    textbooks: List<TextbookItem>,
    textbooksProblem: String?,
    termCode: String,
    occurrence: Occurrence?,
    onRequestTextbooks: () -> Unit,
    onNavigate: (AppRoute) -> Unit,
) {
    val isAgenda = course.courseType == "日程" // l10n-ignore
    // 异步获取教室座位数。只有本端真接了这一档才去问（见 ScheduleCapability.SEAT_COUNT）：
    // 空闲教室那套取数在 `:data`、要站点会话，桌面还没接。
    var seatCount by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(course.location) {
        if (course.location.isNotEmpty() && ScheduleCapability.SEAT_COUNT in host.honored) {
            seatCount = kotlinx.coroutines.withContext(host.io) {
                try { host.roomSeatCount(course.location) } catch (_: Exception) { null }
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // 压成两行：谁在哪、什么时候。原来五行图标各占一行，一加下钻区就爆。
        CourseDetailMetadata(course, occurrence, isAgenda, seatCount)
        // 座位数是信息卡里的一行，不是下钻项：没这一档就在卡片下面交代一句。
        if (ScheduleCapability.SEAT_COUNT !in host.honored) {
            host.gapNote(ScheduleCapability.SEAT_COUNT)?.let { GapNote(it) }
        }
        // 下钻区：教材 → 全文、思源学堂、课程回放、本课考勤。见 CourseLinkSections。
        CourseLinkSections(
            host = host,
            course = course,
            textbooks = textbooks,
            textbooksProblem = textbooksProblem,
            termCode = termCode,
            occurrence = occurrence,
            onRequestTextbooks = onRequestTextbooks,
            onNavigate = onNavigate,
        )
    }
}

@Composable
private fun CourseDetailMetadata(course: CourseItem, occurrence: Occurrence?, isAgenda: Boolean, seatCount: Int?) {
    val timeText = courseDetailTime(course, occurrence, isAgenda)
    // 具体到某一次时直接报日期，比让人自己数第几周有用。
    val strings = ScheduleStrings.current
    val dateText = occurrence?.let {
        strings.courseDetailDateWeek("${it.date.monthNumber}/${it.date.dayOfMonth}", it.week.toString())
    } ?: course.getWeeks().takeIf { it.isNotEmpty() }?.let { strings.weekRangeShort(TermWeeks.formatRanges(it, sep = ", ")) }

    // 两行元信息合进一张卡：它们回答的是同一个问题（这门课在哪、什么时候），
    // 裸排在弹窗底色上时和下面的下钻入口分不开。
    // 底色不能用 surfaceVariant：miuix 深色主题里它和弹窗底色同为 #242424，卡片等于隐形。
    SolidCard(Modifier.fillMaxWidth(), color = courseDetailTileColor()) {
        Column(
            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            if (course.teacher.isNotEmpty() || course.location.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (course.location.isNotEmpty()) Icons.Default.Place else Icons.Default.Person,
                        null, Modifier.size(17.dp), tint = DzhzTheme.colors.muted,
                    )
                    Spacer(Modifier.width(8.dp))
                    SelectionContainer {
                        Text(
                            listOfNotNull(
                                course.location.takeIf { it.isNotEmpty() },
                                course.teacher.takeIf { it.isNotEmpty() },
                            ).joinToString("  ·  "),
                            style = DzhzTheme.type.small,
                        )
                    }
                    if (seatCount != null) {
                        Spacer(Modifier.width(8.dp))
                        Tag(ScheduleStrings.current.seatCountTag(seatCount.toString()))
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.CalendarMonth, null, Modifier.size(17.dp),
                    tint = DzhzTheme.colors.muted,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    listOfNotNull(timeText, dateText).joinToString("  ·  "),
                    style = DzhzTheme.type.small,
                )
            }
        }
    }
}

/** 长按课格浮起来的那一张：格子里放不下的课名全文、起止时间、地点、老师、周次。 */
@Composable
private fun SlotPreview(course: CourseItem, color: Color, occurrence: Occurrence?) {
    // 自建日程和系统日历按钟点说；课按节次，知道是哪天时再补上那天作息的钟点
    val strings = ScheduleStrings.current
    val isAgenda = course.courseType == "日程" || course.isSystemCalendar // l10n-ignore
    val clock = occurrence?.takeIf { !isAgenda }?.let {
        val (start, end) = course.clockMinutes(XjtuTime.isSummerTime(it.date.monthNumber))
        " ${minuteOfDayText(start)}-${minuteOfDayText(end)}"
    }.orEmpty()
    WeekPreview(
        course.courseName, color,
        listOf(
            courseDetailTime(course, occurrence, isAgenda, strings) + clock,
            course.location,
            course.teacher,
            course.getWeeks().takeIf { it.isNotEmpty() }?.let { strings.weekRangeShort(TermWeeks.formatRanges(it)) }.orEmpty(),
        ),
        tag = if (course.isExam) strings.tagExam else if (course.isSystemCalendar) strings.tagCalendar else "",
    )
}

private fun courseDetailTime(
    course: CourseItem,
    occurrence: Occurrence?,
    isAgenda: Boolean,
    strings: com.xjtu.toolbox.schedule.l10n.ScheduleStringsTable = ScheduleStrings.current,
): String {
    val weekday = localizedWeekdayFull(course.dayOfWeek, AppLocale.current)
    return if (isAgenda) {
        val summer = XjtuTime.isSummerTime((occurrence?.date ?: todayOnCampus()).monthNumber)
        val (start, end) = course.clockMinutes(summer)
        strings.courseDetailTimeAgenda(weekday, "${minuteOfDayText(start)}-${minuteOfDayText(end)}")
    } else {
        strings.courseDetailTimeSection(weekday, course.startSection.toString(), course.endSection.toString())
    }
}

/**
 * 手机上的课程详情弹层：从点开它的元素（课格 / 时间轴卡片 / 学期列表卡片，[anchor]）长出来，
 * 元素的色块长成弹层顶上的课程色块，收起时缩回元素（见 ElementSheet）。没有 [anchor] 时从底边滑上来。
 *
 * [show] 变 false 时演完收起才调 [onDismiss]（调用方在那时清掉选中）。
 * 点了下钻入口要跳页时不演收起，直接 [onDismiss]，元素当场放回来。
 */
@Composable
private fun CourseDetailDialog(
    /** 宿主槽位，原样交给下钻区。 */
    host: ScheduleHost,
    show: MutableState<Boolean>,
    course: CourseItem,
    allCourseNames: List<String>,
    onDismiss: () -> Unit,
    /** 点开它的那个元素；null = 从底边滑上来。 */
    anchor: ElementAnchor? = null,
    textbooks: List<TextbookItem> = emptyList(),
    /** 教材没取到时的原因，null 表示没问题。 */
    textbooksProblem: String? = null,
    /** 课程号 → 学分。 */
    credits: Map<String, Double> = emptyMap(),
    termCode: String = "",
    /** 这一次课是哪天、第几周；学期总览给不出，传 null。 */
    occurrence: Occurrence? = null,
    onRequestTextbooks: () -> Unit = {},
    onNavigate: (AppRoute) -> Unit = {},
) {
    val isAgenda = course.courseType == "日程" // l10n-ignore
    val color = rememberCourseColors(allCourseNames).colorOf(course.courseName)
    val glyph = remember(course.courseName, isAgenda) { courseHeaderGlyph(course.courseName, isAgenda) }
    val subtitle = courseDetailSubtitle(course, credits, isAgenda)
    var pickColor by remember { mutableStateOf(false) }
    ElementSheet(
        visible = show.value,
        onDismissRequest = { show.value = false },
        onDismissed = onDismiss,
        anchor = anchor,
        headerBackground = { CourseDetailHeaderBackground(course.courseName, color, glyph) },
        header = {
            // 原来课名旁那颗 26dp 色点（点了换色）挪进色块右上角：色块本身就是课程色
            CourseDetailHeader(course.courseName, subtitle, color, glyph, canPickColor = host.rememberCourseNames) {
                pickColor = true
            }
        },
    ) {
        CourseDetailBody(
            host = host,
            course = course,
            textbooks = textbooks,
            textbooksProblem = textbooksProblem,
            termCode = termCode,
            occurrence = occurrence,
            onRequestTextbooks = onRequestTextbooks,
            // 下钻跳转前先关弹层（不演收起：页面马上要换走），行为与原来一致。
            onNavigate = { route -> onDismiss(); onNavigate(route) },
        )
    }
    if (pickColor) CourseColorDialog(course.courseName, color, agenda = isAgenda) { pickColor = false }
}

/** 未排课学分展示文案：优先使用补查到的正学分，否则解析自身字段并隐藏 <= 0 的兜底值。 */
internal fun unscheduledCreditLabel(course: UnscheduledCourse, credits: Map<String, Double>): String? {
    val resolved = course.courseCode.takeIf { it.isNotBlank() }?.let { credits[it] }
    if (resolved != null && resolved.isFinite() && resolved > 0.0) {
        return ScheduleStrings.current.creditLabel(formatCreditValue(resolved))
    }
    val raw = course.credit.trim()
    if (raw.isEmpty()) return null
    val parsed = raw.toDoubleOrNull() ?: return ScheduleStrings.current.creditLabel(raw)
    if (!parsed.isFinite() || parsed <= 0.0) return null
    return ScheduleStrings.current.creditLabel(formatCreditValue(parsed))
}

/** 没排时间地点的课（#360），常驻页面顶部：填时间地点存成自定义日程，或忽略；忽略的在学期页恢复。 */
@Composable
private fun UnscheduledBanner(
    courses: List<UnscheduledCourse>,
    onIgnore: (UnscheduledCourse) -> Unit,
    onFill: ((UnscheduledCourse) -> Unit)?,
    credits: Map<String, Double> = emptyMap(),
    modifier: Modifier = Modifier,
) {
    val strings = ScheduleStrings.current
    WallpaperPanel(modifier) {
        Column(Modifier.padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 6.dp)) {
            Text(
                strings.unscheduledBannerTitle(courses.size),
                style = DzhzTheme.type.small,
                fontWeight = FontWeight.Medium,
                color = DzhzTheme.colors.muted,
            )
            courses.forEach { u ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                        Text(u.name, style = DzhzTheme.type.body, fontWeight = FontWeight.Medium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        val detail = listOfNotNull(
                            u.teacher.takeIf { it.isNotEmpty() },
                            u.weeksText.takeIf { it.isNotEmpty() },
                            unscheduledCreditLabel(u, credits),
                        ).joinToString(" · ")
                        if (detail.isNotEmpty()) {
                            Text(detail, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted, maxLines = 1)
                        }
                    }
                    if (onFill != null) PillButton(strings.unscheduledFillTime, { onFill(u) }, small = true)
                    AppIconButton({ onIgnore(u) }) { Icon(Icons.Default.Close, strings.unscheduledIgnore, Modifier.size(16.dp)) }
                }
            }
        }
    }
}

/**
 * 下一场考试的倒计时条。常驻在页面顶部，点开是完整考试列表（ExamListSheet）。
 */
@Composable
fun ExamCountdownBanner(next: ExamCountdown.Next, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val urgent = next.daysLeft <= 3
    EntryCard(
        next.exam.courseName,
        listOf(next.exam.examDate, next.exam.examTime, next.exam.location).filter { it.isNotBlank() }.joinToString("  "),
        Icons.Default.Schedule, onClick, modifier,
        color = if (urgent) DzhzTheme.colors.danger else DzhzTheme.colors.accent, status = next.label, highlight = urgent,
    )
}
