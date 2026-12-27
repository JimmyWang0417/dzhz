package com.xjtu.toolbox.sports

import io.github.dzhz.ui.controls.ChoiceTile
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.lists.PageList
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.lists.FieldRow
import io.github.dzhz.ui.controls.IconTile
import io.github.dzhz.ui.feedback.DropRefresh
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.glass.GlassIconMenu
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.ReportScrollPosition
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import io.github.dzhz.ui.glass.rememberReportedLazyListState
import io.github.dzhz.ui.motion.SkeletonList
import io.github.dzhz.ui.motion.drillSeeThrough
import io.github.dzhz.ui.page.DockedPageTabs
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.motion.drillTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Info
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.fitness.*
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.components.*
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.overlay.RoundDialog

private data class SportsNavigationFrame(
    val destination: SportsDestination,
    val depth: Int,
    val visit: Int,
    val savedStates: SaveableStateHolder,
    val liveRun: Boolean = false,
) {
    val key: Pair<Int, String> get() = visit to if (liveRun) "live_run" else destination.panelKey()
}

@Composable
fun CampusSportsScreen(
    source: CampusSportsSource,
    fitnessSource: FitnessSource,
    accountKey: String,
    onBack: () -> Unit,
    onScoreLoaded: (FitnessYear, FitnessScore) -> Unit,
    onOpenWeb: (String) -> Unit,
    loadTermStart: suspend (SportsTerm) -> kotlinx.datetime.LocalDate? = { null },
    runningAccountId: String = accountKey,
    runningWebSession: com.xjtu.toolbox.auth.SiteSession? = null,
) {
    val context = LocalContext.current
    val writeStore = remember(runningAccountId) { SportsWriteStore.forAccount(context, runningAccountId) }
    val vm: CampusSportsViewModel = viewModel(
        key = "campus_sports_$accountKey",
        factory = remember(source, loadTermStart, writeStore) {
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = CampusSportsViewModel(
                    source, writeStore, termStart = loadTermStart,
                    enrollYear = {
                        com.xjtu.toolbox.termreport.AndroidTermReportEnv(context)
                            .studentYears(com.xjtu.toolbox.account.AccountContext.activeAccountId)?.grade
                    },
                    savedPages = com.xjtu.toolbox.cache.savedPages(source),
                ) as T
            }
        },
    )
    LaunchedEffect(vm, source, vm.busy) {
        if (!vm.busy) vm.updateSource(source)
    }
    val authExpiry = LocalAuthExpiry.current
    LaunchedEffect(vm.authExpired) {
        if (vm.authExpired) {
            vm.consumeAuthExpiry()
            authExpiry.onAuthExpired(AppRoute.Fitness, onBack)
        }
    }
    var liveRun by rememberSaveable(accountKey) { mutableStateOf(false) }
    val directoryStates = rememberSaveableStateHolder()
    val moduleStates = key(vm.moduleVisit) { rememberSaveableStateHolder() }
    BackHandler { if (liveRun) liveRun = false else vm.back(onBack) }
    val target = vm.destination
    val directory = target == SportsDestination.Home
    // Capture the holder with the destination: outgoing pages retain their own visit state.
    val frame = SportsNavigationFrame(target, vm.navigationDepth + if (liveRun) 1 else 0, if (directory) 0 else vm.moduleVisit,
        if (directory) directoryStates else moduleStates, liveRun)
    val seeThrough = io.github.dzhz.ui.motion.drillSeeThrough()
    AnimatedContent(frame, modifier = Modifier.fillMaxSize(), transitionSpec = {
        if (initialState.liveRun || targetState.liveRun) {
            // Alpha transitions around a WebGL WebView can expose an unpainted surface.
            EnterTransition.None togetherWith ExitTransition.None
        } else {
            // 进下一层 / 退回：和 App 子页面同一套标准推入
            drillTransform(initialState.depth, targetState.depth, seeThrough)
        }
    }, contentKey = { it.key }, label = "sportsPage") { shown ->
        shown.savedStates.SaveableStateProvider(if (shown.liveRun) "live_run" else shown.destination.panelKey()) {
            if (shown.liveRun) {
                key(accountKey) {
                    SportsRunWebScreen(runningWebSession, runningAccountId) { ran -> liveRun = false; if (ran) vm.load(refresh = true) }
                }
            } else if (shown.destination == SportsDestination.Fitness) {
                FitnessScreen(fitnessSource, { vm.back(onBack) }, onScoreLoaded,
                    onItemClick = { year, item -> vm.open(SportsDestination.FitnessItem(year.yearNum, item)) })
            } else {
                SportsPageScaffold(vm, shown.destination, onBack, onOpenWeb, onStartRun = { liveRun = true })
            }
        }
    }
}

@Composable
internal fun SportsPageScaffold(vm: CampusSportsViewModel, target: SportsDestination, onBack: () -> Unit, onOpenWeb: (String) -> Unit = {},
    onStartRun: () -> Unit = {}) {
    // Lazy items may remain composed during navigation. Keep their data and destination paired.
    val state = vm.stateFor(target)
    val runTerm = (state.data as? SportsPage.Run)?.term ?: (target as? SportsDestination.Run)?.term.orEmpty()
    var runKind by rememberSaveable(runTerm) { mutableStateOf<SportsRunKind?>(null) }
    var runMonth by rememberSaveable(runTerm) { mutableStateOf("") }
    var standardSex by rememberSaveable(target.panelKey()) { mutableStateOf(FitnessStandardSex.MALE) }
    var standardYear by rememberSaveable(target.panelKey()) { mutableStateOf(FitnessStandardYear.JUNIOR) }
    var releaseCandidate by remember(vm) { mutableStateOf<PendingSportsWrite?>(null) }
    var schoolRecordsChecked by remember(vm, releaseCandidate) { mutableStateOf(false) }
    var releaseRiskAccepted by remember(vm, releaseCandidate) { mutableStateOf(false) }
    // 「解除本地限制」确认框从点它的那个按钮长出来、关掉时缩回去
    val scroll = rememberGlassTopAppBarScrollBehavior()
    val listState = if (target is SportsDestination.Run) {
        val lists = key(runTerm) { rememberLazyListState() to rememberLazyListState() }
        (if (target.records) lists.second else lists.first).also { ReportScrollPosition(it, scroll) }
    } else rememberReportedLazyListState(scroll)
    val runOptions = (target as? SportsDestination.Run)?.let { state.data as? SportsPage.Run ?: vm.runOptions() }
    val courseTerms = (target as? SportsDestination.Courses)?.let { (state.data as? SportsPage.Courses)?.value ?: vm.courseOptions() }
    // 学期收在右上角：乐跑与体育课程共用一套菜单
    val terms = runOptions?.terms ?: courseTerms?.terms.orEmpty()
    val selectedTerm = when (target) {
        is SportsDestination.Run -> target.term.ifBlank { runOptions?.term.orEmpty() }
        is SportsDestination.Courses -> target.term.ifBlank { courseTerms?.termId.orEmpty() }
        else -> ""
    }
    PageScaffold(
        title = target.title(), onBack = { vm.back(onBack) }, scrollBehavior = scroll,
        subtitle = com.xjtu.toolbox.cache.savedSubtitle(state.savedAt, updating = state.loading, normal = terms.firstOrNull { it.id == selectedTerm }?.name),
        actions = {
            if (target is SportsDestination.Run) GlassToolbarActionButton(onClick = { vm.open(SportsDestination.RunRules) }) {
                Icon(Icons.Outlined.Info, contentDescription = "学校乐跑规则")
            }
            if (terms.size > 1) {
                var termMenuOpen by remember { mutableStateOf(false) }
                GlassIconMenu(expanded = termMenuOpen, onExpandedChange = { termMenuOpen = it },
                    icon = { Icon(Icons.Outlined.DateRange, contentDescription = "切换学期") }) {
                    terms.forEach { term ->
                        option(term.name, selected = term.id == selectedTerm, enabled = !vm.busy) {
                            if (term.id == selectedTerm) return@option
                            when (target) {
                                is SportsDestination.Run -> vm.open(target.copy(term = term.id), replace = true)
                                is SportsDestination.Courses -> vm.open(target.copy(term = term.id), replace = true)
                                else -> Unit
                            }
                        }
                    }
                }
            }
        },
        bottomContent = if (target is SportsDestination.Run) {
            {
                DockedPageTabs(listOf("乐跑成绩", "乐跑记录"), if (target.records) 1 else 0, {
                    val records = it == 1
                    if (records != target.records) vm.open(target.copy(term = selectedTerm, records = records), replace = true)
                })
            }
        } else null,
    ) { page ->
        val top = page.top
        DropRefresh(
            refreshing = state.loading && !state.loadingMore && state.data != null && state.savedAt == null,
            onRefresh = { vm.load(refresh = true) },
            scrollBehavior = scroll, topPadding = top,
            modifier = Modifier.fillMaxSize(),
        ) {
            PageList(
                state = listState,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = top + 12.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (vm.writeUncertain) item("pending-write") {
                    NoticeBar(
                        if (vm.unknownWrite) "未能获取办理状态，学校可能仍在处理中，请以学校平台记录为准，勿重复提交。"
                        else "请先刷新学校记录并核实结果。记录相同或未变化，都不能证明学校已停止处理。",
                        title = "上次操作结果尚未确认", tone = NoticeTone.Warning,
                        trailing = vm.writeReleaseCandidate?.let { candidate -> { PillButton(if (vm.unknownWrite) "恢复日志" else "解除限制", { releaseCandidate = candidate }, small = true) } },
                    )
                }
                if (target == SportsDestination.Home) {
                    item("live-run") { SportsStartRunButton(onStartRun) { vm.busy } }
                    sportsServiceDirectory(sportsHomeGroups(vm), !vm.busy)
                }
                if (target == SportsDestination.Standards) {
                    sportsFitnessStandards(standardSex, standardYear, { standardSex = it }, { standardYear = it })
                }
                if (target is SportsDestination.Courses) sportsCourseFilters(courseTerms?.termId.orEmpty(), target, vm)
                if (state.loading && state.data == null) item("loading") {
                    SkeletonList(Modifier.semantics { contentDescription = "正在加载体育栏目" }, rows = 4, rowHeight = 96.dp)
                }
                state.error?.let { message ->
                    item { ErrorState(message, { vm.load(refresh = true) }) }
                }
                when (val page = state.data) {
                    is SportsPage.Notices -> if (target is SportsDestination.Notices) sportsFitnessNotices(page.value, target, vm)
                    is SportsPage.Document -> item { SportsDocument(page.value, onOpenWeb) }
                    is SportsPage.QrCode -> item { SportsQrCode(page.value) }
                    is SportsPage.Courses -> if (target is SportsDestination.Courses) sportsCourses(page.value, target, vm)
                    is SportsPage.Course -> sportsCourse(page.value, vm)
                    is SportsPage.Information -> item {
                        if (target == SportsDestination.RunRules || target is SportsDestination.RunRecord)
                            RunInformation(page.value, rules = target == SportsDestination.RunRules)
                        else SportsFields(page.value.fields, page.value.title)
                    }
                    is SportsPage.Run -> if (target is SportsDestination.Run)
                        sportsRun(page, target, vm, runKind, { runKind = it }, runMonth, { runMonth = it })
                    null -> Unit
                }
            }
        }
        SportsConfirmationDialog(vm)
        RoundDialog(show = releaseCandidate != null, title = "解除本机办理限制？",
            onDismissRequest = { releaseCandidate = null }) {
            Column(Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (vm.unknownWrite) "原办理标识无法恢复，请在学校平台核对课程与收藏记录，必要时联系学校。"
                    else "请先核对学校记录，必要时联系学校确认。")
                Text("这只解除本机限制，不代表学校已确认结果或停止处理。再次办理可能重复提交；本次解除不会自动重试。")
                ChoiceTile("已在学校平台核对相关记录，或联系学校核实", schoolRecordsChecked, multiple = true, onClick = { schoolRecordsChecked = !schoolRecordsChecked })
                ChoiceTile("已了解学校可能仍在处理，再次办理可能重复", releaseRiskAccepted, multiple = true, onClick = { releaseRiskAccepted = !releaseRiskAccepted })
                DialogButtons(
                    "解除本机限制",
                    {
                        val candidate = releaseCandidate
                        releaseCandidate = null
                        vm.confirmReviewedWrite(candidate, recoverUnknown = candidate?.kind == "unknown")
                    },
                    cancel = "继续核对",
                    onCancel = { releaseCandidate = null },
                    danger = true,
                    enabled = schoolRecordsChecked && releaseRiskAccepted && !vm.busy,
                )
            }
        }
    }
}

@Composable
internal fun SportsCard(content: @Composable ColumnScope.() -> Unit) {
    SolidCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
internal fun SportsChoice(title: String, summary: String = "", onClick: () -> Unit, enabled: Boolean = true, icon: ImageVector? = null) {
    SolidCard(Modifier.fillMaxWidth(), onClick = onClick.takeIf { enabled }) {
        ListRow(
            title, note = summary, chevron = enabled, titleLines = Int.MAX_VALUE, noteLines = Int.MAX_VALUE,
            leading = if (icon == null) null else ({ IconTile(icon, DzhzTheme.colors.accent, size = 40.dp) }),
        )
    }
}

@Composable
internal fun SportsFields(fields: List<SportsField>, title: String = "") {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title.isNotBlank()) SportsSectionTitle(title)
        SolidCard(Modifier.fillMaxWidth()) {
            Column {
                if (fields.isEmpty()) Text("学校暂未返回可展示的信息", Modifier.padding(16.dp), style = DzhzTheme.type.small)
                fields.forEach { FieldRow(it.label, it.value, Modifier.padding(horizontal = 16.dp, vertical = 10.dp), stacked = true) }
            }
        }
    }
}

@Composable
private fun SportsConfirmationDialog(vm: CampusSportsViewModel) {
    val selected = vm.confirmation ?: return
    val favorite = selected.action == SportsCourseAction.FAVORITE
    val title = if (favorite) { if (selected.detail.favorite) "取消收藏" else "收藏课程" } else selected.detail.buttonName
    var passCode by remember(selected) { mutableStateOf("") }
    RoundDialog(show = true, title = title, onDismissRequest = vm::dismissConfirmation) {
        Column(Modifier.fillMaxWidth().heightIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // 说明可能很长：只让正文滚动，按钮始终留在可视区
            Column(Modifier.weight(1f, fill = false).heightIn(max = 310.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(selected.detail.course.name)
                if (!favorite) {
                    Text(selected.detail.buttonDescription.ifBlank { "确认办理该课程？" }, style = DzhzTheme.type.small)
                    if (selected.detail.requiresPassCode) TextField(
                        value = passCode, onValueChange = { passCode = it }, label = "课程口令",
                        singleLine = true, enabled = !vm.busy, modifier = Modifier.fillMaxWidth(),
                    )
                }
                vm.confirmError?.let { Text(it, color = DzhzTheme.colors.danger, style = DzhzTheme.type.small) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PillButton("取消", vm::dismissConfirmation, enabled = !vm.busy, modifier = Modifier.weight(1f))
                PillButton(
                    if (vm.busy) "正在办理…" else "确认", { vm.submit(passCode) },
                    enabled = !vm.busy && !vm.writeUncertain,
                    modifier = Modifier.weight(1f), primary = true,
                )
            }
        }
    }
}

private fun SportsDestination.saveKey(): String = when (this) {
    is SportsDestination.RunRecord -> "record_${record.id}_${record.year}"
    else -> toString()
}

/** Keep the same page, toolbar backdrop and chip animation while changing a tab or term. */
private fun SportsDestination.panelKey(): String = when (this) {
    is SportsDestination.Run -> "run"
    is SportsDestination.Courses -> "courses"
    is SportsDestination.Notices -> "notices"
    else -> saveKey()
}

private fun SportsDestination.title(): String = when (this) {
    SportsDestination.Home -> "校园体育"
    SportsDestination.Fitness -> "体测成绩"
    SportsDestination.Standards -> "体测评分标准"
    is SportsDestination.Notices -> "体测公告"
    is SportsDestination.Notice -> "公告详情"
    SportsDestination.Graduation -> "毕业分数"
    SportsDestination.QrCode -> "体测二维码"
    is SportsDestination.FitnessItem -> "分项测试记录"
    is SportsDestination.Courses -> "体育课程"
    is SportsDestination.Course -> "课程详情"
    is SportsDestination.CourseScore -> "课程成绩"
    is SportsDestination.Run -> if (records) "乐跑记录" else "乐跑成绩"
    is SportsDestination.RunRecord -> "乐跑记录"
    SportsDestination.RunRules -> "乐跑规则与进度"
}
