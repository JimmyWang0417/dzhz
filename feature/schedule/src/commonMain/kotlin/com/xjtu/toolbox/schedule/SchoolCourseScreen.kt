package com.xjtu.toolbox.schedule

import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Box
import io.github.dzhz.ui.surface.bleed
import io.github.dzhz.ui.controls.AppRangeSlider
import io.github.dzhz.ui.theme.SemanticColors
import io.github.dzhz.ui.theme.strong
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.StatTiles
import io.github.dzhz.ui.lists.StatItem
import io.github.dzhz.ui.motion.SegmentedBar
import io.github.dzhz.ui.lists.LegendItem
import io.github.dzhz.ui.lists.Legend
import io.github.dzhz.ui.lists.ExpandBody
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.controls.NumberGrid
import io.github.dzhz.ui.controls.ButtonPhase
import androidx.compose.foundation.layout.PaddingValues
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.lists.Dot
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.glass.PageScaffold

import io.github.dzhz.ui.glass.tabContentBottomPadding
import io.github.dzhz.ui.platform.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.items
import io.github.dzhz.ui.adaptive.AdaptiveCardGrid
import io.github.dzhz.ui.adaptive.fullLineItem
import io.github.dzhz.ui.adaptive.readableWidth
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import com.xjtu.toolbox.auth.LocalAuthExpiry
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.surface.AppCardColor
import io.github.dzhz.ui.controls.AppChipTabRow
import io.github.dzhz.ui.controls.AppSegmentedTabs
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.overlay.RoundSheet
import io.github.dzhz.ui.feedback.overScrollVertical
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import androidx.lifecycle.viewmodel.compose.viewModel

// ── 主屏幕 ────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SchoolCourseScreen(
    source: SchoolCourseSource,
    onBack: () -> Unit
) {
    val authExpiry = LocalAuthExpiry.current

    val vm: SchoolCourseViewModel = viewModel { SchoolCourseViewModel(source) }
    LaunchedEffect(vm) { vm.authExpired.collect { authExpiry.onAuthExpired(AppRoute.SchoolCourse, hasContent = { vm.termList.isNotEmpty() }, onBack) } }


    // 搜索条件
    var selectedTermCode by rememberSaveable { mutableStateOf("") }
    var searchCourseName by rememberSaveable { mutableStateOf("") }
    var searchCourseCode by rememberSaveable { mutableStateOf("") }
    var searchTeacher by rememberSaveable { mutableStateOf("") }
    var searchClassName by rememberSaveable { mutableStateOf("") }
    var selectedDeptCode by rememberSaveable { mutableStateOf("") }
    var selectedCampusCode by rememberSaveable { mutableStateOf("") }
    var selectedWeekday by rememberSaveable { mutableIntStateOf(0) } // 0 = 不限
    var selectedStartSection by rememberSaveable { mutableIntStateOf(0) } // 0 = 不限
    var selectedEndSection by rememberSaveable { mutableIntStateOf(0) }
    var isPublicElectiveFilter by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var selectedElectiveCat by rememberSaveable { mutableStateOf("") }
    // 学期默认选当前学期
    LaunchedEffect(vm.currentTermCode) {
        if (selectedTermCode.isBlank() && vm.currentTermCode.isNotBlank()) selectedTermCode = vm.currentTermCode
    }

    val strings = com.xjtu.toolbox.schedule.l10n.ScheduleStrings.current
    var showAdvancedFilter by rememberSaveable { mutableStateOf(false) }
    var detailCourse by remember { mutableStateOf<SchoolCourse?>(null) }
    com.xjtu.toolbox.ui.components.ReportToPidai(strings.scPidaiTitle, hint = strings.scPidaiHint) {
        fun line(c: SchoolCourse) = "${c.courseName}（${c.courseCode}-${c.sectionNumber}）｜${c.teacher}｜${c.credit} 学分｜${c.scheduleLocation}｜${c.campus}" + // l10n-ignore
            (c.capacity?.let { "｜${c.enrollCount ?: "?"}/$it 人" } ?: "") // l10n-ignore
        detailCourse?.let { return@ReportToPidai "正在看：${line(it)}\n上课班级：${it.className}｜开课单位：${it.department}" } // l10n-ignore
        val r = vm.result ?: return@ReportToPidai null
        buildString {
            append("学期 ${vm.currentTermCode}｜共 ${r.totalSize} 门，第 ${r.pageNumber} 页\n") // l10n-ignore
            r.courses.take(25).forEach { append("- ${line(it)}\n") }
        }
    }

    fun currentQuery() = SchoolCourseQuery(
        termCode = selectedTermCode,
        courseName = searchCourseName.trim(),
        courseCode = searchCourseCode.trim(),
        teacher = searchTeacher.trim(),
        departmentCode = selectedDeptCode,
        className = searchClassName.trim(),
        campusCode = selectedCampusCode,
        isPublicElective = isPublicElectiveFilter,
        electiveCategoryCode = selectedElectiveCat,
        weekday = selectedWeekday,
        startSection = selectedStartSection,
        endSection = selectedEndSection,
    )

    fun doSearch() = vm.search(currentQuery())

    // 保留学期，其余筛选复位；已有结果时按新条件重查
    fun clearFilters() {
        val default = SchoolCourseQuery(termCode = selectedTermCode)
        searchCourseName = default.courseName
        searchCourseCode = default.courseCode
        searchTeacher = default.teacher
        searchClassName = default.className
        selectedDeptCode = default.departmentCode
        selectedCampusCode = default.campusCode
        selectedWeekday = default.weekday
        selectedStartSection = default.startSection
        selectedEndSection = default.endSection
        isPublicElectiveFilter = default.isPublicElective
        selectedElectiveCat = default.electiveCategoryCode
        if (vm.result != null) vm.search(default)
    }

    // Scaffold 布局
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    PageScaffold(
        title = strings.scTitle,
        onBack = onBack,
        scrollBehavior = scrollBehavior,
        // 收藏 / 加入课表的提示靠它弹出来
    ) { page ->
        if (vm.isInitializing) {
            LoadingState(strings.scLoadingInit, Modifier.fillMaxSize().padding(top = page.top))
            return@PageScaffold
        }

        if (vm.initError != null) {
            ErrorState(vm.initError.orEmpty(), onRetry = vm::loadOptions, modifier = Modifier.fillMaxSize().padding(top = page.top))
            return@PageScaffold
        }

        val listState = androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState()

        // 宽屏：学期和搜索条件限宽居中，课程卡分两三列（见 AdaptiveCardGrid）。
        // 以前一列卡片横跨整个平板宽度，课程名在最左、上课时间在最右。
        AdaptiveCardGrid(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = page.top + 12.dp, bottom = 12.dp),
            spacing = 12.dp,
        ) {
            // ── 学期选择 ──
            fullLineItem(key = "term_selector") {
                val termEntries = vm.termList.map { compactTermName(it.name) }
                val selectedIdx = vm.termList.indexOfFirst { it.code == selectedTermCode }.coerceAtLeast(0)

                SolidCard(Modifier.readableWidth().fillMaxWidth()) {
                    if (termEntries.isNotEmpty()) {
                        io.github.dzhz.ui.overlay.AppDropdownPreference(
                            items = termEntries,
                            selectedIndex = selectedIdx,
                            title = strings.scTerm,
                            onSelectedIndexChange = { idx ->
                                selectedTermCode = vm.termList.getOrNull(idx)?.code ?: ""
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            // ── 快捷筛选（课程名 + 教师） ──
            fullLineItem(key = "quick_search") {
                SolidCard(Modifier.readableWidth().fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Default.Search,
                                contentDescription = null,
                                tint = DzhzTheme.colors.accent,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(strings.scSearchCriteria, style = DzhzTheme.type.small.strong, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.height(12.dp))

                        TextField(
                            value = searchCourseName,
                            onValueChange = { searchCourseName = it },
                            label = strings.scCourseName,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        TextField(
                            value = searchTeacher,
                            onValueChange = { searchTeacher = it },
                            label = strings.scTeacher,
                            modifier = Modifier.fillMaxWidth()
                        )

                        // 左：已选筛选数与清空；右：高级筛选切换
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val filterCount = currentQuery().activeFilterCount
                            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    if (filterCount > 0) strings.scFiltersCount(filterCount) else strings.scFiltersNone,
                                    style = DzhzTheme.type.note,
                                    color = DzhzTheme.colors.muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (filterCount > 0) {
                                    TextLink(strings.scFiltersClear, { clearFilters() }, style = DzhzTheme.type.note)
                                }
                            }
                            TextLink(if (showAdvancedFilter) strings.scFiltersCollapse else strings.scFiltersExpand, { showAdvancedFilter = !showAdvancedFilter }, style = DzhzTheme.type.note, expanded = showAdvancedFilter)
                        }

                        // ── 高级筛选内容 ──
                        ExpandBody(showAdvancedFilter) {
                            Column {
                                Spacer(Modifier.height(8.dp))

                                TextField(
                                    value = searchCourseCode,
                                    onValueChange = { searchCourseCode = it },
                                    label = strings.scCourseCode,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(8.dp))
                                TextField(
                                    value = searchClassName,
                                    onValueChange = { searchClassName = it },
                                    label = strings.scClassName,
                                    modifier = Modifier.fillMaxWidth()
                                )

                                Spacer(Modifier.height(12.dp))

                                // 开课单位。**这一端筛不了就整块不出现**（campus-api 不给那张 id 表，
                                // 见 SchoolCourseSource 的能力开关）——比「出现了却筛不动」诚实。
                                if (source.supportsDepartmentFilter) {
                                    val deptEntries = buildList {
                                        add(strings.scUnlimited)
                                        vm.departmentList.forEach { add(it.name) }
                                    }
                                    val deptIdx = if (selectedDeptCode.isBlank()) 0
                                        else (vm.departmentList.indexOfFirst { it.code == selectedDeptCode } + 1).coerceAtLeast(0)
                                    // 下拉行自己左右留 16，和上下的输入框对齐就把它抵掉
                                    Box(Modifier.bleed(16.dp)) {
                                        io.github.dzhz.ui.overlay.AppDropdownPreference(
                                            items = deptEntries,
                                            selectedIndex = deptIdx,
                                            title = strings.scDepartment,
                                            onSelectedIndexChange = { idx ->
                                                selectedDeptCode = if (idx == 0) "" else vm.departmentList.getOrNull(idx - 1)?.code ?: ""
                                            },
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                }

                                if (source.supportsDepartmentFilter) Spacer(Modifier.height(12.dp))

                                // 校区筛选
                                Text(strings.scCampus, style = DzhzTheme.type.note, fontWeight = FontWeight.Medium)
                                val campusNames = vm.campusList.associate { it.code to it.name }
                                AppChipTabRow(
                                    options = listOf("") + campusNames.keys,
                                    selected = selectedCampusCode,
                                    onSelect = { selectedCampusCode = it },
                                    label = { campusNames[it] ?: strings.customWeeksTabAll },
                                    containerColor = AppCardColor,
                                    bleed = 16.dp,
                                )

                                Spacer(Modifier.height(6.dp))

                                // 星期筛选
                                Text(strings.scWeekday, style = DzhzTheme.type.note, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(6.dp))
                                // 再点一次选中的那天就是不限
                                NumberGrid(
                                    weekdayChars(strings), { it + 1 == selectedWeekday },
                                    { selectedWeekday = if (it + 1 == selectedWeekday) 0 else it + 1 }, single = true,
                                )

                                Spacer(Modifier.height(12.dp))

                                // 节次筛选
                                val from = selectedStartSection.takeIf { it > 0 } ?: 1
                                val to = selectedEndSection.takeIf { it > 0 } ?: 14
                                Row {
                                    Text(strings.scSectionRange, Modifier.weight(1f), style = DzhzTheme.type.note, fontWeight = FontWeight.Medium)
                                    Text(if (from == 1 && to == 14) strings.scUnlimited else strings.scSectionRangeVal(from.toString(), to.toString()), style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
                                }
                                AppRangeSlider(from.toFloat()..to.toFloat(), {
                                    val a = it.start.roundToInt(); val b = it.endInclusive.roundToInt()
                                    selectedStartSection = if (a == 1) 0 else a
                                    selectedEndSection = if (b == 14) 0 else b
                                }, valueRange = 1f..14f, steps = 12)

                                Spacer(Modifier.height(12.dp))

                                // 校公选课筛选。**这一端筛不了就整块不出现**
                                // （campus-api 不放行这两个条件，见 SchoolCourseSource 的能力开关）
                                if (source.supportsElectiveFilter) {
                                Text(strings.scCourseType, style = DzhzTheme.type.note, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(6.dp))
                                val electiveChoices = listOf(null, true, false)
                                AppSegmentedTabs(
                                    tabs = listOf(strings.customWeeksTabAll, strings.scElectivePublic, strings.scElectiveNonPublic),
                                    selectedTabIndex = electiveChoices.indexOf(isPublicElectiveFilter),
                                    onTabSelected = {
                                        isPublicElectiveFilter = electiveChoices[it]
                                        if (isPublicElectiveFilter != true) selectedElectiveCat = ""
                                    },
                                    compact = true,
                                )

                                // 公选课类别
                                AnimatedVisibility(isPublicElectiveFilter == true) {
                                    Column {
                                        Spacer(Modifier.height(12.dp))
                                        Text(strings.scElectiveCategory, style = DzhzTheme.type.note, fontWeight = FontWeight.Medium)
                                        val categoryNames = vm.electiveCategories.associate { it.code to it.name }
                                        AppChipTabRow(
                                            options = listOf("") + categoryNames.keys,
                                            selected = selectedElectiveCat,
                                            onSelect = { selectedElectiveCat = it },
                                            label = { categoryNames[it] ?: strings.customWeeksTabAll },
                                            containerColor = AppCardColor,
                                            bleed = 16.dp,
                                        )
                                    }
                                }
                                }
                            }
                        }

                        Spacer(Modifier.height(12.dp))

                        // 搜索按钮
                        PillButton(
                            strings.scActionSearch,
                            onClick = { doSearch() },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = selectedTermCode.isNotBlank(),
                            primary = true,
                            phase = if (vm.isSearching) ButtonPhase.Busy else ButtonPhase.Idle,
                            busyText = strings.scSearching,
                        )
                    }
                }
            }

            // ── 搜索结果统计 ──
            vm.result?.let { r ->
                fullLineItem(key = "result_stats") {
                    Text(
                        strings.scResultTotal(r.totalSize) + if (r.totalPages > 1) strings.scResultPages(r.pageNumber.toString(), r.totalPages.toString()) else "", Modifier.padding(horizontal = 4.dp),
                        DzhzTheme.colors.muted, style = DzhzTheme.type.note,
                    )
                }
            }

            // ── 搜索错误 ──
            if (vm.searchError != null) {
                fullLineItem(key = "search_error") {
                    ErrorState(vm.searchError.orEmpty(), onRetry = { vm.retry() })
                }
            }

            // ── 搜索中/空状态 ──
            if (vm.isSearching && vm.result == null) {
                fullLineItem(key = "loading") {
                    LoadingState(strings.scQuerying)
                }
            }

            // ── 课程列表 ──
            vm.result?.let { r ->
                if (r.courses.isEmpty() && !vm.isSearching) {
                    fullLineItem(key = "empty") {
                        EmptyState(strings.scEmptyTitle, strings.scEmptySubtitle, Icons.Default.SearchOff)
                    }
                }

                items(r.courses, key = { it.teachingClassId.ifBlank { "${it.courseCode}_${it.sectionNumber}" } }) { course ->
                    CourseCard(course = course, onClick = { detailCourse = course })
                }

                // ── 分页控制 ──
                if (r.totalPages > 1) {
                    fullLineItem(key = "pagination") {
                        PaginationBar(
                            currentPage = r.pageNumber,
                            totalPages = r.totalPages,
                            isSearching = vm.isSearching,
                            onPageChange = vm::goToPage
                        )
                    }
                }
            }

            // 底部间距
            fullLineItem(key = "bottom_spacer") {
                Spacer(Modifier.height(32.dp))
            }
        }

        // 必须在 Scaffold 的 content 内（且在 LazyColumn 之外——item{} 不是 composable 上下文），
        // 否则 RoundSheet 拿不到 Scaffold 提供的宿主，静默不显示。
    // ── 课程详情 BottomSheet ──
    detailCourse?.let { course ->
        CourseDetailSheet(
            course = course,
            onDismiss = { detailCourse = null }
        )
    }
    }

}

// ── 课程卡片 ────────────────────────────────

@Composable
private fun CourseCard(course: SchoolCourse, onClick: () -> Unit) {
    val strings = com.xjtu.toolbox.schedule.l10n.ScheduleStrings.current
    SolidCard(Modifier.fillMaxWidth(), onClick = onClick) {
        Column(Modifier.padding(16.dp)) {
            // 标题行
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        course.courseName,
                        style = DzhzTheme.type.small.strong,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        strings.scSectionNumber(course.courseCode, course.sectionNumber),
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted
                    )
                }
                Spacer(Modifier.width(8.dp))
                // 学分标签
                Tag(strings.scCreditTag(course.credit.toString()))
            }

            Spacer(Modifier.height(10.dp))

            // 教师 + 单位
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Person, null, Modifier.size(14.dp), tint = DzhzTheme.colors.muted)
                Spacer(Modifier.width(4.dp))
                Text(
                    course.teacher.ifBlank { strings.scUnknown },
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(Modifier.width(12.dp))
                Icon(Icons.Default.Business, null, Modifier.size(14.dp), tint = DzhzTheme.colors.muted)
                Spacer(Modifier.width(4.dp))
                Text(
                    course.department.ifBlank { "-" },
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // 时间地点
            if (course.scheduleLocation.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.Top) {
                    Icon(Icons.Default.Schedule, null, Modifier.size(14.dp), tint = DzhzTheme.colors.muted)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        course.scheduleLocation,
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.ink,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // 底部：选课/容量
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 校区 + 类型标签
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (course.campus.isNotBlank()) {
                        Tag(course.campus)
                    }
                    if (course.isPublicElective && course.electiveCategory.isNotBlank()) {
                        Tag(course.electiveCategory)
                    }
                }

                // 选课人数 / 容量。**这一端不知道就不画**：campus-api 对人数类字段
                // 刻意不投影（语义未证实），拿 0/0 冒充比不显示更糟。
                val fillRatio = course.fillRatio
                if (fillRatio != null) {
                    Text(
                        "${course.enrollCount}/${course.capacity}", style = DzhzTheme.type.note,
                        color = if (fillRatio >= 1f) DzhzTheme.colors.danger else DzhzTheme.colors.muted,
                    )
                }
            }
        }
    }
}

// ── 分页控件 ────────────────────────────────

@Composable
private fun PaginationBar(
    currentPage: Int,
    totalPages: Int,
    isSearching: Boolean,
    onPageChange: (Int) -> Unit
) {
    SolidCard(Modifier.fillMaxWidth(), padding = PaddingValues(12.dp)) {
        // -1 是省略号，选不了
        val visiblePages = getVisiblePages(currentPage, totalPages)
        NumberGrid(
            visiblePages.map { if (it == -1) "..." else "$it" },
            isSelected = { visiblePages[it] == currentPage },
            onClick = { visiblePages[it].let { page -> if (page != currentPage) onPageChange(page) } },
            columns = visiblePages.size,
            single = true,
            enabled = { visiblePages[it] != -1 && !isSearching },
        )
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(12.dp)) {
            val strings = com.xjtu.toolbox.schedule.l10n.ScheduleStrings.current
            PillButton(
                strings.scPrevPage, { if (currentPage > 1) onPageChange(currentPage - 1) }, Modifier.weight(1f),
                small = true, enabled = currentPage > 1 && !isSearching,
            )
            PillButton(
                strings.scNextPage, { if (currentPage < totalPages) onPageChange(currentPage + 1) }, Modifier.weight(1f),
                small = true, enabled = currentPage < totalPages && !isSearching,
            )
        }
    }
}

private fun getVisiblePages(current: Int, total: Int): List<Int> {
    if (total <= 7) return (1..total).toList()
    val pages = mutableListOf<Int>()
    pages.add(1)
    if (current > 3) pages.add(-1) // ...
    val start = (current - 1).coerceAtLeast(2)
    val end = (current + 1).coerceAtMost(total - 1)
    for (i in start..end) pages.add(i)
    if (current < total - 2) pages.add(-1)
    pages.add(total)
    return pages
}

// ── 课程详情 BottomSheet ────────────────────

@Composable
private fun CourseDetailSheet(
    course: SchoolCourse,
    onDismiss: () -> Unit
) {
    BackHandler { onDismiss() }

    val showSheet = remember { mutableStateOf(true) }

    RoundSheet(
        show = showSheet.value,
        // 默认 insideMargin 已含 24dp 横向内边距，内容里再加一层就成了 48dp。
        // 收到 16dp 并让内容自身不再加横向 padding，和列表页的边距对齐。
        sideMargin = 16.dp,
        onDismissRequest = { showSheet.value = false; onDismiss() }
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .overScrollVertical()
                .verticalScroll(rememberScrollState()).tabContentBottomPadding()
                .navigationBarsPadding()
        ) {
            SolidCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        course.courseName,
                        style = DzhzTheme.type.title,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(4.dp))
                    val strings = com.xjtu.toolbox.schedule.l10n.ScheduleStrings.current
                    Text(
                        strings.scSectionNumber(course.courseCode, course.sectionNumber),
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted
                    )
                    Text(
                        listOf(course.teacher.ifBlank { strings.scTeacherUnknown }, course.department).filter { it.isNotBlank() }.joinToString(" · "),
                        style = DzhzTheme.type.small,
                        color = DzhzTheme.colors.ink,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    Spacer(Modifier.height(4.dp))
                    StatTiles(
                        listOfNotNull(
                            StatItem(strings.scStatCredit, "${course.credit}"),
                            course.totalHours?.let { StatItem(strings.scStatTotalHours, "${it.toInt()}") },
                            // 容量/人数这一端不知道就不显示这一栏（campus-api 不投影人数类字段）
                            course.remaining?.let { remaining ->
                                StatItem(
                                    strings.scStatRemaining,
                                    "$remaining",
                                    when {
                                        remaining <= 0 -> DzhzTheme.colors.danger
                                        remaining <= 5 -> SemanticColors.current.warning.foreground
                                        else -> Color.Unspecified
                                    },
                                )
                            },
                        ),
                        plain = true,
                    )
                    CapacityBar(course)
                    HoursBar(course)
                    // 零碎信息收成一行标签 + 一行脚注，放在同一张卡的末尾
                    val tags = listOfNotNull(
                        if (course.isPublicElective) strings.scTagPublicElective + course.electiveCategory.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty() else null,
                        course.className.takeIf { it.isNotBlank() },
                    )
                    if (tags.isNotEmpty()) {
                        androidx.compose.foundation.layout.FlowRow(
                            Modifier.fillMaxWidth().padding(top = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) { tags.forEach { Tag(it) } }
                    }
                    if (course.teachingClassId.isNotBlank()) {
                        Text(
                            strings.scTeachingClassId(course.teachingClassId),
                            style = DzhzTheme.type.note,
                            color = DzhzTheme.colors.muted,
                            modifier = Modifier.padding(top = 10.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            DetailCard {
                val strings = com.xjtu.toolbox.schedule.l10n.ScheduleStrings.current
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(strings.scTimeLocation, style = DzhzTheme.type.small, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Text(course.campus.ifBlank { strings.scCampusUnknown }, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
                }
                Spacer(Modifier.height(4.dp))
                if (course.scheduleLocation.isBlank()) {
                    Text(strings.scNoScheduleInfo, style = DzhzTheme.type.small, color = DzhzTheme.colors.muted, modifier = Modifier.padding(vertical = 5.dp))
                }
                course.scheduleLocation.split(",")
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .forEach { slot ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 5.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Dot(DzhzTheme.colors.accent, Modifier.padding(top = 6.dp), size = 6.dp)
                                Spacer(Modifier.width(10.dp))
                                Text(slot, style = DzhzTheme.type.small)
                            }
                        }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

/** 一条分段横条 + 下面一行图例：选课人数（男/女占容量）、学时构成都用它。 */
@Composable
private fun SegmentBar(title: String, trailing: String, segments: List<Triple<String, Float, Color>>, total: Float) {
    val cs = DzhzTheme.colors
    Column(Modifier.padding(top = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = DzhzTheme.type.note, fontWeight = FontWeight.Medium, color = cs.ink, modifier = Modifier.weight(1f))
            Text(trailing, style = DzhzTheme.type.note, color = cs.muted)
        }
        Spacer(Modifier.height(6.dp))
        SegmentedBar(
            segments.map { (_, value, color) -> value to color } + ((total - segments.sumOf { it.second.toDouble() }.toFloat()).coerceAtLeast(0f) to Color.Transparent),
            height = 8.dp,
        )
        Legend(
            segments.filter { it.second > 0f }.map { (label, value, color) -> LegendItem("$label ${value.toInt()}", color) },
            Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
private fun CapacityBar(course: SchoolCourse) {
    // 这一端不知道容量就不画
    val capacity = course.capacity ?: return
    val enrolled = course.enrollCount ?: return
    if (capacity <= 0) return
    val ratio = enrolled.toFloat() / capacity
    val tight = when {
        ratio >= 0.95f -> DzhzTheme.colors.danger
        ratio >= 0.8f -> SemanticColors.current.warning.foreground
        else -> DzhzTheme.colors.accent
    }
    val male = course.maleEnrollCount
    val female = course.femaleEnrollCount
    val strings = com.xjtu.toolbox.schedule.l10n.ScheduleStrings.current
    val segments = if (male != null && female != null && male + female > 0) {
        listOf(
            Triple(strings.scGenderMale, male.toFloat(), tight),
            Triple(strings.scGenderFemale, female.toFloat(), tight.copy(alpha = 0.45f)),
        )
    } else {
        listOf(Triple(strings.scEnrolled, enrolled.toFloat(), tight))
    }
    SegmentBar(strings.scEnrollmentTitle, "$enrolled / $capacity · ${(ratio * 100).toInt()}%", segments, maxOf(capacity, enrolled).toFloat())
}

/** 学时构成：授课 / 实验 / 实践占总学时多少。只有一种时不画条，头部的总学时已经说清了。 */
@Composable
private fun HoursBar(course: SchoolCourse) {
    val strings = com.xjtu.toolbox.schedule.l10n.ScheduleStrings.current
    val primary = DzhzTheme.colors.accent
    val parts = listOf(
        Triple(strings.scHoursLecture, (course.lectureHours ?: 0.0).toFloat(), primary),
        Triple(strings.scHoursLab, (course.labHours ?: 0.0).toFloat(), Color(0xFF26A69A)),
        Triple(strings.scHoursPractice, (course.practiceHours ?: 0.0).toFloat(), Color(0xFFFFA726)),
    )
    if (parts.count { it.second > 0f } < 2) return
    val total = parts.sumOf { it.second.toDouble() }.toFloat()
    SegmentBar(strings.scHoursTitle, course.weeklyHours?.takeIf { it > 0 }?.let { strings.scWeeklyHours(it.toString()) }.orEmpty(), parts, total)
}

@Composable
private fun DetailCard(content: @Composable ColumnScope.() -> Unit) =
    SolidCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 16.dp, vertical = 12.dp), content = content)

