package com.xjtu.toolbox.degree

import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.controls.ButtonPhase
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.surface.ContinuousRoundedShape
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.ExpandRow
import androidx.compose.ui.semantics.Role
import io.github.dzhz.ui.surface.LayerColors
import io.github.dzhz.ui.motion.SegmentedBar
import io.github.dzhz.ui.media.RingPart
import io.github.dzhz.ui.media.RingChart
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.lists.LegendItem
import io.github.dzhz.ui.lists.Legend
import io.github.dzhz.ui.lists.ExpandBody
import io.github.dzhz.ui.lists.ExpandArrow
import io.github.dzhz.ui.controls.ChoiceTile
import io.github.dzhz.ui.controls.AppChipTabRow
import io.github.dzhz.ui.controls.AppSegmentedTabs
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.surface.AppInsetColor
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.lists.Dot
import io.github.dzhz.ui.page.ownsHorizontalDrag
import io.github.dzhz.ui.glass.PageScaffold

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.agent.AgentForward
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.score.l10n.ScoreStrings
import com.xjtu.toolbox.score.l10n.ScoreStringsTable
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.adaptive.AdaptiveCardGrid
import io.github.dzhz.ui.adaptive.fullLineItem
import io.github.dzhz.ui.overlay.AppDropdownMenu
import io.github.dzhz.ui.controls.AppOptionGroup
import io.github.dzhz.ui.overlay.MenuMorph
import io.github.dzhz.ui.feedback.DropRefresh
import io.github.dzhz.ui.fields.SearchField
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.motion.SkeletonList
import io.github.dzhz.ui.motion.enterOnce
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.github.dzhz.ui.overlay.RoundSheet

private fun credits(value: Double): String =
    if (value == kotlin.math.floor(value)) value.toLong().toString() else ((value * 10).toLong() / 10.0).toString()

private fun fraction(done: Double, total: Double): Float = if (total > 0) (done / total).toFloat().coerceIn(0f, 1f) else 0f

/** 这一组（含下级）在修、待出成绩的学分：进度条上画成浅色一段。 */
private val DegreeNode.pendingCredits: Double
    get() = flattened.flatMap { it.courses }.filter { it.status == DegreeCourseStatus.IN_PROGRESS }.sumOf { it.credit }

/** 和教务对不上的地方：各组学分差异 + 解析方案时的诊断。 */
private fun DegreeProgress.reconcileCount(): Int =
    nodes.flatMap { it.flattened }.count { it.differsFromOfficial } + warnings.size

/**
 * 学业进度。两种模式：
 * - 我的方案：方案树 + 按课程重算的学分，教务报告原值放进「对账」；
 * - 自选方案（临时预览或账号默认）：用个人成绩对照估算，没有教务报告。
 *
 * 版式：首屏总进度（已修 / 在修 / 还差三段）+ 各大类环形概览；下面每个模块一张卡，
 * 没达标的在前且默认展开，课程组是卡里的底色块，更深的层靠缩进和竖线挂在组下面。
 */
@Composable
fun DegreeScreen(
    source: DegreeSource,
    onBack: () -> Unit,
    /** 让小岱看。没接小岱的端传 null，入口不出现。 */
    onAskAgent: ((AgentForward) -> Unit)? = null,
) {
    val vm: DegreeViewModel = viewModel(key = degreeViewModelKey(source)) {
        DegreeViewModel(source, com.xjtu.toolbox.cache.savedPages(source))
    }
    LaunchedEffect(vm) { vm.onPageEntered() }
    // 切号后，旧方案的选择弹窗、课程抵扣目标和展开状态也要一起退出。
    key(vm) { DegreeContent(vm, onBack, onAskAgent) }
}

@Composable
private fun DegreeContent(vm: DegreeViewModel, onBack: () -> Unit, onAskAgent: ((AgentForward) -> Unit)?) {
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    val gridState = rememberLazyStaggeredGridState()
    val scope = rememberCoroutineScope()
    var chosen by remember { mutableStateOf(mapOf<String, Boolean>()) }
    val fold = Fold(chosen) { id, open -> chosen = chosen + (id to open) }
    var picking by remember { mutableStateOf<PickTarget?>(null) }
    val confirmedActions = ConfirmedActions(
        onChange = { course, nodeId -> picking = PickTarget(course.code, course.name, null, nodeId) },
        onUndo = vm::undoConfirm,
    )
    var choosingPlan by remember { mutableStateOf(false) }
    var showUnplaced by remember { mutableStateOf(false) }
    var reconciling by remember { mutableStateOf(false) }
    var byTerm by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val strings = ScoreStrings.current
    val commonStrings = CommonStrings.current
    val lang = AppLocale.current
    val progress = vm.progress
    com.xjtu.toolbox.ui.components.ReportToPidai(strings.degreeTitle, hint = strings.degreePidaiHint) {
        val p = vm.progress ?: return@ReportToPidai null
        val s = ScoreStrings.current
        com.xjtu.toolbox.ui.components.pidaiSnapshot {
            filter(s.degreePidaiFilterPlan, p.planName)
            if (vm.browsing && vm.gradesMissing) {
                note(s.degreePidaiGradesMissing)
                return@pidaiSnapshot
            }
            if (vm.browsing) filter(ScoreStrings.current.degreePidaiFilterMode, ScoreStrings.current.degreePidaiModeCustom)
            note(ScoreStrings.current.degreeScreenTotalCreditsTowardPlanRequired(credits(p.counted), credits(p.required)) +
                (if (p.inProgressCredits > 0) ScoreStrings.current.degreeScreenProgress(credits(p.inProgressCredits)) else ""))
            val unmet = p.nodes.filter { !it.satisfied }
            if (unmet.isNotEmpty()) {
                section(s.degreePidaiUnmetSection, unmet, max = 20) { s.degreePidaiUnmetLine(it.name, credits(it.counted), credits(it.required)) }
            } else {
                note(s.degreePidaiAllMet)
            }
            if (p.unplaced.isNotEmpty()) {
                section(s.degreePidaiUnplacedSection, p.unplaced, max = 20) {
                    s.degreePidaiUnplacedLine(it.name, credits(it.credit), it.score ?: s.degreePidaiNoScore)
                }
            }
        }
    }

    PageScaffold(
        title = strings.degreeTitle,
        subtitle = com.xjtu.toolbox.cache.savedSubtitle(vm.savedAt.takeIf { !vm.browsing }, updating = vm.isLoading),
        onBack = onBack,
        scrollBehavior = scrollBehavior,
        actions = {
            if (onAskAgent != null && progress != null) com.xjtu.toolbox.ui.components.AskAgentAction(
                summary = if (vm.browsing) strings.degreeAskAgentBrowse else strings.degreeAskAgentMine,
            ) {
                onAskAgent(if (vm.browsing) askAboutPlan(progress.planName, strings) else askProgress(strings))
            }
        },
    ) { page ->
        Box(Modifier.fillMaxSize()) {
            when {
                progress == null && vm.isLoading -> SkeletonList(Modifier.fillMaxSize().padding(top = page.top), rows = 7, rowHeight = 84.dp, slowMessage = strings.degreeLoadingSlow)
                progress == null -> {
                    val err = vm.error
                    val errMsg = when (err) {
                        is DegreePlanNotFoundException -> strings.degreePlanNotFound
                        is DegreeGradesMissingException -> strings.degreeGradesUnavailable
                        else -> FriendlyError.of(err ?: RuntimeException(commonStrings.empty), strings.actionLoadDegreePlan, lang)
                    }
                    ErrorState(
                        message = errMsg,
                        onRetry = vm::load,
                        title = vm.viewingPlan?.name,
                        modifier = Modifier.fillMaxSize().padding(top = page.top).verticalScroll(rememberScrollState()),
                        secondaryAction = {
                            // 已保存的方案失效时仍能切换，不能只留下原地重试。
                            PlanActions(vm, onChoose = { choosingPlan = true })
                        },
                    )
                }
                else -> DropRefresh(
                    refreshing = vm.isLoading,
                    // 先显示着上次的时不自己转圈，顶栏那行字说明在更新
                    showLoading = vm.savedAt == null,
                    onRefresh = vm::load,
                    scrollBehavior = scrollBehavior,
                    topPadding = page.top,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    // 没达标的模块排前面，达标的默认收成一行头部
                    val roots = progress.nodes.sortedBy { it.satisfied }
                    val terms = remember(progress) { progress.plannedTerms() }
                    val showTerms = byTerm && terms.isNotEmpty()
                    val manual = progress.nodes.flatMap { it.flattened }
                        .flatMap { n -> n.courses.filter { it.userConfirmed }.map { n to it } }
                        .takeIf { !vm.browsing }.orEmpty()
                    // 环形概览点一组：展开它，再滚过去（前面是首屏卡和可能有的手动抵扣卡）
                    fun jumpTo(node: DegreeNode) {
                        byTerm = false
                        fold.set(node.id, true)
                        scope.launch {
                            delay(16)
                            gridState.animateScrollToItem(roots.indexOf(node) + if (manual.isNotEmpty()) 2 else 1)
                        }
                    }
                    AdaptiveCardGrid(
                        modifier = Modifier.fillMaxSize(),
                        state = gridState,
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp + page.top, bottom = 24.dp),
                        spacing = 12.dp,
                    ) {
                        fullLineItem(key = "hero_${progress.planCode}") {
                            Column(Modifier.enterOnce(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                if (vm.browsing) BrowseHero(progress, vm, onChoose = { choosingPlan = true }, onJump = ::jumpTo)
                                else ProgressHero(progress, vm, onChoose = { choosingPlan = true }, onReconcile = { reconciling = true }, onJump = ::jumpTo)
                                if (terms.isNotEmpty()) {
                                    AppSegmentedTabs(
                                        tabs = listOf(strings.degreeByModule, strings.degreeByTerm),
                                        selectedTabIndex = if (showTerms) 1 else 0,
                                        onTabSelected = { byTerm = it == 1 },
                                        compact = true,
                                    )
                                    if (showTerms) Text(strings.degreeTermHint, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
                                }
                            }
                        }
                        if (manual.isNotEmpty()) {
                            fullLineItem(key = "manual_${progress.planCode}") {
                                Box(Modifier.enterOnce()) { ManualCard(manual, confirmedActions) }
                            }
                        }
                        if (showTerms) {
                            val firstOpen = terms.indexOfFirst { it.passed < it.rows.size }.coerceAtLeast(0)
                            items(terms.size, key = { "term_${progress.planCode}_${terms[it].plannedTerm}" }) { i ->
                                Box(Modifier.enterOnce()) {
                                    TermCard(terms[i], i == firstOpen, vm.gradesMissing, confirmedActions)
                                }
                            }
                        } else {
                            items(roots.size, key = { "${progress.planCode}_${roots[it].id}" }) { i ->
                                Box(Modifier.enterOnce()) { RootCard(roots[i], fold, confirmedActions) }
                            }
                        }
                        if (progress.unplaced.isNotEmpty()) {
                            fullLineItem(key = "unplaced_${progress.planCode}") {
                                Unplaced(
                                    progress.unplaced,
                                    open = showUnplaced,
                                    otherPlan = vm.browsing,
                                    onToggle = { showUnplaced = !showUnplaced },
                                    onPick = { picking = PickTarget(it.code, it.name, it, null) },
                                    onAskAgent = onAskAgent?.let { ask -> { ask(if (vm.browsing) askAboutPlan(progress.planName, strings) else askUnplaced(strings)) } },
                                )
                            }
                        }
                    }
                }
            }
        }
        // Overlay 系弹窗要挂在 Scaffold 里面才有宿主，放在外面弹不出来
        if (choosingPlan) PlanPicker(vm, onDismiss = { choosingPlan = false })
        if (reconciling && progress != null) ReconcileSheet(progress, onDismiss = { reconciling = false })

        val target = picking
        if (target != null && progress != null) {
            GroupPicker(
                target = target,
                roots = progress.nodes,
                onPick = { nodeId ->
                    if (target.loose != null) vm.confirm(target.loose, nodeId) else vm.reassign(target.code, nodeId)
                    picking = null
                },
                onDismiss = { picking = null },
            )
        }
    }
}

private fun askProgress(strings: ScoreStringsTable) = AgentForward(
    text = strings.degreeAskProgressText,
    snapshot = strings.degreeAskProgressSnapshot,
    label = strings.degreeTitle,
)

private fun askUnplaced(strings: ScoreStringsTable) = AgentForward(
    text = strings.degreeAskUnplacedText,
    snapshot = strings.degreeAskUnplacedSnapshot,
    label = strings.degreeTitle,
)

private fun askAboutPlan(name: String, strings: ScoreStringsTable) = AgentForward(
    text = strings.degreeAskPlanText(name),
    snapshot = strings.degreeAskPlanSnapshot(name),
    label = strings.degreeAskPlanLabel(name),
)

@Composable
private fun PlanChooser(name: String, onClick: () -> Unit) {
    val cs = DzhzTheme.colors
    val strings = ScoreStrings.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(name, style = DzhzTheme.type.note, color = cs.muted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Icon(Icons.Default.SwapHoriz, null, tint = cs.accent, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(2.dp))
        Text(strings.degreeChangePlan, style = DzhzTheme.type.note, fontWeight = FontWeight.Medium, color = cs.accent)
    }
}

/** 标题只算已修学分，图例的灰色段还扣除了在修学分。 */
internal class DegreeCreditSummary(p: DegreeProgress, browsing: Boolean, strings: com.xjtu.toolbox.score.l10n.ScoreStringsTable = ScoreStrings.current) {
    private val current = (p.required - p.counted).coerceAtLeast(0.0)
    // 图例保留实际在修学分，只有进度条的色段受剩余长度限制。
    val pending = p.inProgressCredits.coerceAtLeast(0.0)
    private val afterPending = (current - pending).coerceAtLeast(0.0)

    val headline = when {
        current > 0 -> if (browsing) strings.degreeBrowseRemaining(credits(current)) else strings.degreeHeadlineRemaining(credits(current))
        browsing -> strings.degreeBrowseCompleted
        else -> {
            val unmet = p.nodes.count { !it.satisfied }
            if (unmet > 0) strings.degreeHeadlineUnmetGroups(unmet) else strings.degreeHeadlineCompleted
        }
    }
    val remainingLegend = when {
        current <= 0 -> null
        pending > 0 -> strings.degreeRemainingAfterPending(credits(afterPending))
        else -> strings.degreeLegendToTake
    }
}

/** 首屏共用部分：方案名、总学分、三段条与图例、各大类环形概览。 */
@Composable
private fun HeroCore(p: DegreeProgress, browsing: Boolean, onChoose: () -> Unit, onJump: (DegreeNode) -> Unit) {
    val cs = DzhzTheme.colors
    val strings = ScoreStrings.current
    val summary = DegreeCreditSummary(p, browsing, strings)
    PlanChooser(p.planName, onChoose)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.Bottom) {
        Row(verticalAlignment = Alignment.Bottom) {
            io.github.dzhz.ui.motion.RollingNumberText(
                value = p.counted,
                format = { credits(it.toDouble()) },
                style = DzhzTheme.type.large,
                fontWeight = FontWeight.Bold,
                color = cs.ink,
            )
            Text(strings.degreeCreditsOfTotal(credits(p.required)), style = DzhzTheme.type.small, color = cs.muted, modifier = Modifier.padding(bottom = 4.dp))
        }
        Text(summary.headline, style = DzhzTheme.type.small, fontWeight = FontWeight.Medium, color = cs.ink, modifier = Modifier.padding(bottom = 4.dp))
    }
    SegmentBar(p.counted, summary.pending, p.required, height = 10.dp)
    Legend(
        listOfNotNull(
            LegendItem(strings.degreeLegendEarned(credits(p.counted)), cs.accent),
            LegendItem(strings.degreeLegendInProgress(credits(summary.pending)), cs.accent.copy(alpha = 0.35f)).takeIf { summary.pending > 0 },
            summary.remainingLegend?.let { LegendItem(it, cs.ink.copy(alpha = 0.12f)) },
        ),
    )
    val rings = p.nodes.filter { it.required > 0 }
    if (rings.size > 1) {
        Row(
            Modifier.fillMaxWidth().ownsHorizontalDrag().horizontalScroll(rememberScrollState()).padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            rings.forEach { RingTile(it) { onJump(it) } }
        }
    }
}

@Composable
private fun ProgressHero(p: DegreeProgress, vm: DegreeViewModel, onChoose: () -> Unit, onReconcile: () -> Unit, onJump: (DegreeNode) -> Unit) {
    val cs = DzhzTheme.colors
    val strings = ScoreStrings.current
    SolidCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            HeroCore(p, browsing = false, onChoose = onChoose, onJump = onJump)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    p.officialTaken?.let {
                        val c = credits(it)
                        p.calculatedAt?.let { at -> strings.degreeOfficialTakenWithDate(c, at.take(10)) }
                            ?: strings.degreeOfficialTaken(c)
                    } ?: strings.degreeNoOfficialReport,
                    style = DzhzTheme.type.note,
                    color = cs.muted,
                    modifier = Modifier.weight(1f),
                )
                val diffs = p.reconcileCount()
                if (diffs > 0) TextLink(strings.degreeReconcileLink(diffs), onReconcile)
                Spacer(Modifier.width(8.dp))
                PillButton(strings.degreeRecalculate, vm::recalculate, small = true, phase = if (vm.recalculating) ButtonPhase.Busy else ButtonPhase.Idle)
            }
            PlanActions(vm)
        }
    }
}

@Composable
private fun BrowseHero(p: DegreeProgress, vm: DegreeViewModel, onChoose: () -> Unit, onJump: (DegreeNode) -> Unit) {
    val cs = DzhzTheme.colors
    val strings = ScoreStrings.current
    SolidCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (vm.gradesMissing) {
                PlanChooser(p.planName, onChoose)
                NoticeBar(strings.degreeBrowseGradesMissing, tone = NoticeTone.Danger)
            } else {
                HeroCore(p, browsing = true, onChoose = onChoose, onJump = onJump)
            }
            val status = if (vm.isDefaultPlan) strings.degreeStatusDefault else strings.degreeStatusPreview
            val detail = if (vm.gradesMissing) strings.degreeDetailNoGrades else strings.degreeDetailEstimated
            Text(
                "$status · $detail",
                style = DzhzTheme.type.note,
                color = cs.muted,
            )
            PlanActions(vm)
        }
    }
}

/** 预览、切回和存成默认是三件事，各有各的入口；窄屏或大字号时换行。 */
@Composable
private fun PlanActions(vm: DegreeViewModel, onChoose: (() -> Unit)? = null) {
    val strings = ScoreStrings.current
    val lang = AppLocale.current
    val saved = vm.defaultPlan
    if (onChoose != null || vm.browsing || saved != null) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (onChoose != null) PillButton(strings.degreeChangePlan, onChoose, small = true)
            if (vm.canSaveDefault) PillButton(strings.degreeSetDefault, vm::saveAsDefault, small = true)
            if (vm.browsing) PillButton(if (saved == null) strings.degreeBackToOfficial else strings.degreePreviewOfficial, vm::backToMine, small = true)
            if (saved != null) {
                if (!vm.isDefaultPlan) PillButton(strings.degreeViewDefault, vm::openDefault, small = true)
                if (vm.isDefaultPlan || !vm.browsing) PillButton(strings.degreeRestoreOfficial, vm::clearDefault, small = true)
            }
        }
    }
    vm.noticeText?.let { NoticeBar(it.resolve(lang), tone = NoticeTone.Danger) }
}

/** 大类概览：环形进度 + 名字，点一下滚到那一组。 */
@Composable
private fun RingTile(node: DegreeNode, onClick: () -> Unit) {
    Column(
        Modifier.width(72.dp).clip(ContinuousRoundedShape(Corners.Block)).clickable(onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ProgressRing(node, size = 48.dp, stroke = 5.dp)
        Spacer(Modifier.height(4.dp))
        Text(
            node.name,
            style = DzhzTheme.type.note,
            color = DzhzTheme.colors.muted,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 环形进度：已修实色、在修浅色；达标打勾，否则写百分比。 */
@Composable
private fun ProgressRing(node: DegreeNode, size: Dp, stroke: Dp) {
    val cs = DzhzTheme.colors
    val strings = ScoreStrings.current
    val counted = node.counted.coerceIn(0.0, node.required.coerceAtLeast(0.0))
    val pending = node.pendingCredits.coerceIn(0.0, (node.required - counted).coerceAtLeast(0.0))
    val percent = "${(fraction(node.counted, node.required) * 100).toInt()}%"
    RingChart(
        listOf(RingPart(counted.toFloat(), cs.accent), RingPart(pending.toFloat(), cs.accent.copy(alpha = 0.35f))),
        description = if (node.satisfied) strings.degreeRingDone else strings.degreeRingProgress,
        total = node.required.toFloat(),
        size = size,
        stroke = stroke,
    ) {
        if (node.satisfied) {
            Icon(Icons.Default.Check, null, tint = cs.accent, modifier = Modifier.size(size * 0.38f))
        } else {
            Text(percent, style = DzhzTheme.type.note, fontWeight = FontWeight.Bold, color = cs.ink)
        }
    }
}

/** 已修一段实色、在修一段浅色、其余是底色。 */
@Composable
private fun SegmentBar(done: Double, pending: Double, total: Double, height: Dp = 5.dp) {
    val cs = DzhzTheme.colors
    val did = done.coerceIn(0.0, total.coerceAtLeast(0.0))
    val doing = pending.coerceIn(0.0, (total - did).coerceAtLeast(0.0))
    // 剩下的也当一段传，否则按各段之和算，永远是满的
    val left = if (total > 0) total - did - doing else 1.0
    SegmentedBar(
        listOf(did.toFloat() to cs.accent, doing.toFloat() to cs.accent.copy(alpha = 0.35f), left.toFloat() to cs.ink.copy(alpha = 0.12f)),
        height = height,
        trackColor = Color.Transparent,
    )
}

@Composable
private fun Unplaced(courses: List<DegreeLooseCourse>, open: Boolean, otherPlan: Boolean, onToggle: () -> Unit, onPick: (DegreeLooseCourse) -> Unit, onAskAgent: (() -> Unit)?) {
    val cs = DzhzTheme.colors
    val strings = ScoreStrings.current
    SolidCard(Modifier.fillMaxWidth()) {
        ExpandRow(
            open, onToggle,
            header = {
                Text(
                    if (otherPlan) strings.degreeUnplacedOtherPlan(courses.size) else strings.degreeUnplacedMine(courses.size),
                    style = DzhzTheme.type.body,
                    fontWeight = FontWeight.Medium,
                    color = cs.ink,
                    modifier = Modifier.weight(1f),
                )
                if (open && onAskAgent != null) TextLink(strings.degreeAskAgentShort, onAskAgent)
            },
        ) {
            courses.forEach { c ->
                ListRow(
                    c.name,
                    titleLines = Int.MAX_VALUE,
                    // 没通过的不能抵，点不动，样子不变
                    onClick = if (c.passed && !otherPlan) ({ onPick(c) }) else null,
                    trailing = {
                        Text(
                            when {
                                c.inProgress -> strings.degreeInProgressTag
                                else -> strings.degreeCreditsValue(credits(c.credit)) +
                                    (c.score?.let { " · $it" } ?: "") +
                                    if (c.passed) "" else " · ${strings.degreeNotPassed}"
                            },
                            style = DzhzTheme.type.note,
                            color = when {
                                c.inProgress -> cs.accent
                                c.passed -> cs.muted
                                else -> cs.danger
                            },
                        )
                    },
                )
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

/** 手动抵扣的课由谁改：改抵到别的组 / 撤销。 */
private class ConfirmedActions(val onChange: (DegreeCourse, String) -> Unit, val onUndo: (String) -> Unit)

/** 选组弹窗的对象：没归位的课（[loose]）首次抵扣，或已抵扣的课改组（[current] 是现在那组）。 */
private data class PickTarget(val code: String, val name: String, val loose: DegreeLooseCourse?, val current: String?)

/** 折叠状态：用户点过的组记下明确的开合，达标与否变了也不翻转；没点过的按默认，没达标的模块展开、其余收起。 */
private class Fold(private val chosen: Map<String, Boolean>, val set: (String, Boolean) -> Unit) {
    fun isOpen(node: DegreeNode, byDefault: Boolean = false) = chosen[node.id] ?: byDefault
}

private val DegreeNode.hasBody: Boolean get() = children.isNotEmpty() || courses.isNotEmpty() || requirementText != null

@Composable
private fun TermCard(term: DegreeTerm, initiallyOpen: Boolean, gradesMissing: Boolean, actions: ConfirmedActions) {
    val cs = DzhzTheme.colors
    val strings = ScoreStrings.current
    var open by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(initiallyOpen) }
    SolidCard(Modifier.fillMaxWidth()) {
        ExpandRow(
            open, { open = !open }, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            header = {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        term.plannedTerm?.let { strings.degreePlannedTerm(it) } ?: strings.degreeUnscheduled,
                        style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold, color = cs.ink,
                    )
                    Text(strings.scoreTermSummary(term.rows.size, credits(term.credits)), style = DzhzTheme.type.note, color = cs.muted)
                }
                if (!gradesMissing) {
                    Text(strings.degreePassedCount(term.passed), style = DzhzTheme.type.note, color = cs.accent)
                }
            },
        ) {
            Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                term.rows.forEach { row ->
                    val course = row.course
                    val status = when (course.status) {
                        DegreeCourseStatus.PASSED -> strings.degreePassed
                        DegreeCourseStatus.FAILED -> strings.degreeNotPassed
                        DegreeCourseStatus.NOT_TAKEN -> if (gradesMissing) strings.degreeUnknownStatus else strings.degreeNotTaken
                        DegreeCourseStatus.IN_PROGRESS -> null // 在修标签和说明由 CourseRowContent 统一处理
                        DegreeCourseStatus.OTHER -> course.statusText.ifBlank { strings.degreeUnknownStatus }
                    }
                    CourseRow(course, row.nodeId, actions, status)
                }
            }
        }
    }
}

/** 模块一张卡：头部环形进度 + 已修/要求，点头部整张折叠；课程组是卡里一块块底色。 */
@Composable
private fun RootCard(node: DegreeNode, fold: Fold, actions: ConfirmedActions) {
    val cs = DzhzTheme.colors
    val strings = ScoreStrings.current
    val open = node.hasBody && fold.isOpen(node, byDefault = !node.satisfied)
    SolidCard(Modifier.fillMaxWidth()) {
        ExpandRow(
            open, { fold.set(node.id, !open) }, enabled = node.hasBody, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            header = {
                ProgressRing(node, size = 42.dp, stroke = 4.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(node.name, style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold, color = cs.ink)
                    Text(
                        (when {
                            node.earned > node.counted -> ScoreStrings.current.degreeScreenEarnedGroupCreditsAfterCap(credits(node.earned), credits(node.counted))
                            node.required > 0 -> ScoreStrings.current.degreeNodeEarnedRequired(credits(node.counted), credits(node.required))
                            else -> ScoreStrings.current.degreeNodeEarnedOnly(credits(node.earned))
                        }) +
                            node.pendingCredits.takeIf { it > 0 }?.let { ScoreStrings.current.degreeNodeInProgress(credits(it)) }.orEmpty(),
                        style = DzhzTheme.type.note,
                        color = cs.muted,
                    )
                }
                when {
                    node.satisfied -> Text(strings.degreeRingDone, style = DzhzTheme.type.note, fontWeight = FontWeight.Medium, color = cs.accent)
                    node.required > 0 -> Text(strings.degreeNodeShortBy(credits(node.required - node.counted)), style = DzhzTheme.type.small, fontWeight = FontWeight.Bold, color = cs.ink)
                }
            },
        ) {
            Column(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (node.courses.isNotEmpty() || node.requirementText != null) Tile { NodeBody(node, actions) }
                node.children.sortedBy { it.satisfied }.forEach { GroupTile(it, fold, actions) }
            }
        }
    }
}

/**
 * 卡片里的一块内嵌底色：一个课程组和它下面的一切都在这一块里。
 * 用半透明墨色叠在卡片上而不是 AppInsetColor：后者深色模式下和卡片几乎同色，块就看不出来了。
 */
@Composable
private fun Tile(content: @Composable () -> Unit) {
    SolidCard(Modifier.fillMaxWidth(), color = AppInsetColor, corner = Corners.Block, padding = PaddingValues(vertical = 4.dp)) { content() }
}

@Composable
private fun GroupTile(node: DegreeNode, fold: Fold, actions: ConfirmedActions) {
    val open = node.hasBody && fold.isOpen(node)
    Tile {
        GroupHeader(node, open, nested = false) { fold.set(node.id, !open) }
        ExpandBody(open) { GroupBody(node, fold, actions) }
    }
}

/** 课程组头部：名字 + 已修/要求；第二层带细进度条，再往下的层用状态圆点、字小一号。 */
@Composable
private fun GroupHeader(node: DegreeNode, open: Boolean, nested: Boolean, onToggle: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable(enabled = node.hasBody, onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = if (nested) 7.dp else 9.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (nested) {
                if (node.satisfied) Dot(DzhzTheme.colors.accent, size = 10.dp) else Dot(DzhzTheme.colors.ink.copy(alpha = 0.25f), size = 10.dp, hollow = true)
                Spacer(Modifier.width(8.dp))
            }
            Text(
                node.name,
                style = DzhzTheme.type.small,
                fontWeight = FontWeight.Medium,
                color = DzhzTheme.colors.ink,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Amount(node)
            if (node.hasBody) ExpandArrow(open, Modifier.padding(start = 4.dp))
        }
    }
}

/** 展开的内容缩进一级，靠缩进看出课属于哪个组。 */
@Composable
private fun GroupBody(node: DegreeNode, fold: Fold, actions: ConfirmedActions) {
    Column(Modifier.fillMaxWidth().padding(start = 18.dp, bottom = 6.dp)) {
        NodeBody(node, actions)
        node.children.sortedBy { it.satisfied }.forEach { child ->
            val open = child.hasBody && fold.isOpen(child)
            GroupHeader(child, open, nested = true) { fold.set(child.id, !open) }
            ExpandBody(open) { GroupBody(child, fold, actions) }
        }
    }
}

@Composable
private fun NodeBody(node: DegreeNode, actions: ConfirmedActions) {
    node.requirementText?.let {
        Text(
            it,
            style = DzhzTheme.type.note,
            color = DzhzTheme.colors.muted,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
        )
    }
    // 没修完的组：还没修、在修、挂科的课排在已通过的前面
    val courses = if (node.satisfied) node.courses else node.courses.sortedBy { it.status == DegreeCourseStatus.PASSED }
    courses.forEach { CourseRow(it, node.id, actions) }
}

/** 手动抵扣的课集中列在这里，点一门就能改组或撤销。 */
@Composable
private fun ManualCard(items: List<Pair<DegreeNode, DegreeCourse>>, actions: ConfirmedActions) {
    val cs = DzhzTheme.colors
    val strings = ScoreStrings.current
    SolidCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
            Text(
                strings.degreeManualCardTitle(items.size),
                style = DzhzTheme.type.body,
                fontWeight = FontWeight.Medium,
                color = cs.ink,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
            )
            items.forEach { (node, course) ->
                ConfirmedMenuHost(course, node.id, actions) { open ->
                    ListRow(
                        course.name,
                        note = strings.degreeManualAssignedTo(node.name),
                        titleLines = Int.MAX_VALUE,
                        noteLines = Int.MAX_VALUE,
                        onClick = open,
                        trailing = {
                            Text(strings.degreeCreditsValue(credits(course.credit)), style = DzhzTheme.type.note, color = cs.muted)
                            Icon(Icons.Default.MoreVert, contentDescription = strings.degreeManualMoreDesc, tint = cs.muted, modifier = Modifier.size(18.dp))
                        },
                    )
                }
            }
        }
    }
}

/** 已抵扣课程的那一行 + 它的弹出菜单（改抵到其他组 / 撤销抵扣）。 */
@Composable
private fun ConfirmedMenuHost(course: DegreeCourse, nodeId: String, actions: ConfirmedActions, row: @Composable (open: () -> Unit) -> Unit) {
    val strings = ScoreStrings.current
    var open by remember { mutableStateOf(false) }
    Box {
        row { open = true }
        AppDropdownMenu(expanded = open, onDismissRequest = { open = false }, morph = MenuMorph.FromRow) {
            option(strings.degreeManualChangeGroup, icon = Icons.Default.SwapHoriz) { actions.onChange(course, nodeId) }
            option(strings.degreeManualUndo, icon = Icons.Default.Close, danger = true) { actions.onUndo(course.code) }
        }
    }
}

/** 选抵到哪一组：按顶层大类分组列出末级课组，当前那组打勾。 */
@Composable
private fun GroupPicker(target: PickTarget, roots: List<DegreeNode>, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val cs = DzhzTheme.colors
    val strings = ScoreStrings.current
    // 抽屉默认白底，里面的课组卡也是白的；垫 surface 灰底才分得出
    RoundSheet(show = true, title = strings.degreeGroupPickerTitle(target.name), onDismissRequest = onDismiss) {
        Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(strings.degreeGroupPickerHint, style = DzhzTheme.type.note, color = cs.muted)
            roots.forEach { root ->
                val leaves = root.flattened.filter { it.children.isEmpty() }
                if (leaves.isEmpty()) return@forEach
                Text(root.name, style = DzhzTheme.type.note, fontWeight = FontWeight.Medium, color = cs.muted, modifier = Modifier.padding(start = 4.dp, top = 4.dp))
                leaves.forEach { node ->
                    val current = node.id == target.current
                    val amount = if (node.required > 0) "${credits(node.counted)}/${credits(node.required)}" else strings.degreeNodeEarnedOnly(credits(node.earned))
                    ChoiceTile(node.name, current, multiple = false, note = amount, onClick = { if (!current) onPick(node.id) })
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** 与教务对账：总学分、各组学分不一致的地方和解析方案时的诊断，集中放这里，不在正文里逐组标红。 */
@Composable
private fun ReconcileSheet(p: DegreeProgress, onDismiss: () -> Unit) {
    val cs = DzhzTheme.colors
    val strings = ScoreStrings.current
    val diffs = p.nodes.flatMap { it.flattened }.filter { it.differsFromOfficial }
    RoundSheet(show = true, title = strings.degreeReconcileTitle, onDismissRequest = onDismiss) {
        Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                p.officialTaken?.let { strings.degreeReconcileTotalSummary(credits(it), credits(p.counted)) }
                    ?: strings.degreeReconcileIntro,
                style = DzhzTheme.type.note,
                color = cs.muted,
            )
            if (diffs.isNotEmpty()) {
                AppOptionGroup {
                    diffs.forEach { node ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(node.name, style = DzhzTheme.type.small, color = cs.ink, modifier = Modifier.weight(1f))
                            Text(
                                strings.degreeReconcileItemCompare(credits(node.officialTaken ?: 0.0), credits(node.counted)),
                                style = DzhzTheme.type.note,
                                color = cs.muted,
                            )
                        }
                    }
                }
            }
            if (p.warnings.isNotEmpty()) {
                Text(strings.degreeReconcileWarningsTitle, style = DzhzTheme.type.note, fontWeight = FontWeight.Medium, color = cs.muted, modifier = Modifier.padding(start = 4.dp, top = 4.dp))
                Text(p.warnings.joinToString("\n"), style = DzhzTheme.type.note, color = cs.muted, modifier = Modifier.padding(start = 4.dp))
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** 课程组的学分：「已修/要求」，没达标再跟一个「差 X」；要求是 0 的（选修模块）只说修了多少。 */
@Composable
private fun Amount(node: DegreeNode) {
    val cs = DzhzTheme.colors
    val strings = ScoreStrings.current
    val style = DzhzTheme.type.note
    if (node.required <= 0) {
        Text(strings.degreeNodeEarnedOnly(credits(node.earned)), style = style, color = cs.muted)
        return
    }
    if (node.satisfied) Text(strings.degreeRingDone, style = style, color = cs.muted)
    else Text(strings.degreeNodeShortBy(credits(node.required - node.counted)), style = style, fontWeight = FontWeight.SemiBold, color = cs.ink)
}

@Composable
private fun CourseRow(c: DegreeCourse, nodeId: String, actions: ConfirmedActions, status: String? = null) {
    if (c.userConfirmed) {
        ConfirmedMenuHost(c, nodeId, actions) { open -> CourseRowContent(c, Modifier.clickable(onClick = open), status) }
    } else {
        CourseRowContent(c, Modifier, status)
    }
}

@Composable
private fun CourseRowContent(c: DegreeCourse, modifier: Modifier, status: String?) {
    val cs = DzhzTheme.colors
    val strings = ScoreStrings.current
    val passed = c.status == DegreeCourseStatus.PASSED
    val note = status ?: when {
        // 手动确认或按名称匹配会占用课程名旁的标签位，改在下一行显示在修状态。
        c.status == DegreeCourseStatus.IN_PROGRESS && (c.userConfirmed || c.matchedByName) -> strings.degreeInProgressTag
        passed || c.userConfirmed || c.matchedByName -> null
        c.status == DegreeCourseStatus.NOT_TAKEN -> c.plannedTerm?.let { strings.degreePlannedTerm(it) }
        c.status == DegreeCourseStatus.IN_PROGRESS -> null
        else -> c.statusText.ifEmpty { null }
    }
    Row(
        Modifier.fillMaxWidth().then(modifier).padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CourseMark(c.status)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(c.name, style = DzhzTheme.type.small, color = if (passed) cs.ink else cs.muted, modifier = Modifier.weight(1f, fill = false))
                when {
                    c.userConfirmed -> Tag(strings.degreeTagManual)
                    c.matchedByName -> Tag(strings.degreeTagByName)
                    c.status == DegreeCourseStatus.IN_PROGRESS -> Tag(strings.degreeInProgressTag, color = cs.accent)
                }
            }
            note?.let {
                Text(it, style = DzhzTheme.type.note, color = if (c.status == DegreeCourseStatus.FAILED) cs.danger else cs.muted)
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            buildString {
                if (c.score != null) append(c.score).append(" · ")
                append(strings.degreeCreditsValue(credits(c.credit)))
            },
            style = DzhzTheme.type.note,
            color = cs.muted,
        )
    }
}

/** 课程前面的小记号：通过实心勾、在修主题色圆点、挂科红点、没修空心圈。 */
@Composable
private fun CourseMark(status: DegreeCourseStatus) {
    val cs = DzhzTheme.colors
    when (status) {
        DegreeCourseStatus.PASSED -> Dot(cs.accent)
        // 和图例、进度条里「在修」同一个浅色
        DegreeCourseStatus.IN_PROGRESS -> Dot(cs.accent.copy(alpha = 0.35f))
        DegreeCourseStatus.FAILED -> Dot(cs.danger)
        else -> Dot(cs.ink.copy(alpha = 0.3f), hollow = true)
    }
}

/** 换方案：默认看自己这一级，年级能切，名字能搜。 */
@Composable
private fun PlanPicker(vm: DegreeViewModel, onDismiss: () -> Unit) {
    val cs = DzhzTheme.colors
    val strings = ScoreStrings.current
    val lang = AppLocale.current
    var query by remember { mutableStateOf("") }
    var grade by remember { mutableStateOf(vm.defaultGrade) }
    LaunchedEffect(query, grade) {
        delay(300)
        vm.searchPlans(query, grade)
    }
    RoundSheet(halfFirst = false, show = true, title = strings.degreePlanPickerTitle, onDismissRequest = onDismiss) {
        Column(Modifier.heightIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                if (vm.canPersist) strings.degreePlanPickerHintPersist else strings.degreePlanPickerHintTemp,
                style = DzhzTheme.type.note, color = cs.muted,
            )
            SearchField(query = query, onQueryChange = { query = it }, label = strings.degreePlanSearchLabel, modifier = Modifier.fillMaxWidth())
            AppChipTabRow(vm.gradeChoices, grade, { grade = it }, { strings.degreeGradeChip(it) }, containerColor = LayerColors.sheet, bleed = 16.dp)
            Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (vm.browsing) {
                    ChoiceTile(strings.degreeOfficialPlan, selected = false, multiple = false, note = if (vm.defaultPlan != null) strings.degreeOfficialPlanKeepDefaultNote else "", onClick = {
                        vm.backToMine()
                        onDismiss()
                    })
                }
                when {
                    vm.planLoading && vm.planResults.isEmpty() -> io.github.dzhz.ui.feedback.LoadingState(message = null, compact = true)
                    vm.planErrorText != null -> io.github.dzhz.ui.feedback.ErrorState(vm.planErrorText?.resolve(lang).orEmpty(), onRetry = { vm.searchPlans(query, grade) }, compact = true)
                    vm.planResults.isEmpty() -> io.github.dzhz.ui.feedback.EmptyState(strings.degreePlanSearchEmpty, compact = true)
                    else -> vm.planResults.forEach { plan ->
                        val note = listOf(if (plan.code == vm.defaultPlan?.code) strings.degreePlanDefaultBadge else "", plan.college).filter { it.isNotBlank() }.joinToString(" · ")
                        ChoiceTile(plan.name, selected = plan.code == vm.viewingPlan?.code, multiple = false, note = note, onClick = {
                            vm.browse(plan)
                            onDismiss()
                        })
                    }
                }
                if (vm.planHasMore) {
                    Text(strings.degreePlanResultsTruncated(vm.planResults.size), style = DzhzTheme.type.note, color = cs.muted, modifier = Modifier.padding(8.dp))
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}
