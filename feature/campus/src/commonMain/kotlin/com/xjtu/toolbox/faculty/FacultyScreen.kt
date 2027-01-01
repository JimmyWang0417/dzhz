@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.xjtu.toolbox.faculty


import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.ui.components.SearchFromTop
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.theme.strong
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.FieldRow
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.AppFilterChip
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.lists.VerticalSectionDivider
import io.github.dzhz.ui.lists.SectionDivider
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.surface.ContinuousRoundedShape
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.ReportScrollPosition
import io.github.dzhz.ui.glass.rememberReportedScrollState
import io.github.dzhz.ui.glass.reportScrollToTopBar
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.page.ownsHorizontalDrag
import io.github.xjtudzhz.pinyin.matchesSearch
import io.github.dzhz.ui.motion.sharedText
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.ui.graphics.Shape
import io.github.dzhz.ui.motion.LocalSharedVisibilityScope
import io.github.dzhz.ui.motion.SharedAnimatedContent
import io.github.dzhz.ui.background.pageBackgroundColor
import io.github.dzhz.ui.motion.sharedContainer
import io.github.dzhz.ui.motion.sharedElementOf
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.PersonSearch
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.dzhz.ui.glass.tabContentPadding
import io.github.dzhz.ui.glass.tabContentBottomPadding
import io.github.dzhz.ui.fields.SearchField
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import io.github.dzhz.ui.overlay.RoundSheet
import io.github.dzhz.ui.feedback.overScrollVertical

/**
 * 教师主页检索。
 *
 * 数据分层原则（跟 [FacultyApi] 一致，UI 上不要打破）：
 * - 列表与名片的所有字段来自检索接口的 JSON，全校都有；
 * - 个人主页补充基本信息，并把简介、研究方向、招生等栏目的正文直接排进详情，其余栏目做成跳转胶囊；
 * - 主页打不开、站外地址时给「查看主页原网页」，让用户看学校的原样页面。
 *
 * @param onOpenUrl 交给上层路由到内置浏览器（Routes.BROWSER）
 */
@Composable
fun FacultyScreen(
    source: FacultySource,
    onBack: () -> Unit,
    onOpenUrl: (String) -> Unit,
    /** 照片槽位：尺寸、形状由调用处的 [Modifier] 给（列表是方角大图，详情是圆头像）。 */
    photo: @Composable (FacultyMember, Modifier) -> Unit = { member, modifier -> InitialsFacultyPhoto(member, modifier) },
) {
    val vm: FacultyViewModel = viewModel { FacultyViewModel(source) }
    val strings = CampusStrings.current
    com.xjtu.toolbox.ui.components.ReportToPidai(strings.facultyTitle, hint = strings.facultyPidaiHint) {
        vm.detail?.let { m ->
            return@ReportToPidai "正在看：${m.name}｜${m.collegeName}｜${m.proRank}｜${m.discipline}\n主页：${m.homepageUrl}" // l10n-ignore
        }
        buildString {
            append("筛选：${vm.college?.let { "学院 ${it.name}" } ?: "全部学院"}") // l10n-ignore
            vm.discipline?.let { append("｜学科 ${it.name}") } // l10n-ignore
            if (vm.proRank.isNotEmpty()) append("｜职称 ${vm.proRank}") // l10n-ignore
            append("｜共 ${vm.total} 位\n") // l10n-ignore
            vm.members.take(30).forEach { append("- ${it.name}｜${it.collegeName}｜${it.proRank}\n") }
        }
    }
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    val listState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    var picker by remember { mutableStateOf<PickerTarget?>(null) }
    val members = vm.members
    // 名片墙 / 列表两种排法（#944），记在本机
    val layoutPrefs = remember { com.xjtu.toolbox.platform.keyValueStore("faculty_prefs") }
    var asList by remember { mutableStateOf(layoutPrefs.getBoolean(KEY_AS_LIST, false)) }

    // 回到顶部单独一个 effect：放在查询成功的回调里时列表还没渲染（仍在转圈），scrollToItem 会一直挂起
    LaunchedEffect(vm.searchGeneration) {
        if (vm.searchGeneration > 0 && !vm.loading && members.isNotEmpty()) runCatching { listState.scrollToItem(0) }
    }
    // 触底加载下一页
    LaunchedEffect(listState, members.size) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index }
            .collect { last -> if (last != null && last >= members.size - 4) vm.loadMore() }
    }

    // 玻璃顶栏（经典风格下为 null，一切照旧），用法见 ui/glass/GlassTopBar.kt
    // 右栏常驻与否按本页实际宽度定：导航占掉一截后详情不够 360dp，就改回点名片进详情页（#1040）。
    // 选中的老师在 vm 里，宽窄来回切换时还是同一位
    io.github.dzhz.ui.adaptive.AdaptivePanes(
        paneWidth = FacultyListPaneWidth,
        minMainWidth = 360.dp,
        modifier = Modifier.fillMaxSize(),
    ) { isWide ->
    val narrowDetail = vm.detail.takeIf { !isWide }
    val listPage: @Composable () -> Unit = {
    PageScaffold(
        title = strings.facultyTitle,
        onBack = onBack,
        scrollBehavior = scrollBehavior,
        actions = {
            io.github.dzhz.ui.glass.GlassToolbarActionButton(onClick = {
                asList = !asList
                layoutPrefs.putBoolean(KEY_AS_LIST, asList)
            }) {
                Icon(
                    if (asList) Icons.Outlined.GridView else Icons.AutoMirrored.Outlined.ViewList,
                    contentDescription = if (asList) strings.facultyViewCards else strings.facultyViewList,
                )
            }
        },
    ) { page ->
        // 宽屏：左栏检索 + 列表，右栏常驻详情（点左边的老师直接换右边的内容，不再弹底部弹窗）。
        // 以前宽屏只是把整页限宽 720dp 居中，列表窄窄一条，两边空着。
        Row(
            Modifier
                
                
                .fillMaxSize()
                // 少了这一句 largeTitle 不会随滚动折叠——scrollBehavior 只是被创建、
                // 没有任何滚动源喂给它。项目里其他页面都是挂在内容顶层 Column 上。
        ) {
        Column(
            Modifier
                .then(if (isWide) Modifier.width(FacultyListPaneWidth) else Modifier.weight(1f))
                .fillMaxHeight()
        ) {
            // 搜索框和筛选条是列表的头两项，跟着列表滚到玻璃顶栏下面（宽屏时它们只属于左栏，
            // 挂进横跨两栏的顶栏不合适）。加载中 / 出错 / 没结果也是这个列表里的一项：
            // 每改一个字都会重新检索，要是那几种状态把列表换掉，搜索框跟着换位置就会丢焦点。
            val searchBar: @Composable () -> Unit = {
            SearchField(
                query = vm.nameQuery,
                onQueryChange = vm::changeName,
                label = strings.facultySearchHint,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
            )
            }

            // 筛选写成搜索框下一排可横滑的胶囊：学院▾ 学科▾ 职称▾，选过的用主题色写出值；有条件时末尾一颗「清除」。
            val filterBar: @Composable () -> Unit = {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .ownsHorizontalDrag().horizontalScroll(androidx.compose.foundation.rememberScrollState())
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(strings.facultyFilterCollege, vm.college?.name) { picker = PickerTarget.COLLEGE }
                    FilterChip(strings.facultyFilterDiscipline, vm.discipline?.name) { picker = PickerTarget.DISCIPLINE }
                    FilterChip(strings.facultyFilterRank, vm.proRank.ifBlank { null }) { picker = PickerTarget.PRO_RANK }
                    if (vm.college != null || vm.discipline != null || vm.proRank.isNotBlank()) {
                        FilterChip(strings.facultyFilterClear, null, trailing = false, onClick = vm::clearFilters)
                    }
                }
            }

            io.github.dzhz.ui.glass.ReportScrollPosition(listState, scrollBehavior)
            // 两列名片墙：照片在上、名字与职称在下，宽一点的屏自动多排几列
            val full: (androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope) -> androidx.compose.foundation.lazy.grid.GridItemSpan =
                { androidx.compose.foundation.lazy.grid.GridItemSpan(it.maxLineSpan) }
            // 列表排法也用这一个网格（单列）：滚动位置、触底加载、上报顶栏都是同一份，切换时不重来
            androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                columns = if (asList) androidx.compose.foundation.lazy.grid.GridCells.Fixed(1)
                    else androidx.compose.foundation.lazy.grid.GridCells.Adaptive(minSize = 150.dp),
                state = listState,
                modifier = Modifier.fillMaxSize().overScrollVertical(),
                contentPadding = tabContentPadding(PaddingValues(start = 12.dp, end = 12.dp, top = page.top, bottom = 24.dp)),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(key = "search", span = full) { searchBar() }
                item(key = "filter", span = full) { filterBar() }
                val stateBox: @Composable (@Composable () -> Unit) -> Unit = { body ->
                    Box(Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center) { body() }
                }
                when {
                    vm.loading -> item(key = "state", span = full) { stateBox { LoadingState(strings.facultyLoading) } }
                    vm.error != null -> item(key = "state", span = full) { stateBox { ErrorState(vm.error.orEmpty(), onRetry = vm::retry) } }
                    members.isEmpty() -> item(key = "state", span = full) {
                        stateBox {
                            EmptyState(
                                title = strings.facultyEmptyTitle,
                                subtitle = strings.facultyEmptySubtitle,
                                icon = Icons.Outlined.PersonSearch,
                            )
                        }
                    }
                    else -> {
                    item(key = "count", span = full) {
                        // 服务端 totalnum 对姓名检索是模糊计数，标注清楚免得用户以为漏了人
                        Text(
                            if (vm.nameQuery.isBlank()) strings.facultyCountAll(vm.total)
                            else strings.facultyCountSearch(vm.total),
                            style = DzhzTheme.type.note,
                            color = DzhzTheme.colors.muted,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                        )
                    }
                    items(members, key = { it.teacherId }) { member ->
                        if (asList) FacultyRow(member, photo) { vm.detail = member }
                        else FacultyTile(member, photo) { vm.detail = member }
                    }
                    if (vm.loadingMore) {
                        item(span = full) { LoadingState(strings.facultyLoadingMore) }
                    }
                    }
                }
            }
        }

        if (isWide) {
            VerticalSectionDivider()
            Box(Modifier.weight(1f).fillMaxHeight()) {
                // 宽屏选中的老师不算一层页面：返回直接退出教师主页，不先清右栏
                val picked = vm.detail
                if (picked != null) {
                    // 按老师分开记滚动位置：不 key 的话换一位老师还停在上一位滚到的地方，顶部被顶栏盖住
                    androidx.compose.runtime.key(picked.teacherId) {
                        FacultyDetailPane(
                            member = picked,
                            vm = vm,
                            onOpenUrl = onOpenUrl,
                            photo = photo,
                            topPadding = page.top,
                        )
                    }
                } else {
                    // 让出顶栏高度，否则提示贴在屏幕最上沿、压在顶栏那一层里
                    EmptyState(
                        title = strings.facultyWideEmptyTitle,
                        subtitle = strings.facultyWideEmptySubtitle,
                        icon = Icons.Outlined.PersonSearch,
                        modifier = Modifier.padding(top = page.top),
                    )
                }
            }
        }

        var lastPicker by remember { mutableStateOf(PickerTarget.COLLEGE) }
        picker?.let { lastPicker = it }
        val pickerTarget = lastPicker
        val pickerOptions = when (pickerTarget) {
            PickerTarget.COLLEGE -> vm.filters.colleges
            PickerTarget.DISCIPLINE -> vm.filters.disciplines
            PickerTarget.PRO_RANK -> vm.proRanks
                .mapIndexed { i, name -> FacultyOption(id = i + 1, name = name, depth = 0) }
        }
        OptionPickerSheet(
            show = picker != null,
            title = when (pickerTarget) {
                PickerTarget.COLLEGE -> strings.facultyPickCollege
                PickerTarget.DISCIPLINE -> strings.facultyPickDiscipline
                PickerTarget.PRO_RANK -> strings.facultyPickRank
            },
            options = pickerOptions,
            selected = when (pickerTarget) {
                PickerTarget.COLLEGE -> vm.college?.name
                PickerTarget.DISCIPLINE -> vm.discipline?.name
                PickerTarget.PRO_RANK -> vm.proRank.ifBlank { null }
            },
            // 职称候选来自已加载结果，翻页越多越全——说明一句，免得用户以为列表缺项
            hint = if (pickerTarget == PickerTarget.PRO_RANK)
                strings.facultyRankHint else "",
            onPick = { option ->
                when (pickerTarget) {
                    PickerTarget.COLLEGE -> vm.pickCollege(option)
                    PickerTarget.DISCIPLINE -> vm.pickDiscipline(option)
                    PickerTarget.PRO_RANK -> vm.pickProRank(option?.name.orEmpty())
                }
                picker = null
            },
            onDismiss = { picker = null },
        )
        }
    }
    }

    // 窄屏的详情是一层子页面：点名片，名片长成教师主页、证件照飞成页头的圆头像（一镜到底），返回时缩回原来那张名片。
    // 列表与详情是同一个 SharedAnimatedContent 的两页（见 ui/components/SharedTransitions.kt），只淡入淡出，飞的是名片。
    // 详情期间列表离开组合：滚动位置记在上面的 listState、筛选与结果在 vm 里，筛选条横滑这类可保存的状态
    // 由 listStates 留着，返回仍停在原位（#550）。宽屏详情在右栏，始终是列表这一页。
    val listStates = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    SharedAnimatedContent(
        targetState = narrowDetail,
        // 两页同时淡入淡出，中途都是半透明：垫一层页面底色，免得透出导航栈底下那页
        modifier = Modifier.fillMaxSize().background(pageBackgroundColor),
        contentKey = { it?.teacherId },
        onBack = if (narrowDetail != null) { { vm.detail = null } } else null,
        label = "FacultyDetail",
    ) { member ->
        if (member == null) {
            listStates.SaveableStateProvider("list") { listPage() }
        } else {
            // 吃掉空白处的点击：淡出途中的列表还在下面，不然会点到别的名片上
            Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } }) {
                androidx.compose.runtime.key(member.teacherId) {
                    FacultyDetailPage(member = member, vm = vm, onOpenUrl = onOpenUrl, photo = photo, onBack = { vm.detail = null })
                }
            }
        }
    }
    }
}

/** 双栏时左边检索与列表那一栏的宽度。 */
private val FacultyListPaneWidth = 420.dp

/*
 * 名片 → 教师主页的一镜到底用的两对键：整张名片 ↔ 详情整页（容器变形），证件照 ↔ 页头圆头像（原样飞过去）。
 * 只在窄屏的列表 ↔ 详情之间成对出现；宽屏右栏的详情不挂，免得和左边名片同键。
 */
private fun facultyCardKey(teacherId: Long) = "faculty-card-$teacherId"
private fun facultyPhotoKey(teacherId: Long) = "faculty-photo-$teacherId"
/** 名片上的名字飞成主页顶栏的大标题。 */
private fun facultyNameKey(teacherId: Long) = "faculty-name-$teacherId"

/** 名片的圆角，也是一镜到底途中整页的裁切形状。 */
private val FacultyCardShape = ContinuousRoundedShape(Corners.Card)

/**
 * 证件照在一镜到底途中的裁切：名片上是方角大图（0%），主页上是圆头像（50%），飞行时跟着所在这一页的进出渐变，
 * 起飞和落地都和原样一致，不会一出发就被裁成圆、或者方块突然出现在头像的位置上。
 * 飞行中只画目标那一端（sharedElement 的规则），所以两端各自从对方的形状长回自己的：[rest] 是停稳时的圆角，
 * [away] 是对方那一端的。不在共享过渡里（宽屏、桌面、预览）就是 [rest]。
 */
@Composable
private fun photoMorphShape(rest: Float, away: Float): Shape {
    val visibility = LocalSharedVisibilityScope.current ?: return RoundedCornerShape(CornerSize(rest))
    val percent by visibility.transition.animateFloat(
        // 与共享元素默认的位置动画同一档弹簧，形状和位置一起到
        transitionSpec = { spring(stiffness = Spring.StiffnessMediumLow) },
        label = "facultyPhotoCorner",
    ) { state -> if (state == EnterExitState.Visible) rest else away }
    return RoundedCornerShape(CornerSize(percent.coerceIn(0f, 50f)))
}

private enum class PickerTarget { COLLEGE, DISCIPLINE, PRO_RANK }

// ==================== 列表条目 ====================

/** 名片墙里的一张：方角证件照占上半，名字、身份一行、研究方向一行。 */
@Composable
private fun FacultyTile(member: FacultyMember, photo: @Composable (FacultyMember, Modifier) -> Unit, onClick: () -> Unit) {
    val strings = CampusStrings.current
    SolidCard(
        // 点开时这张名片长成教师主页（一镜到底）；挂在 Card 外面，底色和圆角都算在飞的那一块里
        modifier = Modifier.fillMaxWidth().sharedContainer(facultyCardKey(member.teacherId), FacultyCardShape),
        onClick = onClick,
        color = DzhzTheme.colors.card,
        padding = PaddingValues(),
    ) {
        // 证件照飞成详情页头的圆头像；平时圆角为 0，上沿的圆角仍由名片裁出
        photo(
            member,
            Modifier
                .sharedElementOf(facultyPhotoKey(member.teacherId))
                .clip(photoMorphShape(rest = 0f, away = 50f))
                .fillMaxWidth()
                .aspectRatio(4f / 5f),
        )
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                member.name,
                style = DzhzTheme.type.small.strong,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.sharedText(facultyNameKey(member.teacherId)),
            )
            val meta = buildList {
                if (member.proRank.isNotBlank()) add(member.proRank)
                if (member.isDoctoralTutor) add(strings.facultyDoctoralTutor) else if (member.isMasterTutor) add(strings.facultyMasterTutor)
            }
            // 三行信息位置固定（缺的留空），同一排的卡片才一样高
            Text(
                meta.joinToString(" · "),
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                member.researchDirections.take(2).joinToString("、").ifBlank { member.collegeName }, // l10n-ignore
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 列表里的一行（#944）：左边圆头像，右边名字、身份、研究方向。
 * 一镜到底的三个键和名片一样（整块、照片、名字）：头像飞成主页的圆头像、名字飞成大标题，两种排法都接得上。
 */
@Composable
private fun FacultyRow(member: FacultyMember, photo: @Composable (FacultyMember, Modifier) -> Unit, onClick: () -> Unit) {
    val strings = CampusStrings.current
    SolidCard(
        modifier = Modifier.fillMaxWidth().sharedContainer(facultyCardKey(member.teacherId), FacultyCardShape),
        onClick = onClick,
        color = DzhzTheme.colors.card,
        padding = PaddingValues(),
    ) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            // 两端都是圆的：停稳和对方那一端都取 50%
            photo(
                member,
                Modifier
                    .sharedElementOf(facultyPhotoKey(member.teacherId))
                    .clip(photoMorphShape(rest = 50f, away = 50f))
                    .size(52.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    member.name,
                    style = DzhzTheme.type.small.strong,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.sharedText(facultyNameKey(member.teacherId)),
                )
                val meta = buildList {
                    if (member.proRank.isNotBlank()) add(member.proRank)
                    if (member.isDoctoralTutor) add(strings.facultyDoctoralTutor) else if (member.isMasterTutor) add(strings.facultyMasterTutor)
                    if (member.collegeName.isNotBlank()) add(member.collegeName)
                }
                if (meta.isNotEmpty()) Text(
                    meta.joinToString(" · "),
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val directions = member.researchDirections.take(3).joinToString("、") // l10n-ignore
                if (directions.isNotBlank()) Text(
                    directions,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private const val KEY_AS_LIST = "as_list"

/** 筛选胶囊：没选时写类别名，选了写出选中的值（主题色），末尾 ▾ 表示能点开选。 */
@Composable
private fun FilterChip(label: String, value: String?, trailing: Boolean = true, onClick: () -> Unit) =
    AppFilterChip(value != null, onClick, value ?: label, Modifier.widthIn(max = 220.dp), opensMenu = trailing)

// ==================== 详情 ====================

/** 窄屏的教师详情子页：标准玻璃顶栏（大标题是老师姓名）+ 与宽屏右栏同一份内容。 */
@Composable
private fun FacultyDetailPage(
    member: FacultyMember,
    vm: FacultyViewModel,
    onOpenUrl: (String) -> Unit,
    photo: @Composable (FacultyMember, Modifier) -> Unit,
    onBack: () -> Unit,
) {
    var homepage by remember(member.teacherId) { mutableStateOf(vm.cachedHomepage(member)) }
    LaunchedEffect(member.teacherId) { homepage = vm.homepage(member) }
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    // 位置要报给顶栏：只靠嵌套滚动估，往下滑时估计值先归零，内容还压在顶栏下面模糊就没了
    val scroll = io.github.dzhz.ui.glass.rememberReportedScrollState(scrollBehavior)
    PageScaffold(
        // 整页就是名片长成的那一块（一镜到底的落点）；顶栏、页底色都在里面，第一帧就在，不等主页加载
        modifier = Modifier.sharedContainer(facultyCardKey(member.teacherId), FacultyCardShape),
        title = member.name,
        titleModifier = Modifier.sharedText(facultyNameKey(member.teacherId)),
        onBack = onBack,
        scrollBehavior = scrollBehavior,
    ) { page ->
        FacultyDetailBody(
            shown = member,
            homepage = homepage,
            onOpenUrl = onOpenUrl,
            photo = photo,
            sharedPhoto = true,
            modifier = Modifier
                .fillMaxSize()
                .reportScrollToTopBar(scroll, scrollBehavior)
                .verticalScroll(scroll)
                .overScrollVertical()
                
                
                .padding(horizontal = 16.dp)
                .padding(top = page.top + 8.dp, bottom = 24.dp)
                .navigationBarsPadding(),
        )
    }
}

/**
 * 宽屏右栏的教师详情：和底部弹窗同一份内容（[FacultyDetailBody]），只是常驻在右边，
 * 点左边列表换人时直接换内容，不用一次次拉起、收起弹窗。
 */
@Composable
private fun FacultyDetailPane(
    member: FacultyMember,
    vm: FacultyViewModel,
    onOpenUrl: (String) -> Unit,
    photo: @Composable (FacultyMember, Modifier) -> Unit,
    topPadding: androidx.compose.ui.unit.Dp,
) {
    var homepage by remember(member.teacherId) { mutableStateOf(vm.cachedHomepage(member)) }
    LaunchedEffect(member.teacherId) {
        homepage = vm.homepage(member)
    }
    Column(
        Modifier
            .fillMaxSize()
            .overScrollVertical()
            .verticalScroll(rememberScrollState()).tabContentBottomPadding()
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(topPadding + 12.dp))
        Text(
            member.name,
            style = DzhzTheme.type.large,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 12.dp),
        )
        FacultyDetailBody(shown = member, homepage = homepage, onOpenUrl = onOpenUrl, photo = photo)
        Spacer(Modifier.height(24.dp))
    }
}

/** 教师详情的内容本身，弹窗和宽屏右栏共用。 */
@Composable
private fun FacultyDetailBody(
    shown: FacultyMember,
    homepage: HomepageResult?,
    onOpenUrl: (String) -> Unit,
    photo: @Composable (FacultyMember, Modifier) -> Unit,
    /** 头像接名片证件照的一镜到底：只有窄屏详情页传 true，宽屏右栏和左边名片同屏，挂了会同键。 */
    sharedPhoto: Boolean = false,
    modifier: Modifier = Modifier,
) {
        val strings = CampusStrings.current
        Column(modifier) {
            SolidCard(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val avatar = if (sharedPhoto) {
                        Modifier
                            .sharedElementOf(facultyPhotoKey(shown.teacherId))
                            .size(64.dp)
                            .clip(photoMorphShape(rest = 50f, away = 0f))
                    } else {
                        Modifier.size(64.dp).clip(androidx.compose.foundation.shape.CircleShape)
                    }
                    photo(shown, avatar)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        val meta = buildList {
                            if (shown.proRank.isNotBlank()) add(shown.proRank)
                            if (shown.isDoctoralTutor) add(strings.facultyDoctoralTutor)
                            if (shown.isMasterTutor) add(strings.facultyMasterTutor)
                        }.ifEmpty { listOf(strings.facultyRoleTeacher) }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            meta.forEachIndexed { i, text ->
                                Tag(text)
                            }
                        }
                        if (shown.collegeName.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                shown.collegeName,
                                style = DzhzTheme.type.note,
                                color = DzhzTheme.colors.muted,
                            )
                        }
                        if (shown.englishName.isNotBlank()) {
                            Text(
                                shown.englishName,
                                style = DzhzTheme.type.note,
                                color = DzhzTheme.colors.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        // 检索接口带的研究方向是几个短词，放名片里当标签；主页的「研究方向」正文另起一段
                        if (shown.researchDirections.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                shown.researchDirections.forEach { Tag(it) }
                            }
                        }
                    }
                }
            }

            val profile = (homepage as? HomepageResult.Success)?.profile

            // JSON 字段优先——全校都有，比主页解析可靠
            val basics = buildList {
                add(strings.facultyFieldDiscipline to shown.discipline)
                add(strings.facultyFieldDegree to shown.degree)
                add(strings.facultyFieldEducation to shown.education)
                add(strings.facultyFieldUniversity to shown.graduatedUniversity)
                add(strings.facultyFieldJob to shown.job)
                add(strings.facultyFieldOffice to shown.officeLocation)
                add(strings.facultyFieldEmail to shown.email)
                add(strings.facultyFieldContact to shown.contact)
                add(strings.facultyFieldPhone to listOf(shown.phone, shown.mobilePhone)
                    .filter { it.isNotBlank() }.joinToString(" / "))
                add(strings.facultyFieldAddress to shown.address)
                add(strings.facultyFieldEntryTime to shown.entryTime)
            }.filter { it.second.isNotBlank() }.distinctBy { it.second }  // 联系方式常和邮箱填成同一个
            // 主页字段只补 JSON 没有的；名片上已有的（职称、单位、导师）和重复的值不再列一遍
            val extra = profile?.fields.orEmpty().toList().filter { (label, value) ->
                value.isNotBlank() && label !in HEADER_LABELS && basics.none { it.first == label || it.second == value }
            }
            val rows = basics + extra
            if (rows.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                SectionTitle(strings.facultySectionBasics)
                InfoCard { rows.forEach { (label, value) -> InfoRow(label, value) } }
            }

            val sections = profile?.sections.orEmpty().filter { it.paragraphs.isNotEmpty() }
            // 主页没有简介栏目时用检索接口带的简介顶上；主页的更全，有就用主页的
            if (shown.profile.isNotBlank() && sections.none { it.kind == SectionKind.INTRO }) {
                Spacer(Modifier.height(16.dp))
                ContentSection(strings.facultySectionIntro, listOf(shown.profile), url = null, truncated = false, onOpenUrl = onOpenUrl)
            }
            sections.forEach { section ->
                Spacer(Modifier.height(16.dp))
                ContentSection(section.title, section.paragraphs, section.url, section.truncated, onOpenUrl)
            }

            when (val result = homepage) {
                null -> Box(Modifier.fillMaxWidth().padding(top = 16.dp)) { LoadingState(strings.facultyHomepageLoading) }
                is HomepageResult.Unavailable -> HintText(strings.facultyHomepageUnavailable)
                is HomepageResult.External -> HintText(strings.facultyHomepageExternal)
                is HomepageResult.Error -> HintText(strings.facultyHomepageError(result.message))
                is HomepageResult.Success -> Unit
            }

            val more = remember(profile) { profile?.moreColumns().orEmpty() }
            if (more.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                SectionTitle(strings.facultySectionMore)
                ColumnChips(more, profile?.itemCounts.orEmpty(), onOpenUrl)
            }

            val openUrl = when (homepage) {
                is HomepageResult.External -> homepage.url
                is HomepageResult.Unavailable -> ""
                else -> shown.homepageUrl
            }
            if (openUrl.isNotBlank()) {
                Spacer(Modifier.height(20.dp))
                PillButton(strings.facultyOpenOriginal, { onOpenUrl(openUrl) }, Modifier.fillMaxWidth(), primary = true, tonal = true, icon = Icons.AutoMirrored.Outlined.OpenInNew)
            }
        }
}

// ==================== 选择器 ====================

/**
 * 长列表选择器。学科有 2293 项、学院 137 项，弹出菜单撑不住，
 * 所以用底部弹窗 + 关键词过滤；[FacultyOption.depth] 转成缩进保留原层级。
 */
@Composable
private fun OptionPickerSheet(
    show: Boolean,
    title: String,
    options: List<FacultyOption>,
    hint: String = "",
    /** 当前选中的那一项（名字）；null = 不限。弹窗里打勾，换一项直接点，不用先清除。 */
    selected: String? = null,
    onPick: (FacultyOption?) -> Unit,
    onDismiss: () -> Unit,
) {
    var keyword by remember { mutableStateOf("") }
    // 每次重新打开都从空关键词开始，否则上次筛「电气」的残留会让人以为列表缺项
    LaunchedEffect(show) { if (show) keyword = "" }

    val filtered = remember(options, keyword) {
        val k = keyword.trim()
        val visible = options.filterNot { it.isUnlimited }
        if (k.isEmpty()) visible else visible.filter { it.name.matchesSearch(k) }
    }

    RoundSheet(
        halfFirst = false,
        show = show,
        title = title,
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp)) {
            if (hint.isNotBlank()) {
                Text(
                    hint,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            SearchField(
                query = keyword,
                onQueryChange = { keyword = it },
                label = CampusStrings.current.facultyPickerSearch,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            val listState = rememberLazyListState()
            SearchFromTop(listState, keyword, filtered)
            LazyColumn(
                modifier = Modifier.heightIn(max = 420.dp).overScrollVertical(),
                state = listState,
            ) {
                item {
                    PickerRow(CampusStrings.current.facultyPickerUnlimited, chosen = selected == null, indent = 0.dp) { onPick(null) }
                    SectionDivider(0.dp, 0.dp)
                }
                items(filtered, key = { it.id }) { option ->
                    // depth 是服务端 `|--` 前缀的字符数，除以 2 换算成层级
                    PickerRow(option.name, chosen = option.name == selected, indent = (option.depth / 2 * 14).dp) { onPick(option) }
                }
            }
        }
    }
}

@Composable
private fun PickerRow(text: String, chosen: Boolean, indent: androidx.compose.ui.unit.Dp, onClick: () -> Unit) = ListRow(
    text, contentPadding = PaddingValues(start = indent + 8.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
    trailing = if (chosen) ({ Icon(Icons.Default.Check, CampusStrings.current.facultyPickerSelectedDesc, Modifier.size(18.dp), tint = DzhzTheme.colors.accent) }) else null,
    onClick = onClick,
)

// ==================== 细粒度组件 ====================

/**
 * 详情页的分区容器。
 *
 * 之前所有信息都直接平铺在弹窗背景上，标题和内容没有视觉分组，
 * 越往下越像一张流水账。收进卡片后每个分区自成一块，扫视时层级清楚。
 */
@Composable
private fun InfoCard(content: @Composable ColumnScope.() -> Unit) {
    SolidCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), content = content)
    }
}

@Composable
private fun SectionTitle(text: String, action: String? = null, onAction: (() -> Unit)? = null) {
    val ink = DzhzTheme.colors.ink
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            style = DzhzTheme.type.small.strong,
            fontWeight = FontWeight.Bold,
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (action != null && onAction != null) {
            TextLink(action, onAction, chevron = true, color = ink)
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) =
    // 邮箱、电话、地址常要复制，能选字
    FieldRow(label, value, Modifier.padding(vertical = 7.dp), selectable = true)

/** 名片上已经展示的主页字段，基本信息卡里不再重复 */
private val HEADER_LABELS = setOf("性别", "职称", "所在单位", "博士生导师", "硕士生导师", "个人主页") // l10n-ignore

/** 收起时最多露出的字数：大约四五行，够看出这段在讲什么 */
private const val COLLAPSED_CHARS = 160

/**
 * 一段主页正文：标题右侧「原页面」跳去学校页面；正文分段排，长的先露出开头，点「展开」看全部。
 * 可以长按选中复制（邮箱、电话常在这里）。
 */
@Composable
private fun ContentSection(
    title: String,
    paragraphs: List<String>,
    url: String?,
    truncated: Boolean,
    onOpenUrl: (String) -> Unit,
) {
    var expanded by remember(title, url) { mutableStateOf(false) }
    var clipped by remember(title, url) { mutableStateOf(false) }
    // 收起时按字数取前几段，最后一段再用行数兜底，避免一大段不分行的正文撑满屏
    val visible = remember(paragraphs, expanded) {
        if (expanded) paragraphs else {
            var used = 0
            paragraphs.takeWhile { p -> (used < COLLAPSED_CHARS).also { used += p.length } }.ifEmpty { paragraphs.take(1) }
        }
    }
    val hasMore = visible.size < paragraphs.size || clipped
    val strings = CampusStrings.current
    SectionTitle(title, action = url?.let { strings.facultySectionSourcePage }, onAction = url?.let { { onOpenUrl(it) } })
    InfoCard {
        androidx.compose.foundation.text.selection.SelectionContainer {
            Column(
                Modifier.fillMaxWidth().padding(vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                visible.forEachIndexed { i, p ->
                    Text(
                        p,
                        style = DzhzTheme.type.small,
                        color = DzhzTheme.colors.ink,
                        lineHeight = 22.sp,
                        maxLines = if (!expanded && i == visible.lastIndex) 5 else Int.MAX_VALUE,
                        overflow = TextOverflow.Ellipsis,
                        onTextLayout = { if (!expanded && i == visible.lastIndex) clipped = it.hasVisualOverflow },
                    )
                }
            }
        }
        if (hasMore || expanded) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                TextLink(if (expanded) strings.facultyCollapse else strings.facultyExpandAll, { expanded = !expanded }, expanded = expanded)
                if (expanded && truncated && url != null) {
                    TextLink(strings.facultyTruncatedNote, { onOpenUrl(url) })
                }
            }
        }
    }
}

/** 没内嵌正文的栏目排成一排胶囊，点了去学校页面；系统列表带上条数；太多时先露 8 个。 */
@Composable
private fun ColumnChips(columns: List<FacultyColumn>, counts: Map<Long, Int>, onOpenUrl: (String) -> Unit) {
    val strings = CampusStrings.current
    var all by remember(columns) { mutableStateOf(false) }
    val shown = if (all || columns.size <= 9) columns else columns.take(8)
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        shown.forEach { column ->
            LinkChip(SectionKind.cleanTitle(column.displayName), count = counts[column.columnId]) { onOpenUrl(column.url) }
        }
        if (shown.size < columns.size) {
            LinkChip(strings.facultyMoreColumns(columns.size - shown.size), accent = true) { all = true }
        }
    }
}

@Composable
private fun LinkChip(text: String, count: Int? = null, accent: Boolean = false, onClick: () -> Unit) =
    PillButton(if (count != null) "$text  $count" else text, onClick, Modifier.widthIn(max = 240.dp), small = true, tonal = accent)

@Composable
private fun HintText(text: String) {
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(
            text,
            style = DzhzTheme.type.note,
            color = DzhzTheme.colors.muted,
        )
    }
}
