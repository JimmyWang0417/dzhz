package com.xjtu.toolbox.jwapp

import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.feedback.NoticeBar
import androidx.compose.ui.draw.clip
import io.github.dzhz.ui.lists.StatItem
import io.github.dzhz.ui.lists.StatTiles
import io.github.dzhz.ui.lists.ExpandRow
import io.github.dzhz.ui.theme.strong
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.surface.ContinuousRoundedShape
import io.github.dzhz.ui.theme.Corners
import androidx.compose.foundation.layout.PaddingValues
import io.github.dzhz.ui.controls.Tag
import androidx.compose.foundation.layout.Box
import com.xjtu.toolbox.ui.PrivateThings
import io.github.dzhz.ui.glass.LocalTabBottomPadding
import io.github.dzhz.ui.glass.LocalTabRoot
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.effect.PrivacyGroup
import io.github.dzhz.ui.effect.PrivateContent
import com.xjtu.toolbox.platform.showBriefMessage
import io.github.xjtudzhz.pinyin.matchesSearch
import io.github.dzhz.ui.glass.PageScaffold

import io.github.dzhz.ui.glass.GlassToolbarActionButton
import io.github.dzhz.ui.glass.tabContentBottomPadding
import io.github.dzhz.ui.feedback.DropRefresh
import io.github.dzhz.ui.feedback.FullPageState
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.dzhz.ui.adaptive.AdaptiveRowGrid
import io.github.dzhz.ui.adaptive.fullLineItem
import io.github.dzhz.ui.motion.enterOnce
import io.github.dzhz.ui.platform.BackHandler
import com.xjtu.toolbox.util.formatFixed
import androidx.compose.material.icons.filled.Description
import io.github.dzhz.ui.overlay.RoundSheet
import io.github.dzhz.ui.feedback.overScrollVertical

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.surface.AppCardColor
import io.github.dzhz.ui.surface.appCardShadow
import io.github.dzhz.ui.controls.AppChipTabRow
import io.github.dzhz.ui.controls.AppMultiChipTabRow
import io.github.dzhz.ui.fields.SearchField
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.score.l10n.ScoreStrings
import com.xjtu.toolbox.score.l10n.ScoreStringsTable
import com.xjtu.toolbox.ui.l10n.CommonStrings

/** 成绩页入场动画覆盖的条数：大约一屏（总结卡、学期标题与十来门课），再往后直接就位。 */
private const val SCORE_ENTER_MAX = 12

/**
 * 成绩查询。
 * @param source 传 null = 这一端没有 jwapp 会话（只读缓存）；
 * @param jwxt 传 null = 这一端没有教务会话（只出 jwapp 那一份）；
 * @param cache 传 null = 这一端不落盘。
 */
@Composable
fun JwappScoreScreen(
    source: JwappScoreSource?,
    onBack: () -> Unit,
    /** 电子成绩单入口；只有本科生传，研究生不传就不显示。 */
    onOpenTranscript: (() -> Unit)? = null,
    jwxt: JwxtScoreSupplement? = null,
    cache: JwappScoreCache? = null,
    sampleReport: Boolean = false,
) {
    val strings = ScoreStrings.current
    val commonStrings = CommonStrings.current
    val lang = AppLocale.current
    val vm: JwappScoreViewModel = viewModel {
        JwappScoreViewModel(source, jwxt, cache)
    }
    // 本端能不能「点开一门课看分项」（见 `JwappScoreSource.canFetchScoreDetail` 的 KDoc）：
    // serve 形态没有那一条端点 ⇒ 卡片点了不展开 —— 展开的是一个拿不到数据的格子，只会画出
    // 「无法加载详细成绩」那句假话（缺口写在各端自己的页顶说明里）。
    val canExpandDetail = source?.canFetchScoreDetail == true
    LaunchedEffect(vm) {
        vm.messages.collect { showBriefMessage(it.text) }
    }
    val allTermScores = vm.allTermScores
    val termList = vm.termList

    var selectedTermIndex by rememberSaveable { mutableIntStateOf(0) }
    var expandedCourseId by rememberSaveable { mutableStateOf<String?>(null) }

    // GPA 选课计算模式
    var gpaSelectMode by rememberSaveable { mutableStateOf(false) }
    var selectedCourseIds by rememberSaveable { mutableStateOf<Set<String>>(emptySet()) }
    // 选择态下返回只退出选择，和顶栏的关闭按钮一样，不离开页面
    // 成绩页可以放在底栏：切到别的 tab 时不拦
    io.github.dzhz.ui.platform.BackHandler(enabled = gpaSelectMode && io.github.dzhz.ui.page.LocalPageVisible.current.value) {
        gpaSelectMode = false
        selectedCourseIds = emptySet()
    }
    val showGpaTips = remember { mutableStateOf(false) }

    // 搜索 & 过滤
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedGroups by rememberSaveable { mutableStateOf<Set<CourseGroup>>(emptySet()) }

    // GPA 精度（点击循环 2→3→4→2）
    var gpaPrecision by rememberSaveable { mutableIntStateOf(2) }

    val currentTermScores = if (selectedTermIndex == 0 && allTermScores.isNotEmpty()) {
        // "所有学期" 选项
        allTermScores.flatMap { it.scoreList }
    } else if (allTermScores.isNotEmpty() && (selectedTermIndex - 1) in allTermScores.indices) {
        allTermScores[selectedTermIndex - 1].scoreList
    } else {
        emptyList()
    }

    // 所有出现的课程分组
    val allCategories = remember(allTermScores) {
        allTermScores.flatMap { it.scoreList }
            .mapNotNull { it.courseGroup }
            .distinct()
            .sortedBy { it.ordinal }
    }

    // 搜索 + 分组筛选
    val filteredScores = remember(currentTermScores, searchQuery, selectedGroups) {
        currentTermScores.filter { score ->
            val group = score.courseGroup
            (searchQuery.isBlank() || score.courseName.matchesSearch(searchQuery)) &&
            (selectedGroups.isEmpty() || group in selectedGroups)
        }
    }

    // 当前筛选范围 GPA
    val displayGpaInfo = remember(filteredScores) {
        if (filteredScores.isNotEmpty()) {
            com.xjtu.toolbox.score.ScoreCalculator.calculateGpaForCourses(filteredScores)
        } else null
    }

    val selectedGpaInfo = remember(selectedCourseIds, allTermScores) {
        if (selectedCourseIds.isNotEmpty()) {
            val selected = allTermScores.flatMap { it.scoreList }.filter { it.id in selectedCourseIds }
            com.xjtu.toolbox.score.ScoreCalculator.calculateGpaForCourses(selected)
        } else null
    }

    val filterTermLabel = when {
        selectedTermIndex == 0 -> strings.scoreAllTermsFilter
        else -> {
            val pair = termList.getOrNull(selectedTermIndex - 1)
            pair?.second?.ifBlank { pair.first }.orEmpty()
        }
    }
    val pidaiView = androidx.compose.runtime.rememberUpdatedState(Triple(filterTermLabel, filteredScores, displayGpaInfo to selectedGpaInfo))
    com.xjtu.toolbox.ui.components.ReportToPidai(
        strings.scoreTitle,
        hint = strings.scorePidaiHint,
        orbBottomClearance = { if (gpaSelectMode && !vm.isLoading && vm.errorText == null) 88.dp else 0.dp },
    ) {
        val (term, scores, gpa) = pidaiView.value
        if (scores.isEmpty()) return@ReportToPidai null
        val s = ScoreStrings.current
        val currentLang = AppLocale.current
        com.xjtu.toolbox.ui.components.pidaiSnapshot {
            filter(s.scorePidaiFilterTerm, term)
            filter(s.scorePidaiFilterSearch, searchQuery)
            filter(s.scorePidaiFilterGroup, selectedGroups.joinToString("、") { it.localizedLabel(s) })
            gpa.first?.let { note(s.scorePidaiCurrentGpa(it.gpa.toString(), it.averageScore.toString(), it.totalCredits.toString(), it.courseCount)) }
            gpa.second?.let { note(s.scorePidaiSelectedGpa(selectedCourseIds.size, it.gpa.toString(), it.totalCredits.toString())) }
            vm.reportHintText?.resolve(currentLang)?.let { note(it) }
            section(s.scorePidaiCoursesSection, scores, max = 40) { s.scorePidaiCourseLine(it.termCode, it.courseName, it.score, it.coursePoint.toString()) }
        }
    }
    val groupedTerms = remember(filteredScores, termList, selectedTermIndex, filterTermLabel) {
        val byCode = filteredScores.groupBy { it.termCode }
        if (selectedTermIndex == 0) {
            val ordered = termList.mapNotNull { (code, name) ->
                byCode[code]?.let { Triple(code, name, it) }
            }
            val known = termList.map { it.first }.toSet()
            ordered + byCode.keys.filter { it !in known }.map { code ->
                Triple(code, code, byCode.getValue(code))
            }
        } else {
            val (code, name) = termList.getOrNull(selectedTermIndex - 1) ?: ("" to filterTermLabel)
            if (filteredScores.isEmpty()) emptyList()
            else listOf(Triple(code, name, filteredScores))
        }
    }

    // 各学期 GPA 走势（按筛选后的课算，时间从早到晚）：只在看全部学期、至少两个学期时画
    val termTrend = remember(groupedTerms, selectedTermIndex, strings) {
        if (selectedTermIndex != 0) emptyList()
        else groupedTerms.sortedBy { it.first }.mapNotNull { (_, name, scores) ->
            com.xjtu.toolbox.score.ScoreCalculator.calculateGpaForCourses(scores).takeIf { it.totalCredits > 0 }
                ?.let { shortTermName(name, strings) to it.gpa }
        }
    }

    val latestTerm = remember(allTermScores) { ScoreReportFill.latestTerm(allTermScores) }
    var showReport by remember { mutableStateOf(false) }

    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    // 玻璃顶栏（经典风格下为 null，一切照旧），用法见 ui/glass/GlassTopBar.kt
    PageScaffold(
        title = if (gpaSelectMode) strings.scoreTitleSelectGpa else strings.scoreTitle,
        largeTitle = if (gpaSelectMode) strings.scoreTitleSelectGpa else strings.scoreTitle,
        navigationIcon = {
            // 放在底栏上时没有上一级，只在选课模式下留「关闭」
            if (gpaSelectMode || !io.github.dzhz.ui.glass.LocalTabRoot.current) GlassToolbarActionButton(onClick = {
                if (gpaSelectMode) { gpaSelectMode = false; selectedCourseIds = emptySet() }
                else onBack()
            }) {
                Icon(
                    if (gpaSelectMode) Icons.Default.Close else Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = commonStrings.back
                )
            }
            },
        scrollBehavior = scrollBehavior,
        // 算 GPA / 复制的提示都靠它弹出来
        actions = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // GPA 映射表
                GlassToolbarActionButton(onClick = { showGpaTips.value = true }) {
                    Icon(Icons.Default.Info, contentDescription = strings.scoreActionGpaMapping)
                }
                // 选课算 GPA 切换
                if (!gpaSelectMode) {
                    GlassToolbarActionButton(onClick = {
                        gpaSelectMode = true
                        // 默认全选当前学期
                        selectedCourseIds = currentTermScores.map { it.id }.toSet()
                    }) {
                        Icon(Icons.Default.Calculate, contentDescription = strings.scoreActionSelectGpa)
                    }
                } else {
                    // 全选/取消当前筛选范围内的课程
                    GlassToolbarActionButton(onClick = {
                        val filteredIds = filteredScores.map { it.id }.toSet()
                        val allFilteredSelected = filteredIds.isNotEmpty() && filteredIds.all { it in selectedCourseIds }
                        selectedCourseIds = if (allFilteredSelected) selectedCourseIds - filteredIds else selectedCourseIds + filteredIds
                    }) {
                        Icon(Icons.Default.SelectAll, contentDescription = strings.scoreActionSelectAll)
                    }
                }
            }
        },
    ) { page -> PrivacyGroup {
        // GPA 映射表弹窗
        GpaMappingDialog(show = showGpaTips)
        ReportSheet(
            show = showReport,
            termName = termList.firstOrNull { it.first == latestTerm }?.second.orEmpty(),
            grades = vm.reportGrades,
            filled = vm.reportFilled.values.toSet(),
            loading = vm.reportLoading,
            error = vm.reportErrorText?.resolve(lang),
            onRetry = { vm.loadReport(force = true) },
            onDismiss = { showReport = false },
        )

        // 内容铺到顶栏下面，顶部留白放进各个列表里；下拉指示器也从顶栏下面出来
        when {
            vm.isLoading -> {
                FullPageState(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = page.top),
                ) { LoadingState(message = strings.scoreLoading, modifier = Modifier.fillMaxSize()) }
            }

            vm.errorText != null -> {
                FullPageState(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = page.top),
                ) {
                    ErrorState(
                        message = vm.errorText?.resolve(lang).orEmpty(),
                        onRetry = vm::retry,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            else -> {
                DropRefresh(
                    refreshing = vm.isRefreshing,
                    onRefresh = { if (vm.canRefresh) vm.load(silent = true) },
                    scrollBehavior = scrollBehavior,
                    topPadding = page.top,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    // 宽屏按学期分栏：一个学期一块面板，按行对齐（见 AdaptiveRowGrid：展开一门课只撑高它所在的那一行面板）。
                    // 不用瀑布流：LazyStaggeredGrid 的预取缓存窗在项数变少（切学期）时会拿旧下标取项而崩溃。
                    AdaptiveRowGrid(
                        modifier = Modifier.fillMaxSize(),
                        spacing = 12.dp,
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = page.top + 8.dp, bottom = 8.dp),
                    ) {
                    // 整页依次登场：总览卡（成绩单入口收在卡里）→ 筛选 → 各学期面板
                    fullLineItem {
                      // 选课时结果看底部那条，这张总览先收起
                      AnimatedVisibility(!gpaSelectMode, Modifier.enterOnce()) {
                        GpaCard(
                            gpaInfo = displayGpaInfo,
                            totalCourses = filteredScores.size,
                            totalCredits = filteredScores.sumOf { it.coursePoint },
                            precision = gpaPrecision,
                            onPrecisionToggle = { gpaPrecision = if (gpaPrecision >= 4) 2 else gpaPrecision + 1 },
                            trend = termTrend,
                            onOpenTranscript = onOpenTranscript,
                        ) {
                            if (filteredScores.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                GpaModeBreakdown(
                                    scores = filteredScores,
                                    calculateGpa = { com.xjtu.toolbox.score.ScoreCalculator.calculateGpaForCourses(it) },
                                    precision = gpaPrecision,
                                    embedded = true,
                                )
                            }
                        }
                      }
                    }

                    if (sampleReport) fullLineItem {
                        Box(Modifier.enterOnce()) {
                            io.github.dzhz.ui.lists.EntryCard(
                                icon = Icons.Default.Description,
                                color = com.xjtu.toolbox.ui.theme.serviceColor(com.xjtu.toolbox.nav.AppRoute.JwappScore.id),
                                title = strings.scoreSampleReportTitle,
                                summary = strings.scoreSampleReportSummary,
                                onClick = { showReport = true; vm.loadReport() },
                            )
                        }
                    }

                    fullLineItem {
                        // 抬一层：分类胶囊在这一列里面，它自己的 zIndex 越不过这一列；不抬的话下面的面板
                        // 会盖住选中胶囊向下伸出的投影
                        Column(Modifier.enterOnce().zIndex(1f)) {
                            // 搜索独占一行；学期和分类合成下面一行横滑，同一种胶囊、同一个高度
                            SearchField(
                                query = searchQuery,
                                onQueryChange = { searchQuery = it },
                                label = strings.scoreSearchLabel,
                                modifier = Modifier.fillMaxWidth()
                            )
                            // 学期一排单选、类别一排多选，都是 COUI 分类胶囊；出血到屏幕边，滚动渐隐落在边缘
                            if (termList.isNotEmpty()) {
                                AppChipTabRow(
                                    options = (0..termList.size).toList(),
                                    selected = selectedTermIndex,
                                    onSelect = { selectedTermIndex = it; expandedCourseId = null },
                                    // 只写「2026 夏」这样的简称（见 shortTermName）
                                    label = { if (it == 0) strings.scoreAllTerms else shortTermName(termList[it - 1].second, strings) },
                                    bleed = 16.dp,
                                )
                            }
                            if (allCategories.isNotEmpty()) {
                                val all = strings.scoreAllCategories
                                AppMultiChipTabRow(
                                    options = listOf<Any>(all) + allCategories,
                                    selected = if (selectedGroups.isEmpty()) setOf(all) else selectedGroups,
                                    onToggle = { picked ->
                                        selectedGroups = when (picked) {
                                            is CourseGroup -> if (picked in selectedGroups) selectedGroups - picked else selectedGroups + picked
                                            else -> emptySet()
                                        }
                                    },
                                    label = { (it as? CourseGroup)?.localizedLabel(strings) ?: all },
                                    bleed = 16.dp,
                                )
                            }
                            if (allCategories.isNotEmpty() && gpaSelectMode) {
                                // 直接给按钮，不再提示「去右上角全选」
                                val filteredIds = filteredScores.map { it.id }.toSet()
                                val allPicked = filteredIds.isNotEmpty() && filteredIds.all { it in selectedCourseIds }
                                io.github.dzhz.ui.controls.TextLink(
                                    text = if (allPicked) strings.scoreDeselectFiltered(filteredIds.size) else strings.scoreSelectFiltered(filteredIds.size),
                                    onClick = {
                                        selectedCourseIds = if (allPicked) selectedCourseIds - filteredIds else selectedCourseIds + filteredIds
                                    },
                                    enabled = filteredIds.isNotEmpty(),
                                    modifier = Modifier.padding(top = 2.dp).offset(x = (-10).dp),
                                )
                            }
                            val hint = vm.reportHintText?.resolve(lang)
                            if (hint != null) {
                                NoticeBar(
                                    hint, Modifier.padding(top = 8.dp),
                                    trailing = if (vm.reportErrorText != null && !vm.reportLoading) { { PillButton(commonStrings.retry, { vm.loadReport(force = true) }, small = true) } } else null,
                                )
                            }
                        }
                    }

                    if (filteredScores.isEmpty()) {
                        fullLineItem {
                            io.github.dzhz.ui.feedback.EmptyState(strings.scoreEmpty)
                        }
                    } else {
                        // 一个学期一块面板：学期名、门数、学分、学期 GPA 在面板上沿，一门门课在面板里用细线分开。
                        // 只有一个学期时横跨全宽；多个学期在宽屏上分栏
                        val single = groupedTerms.size == 1
                        groupedTerms.forEachIndexed { termIndex, (termCode, termName, termScores) ->
                            // 最新学期的标题行一直带「报表」：匹配漏掉时的兜底
                            val reportEntry = termCode == latestTerm && vm.canOpenReport
                            val panel: @Composable () -> Unit = {
                                Box(Modifier.enterOnce()) {
                                    TermPanel(
                                        termName = shortTermName(termName, strings),
                                        scores = termScores,
                                        // 只看一个学期时上面的总览就是这学期的 GPA，标题行不再重复
                                        showGpa = !single,
                                        precision = gpaPrecision,
                                        reportEntry = reportEntry,
                                        onOpenReport = { showReport = true; vm.loadReport() },
                                        selectMode = gpaSelectMode,
                                        selectedIds = selectedCourseIds,
                                        onSelectTerm = { ids, pick ->
                                            selectedCourseIds = if (pick) selectedCourseIds + ids else selectedCourseIds - ids
                                        },
                                        onPrefetch = { if (canExpandDetail) vm.prefetchDetails(it) },
                                    ) { scoreItem ->
                                        val isFromReport = scoreItem.source == ScoreSource.REPORT
                                        val isSelected = scoreItem.id in selectedCourseIds
                                        val isExpanded = expandedCourseId == scoreItem.id
                                        val canOpen = isFromReport || canExpandDetail
                                        ScoreRow(
                                            scoreItem = scoreItem,
                                            showCheckbox = gpaSelectMode,
                                            isSelected = isSelected,
                                            isFromReport = isFromReport,
                                            isUnevaluated = ScoreReportFill.isHidden(scoreItem.score),
                                            expanded = isExpanded,
                                            detail = vm.courseDetails[scoreItem.id],
                                            isDetailLoading = scoreItem.id in vm.detailLoading,
                                            // 手指一按下就去拉分项，松手时多半已经到了，展开一次到位
                                            onPress = if (!gpaSelectMode && !isFromReport && canExpandDetail) {
                                                { vm.loadDetail(scoreItem) }
                                            } else null,
                                            onRetry = { vm.loadDetail(scoreItem) },
                                            // 长按只选这一门：多半是想挑几门算，不是从全选里一门门去掉
                                            onLongPress = if (gpaSelectMode) null else {
                                                {
                                                    gpaSelectMode = true
                                                    selectedCourseIds = setOf(scoreItem.id)
                                                }
                                            },
                                            onClick = when {
                                                gpaSelectMode -> {
                                                    {
                                                        selectedCourseIds = if (isSelected) selectedCourseIds - scoreItem.id
                                                        else selectedCourseIds + scoreItem.id
                                                    }
                                                }
                                                canOpen -> {
                                                    {
                                                        if (isExpanded) expandedCourseId = null
                                                        else {
                                                            if (!isFromReport) vm.loadDetail(scoreItem)
                                                            expandedCourseId = scoreItem.id
                                                        }
                                                    }
                                                }
                                                else -> null
                                            },
                                        )
                                    }
                                }
                            }
                            if (single) fullLineItem(key = "term_$termCode") { panel() }
                            else item(key = "term_$termCode") { panel() }
                        }
                    }

                    // 选课模式下底部有悬浮条，末尾多留出它的高度，最后一门课不被挡住
                    fullLineItem { Spacer(Modifier.height(if (gpaSelectMode) 104.dp else 16.dp)) }
                }
                }
            }
        }

        // 选课算 GPA 的结果放底部悬浮条：往下勾的时候一直看得见，勾一门更新一次（#546）
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            GpaSelectionBar(
                visible = gpaSelectMode && !vm.isLoading && vm.errorText == null,
                gpaInfo = selectedGpaInfo,
                courses = selectedCourseIds.size,
                credits = allTermScores.flatMap { it.scoreList }.filter { it.id in selectedCourseIds }.sumOf { it.coursePoint },
                precision = gpaPrecision,
                onPrecisionToggle = { gpaPrecision = if (gpaPrecision >= 4) 2 else gpaPrecision + 1 },
            )
        }
    } }
}

/** 选课算 GPA 的底部悬浮条：左边已选门数与学分，右边均分与 GPA；点一下切换小数位，与上面 GPA 卡一致。 */
@Composable
private fun GpaSelectionBar(
    visible: Boolean,
    gpaInfo: GpaInfo?,
    courses: Int,
    credits: Double,
    precision: Int,
    onPrecisionToggle: () -> Unit,
) {
    val strings = ScoreStrings.current
    AnimatedVisibility(
        visible = visible,
        enter = androidx.compose.animation.slideInVertically { it } + fadeIn(),
        exit = androidx.compose.animation.slideOutVertically { it } + fadeOut(),
    ) {
        val textColor = DzhzTheme.colors.ink
        SolidCard(
            Modifier
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 12.dp + LocalTabBottomPadding.current)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .appCardShadow(ContinuousRoundedShape(Corners.Card), strong = true),
            onClick = onPrecisionToggle,
            padding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(strings.scoreSelectedCount(courses), style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold, color = textColor)
                    Text(
                        strings.scoreCreditsValue(formatFixed(credits.toFloat(), 1)),
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted,
                    )
                }
                StatTiles(
                    listOf(
                        StatItem(strings.scoreAvgLabel, gpaInfo?.averageScore?.takeIf { it > 0 }?.let { formatFixed(it.toFloat(), precision) } ?: "—", private = PrivateThings.Amounts.takeIf { (gpaInfo?.averageScore ?: 0.0) > 0 }),
                        StatItem("GPA", gpaInfo?.gpa?.let { formatFixed(it.toFloat(), precision) } ?: "—", private = PrivateThings.Amounts.takeIf { gpaInfo?.gpa != null }),
                    ),
                    Modifier.width(168.dp), plain = true,
                )
            }
        }
    }
}

@Composable
fun GpaCard(
    gpaInfo: GpaInfo?,
    totalCourses: Int,
    totalCredits: Double,
    precision: Int = 2,
    onPrecisionToggle: () -> Unit = {},
    /** 各学期 GPA 走势，按时间从早到晚；少于两个点不画。 */
    trend: List<Pair<String, Double>> = emptyList(),
    /** 电子成绩单入口，收在卡片底部；null 不显示。 */
    onOpenTranscript: (() -> Unit)? = null,
    extraContent: @Composable ColumnScope.() -> Unit = {},
) {
    val strings = ScoreStrings.current
    val containerColor = io.github.dzhz.ui.surface.AppCardColor
    val textColor = DzhzTheme.colors.ink
    val accentColor = textColor.copy(alpha = 0.12f)

    SolidCard(Modifier.fillMaxWidth(), color = containerColor) {
      Box(Modifier.fillMaxWidth()) {
        // 平时是这页的主角，铺一层主题色流动底色（6 秒后停，它在玻璃顶栏下面）；
        io.github.dzhz.ui.motion.HeroMesh(
            base = containerColor,
            accent = DzhzTheme.colors.accent,
            modifier = Modifier.matchParentSize(),
        )
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
            // 4 列统计 — GPA / 均分 / 课程 / 学分
            // 点一下切换小数位
            StatTiles(
                listOf(
                    StatItem("GPA", gpaInfo?.gpa?.let { formatFixed(it.toFloat(), precision) } ?: "—", private = PrivateThings.Amounts.takeIf { gpaInfo?.gpa != null }),
                    StatItem(strings.scoreAvgLabel, gpaInfo?.averageScore?.takeIf { it > 0 }?.let { formatFixed(it.toFloat(), precision) } ?: "—", private = PrivateThings.Amounts.takeIf { (gpaInfo?.averageScore ?: 0.0) > 0 }),
                    StatItem(strings.scoreCoursesLabel, "${gpaInfo?.courseCount ?: totalCourses}"),
                    StatItem(strings.scoreCreditsLabel, formatFixed((gpaInfo?.totalCredits ?: totalCredits).toFloat(), 1)),
                ),
                Modifier.fillMaxWidth().clip(ContinuousRoundedShape(Corners.Block)).clickable(onClickLabel = strings.scoreTogglePrecision, onClick = onPrecisionToggle), plain = true,
            )
            GpaTrend(trend, precision)
            extraContent()
            onOpenTranscript?.let { TranscriptFooter(it, textColor) }
        }
      }
    }
}

/**
 * 胶囊上的学期简称：自然年 + 季节，「2025-2026学年 第一学期」→「2025 秋」、第二学期 →「2026 春」、
 * 夏季小学期 →「2026 夏」。完整名字留在下拉菜单里。认不出的格式原样返回。
 */
private fun shortTermName(name: String, strings: ScoreStringsTable): String {
    val match = Regex("""^(\d{4})-(\d{4})学年\s*(.*)$""").find(name.trim()) ?: return name // l10n-ignore
    val (first, second, rest) = match.destructured
    return when {
        "第一" in rest || "秋" in rest -> strings.scoreTermAutumn(first) // l10n-ignore
        "夏" in rest || "小学期" in rest -> strings.scoreTermSummer(second) // l10n-ignore
        "第二" in rest || "春" in rest -> strings.scoreTermSpring(second) // l10n-ignore
        else -> name
    }
}

@Composable
fun GpaMappingDialog(show: MutableState<Boolean>) {
    val strings = ScoreStrings.current
    BackHandler(enabled = show.value) { show.value = false }
    RoundSheet(
        halfFirst = false,
        show = show.value,
        title = strings.gpaMappingTitle,
        onDismissRequest = { show.value = false }
    ) {
            Column(
                modifier = Modifier.overScrollVertical().verticalScroll(rememberScrollState()).tabContentBottomPadding(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(strings.gpaScaleTitle, style = DzhzTheme.type.body, fontWeight = FontWeight.Bold)
                val numericRules = listOf(
                    "95–100 → 4.3", "90–94 → 4.0", "85–89 → 3.7",
                    "81–84 → 3.3", "78–80 → 3.0", "75–77 → 2.7",
                    "72–74 → 2.3", "68–71 → 2.0", "64–67 → 1.7",
                    "60–63 → 1.3", "<60 → 0"
                )
                numericRules.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(pair[0], style = DzhzTheme.type.note, modifier = Modifier.weight(1f))
                        if (pair.size > 1) {
                            Text(pair[1], style = DzhzTheme.type.note, modifier = Modifier.weight(1f))
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    strings.gpaMappingGradeNote,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                )
                Text(
                    strings.gpaFormula,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                )
                Text(
                    strings.gpaDisclaimer,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                )
            }
        Spacer(Modifier.height(16.dp))
        PillButton(
            text = strings.gpaGotIt,
            onClick = { show.value = false },
            primary = true, tonal = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(16.dp))
        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
    }
}

/** 三种 GPA 模式概览卡片：全部 / 排除通选 / 排除所有通识 */
@Composable
fun GpaModeBreakdown(
    scores: List<ScoreItem>,
    calculateGpa: (List<ScoreItem>) -> GpaInfo?,
    precision: Int = 2,
    embedded: Boolean = false,
) {
    val strings = ScoreStrings.current
    data class GpaMode(val label: String, val filter: (ScoreItem) -> Boolean)

    val modes = remember(strings) {
        listOf(
            GpaMode(strings.gpaModeAll) { true },
            GpaMode(strings.gpaModeExcludeGenElective) { it.courseGroup != CourseGroup.GEN_ELECTIVE },
            GpaMode(strings.gpaModeExcludeAllGen) { it.courseGroup != CourseGroup.GEN_CORE && it.courseGroup != CourseGroup.GEN_ELECTIVE }
        )
    }

    val results = remember(scores, modes) {
        modes.mapNotNull { mode ->
            val filtered = scores.filter(mode.filter)
            val gpa = if (filtered.isNotEmpty()) calculateGpa(filtered) else null
            if (gpa != null) Triple(mode.label, gpa, filtered.size) else null
        }
    }

    if (results.isEmpty()) return

    var expanded by remember { mutableStateOf(false) }

    val body: @Composable () -> Unit = {
        ExpandRow(
            strings.gpaByCategory, expanded, { expanded = !expanded },
            trailing = { Text(strings.gpaModeCount(results.size), style = DzhzTheme.type.note, color = DzhzTheme.colors.muted) },
            contentPadding = if (embedded) PaddingValues(vertical = 8.dp) else PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        ) {
                Column(if (embedded) Modifier else Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth()) {
                        Text(strings.gpaColScope, style = DzhzTheme.type.note, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), color = DzhzTheme.colors.muted)
                        Text("GPA", style = DzhzTheme.type.note, fontWeight = FontWeight.Bold, modifier = Modifier.width(56.dp), textAlign = TextAlign.End, color = DzhzTheme.colors.muted)
                        Text(strings.scoreAvgLabel, style = DzhzTheme.type.note, fontWeight = FontWeight.Bold, modifier = Modifier.width(56.dp), textAlign = TextAlign.End, color = DzhzTheme.colors.muted)
                        Text(strings.scoreCreditsLabel, style = DzhzTheme.type.note, fontWeight = FontWeight.Bold, modifier = Modifier.width(48.dp), textAlign = TextAlign.End, color = DzhzTheme.colors.muted)
                        Text(strings.gpaColCount, style = DzhzTheme.type.note, fontWeight = FontWeight.Bold, modifier = Modifier.width(36.dp), textAlign = TextAlign.End, color = DzhzTheme.colors.muted)
                    }
                    results.forEach { (label, gpa, count) ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(label, style = DzhzTheme.type.note, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                            PrivateContent(PrivateThings.Amounts, strings.scorePrivateGpaSuffix(label), Modifier.width(56.dp)) {
                                Text(formatFixed(gpa.gpa, precision), style = DzhzTheme.type.note, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.End, fontWeight = FontWeight.Bold, color = DzhzTheme.colors.accent)
                            }
                            PrivateContent(PrivateThings.Amounts, strings.scorePrivateAvgSuffix(label), Modifier.width(56.dp)) {
                                Text(if (gpa.averageScore > 0) formatFixed(gpa.averageScore, precision) else "—", style = DzhzTheme.type.note, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.End)
                            }
                            Text(formatFixed(gpa.totalCredits, 1), style = DzhzTheme.type.note, modifier = Modifier.width(48.dp), textAlign = TextAlign.End)
                            Text("$count", style = DzhzTheme.type.note, modifier = Modifier.width(36.dp), textAlign = TextAlign.End)
                        }
                    }
                }
        }
    }

    if (embedded) {
        body()
    } else {
        SolidCard(Modifier.fillMaxWidth()) { body() }
    }
}

/**
 * 最新学期的成绩报表：列出报表里这一学期的全部课。上面列表的匹配是软性的，
 * 对不上的课在这里也看得到；已补进上面列表的标「已补全」。
 */
@Composable
private fun ReportSheet(
    show: Boolean,
    termName: String,
    grades: List<com.xjtu.toolbox.score.ReportedGrade>?,
    filled: Set<com.xjtu.toolbox.score.ReportedGrade>,
    loading: Boolean,
    error: String?,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = ScoreStrings.current
    val commonStrings = CommonStrings.current
    val summary = DzhzTheme.colors.muted
    RoundSheet(show = show, title = strings.scoreReportTitle, onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp)) {
            Text(
                listOf(termName, strings.scoreReportSubtitle).filter { it.isNotBlank() }.joinToString(" · "),
                style = DzhzTheme.type.note, color = summary, modifier = Modifier.padding(bottom = 10.dp),
            )
            // 手里还有上次的报表：照常列出来，只在上面说明这次没更新成
            if (error != null && !loading && !grades.isNullOrEmpty()) {
                NoticeBar(error, Modifier.padding(bottom = 10.dp), tone = NoticeTone.Warning, trailing = { PillButton(commonStrings.retry, onRetry, small = true) })
            }
            when {
                grades.isNullOrEmpty() && loading -> LoadingState(strings.scoreReportLoading, compact = true)
                grades == null || (grades.isEmpty() && error != null) ->
                    ErrorState(error ?: strings.scoreReportNotLoaded, onRetry = onRetry, compact = true)
                grades.isEmpty() -> io.github.dzhz.ui.feedback.EmptyState(strings.scoreReportEmpty, compact = true)
                else -> PrivacyGroup { SolidCard(Modifier.fillMaxWidth(), padding = PaddingValues(vertical = 6.dp)) {
                    grades.forEach { g ->
                        ListRow(
                            g.courseName, note = strings.scoreCreditsValue(g.coursePoint.toString()),
                            trailing = {
                                if (g in filled) Tag(strings.scoreReportFilledTag)
                                PrivateContent(PrivateThings.Amounts, strings.scorePrivateGradeSuffix(g.courseName)) {
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(g.score, style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold)
                                        g.gpa?.let { Text("GPA ${formatFixed(it, 1)}", style = DzhzTheme.type.note, color = summary) }
                                    }
                                }
                            },
                        )
                    }
                } }
            }
        }
    }
}

internal fun CourseGroup.localizedLabel(strings: ScoreStringsTable): String = when (this) {
    CourseGroup.GEN_CORE -> strings.scoreGroupGenCore
    CourseGroup.GEN_ELECTIVE -> strings.scoreGroupGenElective
}
