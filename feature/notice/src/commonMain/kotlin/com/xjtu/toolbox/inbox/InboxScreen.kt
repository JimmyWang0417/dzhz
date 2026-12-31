package com.xjtu.toolbox.inbox

import io.github.dzhz.ui.lists.PageList
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.MessageRow
import io.github.dzhz.ui.controls.SoftIcons
import io.github.dzhz.ui.controls.SoftIcon
import io.github.dzhz.ui.controls.AppIconButton
import io.github.dzhz.ui.surface.SolidCard
import com.xjtu.toolbox.platform.showUndo
import io.github.dzhz.ui.controls.PillButton
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import io.github.dzhz.ui.overlay.PreviewMenu
import io.github.dzhz.ui.overlay.previewMenuAnchor
import io.github.dzhz.ui.overlay.rememberPreviewMenu
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.EditCalendar
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import com.xjtu.toolbox.schedule.colorOf
import com.xjtu.toolbox.schedule.rememberCourseColors
import io.github.dzhz.ui.lists.SwipeActionRow
import io.github.dzhz.ui.feedback.DropRefresh
import io.github.dzhz.ui.lists.SwitchPreference
import io.github.dzhz.ui.overlay.RoundSheet
import io.github.dzhz.ui.page.AppTabPager
import io.github.dzhz.ui.controls.CountBadge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import io.github.dzhz.ui.platform.BackHandler
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.glass.PageScaffold
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import io.github.dzhz.ui.lists.SmallTitle
import io.github.dzhz.ui.overlay.ElementAnchor
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.overlay.morphSource
import io.github.dzhz.ui.overlay.rememberElementAnchor
import kotlin.time.Clock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.todayOnCampus
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.l10n.L10nFormat
import com.xjtu.toolbox.l10n.UiText
import com.xjtu.toolbox.notice.l10n.NoticeStrings
import com.xjtu.toolbox.notice.l10n.NoticeStringsTable
import com.xjtu.toolbox.notice.l10n.localizedCategoryLabel
import com.xjtu.toolbox.notice.l10n.localizedImportanceLabel
import com.xjtu.toolbox.notice.l10n.localizedLabel
import com.xjtu.toolbox.notice.l10n.localizedOverdueText
import com.xjtu.toolbox.ui.l10n.CommonStrings
import com.xjtu.toolbox.ui.markdown.GithubMarkdown
import com.xjtu.toolbox.ui.markdown.markdownSummary

@Composable
fun InboxScreen(
    source: InboxSource,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    /** 收纳是**按账号**存的；null = 当前账号（:core 的 AccountContext）。 */
    account: String? = null,
    /** 小岱消息弹窗里的「接着问小岱」：宿主把这条消息当快照带进对话。null = 只按路由打开小岱页。 */
    onAskPidai: ((InboxItem) -> Unit)? = null,
    /** 长按一条学校通知转给小岱。没接小岱的端传 null，长按里不出现这一项。 */
    onForwardToAgent: ((com.xjtu.toolbox.agent.AgentForward) -> Unit)? = null,
    /** 本学期开学日期，截止日期旁标「第几周」用；null = 不知道，只标星期。 */
    termStart: LocalDate? = null,
) {
    val strings = NoticeStrings.current
    val common = CommonStrings.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()

    val data = InboxStore.snapshot()
    val now = com.xjtu.toolbox.util.campusEpochMsOf(com.xjtu.toolbox.ui.rememberCampusNow())
    val todos = remember(data, now) { InboxRules.todos(data, now) }
    val finished = remember(data, now) { InboxRules.finished(data, now) }
    val groups = remember(data, now) { InboxRules.groups(data, now) }
    val (pinnedGroups, otherGroups) = groups.partition { it.latest.category in data.pinned }
    val unread = groups.count { it.unread }
    // 作业按科目取课表里那门课的颜色，和课表、思源学堂一致
    val courseNames = remember(data) { (todos + finished.map { it.item }).mapNotNull { it.colorCourse }.distinct() }
    val courseColors = rememberCourseColors(courseNames)
    // 自建待办可以自己挑色（存在 SelfTodo 上，投影到条目的 colorArgb）；自建作业跟课；没挑过就走分类色
    fun accentOf(item: InboxItem): Color? =
        item.colorCourse?.let { courseColors.colorOf(it) } ?: item.colorArgb?.let { Color(it) }
    // 这次进来之前没看过的待办标个红点；一看到就记成看过，首页红点随之熄掉，这页的红点留到下次进来
    val seenAtOpen = remember { data.seenTodos }
    // 点开过的这次就算看了，返回时红点立刻熄掉
    var openedTodos by remember { mutableStateOf(emptySet<String>()) }

    // 小岱的气泡点进来：直接到「消息」栏，等页面展开完再打开那一条
    val focus = remember { InboxFocus.take() }
    var tab by rememberSaveable { mutableIntStateOf(if (focus != null) 1 else 0) }
    com.xjtu.toolbox.ui.components.ReportToPidai(strings.inboxTitle, hint = strings.inboxPidaiHint) {
        val snap = NoticeStrings.current
        com.xjtu.toolbox.ui.components.pidaiSnapshot {
            filter(snap.snapshotTabLabel, if (tab == 0) snap.tabTodo else snap.tabMessages)
            if (tab == 0) {
                section(snap.tabTodo, todos, max = 25) { "${it.source}｜${it.title}" }
                if (finished.isNotEmpty()) note(snap.snapshotFinishedNote(finished.size))
            } else {
                section(snap.tabMessages, groups, max = 25) {
                    val tag = if (it.unread) snap.snapshotUnreadTag else snap.snapshotReadTag
                    "[$tag] ${it.latest.source}：${it.latest.title}"
                }
            }
        }
    }
    var refreshing by remember { mutableStateOf(false) }
    var schoolTodoOpened by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf<UiText?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var showAdd by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<InboxItem?>(null) }
    var marks by remember { mutableStateOf<RowMarks?>(null) }
    // 弹窗关掉后还要留着画完「缩回那一行」的收起动画：关的是 detail / marks，画的是这两份，演完才清
    var shownDetail by remember { mutableStateOf<InboxItem?>(null) }
    var shownMarks by remember { mutableStateOf<RowMarks?>(null) }
    // 点出弹窗的那一行：弹窗从它长出来、收起时缩回它
    var detailAnchor by remember { mutableStateOf<ElementAnchor?>(null) }
    var marksAnchor by remember { mutableStateOf<ElementAnchor?>(null) }
    val rowTap = InboxRowTap

    fun showMarks(m: RowMarks) {
        marksAnchor = rowTap.take()
        marks = m
        shownMarks = m
    }
    /** 正在改截止的那条自建待办（`SelfTodoStore` 里的 id）；null = 没在改 */
    var editingDue by remember { mutableStateOf<String?>(null) }

    // 自建待办留在收纳里时靠时间戳判可见，进来时刷一次，别让它悄悄过期
    androidx.compose.runtime.LaunchedEffect(Unit) { SelfTodoStore.publish() }

    val todoIds = todos.map { it.id }
    androidx.compose.runtime.LaunchedEffect(tab, todoIds) {
        if (tab == 0 && todoIds.isNotEmpty()) InboxStore.markTodosSeen(todoIds)
    }

    val swipe = data.swipe

    fun swipeTodo(item: InboxItem, action: InboxSwipeAction) {
        val selfId = SelfTodoRules.todoIdOf(item.id)
        val snapshot = selfId?.let { id -> SelfTodoStore.all().firstOrNull { it.id == id } }
        when {
            action == InboxSwipeAction.IGNORE && selfId == null -> {
                InboxStore.ignoreTodo(item.id)
                showUndo(strings.undoIgnored) { InboxStore.unignoreTodo(item.id) }
            }
            snapshot == null -> Unit
            action == InboxSwipeAction.COMPLETE -> {
                SelfTodoStore.complete(snapshot.id)
                showUndo(strings.undoCompleted) { SelfTodoStore.restore(snapshot) }
            }
            action == InboxSwipeAction.DELETE -> {
                val importance = SelfTodoStore.delete(snapshot.id)
                showUndo(strings.undoDeleted) { SelfTodoStore.restore(snapshot, importance) }
            }
        }
    }

    fun swipeMessage(ids: List<String>, action: InboxSwipeAction) {
        when (action) {
            InboxSwipeAction.CLEAR -> {
                val readBefore = InboxStore.clearMessages(ids)
                showUndo(strings.undoCleared) { InboxStore.unclearMessages(ids, readBefore) }
            }
            InboxSwipeAction.READ -> InboxStore.markRead(ids)
            else -> Unit
        }
    }

    /** 关掉这一类，等同于收纳设置里关开关，那里也能再打开。 */
    fun muteCategory(category: String) {
        InboxStore.setEnabled(category, false)
        showUndo(strings.undoCategoryMuted(localizedCategoryLabel(category, strings))) { InboxStore.setEnabled(category, true) }
    }

    fun refresh() = scope.launch {
        refreshing = true
        error = null
        try {
            source.refreshWithLocal(account, data)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            error = FriendlyError.uiText(e) { NoticeStrings.of(it).actionRefreshSchoolMessages }
        } finally {
            refreshing = false
        }
    }

    fun open(item: InboxItem, ids: List<String> = listOf(item.id)) {
        InboxStore.markRead(ids)
        openedTodos = openedTodos + ids
        // 小岱的简报正文就是全部内容，小岱页里没有它：先弹窗看全文，想接着聊再进小岱
        val route = item.resolvedRouteId()
        if (route == null || item.category == InboxCategories.PIDAI) {
            detailAnchor = rowTap.take()
            detail = item
            shownDetail = item
        } else {
            rowTap.take()
            // 事务中心是在网页里办的，App 不知道结果：回来时重拉这一类，办完的那条才会消失
            if (item.category == InboxCategories.SCHOOL_TODO) schoolTodoOpened = true
            if (item.category == InboxCategories.SCHEDULE && item.id.startsWith("schedule:")) {
                com.xjtu.toolbox.schedule.ScheduleChangeFocus.request(item.id)
            }
            onOpen(route)
        }
    }

    val settling = io.github.dzhz.ui.page.LocalPageSettling.current
    androidx.compose.runtime.LaunchedEffect(focus) {
        if (focus == null) return@LaunchedEffect
        androidx.compose.runtime.snapshotFlow { settling.value }.first { !it }
        groups.firstOrNull { focus in it.ids }?.let { open(it.latest, it.ids) }
    }

    fun refreshIfBackFromSchoolTodo() {
        if (!schoolTodoOpened) return
        schoolTodoOpened = false
        scope.launch {
            try {
                source.refreshSchoolTodos(account)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // 列表还是旧的，不打扰用户；下拉刷新还能再试
            }
        }
    }
    // 返回时这一页可能是重新组合的（导航栈），也可能一直在、只是恢复（系统转场另开了 Activity）
    androidx.compose.runtime.LaunchedEffect(Unit) { refreshIfBackFromSchoolTodo() }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) refreshIfBackFromSchoolTodo()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    PageScaffold(
        title = strings.inboxTitle,
        onBack = onBack,
        scrollBehavior = scrollBehavior,
        // 删除 / 忽略 / 清除之后都会给一个「撤销」，没有宿主这个提示就弹不出来，
        // 用户也就点不到撤销。底部让位骨架会加，这里只管把宿主交上去。
        actions = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (tab == 0) {
                    GlassToolbarActionButton(onClick = { showAdd = true }) {
                        Icon(Icons.Default.Add, contentDescription = strings.actionAddTodo)
                    }
                }
                if (tab == 1 && unread > 0) {
                    GlassToolbarActionButton(onClick = { InboxStore.markAllRead() }) {
                        Icon(Icons.Default.DoneAll, contentDescription = strings.actionMarkAllRead)
                    }
                }
                GlassToolbarActionButton(onClick = { showSettings = true }) {
                    Icon(Icons.Default.Tune, contentDescription = strings.inboxSettingsTitle)
                }
            }
        },
        bottomContent = {
            io.github.dzhz.ui.page.DockedPageTabs(
                tabs = listOf(
                    if (todos.isEmpty()) strings.tabTodo else strings.tabTodoCount(todos.size),
                    if (unread == 0) strings.tabMessages else strings.tabMessagesCount(unread),
                ),
                selectedTabIndex = tab,
                onTabSelected = { tab = it },
            )
        },
    ) { page ->
        // 待办 / 消息
        Box(Modifier.fillMaxSize()) {
        DropRefresh(
            refreshing = refreshing,
            onRefresh = { refresh() },
            scrollBehavior = scrollBehavior,
            topPadding = page.top,
            modifier = Modifier.fillMaxSize(),
        ) {
            // 左右滑留给条目上的操作，两栏只靠标签切换，免得一滑既切栏又触发操作
            AppTabPager(pageCount = 2, selectedTabIndex = tab, onTabSelected = { tab = it }, modifier = Modifier.fillMaxSize(), swipeEnabled = false) { tabIndex ->
                // 顶栏按钮轮廓按列表实际位置来（滚动事件里混着回弹的距离，不能当位置用）
                val listState = androidx.compose.foundation.lazy.rememberLazyListState()
                io.github.dzhz.ui.glass.ReportScrollPosition(listState)
                // 报错条、「置顶」组都插在最前面
                io.github.dzhz.ui.lists.KeepTopOnInsert(listState, (error != null) to (tabIndex == 1 && pinnedGroups.isNotEmpty()))
                PageList(state = listState, contentPadding = PaddingValues(top = page.top, bottom = 24.dp)) {
                    error?.let { msg ->
                        item(key = "error") {
                            NoticeBar(msg.resolve(), Modifier.padding(horizontal = 16.dp, vertical = 6.dp), tone = NoticeTone.Danger)
                        }
                    }
                    if (tabIndex == 0) {
                        if (todos.isEmpty()) {
                            item(key = "empty") {
                                EmptyState(
                                    title = strings.emptyTodos,
                                    icon = Icons.Outlined.TaskAlt,
                                    // 下面还有办完的那一组时不占满一屏，不然要往下翻才看得到
                                    modifier = if (finished.isEmpty()) Modifier.fillParentMaxSize() else Modifier,
                                    action = { io.github.dzhz.ui.controls.TextLink(text = strings.addOneTodo, onClick = { showAdd = true }) },
                                )
                            }
                        }
                        todos.groupBy { todoSection(it, now, strings) }.forEach { (title, list) ->
                            section(title, list.map {
                                val kind = if (SelfTodoRules.todoIdOf(it.id) != null) InboxSwipeKind.SELF else InboxSwipeKind.TODO
                                Entry(
                                    it, it.id, unread = it.id !in seenAtOpen && it.id !in openedTodos, count = 1, accent = accentOf(it),
                                    importance = InboxRules.importanceOf(data, it.id),
                                    swipeLeft = swipe.actionOf(kind, left = true),
                                    swipeRight = swipe.actionOf(kind, left = false),
                                    onSwipe = { action -> swipeTodo(it, action) },
                                    menu = SelfTodoRules.todoIdOf(it.id).let { selfId ->
                                        RowMenu(
                                            it.source,
                                            buildList {
                                                // 自建作业的颜色跟课，不单独挑
                                                val canColor = selfId != null && it.course == null
                                                add(RowAction(if (canColor) strings.menuColorAndImportance else strings.menuImportance, Icons.Outlined.Flag) { showMarks(RowMarks(it, selfId.takeIf { canColor })) })
                                                if (selfId != null) {
                                                    add(RowAction(strings.menuEditDue, Icons.Default.EditCalendar) { editingDue = selfId })
                                                    add(RowAction(strings.menuMarkComplete, Icons.Outlined.TaskAlt) {
                                                        val snapshot = SelfTodoStore.all().firstOrNull { t -> t.id == selfId }
                                                        SelfTodoStore.complete(selfId)
                                                        if (snapshot != null) showUndo(strings.undoCompleted) { SelfTodoStore.restore(snapshot) }
                                                    })
                                                    add(RowAction(common.delete, Icons.Outlined.Delete, danger = true) {
                                                        val snapshot = SelfTodoStore.all().firstOrNull { t -> t.id == selfId }
                                                        val importance = SelfTodoStore.delete(selfId)
                                                        if (snapshot != null) showUndo(strings.undoDeleted) { SelfTodoStore.restore(snapshot, importance) }
                                                    })
                                                } else add(RowAction(strings.menuIgnoreTodo, Icons.Outlined.VisibilityOff) { InboxStore.ignoreTodo(it.id) })
                                            },
                                        )
                                    },
                                ) { open(it) }
                            })
                        }
                        // 办完、忽略的灰着留 7 天，看得到最近处理掉了什么
                        if (finished.isNotEmpty()) {
                            section(strings.sectionFinished, finished.map { f ->
                                val t = timeLabel(f.at, strings)
                                Entry(
                                    f.item, "done:${f.item.id}", unread = false, count = 1, dimmed = true, done = !f.ignored, accent = accentOf(f.item),
                                    importance = InboxRules.importanceOf(data, f.item.id),
                                    timeText = if (f.ignored) strings.statusIgnoredPrefix(t) else strings.statusCompletedPrefix(t),
                                ) { open(f.item) }
                            })
                        }
                    } else {
                        if (groups.isEmpty()) {
                            item(key = "empty") {
                                EmptyState(strings.emptyMessages, icon = Icons.Outlined.NotificationsNone, modifier = Modifier.fillParentMaxSize())
                            }
                        }
                        fun messageEntry(g: InboxGroup): Entry {
                            val category = g.latest.category
                            val pinned = category in data.pinned
                            val rowActions = buildList {
                                if (g.unread) add(RowAction(strings.swipeActionRead, Icons.Default.DoneAll) { InboxStore.markRead(g.ids) })
                                if (onForwardToAgent != null && category == InboxCategories.NOTICE) {
                                    add(RowAction(strings.menuAskPidai, Icons.Default.AutoAwesome) {
                                        InboxStore.markRead(g.ids)
                                        onForwardToAgent(com.xjtu.toolbox.agent.AgentForward.inboxNotice(g.latest))
                                    })
                                }
                                add(RowAction(if (pinned) strings.menuUnpinCategory else strings.menuPinCategory, Icons.Outlined.PushPin) { InboxStore.setPinned(category, !pinned) })
                                add(RowAction(strings.menuMuteCategory, Icons.Outlined.NotificationsOff, danger = true) { muteCategory(category) })
                            }
                            return Entry(
                                g.latest, g.latest.id, g.unread, g.count, dimmed = !g.unread,
                                // 已读的再「标为已读」没有意义，这一边就不让滑
                                swipeLeft = swipe.actionOf(InboxSwipeKind.MESSAGE, left = true).takeUnless { it == InboxSwipeAction.READ && !g.unread } ?: InboxSwipeAction.NONE,
                                swipeRight = swipe.actionOf(InboxSwipeKind.MESSAGE, left = false).takeUnless { it == InboxSwipeAction.READ && !g.unread } ?: InboxSwipeAction.NONE,
                                onSwipe = { action -> swipeMessage(g.ids, action) },
                                menu = RowMenu(strings.menuCategoryHeader(localizedCategoryLabel(category, strings)), rowActions),
                            ) { open(g.latest, g.ids) }
                        }
                        if (pinnedGroups.isNotEmpty()) section(strings.sectionPinned, pinnedGroups.map(::messageEntry))
                        otherGroups.groupBy { daySection(it.latest.time, strings) }.forEach { (title, list) ->
                            section(title, list.map(::messageEntry))
                        }
                    }
                }
            }
        }
        }
        // Overlay 系弹窗要挂在 Scaffold 里面才有宿主，放在外面弹不出来
        InboxSettingsSheet(showSettings, data) { showSettings = false }
    }

    // 关掉时不立刻移出组合：留着演完缩回那一行，演完（onDismissFinished）才清。换一条就换一个弹窗
    shownDetail?.let { d ->
        key(d.id) {
            val ask: (() -> Unit)? = if (d.category != InboxCategories.PIDAI || !com.xjtu.toolbox.settings.SettingsStore().agentEnabled) null else {
                { onAskPidai?.invoke(d) ?: d.resolvedRouteId()?.let(onOpen) }
            }
            InboxDetailDialog(
                d,
                show = detail == d,
                anchor = detailAnchor,
                onAskPidai = ask,
                onDismissFinished = { if (detail == null) shownDetail = null },
            ) { detail = null }
        }
    }
    shownMarks?.let { m ->
        key(m) {
            RowMarksDialog(
                m,
                show = marks === m,
                anchor = marksAnchor,
                onDismissFinished = { if (marks == null) shownMarks = null },
            ) { marks = null }
        }
    }
    editingDue?.let { id ->
        // 抽屉刚关掉时才读：改完截止这个 id 就置空了，不必订阅存储
        val todo = remember(id, data) { SelfTodoStore.all().firstOrNull { it.id == id } }
        if (todo != null) {
            EditDueDialog(
                title = todo.title,
                currentDue = SelfTodoRules.dueMillis(todo).takeIf { it > 0 },
                termStart = termStart,
                onDismiss = { editingDue = null },
                onConfirm = { due ->
                    SelfTodoStore.setDue(id, due)
                    editingDue = null
                },
            )
        }
    }
    if (showAdd) AddTodoSheet(termStart) { showAdd = false }
}

private class Entry(
    val item: InboxItem,
    val key: String,
    val unread: Boolean,
    val count: Int,
    /** 读过的消息、办完的待办：整行变灰。 */
    val dimmed: Boolean = false,
    /** 办完的待办：图标角上打个勾。 */
    val done: Boolean = false,
    /** 替换右上角的时间，比如「已完成 · 3 小时前」。 */
    val timeText: String? = null,
    /** 作业按科目取课表里那门课的颜色，只给图标上色（课程色可自选，浅色当字色看不清）；为 null 用分类色。 */
    val accent: Color? = null,
    /** 用户标的重要程度（[InboxRules.IMPORTANCE_*]）：只在标题旁画个角标，不参与排序。 */
    val importance: Int = InboxRules.IMPORTANCE_NONE,
    /** 长按出的菜单；null 就不响应长按。 */
    val menu: RowMenu? = null,
    /** 手指往左 / 往右滑到底执行的动作，见 [InboxSwipeSettings]。 */
    val swipeLeft: InboxSwipeAction = InboxSwipeAction.NONE,
    val swipeRight: InboxSwipeAction = InboxSwipeAction.NONE,
    val onSwipe: (InboxSwipeAction) -> Unit = {},
    val onClick: () -> Unit,
)

/**
 * 刚点 / 长按的是哪一行：行在点击回调里先记下自己，紧接着同步调用的 `open` / `showMarks` 取走，
 * 弹窗就从这一行长出来。取走即清，不留着已经离开的行。
 */
private object InboxRowTap {
    var anchor: ElementAnchor? = null

    fun take(): ElementAnchor? = anchor.also { anchor = null }
}

/** 长按菜单里的一项；[danger] 是删除这类回不去的操作，图标画成红的。 */
private class RowAction(val label: String, val icon: ImageVector, val danger: Boolean = false, val run: () -> Unit)

/** 长按一条弹出的菜单；[header] 写明它从哪来、「此类」指哪一类。 */
private class RowMenu(val header: String, val actions: List<RowAction>)

/** 对一条待办的标注：[todoId] 非 null 时能改颜色（只有自建待办有）。 */
private class RowMarks(val item: InboxItem, val todoId: String?)

/**
 * 待办的颜色和重要程度，从长按菜单里进。
 *
 * 颜色存在 `SelfTodo` 上；重要程度所有待办都能标（存在 `InboxData.importance`，学校推来的那几条也算）——
 * 两者都**不影响排序**。
 */
@Composable
private fun RowMarksDialog(
    m: RowMarks,
    show: Boolean,
    anchor: ElementAnchor?,
    onDismissFinished: () -> Unit,
    onDismiss: () -> Unit,
) {
    RoundDialog(
        show = show,
        title = m.item.title,
        summary = m.item.source,
        anchor = anchor,
        onDismissRequest = onDismiss,
        onClosed = onDismissFinished,
    ) {
        Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
            m.todoId?.let { todoId ->
                var color by remember(todoId) { mutableStateOf(m.item.colorArgb) }
                TodoColorField(current = color, onPick = {
                    color = it
                    SelfTodoStore.setColor(todoId, it)
                })
                Spacer(Modifier.height(12.dp))
            }
            ImportanceRow(level = InboxRules.importanceOf(InboxStore.snapshot(), m.item.id)) {
                InboxStore.setImportance(m.item.id, it)
            }
            PillButton(
                text = NoticeStrings.current.actionDone,
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth().padding(top = 20.dp),
                primary = true,
            )
        }
    }
}

/** 一个小标题加一张卡片，卡片里的条目用细线隔开。 */
private fun LazyListScope.section(title: String, entries: List<Entry>) {
    item(key = "h:$title") { SmallTitle(title) }
    item(key = "c:$title") {
        SolidCard(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 6.dp), padding = PaddingValues(8.dp)) {
            entries.forEachIndexed { i, e ->
                key(e.key) {
                    SwipeActionRow(
                        swipeLeft = swipeSpecOf(e.swipeLeft) { e.onSwipe(e.swipeLeft) },
                        swipeRight = swipeSpecOf(e.swipeRight) { e.onSwipe(e.swipeRight) },
                    ) { InboxRow(e, joinAbove = entries.getOrNull(i - 1)?.unread == true, joinBelow = entries.getOrNull(i + 1)?.unread == true) }
                }
            }
        }
    }
}

private const val DAY_MS = 24 * 60 * 60 * 1000L

private fun todoSection(item: InboxItem, now: Long, strings: NoticeStringsTable) = when {
    // 自建待办过了截止不消失，单列一组提醒用户去处理
    item.sticky && item.expiresAt in 1 until now -> strings.sectionOverdue
    item.expiresAt > 0 && item.expiresAt - now < DAY_MS -> strings.sectionDueWithin24h
    else -> strings.tabTodo
}

private fun daySection(epoch: Long, strings: NoticeStringsTable): String {
    val day = localDateOf(epoch)
    val today = todayOnCampus()
    return when {
        day >= today -> strings.dayToday
        day == today.minus(1, kotlinx.datetime.DateTimeUnit.DAY) -> strings.dayYesterday
        day > today.minus(7, kotlinx.datetime.DateTimeUnit.DAY) -> strings.dayThisWeek
        else -> strings.dayEarlier
    }
}

private fun localDateOf(epoch: Long): LocalDate =
    campusDateTimeOf(epoch).date

/** 每类一个图标，颜色见 [InboxCategories.argb]，扫一眼就知道是哪儿来的。 */
private fun categoryIcon(category: String): SoftIcon = when (category) {
    InboxCategories.SELF -> SoftIcons.Check
    InboxCategories.SCHOOL_TODO -> SoftIcons.Receipt
    InboxCategories.BOOKING -> SoftIcons.Bus
    InboxCategories.LIBRARY -> SoftIcons.Seat
    InboxCategories.LMS -> SoftIcons.Folder
    InboxCategories.COUPON -> SoftIcons.Ticket
    InboxCategories.JUDGE -> SoftIcons.Thumb
    InboxCategories.GRADE -> SoftIcons.Trophy
    InboxCategories.SCHEDULE -> SoftIcons.Calendar
    InboxCategories.ATTENDANCE -> SoftIcons.Error
    InboxCategories.NOTICE -> SoftIcons.Mail
    InboxCategories.BULLETIN -> SoftIcons.Bell
    InboxCategories.CAMPUS_CARD -> SoftIcons.Card
    InboxCategories.PIDAI -> SoftIcons.Spark
    else -> SoftIcons.Info
}

/** 首页顶栏的铃铛：角标 = 未读消息组 + 没看过的待办。角标叠在按钮外面，不会被按钮的圆形裁掉。 */
@Composable
fun InboxBell(
    onClick: () -> Unit,
    clickable: Boolean = true,
    iconSize: Dp = 24.dp,
    /** 非点击模式的容器边长；嵌在圆钮里时传圆钮的尺寸，角标才会和圆钮对齐。 */
    containerSize: Dp = 48.dp,
    /**
     * 自己画不画角标。嵌在圆形玻璃钮里时传 `false`，改由圆钮的父层用 [InboxUnreadBadge]
     * 画在玻璃层**外面**——玻璃会把内容裁成圆形，画在里面角上会被弧边削掉。
     */
    showBadge: Boolean = true,
) {
    val strings = NoticeStrings.current
    val data = InboxStore.snapshot()
    // 键里带分钟：条目过了截止，角标也要减
    val now = com.xjtu.toolbox.ui.rememberCampusNow()
    val count = remember(data, now.date, now.hour, now.minute) { InboxRules.badge(data, Clock.System.now().toEpochMilliseconds()) }
    val desc = if (count > 0) strings.inboxBellUnreadDesc(count) else strings.inboxTitle
    Box {
        if (clickable) {
            AppIconButton(onClick = onClick) {
                Icon(
                    Icons.Default.Notifications,
                    contentDescription = desc,
                    tint = DzhzTheme.colors.ink,
                    modifier = Modifier.size(iconSize),
                )
            }
        } else {
            Box(Modifier.size(containerSize), contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Default.Notifications,
                    contentDescription = desc,
                    tint = DzhzTheme.colors.ink,
                    modifier = Modifier.size(iconSize),
                )
            }
        }
        // 角标画在本层（容器右上角）。**嵌在圆钮玻璃里的时候要把 showBadge 关掉、由圆钮的
        // 父层用 [InboxUnreadBadge] 画**——圆钮那层玻璃会把内容裁成圆形，画在里面必被弧边削掉。
        if (showBadge && count > 0) UnreadBadge(count, Modifier.align(Alignment.TopEnd).offset(x = (-2).dp, y = 4.dp))
    }
}

/**
 * 未读角标（可单独调用）：**玻璃小圆标**——与首页悬浮条里那枚「已添加几块」是同一个组件
 * （`:shared:designsystem` 的 `CountBadge`），只是底色换成品牌红。
 *
 * 玻璃感来自「半透明染色面 + 白细高光边 + 同色柔光投影」，**不采样、不模糊、不折射**：它自己
 * 不吃模糊与折射，那就没有理由为它跑一次离屏采样——直接半透明叠在下面那块玻璃（圆钮）上，
 * 透出它本身的颜色即可，这也是纯色背景下卡片的同一条做法（2026-11 维护者定）。
 *
 * 嵌在圆形玻璃钮里时，调用方应该把它画在**圆钮外面那一层**，否则会被玻璃的圆形裁剪削掉。
 */
@Composable
fun InboxUnreadBadge(modifier: Modifier = Modifier) {
    val data = InboxStore.snapshot()
    // 键里带分钟：条目过了截止，角标也要减
    val now = com.xjtu.toolbox.ui.rememberCampusNow()
    val count = remember(data, now.date, now.hour, now.minute) { InboxRules.badge(data, Clock.System.now().toEpochMilliseconds()) }
    if (count > 0) UnreadBadge(count, modifier)
}

@Composable
private fun UnreadBadge(count: Int, modifier: Modifier = Modifier) {
    CountBadge(count, modifier, accent = UnreadAccent)
}

/** 未读角标的品牌红：icon 与角标共用，别在别处另写一个红。 */
private val UnreadAccent = Color(0xFFE8453A)

private fun clockText(dateTime: kotlinx.datetime.LocalDateTime): String {
    val h = dateTime.hour.toString().padStart(2, '0')
    val m = dateTime.minute.toString().padStart(2, '0')
    return "$h:$m"
}

/** 有截止时间的待办报还剩多久（过了截止报逾期多久），其余报发生在什么时候。 */
private fun timeLabel(item: InboxItem, strings: NoticeStringsTable): String {
    if (item.expiresAt <= 0) return timeLabel(item.time, strings)
    val leftMs = item.expiresAt - Clock.System.now().toEpochMilliseconds()
    if (leftMs <= 0) return localizedOverdueText(-leftMs, strings)
    val minutes = leftMs / 60_000
    return when {
        minutes < 1 -> strings.dueSoon
        minutes < 60 -> strings.dueInMinutes(minutes.toInt())
        minutes < 24 * 60 -> strings.dueInHours((minutes / 60).toInt())
        else -> strings.dueOnDate(L10nFormat.monthDay(localDateOf(item.expiresAt)))
    }
}

private fun timeLabel(epoch: Long, strings: NoticeStringsTable): String {
    if (epoch <= 0) return ""
    val at = campusDateTimeOf(epoch)
    val minutes = (Clock.System.now().toEpochMilliseconds() - epoch) / 60_000
    return when {
        // 来源只给日期的（多数教务通知）落在零点整，说不出几点几分
        at.hour == 0 && at.minute == 0 && at.second == 0 ->
            if (at.date == todayOnCampus()) strings.dayToday else L10nFormat.monthDay(at.date)
        minutes < 60 -> L10nFormat.relativeMinutesAgo(minutes)
        at.date == todayOnCampus() -> clockText(at)
        else -> L10nFormat.monthDay(at.date)
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun InboxRow(e: Entry, joinAbove: Boolean, joinBelow: Boolean) {
    val strings = NoticeStrings.current
    val item = e.item
    val urgent = !e.dimmed && item.expiresAt > 0 && item.expiresAt - Clock.System.now().toEpochMilliseconds() < DAY_MS
    val container = DzhzTheme.colors.card

    // 这一行交出自己的样子：点开的详情 / 长按的操作弹窗从这一行长出来、收起时缩回来
    val anchor = rememberElementAnchor()
    val preview = rememberPreviewMenu()
    e.menu?.let { menu ->
        PreviewMenu(preview, cornerRadius = MessageRowCorner, containerColor = container, header = menu.header) {
            menu.actions.forEach { action ->
                option(action.label, icon = action.icon, danger = action.danger) {
                    // 菜单里点开的弹窗也从这一行长出来
                    InboxRowTap.anchor = anchor
                    action.run()
                }
            }
        }
    }

    // 公告正文是 Markdown，列表里只放纯文本摘要
    val body = remember(item.body, item.category) {
        (if (item.category == InboxCategories.BULLETIN) markdownSummary(item.body) else item.body).replace('\n', ' ').trim()
    }
    // 学校不少消息的标题就是系统名，和来源重复，这时直接拿正文当标题
    val titleIsSource = item.title == item.source && body.isNotBlank()
    val today = todayOnCampus()
    val title = if (titleIsSource) body else remember(item, today) { item.listTitle(today) }
    MessageRow(
        title = title,
        source = item.source,
        time = e.timeText ?: timeLabel(item, strings),
        icon = categoryIcon(item.category),
        color = e.accent ?: Color(InboxCategories.argb(item.category)),
        onClick = { InboxRowTap.anchor = anchor; e.onClick() },
        modifier = Modifier
            .previewMenuAnchor(preview)
            .morphSource(anchor, cornerRadius = MessageRowCorner, containerColor = container, smoothCorners = true),
        // 重要程度只写在说明最前面：顺序仍按截止时间，不插队
        note = listOfNotNull(
            localizedImportanceLabel(e.importance, strings),
            item.source,
            strings.messageGroupCount(e.count).takeIf { e.count > 1 },
            body.takeIf { it.isNotBlank() && !titleIsSource },
        ).joinToString(" · "),
        unread = e.unread,
        joinAbove = joinAbove,
        joinBelow = joinBelow,
        done = e.done,
        urgent = urgent,
        // 拿正文顶替标题的那种，和弹窗标题不是同一句话，不飞。短标题照样飞，会展开成全文
        anchor = anchor.takeUnless { titleIsSource },
        onLongClick = if (e.menu == null) null else preview::open,
    )
}

/** [MessageRow] 自己那层底的圆角，长成弹窗、长按浮起来时从它起步。 */
private val MessageRowCorner = 21.dp

@Composable
private fun InboxSettingsSheet(show: Boolean, data: InboxData, onDismiss: () -> Unit) {
    val strings = NoticeStrings.current
    BackHandler(enabled = show) { onDismiss() }
    RoundSheet(
        show = show,
        title = strings.inboxSettingsTitle,
        onDismissRequest = onDismiss,
    ) {
        val school = InboxStore.schoolCategories(data).map { InboxCategory(it, InboxCategories.schoolLabel(it)) }
        // 小白条留白放进滚动内容末尾，内容才能滚过小白条；读原始 navigationBars，
        // 外层 PageScaffold 已 consumeWindowInsets，navigationBarsPadding() 在这里会拿到 0（#978）
        val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
            SettingsGroup(strings.tabTodo, InboxCategories.todos, data)
            SettingsGroup(strings.tabMessages, InboxCategories.messages, data)
            if (school.isNotEmpty()) SettingsGroup(strings.settingsSchoolMessages, school, data)
            Text(
                strings.settingsCategoryNote,
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted,
                modifier = Modifier.padding(start = 4.dp, top = 12.dp),
            )
            SwipeSettingsGroup(data.swipe)
            Text(
                strings.settingsSwipeNote,
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted,
                modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 12.dp),
            )
            Spacer(Modifier.height(navBottom))
        }
    }
}

/** 左右滑各做什么：每类条目两行下拉，选项只列这一类能做的。 */
@Composable
private fun SwipeSettingsGroup(swipe: InboxSwipeSettings) {
    val strings = NoticeStrings.current
    val common = CommonStrings.current
    Text(
        strings.settingsSwipeTitle,
        style = DzhzTheme.type.note,
        fontWeight = FontWeight.SemiBold,
        color = DzhzTheme.colors.muted,
        modifier = Modifier.padding(start = 4.dp, top = 14.dp, bottom = 6.dp),
    )
    io.github.dzhz.ui.controls.AppOptionGroup {
        InboxSwipeKind.entries.forEach { kind ->
            listOf(true, false).forEach { left ->
                val current = swipe.actionOf(kind, left)
                io.github.dzhz.ui.overlay.AppDropdownPreference(
                    title = strings.swipeDirectionTitle(kind.localizedLabel(strings), if (left) strings.swipeLeft else strings.swipeRight),
                    items = kind.choices.map { it.localizedLabel(strings, common) },
                    selectedIndex = kind.choices.indexOf(current).coerceAtLeast(0),
                    onSelectedIndexChange = { InboxStore.setSwipe(kind, left, kind.choices[it]) },
                )
            }
        }
    }
}

/** 一组类别：和设置页一样的开关行。 */
@Composable
private fun SettingsGroup(title: String, categories: List<InboxCategory>, data: InboxData) {
    val strings = NoticeStrings.current
    Text(
        title,
        style = DzhzTheme.type.note,
        fontWeight = FontWeight.SemiBold,
        color = DzhzTheme.colors.muted,
        modifier = Modifier.padding(start = 4.dp, top = 14.dp, bottom = 6.dp),
    )
    io.github.dzhz.ui.controls.AppOptionGroup {
        categories.forEach { c ->
            io.github.dzhz.ui.lists.SwitchPreference(
                title = localizedCategoryLabel(c.key, strings),
                checked = c.key !in data.off,
                onCheckedChange = { InboxStore.setEnabled(c.key, it) },
            )
        }
    }
}

@Composable
private fun InboxDetailDialog(
    item: InboxItem,
    show: Boolean,
    anchor: ElementAnchor?,
    onAskPidai: (() -> Unit)? = null,
    onDismissFinished: () -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = NoticeStrings.current
    // 从点的那一行长出来：标题、来源落在那一行原来的位置上，关掉时缩回那一行
    RoundDialog(
        show = show,
        title = item.title,
        summary = "${item.source} · ${timeLabel(item.time, strings)}",
        anchor = anchor,
        onDismissRequest = onDismiss,
        onClosed = onDismissFinished,
    ) {
        Column {
            // 正文可以长按选中、复制：自建待办的备注常常就是要抄走的一段（日期、地点、一串编号），
            // 以前只能干看着。标题由弹窗自己画，包不进选择层，所以只有正文这一格。
            //
            // 限定高度与滚动都留在**外层**：`weight` 是 `ColumnScope` 的扩展，而 `SelectionContainer`
            // 的内容是 `BoxScope`，写进去连编都编不过；滚动也不该落在选择层里面。
            androidx.compose.foundation.text.selection.SelectionContainer(
                Modifier.weight(1f, fill = false).heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
            ) {
                if (item.category == InboxCategories.BULLETIN && item.body.isNotBlank()) {
                    GithubMarkdown(item.body, textStyle = DzhzTheme.type.small)
                } else {
                    Text(
                        item.body.ifBlank { item.title },
                        style = DzhzTheme.type.small,
                    )
                }
            }
            if (onAskPidai == null) {
                PillButton(text = strings.actionGotIt, onClick = onDismiss, modifier = Modifier.fillMaxWidth().padding(top = 12.dp), primary = true)
            } else {
                DialogButtons(
                    strings.actionAskPidaiFollowUp,
                    { onDismiss(); onAskPidai() },
                    cancel = strings.actionGotIt,
                    onCancel = onDismiss,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        }
    }
}
