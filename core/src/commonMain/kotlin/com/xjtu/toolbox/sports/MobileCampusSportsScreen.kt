package com.xjtu.toolbox.sports

import io.github.dzhz.ui.platform.BackHandler
import io.github.dzhz.ui.surface.AppCardColor
import io.github.dzhz.ui.feedback.DropRefresh
import io.github.dzhz.ui.page.DockedPageTabs
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.motion.SkeletonList
import io.github.dzhz.ui.fields.TextField
import androidx.compose.animation.AnimatedContent
import io.github.dzhz.ui.motion.drillTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.ui.draw.clip
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Alignment
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LocationOff
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.background
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.fitness.*
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.components.*
import io.github.dzhz.ui.glass.*
import kotlin.math.abs
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme
import io.github.dzhz.ui.feedback.overScrollVertical
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.overlay.morphSource
import io.github.dzhz.ui.overlay.rememberElementAnchor

/** 全黑 OLED 省电防误触遮罩：拦截所有触摸事件，仅在长按或右滑 >= 120.dp 时解锁。 */
@Composable
fun SportsDarkScreenCover(
    visible: Boolean,
    onUnlock: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!visible) return
    val currentOnUnlock by rememberUpdatedState(onUnlock)
    Box(
        modifier
            .fillMaxSize()
            .background(Color.Black)
            .semantics { contentDescription = "省电防误触暗屏已开启，长按或右滑解锁" }
            .testTag("sports-dark-screen-cover")
            .pointerInput(Unit) {
                val thresholdPx = 120.dp.toPx()
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val startX = down.position.x
                    val startY = down.position.y
                    val pointerId = down.id
                    var unlocked = false
                    var lifted = false
                    var dragged: androidx.compose.ui.input.pointer.PointerInputChange? = null
                    withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        while (true) {
                            val event = awaitPointerEvent()
                            event.changes.forEach { it.consume() }
                            val change = event.changes.firstOrNull { it.id == pointerId }
                            if (change == null || !change.pressed) {
                                lifted = true
                                break
                            }
                            val dx = change.position.x - startX
                            val dy = change.position.y - startY
                            if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                                dragged = change
                                break
                            }
                        }
                    }
                    val moved = dragged
                    if (moved == null && !lifted) {
                        unlocked = true
                        currentOnUnlock()
                    } else if (moved != null) {
                        val initialDx = moved.position.x - startX
                        val initialDy = moved.position.y - startY
                        if (initialDx >= thresholdPx && abs(initialDy) <= initialDx) {
                            unlocked = true
                            currentOnUnlock()
                        }
                        while (!unlocked) {
                            val event = awaitPointerEvent()
                            event.changes.forEach { it.consume() }
                            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                            if (!change.pressed) break
                            val dx = change.position.x - startX
                            val dy = change.position.y - startY
                            if (dx >= thresholdPx && abs(dy) <= dx) {
                                unlocked = true
                                currentOnUnlock()
                            }
                        }
                    }
                    if (unlocked) {
                        while (true) {
                            val event = awaitPointerEvent()
                            event.changes.forEach { it.consume() }
                            if (event.changes.none { it.pressed }) break
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "省电防误触暗屏已开启 · 长按或右滑解锁",
            color = Color.White.copy(alpha = 0.28f),
            style = MiuixTheme.textStyles.footnote1,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 32.dp),
        )
    }
}

/** 实时乐跑顶栏操作：重新开启暗屏、切换实验性后台原生定位桥接。 */
@Composable
fun SportsRunToolbarActions(
    bgLocationEnabled: Boolean,
    onEnableDarkScreen: () -> Unit,
    onToggleBgLocation: () -> Unit,
) {
    GlassToolbarTextButton(text = "暗屏", onClick = onEnableDarkScreen)
    GlassToolbarActionButton(onClick = onToggleBgLocation) {
        if (bgLocationEnabled) {
            Icon(
                Icons.Outlined.LocationOn,
                contentDescription = "关闭后台定位（实验）",
                tint = MiuixTheme.colorScheme.primary,
            )
        } else {
            Icon(
                Icons.Outlined.LocationOff,
                contentDescription = "开启后台定位（实验）",
            )
        }
    }
}

/** 开启实验性后台原生定位桥接前的风险确认框。 */
@Composable
fun SportsBgLocationConfirmDialog(
    show: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    OverlayDialog(
        show = show,
        title = "开启后台定位（实验）？",
        summary = "开启后，仅在已确认开始跑步且应用处于后台或息屏期间，将系统真实 WGS-84 定位桥接给学校乐跑页面；不会伪造轨迹，也不会申请后台定位权限。\n\n此功能为实验性方案，是否有效需学校客户端实测核验。返回前台后自动交回网页定位，停止跑步或离开页面时立即解除。",
        onDismissRequest = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton("取消", onDismiss, modifier = Modifier.fillMaxWidth())
            TextButton(
                "确认开启",
                onConfirm,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
        }
    }
}

/** 由账号和会话标识限定生命周期。入口含登录参数，仅保留在本次组合内。 */
@Composable
fun MobileSportsRunWebScreen(
    entry: () -> String,
    onClose: (Boolean) -> Unit,
    darkScreenActive: Boolean = false,
    onUnlockDarkScreen: (() -> Unit)? = null,
    browser: @Composable (String) -> Unit,
) {
    com.xjtu.toolbox.ui.components.PidaiHideOrb()
    val launch = remember { runCatching(entry) }
    Box(Modifier.fillMaxSize().testTag("sports-run-web")) {
        val url = launch.getOrNull()
        if (url != null) {
            browser(url)
            if (onUnlockDarkScreen != null) {
                SportsDarkScreenCover(visible = darkScreenActive, onUnlock = onUnlockDarkScreen)
            }
        } else Column(Modifier.fillMaxSize().statusBarsPadding()) {
            IconButton(onClick = { onClose(false) }, modifier = Modifier.padding(8.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
            }
            ErrorState(launch.exceptionOrNull()?.message.orEmpty(), { onClose(false) })
        }
    }
}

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
fun MobileCampusSportsScreen(
    source: CampusSportsSource,
    fitnessSource: FitnessSource,
    accountKey: String,
    onBack: () -> Unit,
    onScoreLoaded: (FitnessYear, FitnessScore) -> Unit,
    onOpenWeb: (String) -> Unit,
    loadTermStart: suspend (SportsTerm) -> kotlinx.datetime.LocalDate? = { null },
    writeStore: SportsWriteStore,
    enrollYear: () -> Int?,
    liveRunScreen: (@Composable ((Boolean) -> Unit) -> Unit)? = null,
) {
    val currentEnrollYear = rememberUpdatedState(enrollYear)
    val currentTermStart = rememberUpdatedState(loadTermStart)
    val vm: CampusSportsViewModel = viewModel(key = "campus_sports_$accountKey") {
        CampusSportsViewModel(source, writeStore, enrollYear = { currentEnrollYear.value() },
            savedPages = com.xjtu.toolbox.cache.savedPages(source),
            termStart = { currentTermStart.value(it) })
    }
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
                    liveRunScreen?.invoke { ran ->
                        liveRun = false
                        if (ran) vm.load(refresh = true)
                    }
                }
            } else if (shown.destination == SportsDestination.Fitness) {
                FitnessScreen(fitnessSource, { vm.back(onBack) }, onScoreLoaded,
                    onItemClick = { year, item -> vm.open(SportsDestination.FitnessItem(year.yearNum, item)) })
            } else {
                SportsPageScaffold(vm, shown.destination, onBack, onOpenWeb, onStartRun = {
                    if (liveRunScreen != null) liveRun = true
                    else com.xjtu.toolbox.platform.showBriefMessage("当前平台暂未接入实时乐跑")
                })
            }
        }
    }
}

@Composable
fun SportsPageScaffold(vm: CampusSportsViewModel, target: SportsDestination, onBack: () -> Unit, onOpenWeb: (String) -> Unit = {},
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
    val releaseAnchor = rememberElementAnchor()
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
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().overScrollVertical(),
                contentPadding = tabContentPadding(PaddingValues(start = 16.dp, end = 16.dp, top = top + 12.dp, bottom = 24.dp)),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (vm.writeUncertain) item("pending-write") {
                    SportsCard {
                        Text("上次操作结果尚未确认", fontWeight = FontWeight.SemiBold)
                        Text(
                            if (vm.unknownWrite) "未能获取办理状态，学校可能仍在处理中，请以学校平台记录为准，勿重复提交。"
                            else "请先刷新学校记录并核实结果。记录相同或未变化，都不能证明学校已停止处理。",
                            style = MiuixTheme.textStyles.body2,
                        )
                        if (vm.writeReleaseCandidate != null) TextButton(
                            if (vm.unknownWrite) "恢复损坏日志" else "手动解除本地限制",
                            { releaseCandidate = vm.writeReleaseCandidate },
                            modifier = Modifier.morphSource(releaseAnchor, cornerRadius = ButtonDefaults.CornerRadius),
                        )
                    }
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
        RoundDialog(show = releaseCandidate != null, title = "解除本机办理限制？", anchor = releaseAnchor,
            onDismissRequest = { releaseCandidate = null }) {
            Column(Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (vm.unknownWrite) "原办理标识无法恢复，请在学校平台核对课程与收藏记录，必要时联系学校。"
                    else "请先核对学校记录，必要时联系学校确认。")
                Text("这只解除本机限制，不代表学校已确认结果或停止处理。再次办理可能重复提交；本次解除不会自动重试。")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Checkbox(state = if (schoolRecordsChecked) ToggleableState.On else ToggleableState.Off,
                        onClick = { schoolRecordsChecked = !schoolRecordsChecked })
                    Text("我已在学校平台核对相关记录，或联系学校核实",
                        modifier = Modifier.weight(1f), style = MiuixTheme.textStyles.body2)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Checkbox(state = if (releaseRiskAccepted) ToggleableState.On else ToggleableState.Off,
                        onClick = { releaseRiskAccepted = !releaseRiskAccepted })
                    Text("我理解学校仍可能处理中，再次办理可能重复",
                        modifier = Modifier.weight(1f), style = MiuixTheme.textStyles.body2)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton("继续核对", { releaseCandidate = null }, modifier = Modifier.weight(1f))
                    TextButton("解除本机限制", {
                        val candidate = releaseCandidate
                        releaseCandidate = null
                        vm.confirmReviewedWrite(candidate, recoverUnknown = candidate?.kind == "unknown")
                    }, enabled = schoolRecordsChecked && releaseRiskAccepted && !vm.busy,
                        modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
internal fun SportsCard(content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)), cornerRadius = 24.dp,
        colors = CardDefaults.defaultColors(color = AppCardColor),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
fun SportsChoice(title: String, summary: String = "", onClick: () -> Unit, enabled: Boolean = true, icon: ImageVector? = null) {
    Card(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).clickable(enabled = enabled, onClick = onClick), cornerRadius = 24.dp,
        colors = CardDefaults.defaultColors(color = AppCardColor),
    ) {
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(MiuixTheme.colorScheme.primary.copy(alpha = .12f)),
                    contentAlignment = Alignment.Center) {
                    Icon(icon, null, Modifier.size(22.dp), tint = MiuixTheme.colorScheme.primary)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(title, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium)
                if (summary.isNotBlank()) Text(summary, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
            if (enabled) Icon(Icons.Outlined.ChevronRight, null, Modifier.size(20.dp), tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
    }
}

@Composable
internal fun SportsFields(fields: List<SportsField>, title: String = "") {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title.isNotBlank()) SportsSectionTitle(title)
        Card(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)), cornerRadius = 24.dp,
            colors = CardDefaults.defaultColors(color = AppCardColor)) {
            Column {
                if (fields.isEmpty()) Text("学校暂未返回可展示的信息", Modifier.padding(16.dp), style = MiuixTheme.textStyles.body2)
                fields.forEachIndexed { index, field ->
                    if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(field.label, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                        Text(field.value, style = MiuixTheme.textStyles.body2)
                    }
                }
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
                    Text(selected.detail.buttonDescription.ifBlank { "确认办理该课程？" }, style = MiuixTheme.textStyles.body2)
                    if (selected.detail.requiresPassCode) io.github.dzhz.ui.fields.TextField(
                        value = passCode, onValueChange = { passCode = it }, label = "课程口令",
                        singleLine = true, enabled = !vm.busy, modifier = Modifier.fillMaxWidth(),
                    )
                }
                vm.confirmError?.let { Text(it, color = MiuixTheme.colorScheme.error, style = MiuixTheme.textStyles.body2) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton("取消", vm::dismissConfirmation, enabled = !vm.busy, modifier = Modifier.weight(1f))
                TextButton(
                    if (vm.busy) "正在办理…" else "确认", { vm.submit(passCode) },
                    enabled = !vm.busy && !vm.writeUncertain,
                    modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary(),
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
