package com.xjtu.toolbox.ss

import io.github.dzhz.ui.controls.ButtonPhase
import io.github.dzhz.ui.lists.PageList
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.overlay.AppDropdownMenu
import io.github.dzhz.ui.fields.SearchField
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.media.PictureState
import io.github.dzhz.ui.media.PictureBox
import io.github.dzhz.ui.controls.AppFilterChip
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.feedback.LoadingArc
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.produceState
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.rememberCoroutineScope
import io.github.dzhz.ui.overlay.RoundDialog
import kotlinx.coroutines.launch
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.campus.l10n.CampusStringsTable
import com.xjtu.toolbox.lms.htmlToPlainText
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.feedback.DropRefresh
import io.github.dzhz.ui.page.AppTabPager
import io.github.dzhz.ui.page.DockedPageTabs
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.FullPageState
import io.github.dzhz.ui.motion.SkeletonList
import io.github.dzhz.ui.lists.stableLazyListKeys
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.glassTop
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import com.xjtu.toolbox.util.nowOnCampus
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.overlay.RoundSheet

/** 智慧社区活动（#465）：找活动、一键报名 / 取消、现场签到签退、我的报名。附件 / 团体报名跳网页。 */
@Composable
fun SsActivityScreen(
    source: SsActivitySource,
    onBack: () -> Unit,
    onOpenWeb: (String) -> Unit,
    /** 当前位置（WGS84 纬度, 经度）；null = 这一端没有定位，要定位的活动只能去手机上签到。 */
    locate: (suspend () -> Pair<Double, Double>?)? = null,
) {
    val vm: SsActivityViewModel = viewModel { SsActivityViewModel(source, com.xjtu.toolbox.cache.savedPages(source)) }
    val authExpiry = LocalAuthExpiry.current
    LaunchedEffect(vm) { vm.authExpired.collect { authExpiry.onAuthExpired(AppRoute.SsActivity, hasContent = { vm.activities.isNotEmpty() || !vm.mine.isNullOrEmpty() }, onBack) } }
    LaunchedEffect(vm.toast) {
        vm.toast?.let {
            com.xjtu.toolbox.platform.showBriefMessage(it)
            vm.toast = null
        }
    }
    val strings = CampusStrings.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(tab) { if (tab == 1 && vm.mine == null) vm.loadMine() }
    val tabs = listOf(strings.ssTabActivities, strings.ssTabMine)
    com.xjtu.toolbox.ui.components.ReportToPidai(strings.ssActivityTitle, hint = strings.ssActivityPidaiHint) {
        com.xjtu.toolbox.ui.components.pidaiSnapshot { // l10n-ignore
            vm.detail?.let { d ->
                note("正在查看活动详情：${d.base.title}｜${d.base.org}｜时间 ${d.base.start} ~ ${d.base.end}｜地点 ${d.place}｜积分 ${d.base.points}｜${if (d.applied) "已报名" else "未报名"}") // l10n-ignore
            }
            if (tab == 1) {
                filter("页面", "我的报名") // l10n-ignore
                val mineList = vm.mine.orEmpty()
                section("我的报名", mineList, max = 25) { "${it.title}｜${it.activityStatus}｜审核 ${it.review}｜${it.start}" } // l10n-ignore
            } else {
                filter("页面", if (vm.groupProof) "集体活动" else "活动列表") // l10n-ignore
                filter("搜索", vm.keyword) // l10n-ignore
                section("活动", vm.activities, max = 25) { "${it.title}｜${it.status.label}｜${it.start}｜积分 ${it.points}" } // l10n-ignore
            }
        }
    }
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    // 网页上办完（或取消）报名回来，重拉详情与「我的报名」
    val openWeb: (String) -> Unit = { url -> vm.markWebPending(); onOpenWeb(url) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { vm.refreshAfterWeb() }
    PageScaffold(
        title = strings.ssActivityTitle,
        subtitle = if (tab == 0) com.xjtu.toolbox.cache.savedSubtitle(vm.savedAt, updating = vm.loading || vm.refreshing)
        else com.xjtu.toolbox.cache.savedSubtitle(vm.mineSavedAt, updating = vm.mineError == null),
        onBack = onBack,
        scrollBehavior = scrollBehavior,
        bottomContent = {
            DockedPageTabs(tabs = tabs, selectedTabIndex = tab, onTabSelected = { tab = it }) 
        },
    ) { page ->
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()) {
                AppTabPager(pageCount = 2, selectedTabIndex = tab, onTabSelected = { tab = it }, modifier = Modifier.fillMaxSize()) { tabIndex ->
                    val listPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp + page.top, bottom = 16.dp)
                    if (tabIndex == 0) {
                        DropRefresh(
                            refreshing = vm.refreshing,
                            onRefresh = { vm.reload(silent = true) },
                            scrollBehavior = scrollBehavior,
                            topPadding = page.top,
                            modifier = Modifier.fillMaxSize(),
                        ) { ActivityList(vm, listPadding, page.top) }
                    } else {
                        // 和「活动」页一样套下拉刷新：它同时把列表滚动接给顶栏，大标题才收得起来
                        DropRefresh(
                            refreshing = vm.mineRefreshing,
                            onRefresh = { vm.loadMine(refresh = true) },
                            scrollBehavior = scrollBehavior,
                            topPadding = page.top,
                            modifier = Modifier.fillMaxSize(),
                        ) { MineList(vm, listPadding, page.top) }
                    }
                }
            }
        }
        // 必须在 Scaffold 内容里：对话框的宿主由页面骨架提供，放外面不显示
        ActivitySheet(vm, locate, openWeb)
    }
}

@Composable
private fun ActivityList(vm: SsActivityViewModel, padding: PaddingValues, glassTop: androidx.compose.ui.unit.Dp) {
    val strings = CampusStrings.current
    val listState = io.github.dzhz.ui.glass.rememberReportedLazyListState()
    PageList(state = listState, contentPadding = padding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(key = "search") {
            Column {
                SearchField(vm.keyword, { vm.keyword = it }, label = strings.ssSearchLabel, onSearch = { vm.search() })
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppFilterChip(vm.groupProof, { if (vm.groupProof) vm.sortBy(vm.order) else vm.showGroupProof() }, strings.ssFilterGroupProof)
                    Spacer(Modifier.weight(1f))
                    val orders = listOf(SsActivityOrder.TIME to strings.ssSortTime, SsActivityOrder.HOT to strings.ssSortHot, SsActivityOrder.POINTS to strings.ssSortPoints)
                    var sorting by remember { mutableStateOf(false) }
                    Box {
                        AppFilterChip(sorting, { sorting = true }, orders.first { it.first == vm.order }.second, opensMenu = true)
                        AppDropdownMenu(sorting, { sorting = false }) { orders.forEach { (order, label) -> check(label, vm.order == order) { vm.sortBy(order) } } }
                    }
                }
                if (vm.groupProof) Text(
                    strings.ssGroupProofHint,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
        when {
            vm.loading && vm.savedAt == null -> item(key = "loading") { SkeletonList(Modifier.fillMaxWidth().height(400.dp)) }
            vm.error != null -> item(key = "error") {
                ErrorState(message = vm.error.orEmpty(), onRetry = { vm.reload() }, modifier = Modifier.fillMaxWidth().height(320.dp))
            }
            vm.activities.isEmpty() -> item(key = "empty") {
                EmptyState(title = strings.ssEmptyTitle, subtitle = strings.ssEmptySubtitle, modifier = Modifier.fillMaxWidth().height(320.dp))
            }
            else -> {
                items(vm.activities, key = { "activity:${it.id}" }) { a ->
                    LaunchedEffect(a.id) { vm.prefetch(a.id) }
                    ActivityCard(a, vm, vm.cardInfo[a.id]) { vm.open(a.id) }
                    // 更新期间翻不了页，更新完最后一条没变也要再试一次
                    if (a.id == vm.activities.last().id) LaunchedEffect(a.id, vm.endReached, vm.loading || vm.refreshing) { vm.loadMore() }
                }
                if (!vm.endReached) item(key = "more") {
                    Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) { LoadingArc(size = 24.dp) }
                }
            }
        }
    }
}

@Composable
private fun MineList(vm: SsActivityViewModel, padding: PaddingValues, glassTop: androidx.compose.ui.unit.Dp) {
    val strings = CampusStrings.current
    val mine = vm.mine
    when {
        vm.mineError != null -> FullPageState(Modifier.fillMaxSize().padding(top = glassTop)) {
            ErrorState(message = vm.mineError.orEmpty(), onRetry = { vm.loadMine() }, modifier = Modifier.fillMaxSize())
        }
        mine == null -> FullPageState(Modifier.fillMaxSize().padding(top = glassTop)) { SkeletonList(Modifier.fillMaxSize()) }
        mine.isEmpty() -> FullPageState(Modifier.fillMaxSize().padding(top = glassTop)) {
            EmptyState(title = strings.ssMineEmptyTitle, subtitle = strings.ssMineEmptySubtitle, modifier = Modifier.fillMaxSize())
        }
        else -> {
            // 重复报名也逐行展示；审核状态变化时仍保留该行的身份。
            val keys = remember(mine) {
                mine.stableLazyListKeys { "apply:${it.activityId}:${it.start}:${it.title}" }
            }
            PageList(contentPadding = padding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                itemsIndexed(mine, key = { index, _ -> keys[index] }) { _, m ->
                    SolidCard(
                        onClick = if (m.activityId.isNotBlank()) ({ vm.open(m.activityId) }) else null,
                        modifier = Modifier.fillMaxWidth(),
                        padding = PaddingValues(),
                    ) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Cover(m.cover, vm, Modifier.padding(end = 12.dp).size(width = 72.dp, height = 54.dp))
                            Column(Modifier.weight(1f)) {
                                Text(m.title, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    listOf(m.start, m.activityStatus, m.review).filter { it.isNotBlank() }.joinToString(" · "),
                                    style = DzhzTheme.type.note,
                                    color = DzhzTheme.colors.muted,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 站内封面（要带会话 cookie）：有地址就先占位，文字不会在图到了以后再被挤开；图到了淡入，缓存过的直接显示。 */
@Composable
private fun Cover(url: String?, vm: SsActivityViewModel, modifier: Modifier) {
    if (url == null) return
    val image by produceState(vm.cachedCover(url), url) { if (value == null) value = vm.cover(url) }
    PictureBox(if (image != null) PictureState.Ready else PictureState.Loading, modifier) {
        image?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize()) }
    }
}

/** 正文里明写的「集体活动 / 校级活动 / 院级活动」加粗染主题色。 */
@Composable
private fun highlightTagWords(text: String): AnnotatedString {
    val accent = DzhzTheme.colors.accent
    return remember(text, accent) {
        val pattern = Regex(EXPLICIT_TAG_WORDS.joinToString("|"))
        buildAnnotatedString {
            var last = 0
            pattern.findAll(text).forEach { m ->
                append(text, last, m.range.first)
                withStyle(SpanStyle(color = accent, fontWeight = FontWeight.Bold)) { append(m.value) }
                last = m.range.last + 1
            }
            append(text, last, text.length)
        }
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) = AppFilterChip(selected, onClick, label)

@Composable
private fun statusColor(s: SsActivityStatus) = when (s) {
    SsActivityStatus.ONGOING -> Color(0xFF2E9D5B)
    SsActivityStatus.UPCOMING -> DzhzTheme.colors.accent
    SsActivityStatus.ENDED -> DzhzTheme.colors.muted
}

@Composable
private fun StatusPill(s: SsActivityStatus) = Tag(s.label, color = statusColor(s))

@Composable
private fun Tag(text: String, highlight: Boolean) = Tag(text, color = if (highlight) DzhzTheme.colors.accent else Color.Unspecified)

@Composable
private fun ActivityCard(a: SsActivity, vm: SsActivityViewModel, info: SsActivityViewModel.CardInfo?, onClick: () -> Unit) {
    val strings = CampusStrings.current
    SolidCard(onClick = onClick, modifier = Modifier.fillMaxWidth(), padding = PaddingValues()) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Cover(a.cover, vm, Modifier.padding(end = 12.dp).size(width = 84.dp, height = 64.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Top) {
                Text(a.title, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                StatusPill(a.status)
            }
            Spacer(Modifier.height(6.dp))
            val meta = listOf(a.type, a.org).filter { it.isNotBlank() }.joinToString(" · ")
            if (meta.isNotBlank()) Text(meta, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // 详情（后台预取）到了用明写的标签；没到之前只能按标题推测
            val explicit = info?.explicitTags.orEmpty()
            val tags = explicit.map { it to true } + listOfNotNull(
                (strings.ssGuessedGroup to false).takeIf { a.likelyGroupProof && "集体活动" !in explicit }, // l10n-ignore
                (strings.ssNoApply to false).takeIf { (info?.needApply ?: a.needApply) == false },
            ) + listOf(a.nature, a.ability).filter { it.isNotBlank() }.map { it to false }
            if (tags.isNotEmpty()) FlowRow(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                tags.forEach { (label, confirmed) -> Tag(label, highlight = confirmed) }
            }
            Text(
                listOfNotNull(
                    a.start.takeIf { it.isNotBlank() },
                    strings.ssParticipantsCount(a.participants),
                    a.points.takeIf { it.isNotBlank() && it != "0" }?.let { strings.ssPointsValue(it) },
                ).joinToString(" · "),
                style = DzhzTheme.type.note, color = DzhzTheme.colors.muted,
            )
        }
        }
    }
}

/** 需定位签到时不能签的原因；null = 在范围内。签到点读不出来就请用户去官方页，不放行。 */
private fun signLocationBlocker(d: SsActivityDetail, here: Pair<Double, Double>?, strings: CampusStringsTable): String? {
    val spot = d.signSpot
    val radius = d.signRadiusMeters
    if (spot == null || radius == null) return strings.ssSignNoSpot
    if (here == null) return strings.ssSignNoLocation
    if (SsSignRange.withinSignRange(here, spot, radius)) return null
    return strings.ssSignOutOfRange(SsSignRange.signDistanceMeters(here, spot).toInt(), radius)
}

@Composable
private fun ActivitySheet(vm: SsActivityViewModel, locate: (suspend () -> Pair<Double, Double>?)?, onOpenWeb: (String) -> Unit) {
    val strings = CampusStrings.current
    val common = CommonStrings.current
    var signing by remember { mutableStateOf(false) }
    var withdrawing by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val d = vm.detail
    // 需定位的活动和官方页同一条规则：先用手机真实定位确认人在签到范围内，再让输验证码
    fun startSign(detail: SsActivityDetail) {
        code = ""
        if (!detail.locationRequired) { signing = true; return }
        if (locate == null) { vm.toast = strings.ssSignNoLocationHost; return }
        scope.launch {
            vm.toast = strings.ssLocating
            val blocker = signLocationBlocker(detail, locate(), strings)
            if (blocker == null) signing = true else vm.toast = blocker
        }
    }
    RoundSheet(vm.detailId?.let { ShownActivity(it, d, vm.detailError) }, { vm.close() }, title = { it.detail?.base?.title ?: strings.ssDetailTitleFallback }) { shown ->
        Column(Modifier.navigationBarsPadding().padding(bottom = 12.dp)) {
            when {
                shown.error != null -> ErrorState(shown.error, onRetry = { vm.open(shown.id) }, compact = true)
                shown.detail == null -> LoadingState(message = null, compact = true)
                else -> DetailBody(shown.detail, vm, onOpenWeb, onSign = { startSign(shown.detail) }, onWithdraw = { withdrawing = true })
            }
        }
    }
    RoundDialog(show = withdrawing, title = strings.ssDialogCancelTitle, summary = strings.ssDialogCancelSummary, onDismissRequest = { withdrawing = false }) {
        DialogButtons(strings.ssBtnCancelApply, { withdrawing = false; vm.cancel() }, cancel = strings.ssDialogCancelKeep, onCancel = { withdrawing = false }, danger = true)
    }
    RoundDialog(show = signing, title = strings.ssDialogSignTitle, summary = strings.ssDialogSignSummary, onDismissRequest = { signing = false }) {
        TextField(
            value = code,
            onValueChange = { code = it.filter(Char::isLetterOrDigit).take(6) },
            label = strings.ssDialogCodeLabel,
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        Spacer(Modifier.height(16.dp))
        DialogButtons(strings.ssDialogSubmit, { signing = false; vm.signIn(code) }, cancel = common.cancel, onCancel = { signing = false }, enabled = code.length == 6)
    }
}

@Composable
private fun ColumnScope.DetailBody(
    d: SsActivityDetail, vm: SsActivityViewModel, onOpenWeb: (String) -> Unit, onSign: () -> Unit, onWithdraw: () -> Unit,
) {
    val strings = CampusStrings.current
    val a = d.base
    val facts = listOfNotNull(
        strings.ssFactStatus to a.status.label,
        (strings.ssFactTime to listOf(a.start, a.end).filter { it.isNotBlank() }.let { parts ->
            if (parts.size == 2) strings.ssFactTimeRange(parts[0], parts[1]) else parts.joinToString("")
        }).takeIf { it.second.isNotBlank() },
        (strings.ssFactPlace to d.place).takeIf { d.place.isNotBlank() },
        (strings.ssFactOrg to a.org).takeIf { a.org.isNotBlank() },
        (strings.ssFactApply to strings.ssFactTimeRange(d.applyStart, d.applyEnd)).takeIf { d.needApply && (d.applyStart.isNotBlank() || d.applyEnd.isNotBlank()) },
        (strings.ssFactApply to strings.ssFactApplyNotNeeded).takeIf { !d.needApply },
        (strings.ssFactQuota to strings.ssFactQuotaValue(d.quota ?: 0, a.participants)).takeIf { d.quota != null },
        (strings.ssFactScope to d.scope).takeIf { d.scope.isNotBlank() },
        (strings.ssFactCredit to listOf(a.nature, a.ability).filter { it.isNotBlank() }.joinToString(" · ")).takeIf { a.nature.isNotBlank() || a.ability.isNotBlank() },
        (strings.ssFactPoints to listOf(a.points, d.pointsBreakdown.takeIf { it.isNotBlank() }?.let { "($it)" }.orEmpty()).joinToString("")).takeIf { a.points.isNotBlank() && a.points != "0" },
        (strings.ssFactGroup to strings.ssFactGroupDesc).takeIf { a.likelyGroupProof && "集体活动" !in d.explicitTags }, // l10n-ignore
        (strings.ssFactMyStatus to strings.ssFactApplied).takeIf { d.applied },
    )
    // 描述里明写的标签直接确认；没写「集体活动」但标题像讲座的，标成「疑似」
    val tags = d.explicitTags.map { it to true } +
        listOfNotNull(
            (strings.ssGuessedGroup to false).takeIf { a.likelyGroupProof && "集体活动" !in d.explicitTags }, // l10n-ignore
            (strings.ssNoApply to false).takeIf { !d.needApply },
        )
    // 正文只用剩下的高度：固定上限在长屏 / 大字号下会把底部按钮挤扁
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        Cover(a.cover, vm, Modifier.padding(bottom = 10.dp).fillMaxWidth().aspectRatio(16f / 9f))
        if (tags.isNotEmpty()) FlowRow(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            tags.forEach { (label, confirmed) -> Tag(label, highlight = confirmed) }
        }
        facts.forEach { (k, v) ->
            Row(Modifier.padding(vertical = 3.dp)) {
                Text(k, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted, modifier = Modifier.width(64.dp))
                Text(v, style = DzhzTheme.type.note)
            }
        }
        val body = remember(d.contentHtml, d.notice, strings) {
            listOf(htmlToPlainText(d.contentHtml), htmlToPlainText(d.notice).let { if (it.isBlank()) it else strings.ssDetailNoticePrefix(it) })
                .filter { it.isNotBlank() }.joinToString("\n\n")
        }
        if (body.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(highlightTagWords(body), style = DzhzTheme.type.small)
        }
    }
    Spacer(Modifier.height(14.dp))
    val blocker = d.applyBlocker(nowOnCampus())
    val web = vm.webUrl(a.id)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            d.applied && d.onsiteSignIn && a.status != SsActivityStatus.ENDED ->
                PillButton(if (d.locationRequired) strings.ssBtnSignWithLocation else strings.ssBtnSign, onClick = onSign, enabled = !vm.busy, modifier = Modifier.fillMaxWidth(), primary = true)
            d.needApply && !d.applied && d.applyMode != SsApplyMode.ONE_CLICK ->
                PillButton(if (d.applyMode == SsApplyMode.GROUP) strings.ssBtnApplyGroupWeb else strings.ssBtnApplyAttachmentWeb, onClick = { onOpenWeb(web) }, modifier = Modifier.fillMaxWidth(), primary = true)
            d.needApply && !d.applied ->
                PillButton(blocker ?: strings.ssBtnOneClickApply, onClick = { vm.apply() }, enabled = blocker == null, phase = if (vm.busy) ButtonPhase.Busy else ButtonPhase.Idle, busyText = strings.ssBtnSubmitting, modifier = Modifier.fillMaxWidth(), primary = true)
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
            if (d.canCancel) {
                PillButton(text = strings.ssBtnCancelApply, onClick = onWithdraw, enabled = !vm.busy, modifier = Modifier.weight(1f), danger = true, tonal = true)
            }
            PillButton(text = strings.ssBtnOpenWeb, onClick = { onOpenWeb(web) }, modifier = Modifier.weight(1f))
        }
    }
}

/** 详情面板正显示的内容。 */
private class ShownActivity(val id: String, val detail: SsActivityDetail?, val error: String?)
