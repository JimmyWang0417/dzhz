package com.xjtu.toolbox.notification

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.ProgressLine
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.feedback.NoticeBar
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import io.github.dzhz.ui.feedback.LoadingArc
import io.github.dzhz.ui.feedback.LoadingState
import androidx.compose.foundation.layout.Box
import com.xjtu.toolbox.platform.showUndo
import io.github.dzhz.ui.glass.GlassIconMenu
import io.github.dzhz.ui.glass.GlassTopBarScrollBehavior
import io.github.dzhz.ui.glass.PageScaffold
import com.xjtu.toolbox.platform.showBriefMessage
import io.github.xjtudzhz.pinyin.matchesSearch
import io.github.dzhz.ui.feedback.DropRefresh
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.dzhz.ui.motion.enterOnce
import io.github.dzhz.ui.adaptive.readableWidth
import io.github.dzhz.ui.glass.ReportScrollPosition
import io.github.dzhz.ui.lists.NewsRow
import io.github.dzhz.ui.lists.PageList
import io.github.dzhz.ui.lists.rowGroup
import io.github.dzhz.ui.nav.ZoomOrigin
import io.github.dzhz.ui.nav.rememberZoomOrigin
import io.github.dzhz.ui.theme.ProvideColors

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import io.github.dzhz.ui.platform.BackHandler
import androidx.compose.material.icons.outlined.Newspaper
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.ErrorState
import com.xjtu.toolbox.util.todayOnCampus
import com.xjtu.toolbox.l10n.L10nFormat
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.notice.l10n.NoticeStrings
import com.xjtu.toolbox.notice.l10n.NoticeStringsTable
import com.xjtu.toolbox.notice.l10n.localizedName
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import androidx.compose.runtime.saveable.rememberSaveable
import io.github.dzhz.ui.adaptive.AdaptivePanes
import io.github.dzhz.ui.adaptive.TwoPane
import io.github.dzhz.ui.surface.LayerColors

@Composable
fun NotificationScreen(
    source: NoticeSource,
    onBack: () -> Unit,
    onNavigate: (AppRoute) -> Unit = {},
    /** 接入小岱的端在长按菜单里提供「问小岱」。 */
    onAskAgent: ((com.xjtu.toolbox.agent.AgentForward) -> Unit)? = null,
    preferences: com.xjtu.toolbox.platform.KeyValueStore? = null,
    /** 能把原文画在页面里的端给它：宽屏时列表靠左，点开的原文放右边。参数是网址和「关掉」。 */
    article: (@Composable (link: String, close: () -> Unit) -> Unit)? = null,
) {
    // 右边开着哪一篇。窗口变窄时只剩列表，再拉宽还在
    var reading by rememberSaveable { mutableStateOf<String?>(null) }
    val strings = NoticeStrings.current
    AdaptivePanes(paneWidth = NoticeListWidth, minMainWidth = 420.dp, modifier = Modifier.fillMaxSize()) { wide ->
        val split = wide && article != null
        TwoPane(
            twoPane = split,
            listWidth = NoticeListWidth,
            list = { NoticeListPage(source, onBack, onNavigate, onAskAgent, preferences, reading.takeIf { split }, if (split) ({ reading = it }) else null) },
            detail = {
                val link = reading
                if (link == null || article == null) Box(Modifier.fillMaxSize(), Alignment.Center) { EmptyState(strings.detailEmptyTitle, strings.detailEmptySubtitle) }
                else key(link) { article(link) { reading = null } }
            },
        )
    }
}

private val NoticeListWidth = 400.dp

/** @param onRead 分栏时点一条在右边打开；null 是没分栏，照常打开一页 */
@Composable
private fun NoticeListPage(
    source: NoticeSource,
    onBack: () -> Unit,
    onNavigate: (AppRoute) -> Unit,
    onAskAgent: ((com.xjtu.toolbox.agent.AgentForward) -> Unit)?,
    preferences: com.xjtu.toolbox.platform.KeyValueStore?,
    reading: String?,
    onRead: ((String) -> Unit)?,
) {
    val strings = NoticeStrings.current
    val common = CommonStrings.current
    // 与 :app 同一个 ViewModel（只是取数换成了端口）；两端都用 androidx.lifecycle 的
    // `viewModel { }`（:core 里是 JetBrains 版，同 API、同版本）。演示传自己的偏好，键要分开，否则桌面端会复用普通模式那份。
    val vm: NotificationViewModel = viewModel(key = "notifications" + (if (preferences != null) "_demo" else "") + com.xjtu.toolbox.account.AccountContext.safeSuffix()) { if (preferences == null) NotificationViewModel(source, pages = com.xjtu.toolbox.cache.savedPages(source)) else NotificationViewModel(source, preferences) }
    val notifications = vm.notifications
    val searching = vm.searching
    var showSourceSheet by remember { mutableStateOf(false) }
    var showRuleSheet by remember { mutableStateOf(false) }
    var showBlockWordSheet by remember { mutableStateOf(false) }
    var blockWordNotice by remember { mutableStateOf<Notification?>(null) }
    val pageVisible = io.github.dzhz.ui.page.LocalPageVisible.current
    BackHandler(enabled = pageVisible.value && (showSourceSheet || showRuleSheet || showBlockWordSheet)) {
        when {
            showBlockWordSheet -> showBlockWordSheet = false
            showRuleSheet -> showRuleSheet = false
            else -> showSourceSheet = false
        }
    }
    val listState = rememberLazyListState()

    // 展示的通知：没在搜就是列表；在搜时是站内结果，外加本地已加载里的匹配（合并去重、按日期）。
    // 两种都过一遍来源规则，[hiddenByRules] 是被规则挡掉的条数。
    val (filteredNotifications, hiddenByRules) = remember(notifications, vm.settled, vm.searchQuery, vm.searchResults, vm.selectedTag, vm.rules, vm.focusedSource) {
        val matches = if (!searching) vm.settled.filter { n -> vm.selectedTag.let { it == null || it in n.tags } }
        else {
            val local = notifications.filter { it.title.matchesSearch(vm.searchQuery.trim()) }
            val remote = vm.searchResults
            (if (remote == null) local else (remote + local).sortedByDescending { it.date })
                .filter(vm::inFocus)
        }
        // 网址是每一行的标识，同一页里偶尔有重复的
        val candidates = matches.distinctBy { it.link }
        val shown = candidates.filter(vm::passesRules)
        shown to candidates.size - shown.size
    }
    val shownState = androidx.compose.runtime.rememberUpdatedState(filteredNotifications)
    com.xjtu.toolbox.ui.components.ReportToPidai(strings.noticeTitle, hint = strings.noticePidaiHint) {
        val snap = NoticeStrings.current
        com.xjtu.toolbox.ui.components.pidaiSnapshot {
            filter(
                snap.snapshotFilterSource,
                vm.focusedSource?.localizedName(snap)
                    ?: snap.snapshotAllSources(vm.selectedSources.joinToString(snap.listSeparator) { it.localizedName(snap) }),
            )
            filter(snap.snapshotFilterTag, vm.selectedTag)
            if (searching) filter(snap.snapshotFilterSearch, vm.searchQuery)
            section(snap.snapshotSectionNotices, shownState.value) { "${it.dateText}｜${it.source.localizedName(snap)}｜${it.title}｜${it.link}" }
        }
    }
    // 点小岱球先出「通知盘点」面板；点了其中一条先收起大半屏再打开
    val openNotice = rememberUpdatedState<(String) -> Unit> { url ->
        vm.markRead(url)
        onNavigate(AppRoute.Browser(url))
    }
    com.xjtu.toolbox.ui.components.RegisterPidaiPanel(
        remember(strings) {
            com.xjtu.toolbox.ui.components.PidaiPanel(strings.picksTitle, ask = strings.picksAskPrompt) { scope ->
                NoticePicksPanel(scope) { url -> scope.close(); openNotice.value(url) }
            }
        },
    )

    // 换来源 / 模式后的内容回来了：滚回顶部
    LaunchedEffect(vm.reloadGeneration) {
        if (vm.reloadGeneration > 0) runCatching { listState.scrollToItem(0) }
    }

    // 滑动到底自动翻页
    val shouldLoadMore by remember(vm.hasMorePages) {
        derivedStateOf {
            if (!vm.hasMorePages || !vm.autoLoad) return@derivedStateOf false
            val lastVisibleIndex = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: return@derivedStateOf false
            val totalItems = listState.layoutInfo.totalItemsCount
            totalItems > 0 && lastVisibleIndex >= totalItems - 3
        }
    }
    LaunchedEffect(shouldLoadMore, vm.isLoadingMore, vm.isLoading) {
        if (shouldLoadMore) vm.loadMore()
    }

    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    // 当前来源写在大标题下面，右上角一颗按钮换来源：不再在正文里放一条来源横幅
    val sources = vm.selectedSources
    PageScaffold(
        title = strings.noticeTitle,
        onBack = onBack,
        scrollBehavior = scrollBehavior,
        subtitle = when {
            // 只在没更新成功时说；正在更新时来源照常显示
            vm.savedAt != null && (vm.errorMessage != null || vm.skippedSourceNotice != null) -> com.xjtu.toolbox.cache.savedSubtitle(vm.savedAt, updating = false)
            sources.isEmpty() -> strings.sourceNoneSelected
            sources.size <= 2 -> sources.joinToString(strings.listSeparator) { it.localizedName(strings) }
            else -> strings.subtitleMoreSources(sources.take(2).joinToString(strings.listSeparator) { it.localizedName(strings) }, sources.size)
        },
        actions = {
            // 日常筛选交给列表顶上的来源条和搜索；来源管理与通知规则收进「更多」（#544）
            var menuOpen by remember { mutableStateOf(false) }
            io.github.dzhz.ui.glass.GlassIconMenu(
                expanded = menuOpen,
                onExpandedChange = { menuOpen = it },
                icon = { Icon(Icons.Default.MoreHoriz, contentDescription = common.more) },
            ) {
                option(strings.menuManageSources, icon = Icons.Outlined.Newspaper) { showSourceSheet = true }
                option(if (vm.rulesActive) strings.menuRulesActive else strings.ruleSheetTitle, icon = Icons.Outlined.FilterList) { showRuleSheet = true }
            }
        },
    ) { page ->
        NoticeSourceSheet(
            show = showSourceSheet,
            sources = vm.selectedSources,
            onDismiss = { showSourceSheet = false },
            onConfirm = {
                vm.selectSources(it)
                showSourceSheet = false
            },
        )
        NoticeRuleSheet(
            show = showRuleSheet,
            sources = vm.selectedSources,
            rules = vm.rules,
            onDismiss = { showRuleSheet = false },
            onSave = vm::saveRules,
        )
        blockWordNotice?.let { notice ->
            NoticeBlockWordHost(vm, notice, showBlockWordSheet) { showBlockWordSheet = false }
        }
        // 内容铺到顶栏下面
        Column(Modifier.fillMaxSize()) {
            // 列表把 page.top 放进 contentPadding；不是列表的几种状态（加载中 / 出错 / 暂无）在这里让出顶栏高度
            val listShown = !(vm.isLoading && notifications.isEmpty()) &&
                !(vm.errorMessage != null && notifications.isEmpty()) &&
                notifications.isNotEmpty()
            if (!listShown) Spacer(Modifier.height(page.top))
            val bannerText = (if (searching) vm.searchNotice else vm.skippedSourceNotice)?.resolve()
            if (!listShown) {
                NoticeSearchBar(vm, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                bannerText?.let { SkippedNoticeBanner(it, Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) }
            }

            // ═══ 内容区 ═══
            when {
                vm.isLoading && notifications.isEmpty() ->
                    io.github.dzhz.ui.motion.SkeletonList(Modifier.fillMaxSize(), rows = 7, rowHeight = 84.dp)

                vm.errorMessage != null && notifications.isEmpty() ->
                    ErrorState(
                        message = vm.errorMessage?.resolve() ?: strings.unknownError,
                        onRetry = vm::reload,
                        modifier = Modifier.fillMaxSize()
                    )

                !listShown -> EmptyState(title = strings.emptyNotices, modifier = Modifier.fillMaxSize())

                else -> NoticeListBody(
                    vm = vm,
                    shown = filteredNotifications,
                    hiddenByRules = hiddenByRules,
                    bannerText = bannerText,
                    listState = listState,
                    scrollBehavior = scrollBehavior,
                    topPadding = page.top,
                    onManageSources = { showSourceSheet = true },
                    onEditRules = { showRuleSheet = true },
                    onBlockWords = {
                        blockWordNotice = it
                        showBlockWordSheet = true
                    },
                    onAskAgent = onAskAgent,
                    onNavigate = onNavigate,
                    reading = reading,
                    onRead = onRead,
                )
            }
        }
    }
}

/** 屏蔽词面板 + 确认后的撤销提示。 */
@Composable
private fun NoticeBlockWordHost(
    vm: NotificationViewModel,
    notice: Notification,
    show: Boolean,
    onDismiss: () -> Unit,
) {
    val strings = NoticeStrings.current
    NoticeBlockWordSheet(
        show = show,
        notice = notice,
        suggestions = vm::keywordSuggestions,
        onDismiss = onDismiss,
        onConfirm = { words ->
            onDismiss()
            val addition = vm.blockWords(notice.source, words)
            if (addition == null) showBriefMessage(strings.blockWordsAlreadyListed)
            else showUndo(strings.undoBlockedWords(addition.added.size, notice.source.localizedName(strings))) { vm.undoBlockedWords(addition) }
        },
    )
}

// 搜索框和「有源不可达」提示：有通知列表时是列表的头两项，跟着列表滚走；
// 没有列表（加载中 / 出错 / 暂无通知）时它们照旧放在列表外。
// 搜不到匹配项时列表还在（只剩搜索框和一行「没有匹配」）：要是这时把搜索框挪出列表，
// 输入框换了位置就会丢焦点，打字打到一半键盘收起来。
@Composable
private fun NoticeSearchBar(vm: NotificationViewModel, modifier: Modifier) {
    io.github.dzhz.ui.fields.SearchField(
        query = vm.searchQuery,
        onQueryChange = { vm.searchQuery = it },
        label = NoticeStrings.current.noticeSearchLabel,
        modifier = modifier.fillMaxWidth()
    )
}

/** 通知源静默跳过提示：让用户知道"不是没通知，是某些源被静默"。 */
@Composable
private fun SkippedNoticeBanner(msg: String, modifier: Modifier) {
    val desc = NoticeStrings.current.skippedBannerDesc(msg)
    NoticeBar(
        msg,
        modifier.semantics(mergeDescendants = true) { contentDescription = desc },
        tone = NoticeTone.Warning,
    )
}

/** 有通知时的下拉刷新 + 按日期分组的列表 + 顶部加载进度条。 */
@Composable
private fun NoticeListBody(
    vm: NotificationViewModel,
    shown: List<Notification>,
    hiddenByRules: Int,
    bannerText: String?,
    listState: LazyListState,
    scrollBehavior: GlassTopBarScrollBehavior,
    topPadding: androidx.compose.ui.unit.Dp,
    onManageSources: () -> Unit,
    onEditRules: () -> Unit,
    onBlockWords: (Notification) -> Unit,
    onAskAgent: ((com.xjtu.toolbox.agent.AgentForward) -> Unit)?,
    onNavigate: (AppRoute) -> Unit,
    reading: String?,
    onRead: ((String) -> Unit)?,
) {
    val strings = NoticeStrings.current
    val common = CommonStrings.current
    val searching = vm.searching
    var isPullRefreshing by remember { mutableStateOf(false) }
    LaunchedEffect(vm.isLoading) { if (!vm.isLoading) isPullRefreshing = false }
    val today = todayOnCampus()
    val groups = remember(shown, today) { groupNotices(shown, today) }
    val showSource = vm.selectedSources.size > 1 && vm.focusedSource == null
    ReportScrollPosition(listState)
    DropRefresh(
        refreshing = isPullRefreshing,
        onRefresh = {
            isPullRefreshing = true
            vm.refresh()
        },
        scrollBehavior = scrollBehavior,
        // 下拉指示器从玻璃顶栏（含来源入口）下面出来
        topPadding = topPadding,
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(Modifier.fillMaxSize()) {
            PageList(
                modifier = Modifier.readableWidth(),
                state = listState,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp + topPadding, bottom = 8.dp),
            ) {
                noticeHeaderItems(vm, shown, hiddenByRules, bannerText, onManageSources, onEditRules, strings, common)
                if (shown.isEmpty()) {
                    item(key = "no_match") {
                        if (searching && vm.searchLoading) {
                            LoadingState(modifier = Modifier.fillMaxWidth().heightIn(min = 320.dp))
                        } else {
                            EmptyState(
                                title = strings.emptyNoMatch,
                                subtitle = when {
                                    hiddenByRules > 0 -> strings.emptyHiddenByRules(hiddenByRules)
                                    // 站内检索失败或不支持时 searchResults 为 null：只能说本地没有
                                    searching && vm.searchResults == null -> strings.emptySearchLocalNoMatch
                                    searching -> strings.emptySearchRemoteNoMatch
                                    vm.selectedTag != null -> strings.emptyTagNoMatch
                                    else -> strings.emptyTryOtherKeyword
                                },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 320.dp)
                            )
                        }
                    }
                }
                groups.forEach { group ->
                    rowGroup(group.period.title(strings), group.notices, key = { it.link }) { notice, shape ->
                        // ROM 支持时从这一行一镜到底打开原文
                        val seamless = com.xjtu.toolbox.nav.rememberSeamlessOpen()
                        NoticeRow(
                            title = notice.title,
                            // 一行写不下时截的是后面，日期放最前
                            note = buildList {
                                if (!notice.dated && group.period != NoticePeriod.Undated) add(strings.dateUnknown)
                                else if (group.period.spansDays) add(L10nFormat.monthDay(notice.date))
                                if (showSource) add(notice.source.localizedName(strings))
                                addAll(notice.tags)
                            }.ifEmpty { listOf(notice.source.localizedName(strings)) }.joinToString(" · "),
                            unread = vm.reads.isUnread(notice),
                            open = notice.link == reading,
                            shape = shape,
                            onBlockWords = { onBlockWords(notice) },
                            onAskAgent = onAskAgent?.let { ask ->
                                { ask(com.xjtu.toolbox.agent.AgentForward.notice(notice)) }
                            },
                            onClick = { origin ->
                                vm.markRead(notice)
                                val route = AppRoute.Browser(notice.link)
                                if (onRead != null) onRead(notice.link) else seamless(origin, route) { onNavigate(route) }
                            },
                        )
                    }
                }

                if (!searching && !vm.autoLoad && vm.hasMorePages && !vm.isLoadingMore) {
                    item(key = "keep_looking") {
                        io.github.dzhz.ui.controls.TextLink(
                            text = if (vm.loadMoreFailed) strings.loadMoreFailedRetry else strings.keepLookingForTag,
                            onClick = if (vm.loadMoreFailed) vm::retryLoadMore else vm::keepLooking,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        )
                    }
                }
                if (!searching && vm.autoLoad && (vm.hasMorePages || vm.isLoadingMore)) {
                    item(key = "loading_more") {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            LoadingArc(size = 24.dp)
                        }
                    }
                }
            }
            // 刷新 / 站内搜索的进度条浮在顶栏下沿，不占列表位置：放成列表项的话，
            // 不在加载时它是一个零高的空项，列表间距照算，顶栏和搜索框之间就多出一截空白
            AnimatedVisibility(
                visible = (vm.isLoading && vm.notifications.isNotEmpty()) || vm.searchLoading,
                enter = fadeIn(), exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter).padding(top = topPadding, start = 16.dp, end = 16.dp),
            ) {
                ProgressLine(null, Modifier.fillMaxWidth(), height = 2.dp)
            }
        }
    }
}

/** 列表头几项：搜索框、来源条、分类条、跳过提示、搜索/规则计数。 */
private fun LazyListScope.noticeHeaderItems(
    vm: NotificationViewModel,
    shown: List<Notification>,
    hiddenByRules: Int,
    bannerText: String?,
    onManageSources: () -> Unit,
    onEditRules: () -> Unit,
    strings: NoticeStringsTable,
    common: com.xjtu.toolbox.ui.l10n.CommonStringsTable,
) {
    val searching = vm.searching
    item(key = "search") { NoticeSearchBar(vm, Modifier) }
    // 来源条：「全部」+ 已选的每个来源，点一下只看那一个；最后一颗「＋ 来源」直接管理选哪些（#544）
    item(key = "sources") {
        // "" = 全部来源；MANAGE_SOURCES = 管理入口，点它不改选中
        io.github.dzhz.ui.controls.AppChipTabRow(
            options = listOf<Any>("") + vm.selectedSources.sortedBy { it.ordinal } + MANAGE_SOURCES,
            selected = vm.focusedSource ?: "",
            onSelect = { picked ->
                when (picked) {
                    is NotificationSource -> vm.focusSource(picked)
                    MANAGE_SOURCES -> onManageSources()
                    else -> vm.focusSource(null)
                }
            },
            label = { s ->
                when (s) {
                    is NotificationSource -> s.localizedName(strings)
                    MANAGE_SOURCES -> strings.chipAddSource
                    else -> strings.chipAllSources
                }
            },
            modifier = Modifier.padding(top = 8.dp),
            bleed = 16.dp,
        )
    }
    // 只有一种分类时筛了也没区别；搜索走的是站内结果，这一版不筛
    val tagOptions = noticeTagOptions(vm.settled)
    if (!searching && (tagOptions.size > 1 || vm.selectedTag != null)) {
        item(key = "tags") {
            // "" 代表「全部」
            io.github.dzhz.ui.controls.AppChipTabRow(
                options = (listOf("") + listOfNotNull(vm.selectedTag) + tagOptions).distinct(),
                selected = vm.selectedTag.orEmpty(),
                onSelect = { vm.selectTag(it.ifEmpty { null }) },
                label = { it.ifEmpty { common.all } },
                modifier = Modifier.padding(top = 8.dp),
                bleed = 16.dp,
            )
        }
    }
    if (bannerText != null) {
        item(key = "skipped") { SkippedNoticeBanner(bannerText, Modifier.padding(top = 8.dp)) }
    }
    val searchCount = searching && !vm.searchLoading && vm.searchResults != null && shown.isNotEmpty()
    if (searchCount || hiddenByRules > 0) {
        item(key = "search_count") {
            Row(
                Modifier.fillMaxWidth().padding(start = 4.dp, top = 8.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    listOfNotNull(
                        strings.searchResultCount(shown.size).takeIf { searchCount },
                        strings.hiddenByRulesCount(hiddenByRules).takeIf { hiddenByRules > 0 },
                    ).joinToString(" · "),
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                    modifier = Modifier.weight(1f),
                )
                if (hiddenByRules > 0) {
                    io.github.dzhz.ui.controls.TextLink(text = strings.actionEditRules, onClick = onEditRules)
                }
            }
        }
    }
}

/** 来源条最后那颗「＋ 来源」的占位值。 */
private const val MANAGE_SOURCES = "\u0000manage"

/** 一条通知：点开看原文，长按或右键出菜单。 */
@Composable
private fun NoticeRow(
    title: String,
    note: String,
    unread: Boolean,
    /** 原文正开在右边。 */
    open: Boolean,
    shape: Shape,
    onBlockWords: () -> Unit,
    onAskAgent: (() -> Unit)?,
    onClick: (ZoomOrigin) -> Unit,
) {
    val strings = NoticeStrings.current
    val origin = rememberZoomOrigin(shape)
    var menuOpen by remember { mutableStateOf(false) }
    val colors = DzhzTheme.colors
    Box {
        // 行的底色取自主题的卡片色，正在读的那条换成选中的底色
        ProvideColors(if (open) colors.copy(card = LayerColors.tint()) else colors) {
            NewsRow(
                title = title,
                note = note,
                onClick = { onClick(origin) },
                // 第一屏错峰淡入，之后的直接就位
                modifier = Modifier.enterOnce().then(origin.modifier),
                unread = unread,
                onLongClick = { menuOpen = true },
            )
        }
        io.github.dzhz.ui.overlay.AppDropdownMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
            morph = io.github.dzhz.ui.overlay.MenuMorph.FromRow,
        ) {
            if (onAskAgent != null) option(strings.menuAskPidai) { onAskAgent() }
            option(strings.menuBlockWords, onClick = onBlockWords)
        }
    }
}
