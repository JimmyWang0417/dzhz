package com.xjtu.toolbox.lms

import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.UiText
import com.xjtu.toolbox.lms.l10n.LmsStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings
import androidx.compose.foundation.layout.Arrangement
import io.github.dzhz.ui.controls.ChoiceTile
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.theme.SemanticColors
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.theme.TextSizes
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.ProgressLine
import io.github.dzhz.ui.surface.LayerColors
import io.github.dzhz.ui.lists.GroupRowShape
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.controls.IconTile
import io.github.dzhz.ui.controls.AppCheckbox
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.surface.ContinuousRoundedShape
import androidx.compose.foundation.layout.Box
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.input.appCombinedClickable
import io.github.dzhz.ui.motion.sharedText
import androidx.compose.ui.graphics.Shape

import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope


import androidx.compose.foundation.ExperimentalFoundationApi

import io.github.dzhz.ui.glass.PageScaffold

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjtu.toolbox.platform.Log
import io.github.dzhz.ui.platform.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import com.xjtu.toolbox.schedule.CourseColorDialog
import com.xjtu.toolbox.auth.LocalAuthExpiry
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.lists.AppSelectionBarHost
import io.github.dzhz.ui.lists.SelectionAction
import io.github.dzhz.ui.lists.rememberRetainedLazyStaggeredGridState
import io.github.dzhz.ui.adaptive.AdaptiveCardGrid
import io.github.dzhz.ui.adaptive.fullLineItem
import androidx.compose.foundation.lazy.staggeredgrid.items
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.launch
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior

private const val TAG = "LmsScreen"

// ════════════════════════════════════════
//  页面 2 — 活动列表
// ════════════════════════════════════════

private sealed class CourseContentFilter {
    data object All : CourseContentFilter()
    data object Bulletin : CourseContentFilter()
    /** 新站的一栏（[LmsCategoryKeys]），成员以学校分栏接口为准。 */
    data class Category(val key: String) : CourseContentFilter()
}

/** 记在 [LmsPageCache.selectedCategories] 里代表「公告」的键。 */
private const val BULLETIN_KEY = "bulletin"

@Composable
internal fun ActivityListPage(
    source: LmsSource,
    cache: LmsPageCache,
    course: LmsCourseSummary,
    onBack: () -> Unit,
    onActivitySelected: (LmsActivity) -> Unit,
    onBulletinSelected: (LmsBulletin) -> Unit,
    onOpenUrl: ((String) -> Unit)? = null,
    onOpenTask: ((LmsClassroomTask) -> Unit)? = null,
    onAskAgent: ((com.xjtu.toolbox.agent.AgentForward) -> Unit)? = null,
) {
    val strings = LmsStrings.current
    val common = CommonStrings.current
    val authExpiry = LocalAuthExpiry.current
    val lmsRoute = LocalLmsRoute.current
    val activities = cache.activities[course.id].orEmpty()
    val bulletins = cache.bulletins[course.id].orEmpty()
    var isLoading by remember { mutableStateOf(cache.activities[course.id] == null && cache.bulletins[course.id] == null) }
    var errorText by remember { mutableStateOf<UiText?>(null) }
    var filter by remember {
        mutableStateOf<CourseContentFilter>(
            when (val key = cache.selectedCategories[course.id]) {
                null -> CourseContentFilter.All
                BULLETIN_KEY -> CourseContentFilter.Bulletin
                else -> CourseContentFilter.Category(key)
            }
        )
    }
    val scope = rememberCoroutineScope()

    // ── 批量下载（照 yan-xiaoo/XJTUToolBox）：勾选活动 → 选下载内容 → 后台收集并下载 ──
    var selecting by remember { mutableStateOf(false) }
    val picked = remember { mutableStateListOf<Int>() }
    var showBatchDialog by remember { mutableStateOf(false) }
    var openExtra by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<LmsExtra?>(null) }
    val batchState by LmsBatchDownload.state.collectAsStateWithLifecycle()
    BackHandler(enabled = selecting) { selecting = false; picked.clear() }

    LaunchedEffect(filter) {
        cache.selectedCategories[course.id] = when (val f = filter) {
            CourseContentFilter.All -> null
            CourseContentFilter.Bulletin -> BULLETIN_KEY
            is CourseContentFilter.Category -> f.key
        }
    }

    val listState = rememberRetainedLazyStaggeredGridState("lms_activities_${course.id}")
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    // 玻璃顶栏（经典风格下为 null，一切照旧），用法见 ui/glass/GlassTopBar.kt

    fun loadActivities() {
        scope.launch {
            isLoading = true
            errorText = null
            try {
                supervisorScope {
                    val load = async { cache.syncActivities(source, course.id) }
                    launch {
                        runCatching { cache.syncBulletins(source, course.id) }
                            .onFailure { Log.w(TAG, "syncBulletins error", it) }
                    }.join()
                    load.await()
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (e: Exception) {
                if (e is com.xjtu.toolbox.error.SessionExpiredFailure) {
                    authExpiry.onAuthExpired(lmsRoute, onBack)
                } else {
                    Log.e(TAG, "loadActivities error", e)
                    errorText = FriendlyError.uiText(e) { LmsStrings.of(it).actionLoadCourseContent }
                }
            } finally {
                isLoading = false
            }
        }
    }

    LaunchedEffect(Unit) {
        if (!cache.activitiesSynced(course.id) || !cache.bulletinsSynced(course.id)) loadActivities()
    }

    val categories = cache.outlines[course.id]?.categories ?: remember(activities) { lmsCategoriesByType(activities) }

    val sortedBulletins = remember(bulletins) {
        // 列表键是 `b_<id>`，接口偶尔回同一条两遍时重复键会让 LazyColumn 直接崩
        bulletins.distinctBy { it.id }.sortedByDescending { it.createdAt }
    }

    // 只看作业时（筛了「作业」，或这门课只有作业且当前全览）补查提交态，交过的沉底
    val selectedCategory = (filter as? CourseContentFilter.Category)?.key
    val homeworkOnly = (selectedCategory ?: categories.singleOrNull()?.key) == LmsCategoryKeys.HOMEWORK
    // 提交态先按上次落盘的结论画上：联网那串逐条查询要几秒，中间不该是一片「没交过」。
    // 只读盘，不发请求 —— 现查仍走下面那条 homeworkOnly 的分支。
    LaunchedEffect(Unit) { cache.restoreSubmitted() }
    LaunchedEffect(homeworkOnly, activities) {
        if (homeworkOnly) cache.syncSubmitted(source, activities.filter { it.type == LmsActivityType.HOMEWORK })
    }

    // 从新到旧：有开始时间按开始时间，没有按创建时间（都是同一种 UTC 格式，按字符串比即可）
    val inCategory = categories.firstOrNull { it.key == selectedCategory }?.activityIds?.toHashSet()
    val categoryActivities = if (inCategory == null) activities else activities.filter { it.id in inCategory }
    // 栏内再按类型筛（同新站课件栏的「全部 ▾」）：选项取这一栏实际有的类型，学校新增的类型也会出现
    val typesInCategory = if (inCategory == null) emptyList() else categoryActivities.map(::typeKey).distinct()
    val typeFilterKey = "${course.id}/$selectedCategory"
    // 刷新后这一栏没有这种类型了就当「全部」，免得列表空着、筛选行又藏起来清不掉
    val typeFilter = cache.selectedTypes[typeFilterKey]?.takeIf { it in typesInCategory }
    // 列表键就是活动 id：同一条重复出现会让列表直接崩，先去重
    val filteredActivities = categoryActivities.filter { typeFilter == null || typeKey(it) == typeFilter }
        .distinctBy { it.id }
        .sortedByDescending { a -> a.startTime?.takeIf { it.isNotBlank() } ?: a.createdAt }
        .let { list -> if (homeworkOnly) list.sortedBy { cache.submitted(it) == true } else list }

    // 作业栏按待交 / 已交分组，其余按月份（列表已是新到旧）
    val groups = if (homeworkOnly) {
        filteredActivities.partition { cache.submitted(it) != true }
            .let { (todo, done) -> listOf(strings.groupHomeworkTodo to todo, strings.groupHomeworkDone to done) }.filter { it.second.isNotEmpty() }
    } else {
        filteredActivities.groupBy(::monthLabel).toList()
    }

    var pickColor by remember { mutableStateOf(false) }
    if (pickColor) CourseColorDialog(course.name, lmsAccent(course)) { pickColor = false }

    // 分类：全部、公告（有才出）、各类活动
    val filters = buildList {
        add(CourseContentFilter.All)
        if (bulletins.isNotEmpty()) add(CourseContentFilter.Bulletin)
        categories.forEach { add(CourseContentFilter.Category(it.key)) }
    }

    PageScaffold(
        title = course.name,
        // 课程卡上的课名飞到这里（一镜到底）
        titleModifier = Modifier.sharedText(courseTitleKey(course.id)),
        onBack = onBack,
        scrollBehavior = scrollBehavior,
        actions = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassToolbarActionButton(onClick = { pickColor = true }) {
                    Icon(Icons.Default.Palette, contentDescription = strings.courseColorDesc, tint = lmsAccent(course))
                }
                // 批量下载要能把文件落下来（`source.saveDownload` = 取字节 + 写下载位置）：
                // serve 形态两样都没有 ⇒ 这一档整个不出现 —— 与「课堂回放」那一行
                // 按 `supportsVideoQueue` 收口同一条规矩（点了会失败的东西不摆出来）。
                // 位置固定留着：这一页能不能批量下载随分类变（切到「公告」就不能），按钮出没会把左边的调色盘挤来挤去。
                // 不能用时走按钮原生的禁用态（图标变灰、不响应），不设透明度：玻璃按钮半透明时投影画不出来；
                // 「下载 / 关闭」两个图标原地交叉淡化
                if (activities.any { source.canBatch(it.type) } && source.supportsDownload) {
                    val batchAvailable = filter !is CourseContentFilter.Bulletin
                    GlassToolbarActionButton(
                        enabled = batchAvailable,
                        onClick = {
                            selecting = !selecting
                            if (!selecting) picked.clear()
                        },
                    ) {
                        androidx.compose.animation.Crossfade(selecting, label = "batchIcon") { on ->
                            Icon(
                                if (on) Icons.Default.Close else Icons.Default.Download,
                                contentDescription = if (on) strings.batchExitDesc else strings.batchDownloadDesc,
                            )
                        }
                    }
                }
                // 批量选择时不给打开：去了网页再回来，勾选就没了
                LmsExtrasMenu(courseExtras(source, course.id), enabled = !selecting) { openExtra = it }
            }
        },
        bottomContent = {
            if (filters.size > 2) io.github.dzhz.ui.page.DockedPageTabs(
                tabs = filters.map {
                    when (it) {
                        CourseContentFilter.All -> common.all
                        CourseContentFilter.Bulletin -> strings.tabBulletin
                        is CourseContentFilter.Category -> lmsCategoryTitle(it.key)
                    }
                },
                selectedTabIndex = filters.indexOf(filter).coerceAtLeast(0),
                onTabSelected = { i ->
                    filter = filters[i]
                    if (filter is CourseContentFilter.Bulletin) {
                        selecting = false
                        picked.clear()
                    }
                },
            )
        },
    ) { page ->
        // 去网页前先收起，半屏页不盖在网页上
        val openUrl: ((String) -> Unit)? = onOpenUrl?.let { open -> { url -> openExtra = null; open(url) } }
        LmsExtraSheet(openExtra, onDismiss = { openExtra = null }) { extra ->
            when (extra) {
                LmsExtra.ATTENDANCE -> LmsClassroomSection(source, course.id, onOpenTask, openUrl, cache.rollcallOutcomes)
                LmsExtra.INTERACTION -> LmsClassroomSection(source, course.id, onOpenTask, openUrl) {
                    openExtra = LmsExtra.ATTENDANCE
                }
                LmsExtra.STUDY_STATS -> LmsStudyStatsSection(source, course.id)
                LmsExtra.AI_ASSISTANT -> LmsAiAssistantSection(source, course.id, openUrl)
                LmsExtra.KNOWLEDGE -> LmsKnowledgeSection(source, course.id, openUrl)
                LmsExtra.CORRECTIONS -> LmsCorrectionsSection(source, course.id, openUrl)
                else -> Unit
            }
        }
        if (showBatchDialog) {
            BatchDownloadDialog(
                count = picked.size,
                source = source,
                hasHomework = activities.any { it.id in picked && it.type == LmsActivityType.HOMEWORK },
                hasLesson = activities.any { it.id in picked && it.type in REPLAY_TYPES },
                onDismiss = { showBatchDialog = false },
                onStart = { options ->
                    showBatchDialog = false
                    LmsBatchDownload.start(source, course.name, activities.filter { it.id in picked }, options)
                    selecting = false
                    picked.clear()
                },
            )
        }
        // 批量下载时底部换成操作条，分类先收起
        Box(Modifier.fillMaxSize()) {
        // 能选的按当前筛选算；全选也只动看得见的这些
        val pickable = filteredActivities.filter { source.canBatch(it.type) }
        val allPicked = pickable.isNotEmpty() && pickable.all { it.id in picked }
        AppSelectionBarHost(
            selecting = selecting,
            status = strings.selectedCountShort(picked.size),
            actions = listOf(
                if (allPicked) SelectionAction(BatchAction.PICK_ALL, strings.deselectAll, Icons.Default.Deselect)
                else SelectionAction(BatchAction.PICK_ALL, strings.selectAll, Icons.Default.SelectAll, enabled = pickable.isNotEmpty()),
                SelectionAction(
                    BatchAction.DOWNLOAD, if (LmsBatchDownload.isRunning) strings.downloadingStatus else strings.downloadAction, Icons.Default.Download,
                    enabled = picked.isNotEmpty() && !LmsBatchDownload.isRunning,
                ),
            ),
            onAction = { action ->
                when (action) {
                    BatchAction.PICK_ALL ->
                        if (allPicked) picked.removeAll(pickable.map { it.id }.toSet())
                        else pickable.forEach { if (it.id !in picked) picked.add(it.id) }
                    BatchAction.DOWNLOAD -> showBatchDialog = true
                }
            },
            modifier = Modifier.fillMaxSize(),
        ) {
        Box(Modifier.fillMaxSize()) {
            val hasContent = activities.isNotEmpty() || bulletins.isNotEmpty()
            when {
                // 两边都到了才出列表：先回来的一边单独露面，另一边再插进来，整页会跳
                isLoading && (cache.activities[course.id] == null || cache.bulletins[course.id] == null) ->
                    LoadingState(strings.loadingCourseContent, modifier = Modifier.align(Alignment.Center))
                errorText != null && !hasContent -> ErrorState(errorText!!.resolve(), onRetry = { loadActivities() }, modifier = Modifier.align(Alignment.Center))
                !hasContent -> EmptyState(strings.emptyCourseContent, modifier = Modifier.align(Alignment.Center))
                else -> {
                    // 宽屏卡片分两三列（见 AdaptiveCardGrid）；卡片自带外边距，间距给 0
                    AdaptiveCardGrid(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = page.top, bottom = 16.dp),
                        spacing = 0.dp,
                        horizontalSpacing = 0.dp,
                    ) {
                        // 课程色带：从课程卡飞过来的那一块（一镜到底）
                        fullLineItem(key = "hero") { CourseHero(course) }
                        errorText?.let { err ->
                            fullLineItem(key = "activity_retry") {
                                NoticeBar(err.resolve(), Modifier.padding(horizontal = 16.dp, vertical = 6.dp), tone = NoticeTone.Danger, trailing = { PillButton(common.retry, { loadActivities() }, small = true) })
                            }
                        }
                        val batch = batchState
                        if (batch !is LmsBatchDownload.State.Idle) fullLineItem(key = "batch") {
                            BatchProgressCard(batch, source)
                        }
                        fullLineItem(key = "count") {
                            val countLabel = when {
                                selecting -> strings.batchPickHint
                                else -> {
                                    val count = when (filter) {
                                        CourseContentFilter.All -> activities.size + bulletins.size
                                        CourseContentFilter.Bulletin -> sortedBulletins.size
                                        is CourseContentFilter.Category -> filteredActivities.size
                                    }
                                    strings.itemsCount(count)
                                }
                            }
                            Text(
                                countLabel,
                                fontSize = TextSizes.Note,
                                color = DzhzTheme.colors.muted,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                            )
                        }
                        if (typesInCategory.size > 1 && !selecting) {
                            fullLineItem(key = "type_filter") {
                                io.github.dzhz.ui.controls.AppChipTabRow(
                                    options = listOf("") + typesInCategory,
                                    selected = typeFilter.orEmpty(),
                                    onSelect = { cache.selectedTypes[typeFilterKey] = it.ifEmpty { null } },
                                    label = { if (it.isEmpty()) common.all else typeLabel(it) },
                                )
                            }
                        }

                        when (filter) {
                            is CourseContentFilter.Bulletin -> {
                                items(sortedBulletins, key = { "b_${it.id}" }) { bulletin ->
                                    Box(Modifier.animateItem()) { LmsBulletinCard(
                                        bulletin = bulletin,
                                        onClick = { onBulletinSelected(bulletin) }
                                    ) }
                                }
                            }
                            is CourseContentFilter.Category -> {
                                activityGroups(groups) { activity, shape, divider ->
                                    val canPick = source.canBatch(activity.type)
                                    LmsActivityCard(
                                        activity,
                                        courseName = course.name,
                                        shape = shape,
                                                                    submitted = cache.submitted(activity) == true,
                                        selected = if (selecting) activity.id in picked else null,
                                        enabled = !selecting || canPick,
                                        onAskAgent = if (selecting) null else onAskAgent?.let { ask ->
                                            { ask(com.xjtu.toolbox.agent.AgentForward.lmsActivity(course, activity, activity.type.displayName())) }
                                        },
                                    ) {
                                        when {
                                            !selecting -> onActivitySelected(activity)
                                            !canPick -> Unit
                                            activity.id in picked -> picked.remove(activity.id)
                                            else -> picked.add(activity.id)
                                        }
                                    }
                                }
                            }
                            is CourseContentFilter.All -> {
                                if (!selecting && sortedBulletins.isNotEmpty()) {
                                    items(sortedBulletins, key = { "b_${it.id}" }) { bulletin ->
                                        LmsBulletinCard(
                                            bulletin = bulletin,
                                            onClick = { onBulletinSelected(bulletin) }
                                        )
                                    }
                                }
                                activityGroups(groups) { activity, shape, divider ->
                                    val canPick = source.canBatch(activity.type)
                                    LmsActivityCard(
                                        activity,
                                        courseName = course.name,
                                        shape = shape,
                                                                    submitted = cache.submitted(activity) == true,
                                        selected = if (selecting) activity.id in picked else null,
                                        enabled = !selecting || canPick,
                                        onAskAgent = if (selecting) null else onAskAgent?.let { ask ->
                                            { ask(com.xjtu.toolbox.agent.AgentForward.lmsActivity(course, activity, activity.type.displayName())) }
                                        },
                                    ) {
                                        when {
                                            !selecting -> onActivitySelected(activity)
                                            !canPick -> Unit
                                            activity.id in picked -> picked.remove(activity.id)
                                            else -> picked.add(activity.id)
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
    }
}

private enum class BatchAction { PICK_ALL, DOWNLOAD }

private val REPLAY_TYPES = setOf(LmsActivityType.LESSON, LmsActivityType.LECTURE_LIVE)

internal fun LmsSource.canBatch(type: LmsActivityType): Boolean =
    type == LmsActivityType.MATERIAL || type == LmsActivityType.HOMEWORK || type == LmsActivityType.LESSON ||
        (type == LmsActivityType.LECTURE_LIVE && supportsVideoQueue)

@Composable
private fun BatchDownloadDialog(
    count: Int,
    source: LmsSource,
    hasHomework: Boolean,
    hasLesson: Boolean,
    onDismiss: () -> Unit,
    onStart: (LmsBatchDownload.Options) -> Unit,
) {
    var perActivity by remember(source.chooseDownloadLocation) { mutableStateOf(!source.chooseDownloadLocation) }
    var uploads by remember { mutableStateOf(true) }
    var submissions by remember { mutableStateOf(true) }
    var marked by remember { mutableStateOf(false) }
    var replays by remember { mutableStateOf(false) }
    val strings = LmsStrings.current
    val common = CommonStrings.current
    BackHandler(onBack = onDismiss)
    io.github.dzhz.ui.overlay.RoundDialog(
        show = true,
        title = LmsStrings.current.lmsActivityListDownloadActivities(count),
        summary = source.batchDestination(),
        onDismissRequest = onDismiss,
    ) {
        Column {
            if (!source.chooseDownloadLocation) {
                BatchOptionRow(LmsStrings.current.batchOptPerActivityTitle, LmsStrings.current.lmsActivityListTurnOffPlaceEverythingCourse, perActivity) { perActivity = it }
            }
            BatchOptionRow(LmsStrings.current.batchOptUploadsTitle, LmsStrings.current.batchOptUploadsDesc, uploads) { uploads = it }
            if (hasHomework) {
                BatchOptionRow(strings.batchOptSubmissionsTitle, strings.batchOptSubmissionsDesc, submissions) { submissions = it }
                BatchOptionRow(strings.batchOptMarkedTitle, strings.batchOptMarkedDesc, marked) { marked = it }
            }
            if (hasLesson && source.supportsVideoQueue) {
                BatchOptionRow(LmsStrings.current.classReplay, LmsStrings.current.batchOptReplaysDesc, replays) { replays = it }
            }
            Spacer(Modifier.height(4.dp))
            DialogButtons(
                LmsStrings.current.batchStart,
                { onStart(LmsBatchDownload.Options(perActivity, uploads, submissions && hasHomework, marked && hasHomework, replays && hasLesson && source.supportsVideoQueue)) },
                cancel = LmsStrings.current.cancel, onCancel = onDismiss,
                enabled = uploads || (hasHomework && (submissions || marked)) || (hasLesson && replays),
            )
        }
    }
}
@Composable
private fun BatchOptionRow(title: String, summary: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    ChoiceTile(title, checked, multiple = true, { onChange(!checked) }, Modifier.fillMaxWidth(), note = summary)
}
internal fun LmsSource.batchDestination(course: String? = null): String = when {
    chooseDownloadLocation -> if (course == null) LmsStrings.current.batchDestPick else LmsStrings.current.batchDestPicked
    course == null -> LmsStrings.current.batchDestPrefix(publicPathLabel())
    else -> LmsStrings.current.batchDestCourse(publicPathLabel(), LmsBatchDownload.sanitize(course))
}

@Composable
private fun BatchProgressCard(state: LmsBatchDownload.State, source: LmsSource) {
    val strings = LmsStrings.current
    SolidCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Column(Modifier.padding(14.dp)) {
            when (state) {
                is LmsBatchDownload.State.Collecting -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(LmsStrings.current.batchCollecting(state.courseName, state.done + 1, state.total),
                            style = DzhzTheme.type.small, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        io.github.dzhz.ui.controls.TextLink(text = LmsStrings.current.batchStop, onClick = { LmsBatchDownload.cancel() })
                    }
                    Text(state.current, style = DzhzTheme.type.note, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = DzhzTheme.colors.muted)
                    Spacer(Modifier.height(8.dp))
                    ProgressLine(null)
                }
                is LmsBatchDownload.State.Downloading -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(strings.batchDownloading(state.done, state.total) + if (state.failed > 0) strings.batchDownloadingFailedSuffix(state.failed) else "",
                            style = DzhzTheme.type.small, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        PillButton(strings.batchStop, { LmsBatchDownload.cancel() }, small = true)
                    }
                    Text(state.current, style = DzhzTheme.type.note, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = DzhzTheme.colors.muted)
                    Spacer(Modifier.height(8.dp))
                    ProgressLine(if (state.total == 0) null else state.done.toFloat() / state.total)
                }
                is LmsBatchDownload.State.Finished -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                strings.batchFinishedFiles(if (state.cancelled) strings.batchStopped else strings.batchFinished, state.ok),
                                style = DzhzTheme.type.small, fontWeight = FontWeight.Medium,
                            )
                            val notes = buildList {
                                if (state.unrecorded > 0) add(LmsStrings.current.lmsActivityListFilesSavedWithoutDownloadHistory(state.unrecorded))
                                if (state.forbidden > 0) add(LmsStrings.current.batchNoteForbidden(state.forbidden))
                                if (state.failed - state.forbidden > 0) add(LmsStrings.current.batchNoteFailed(state.failed - state.forbidden))
                                if (state.detailFailed > 0) add(LmsStrings.current.batchNoteDetailFailed(state.detailFailed))
                                if (state.videosQueued > 0) add(LmsStrings.current.batchNoteVideosQueued(state.videosQueued))
                                if (state.videosFailed > 0) add(LmsStrings.current.lmsActivityListReplaysCouldNotAddedDownloads(state.videosFailed))
                                if (!state.cancelled && state.ok == 0 && state.failed == 0 && state.videosFailed == 0 && state.videosQueued == 0 && state.detailFailed == 0) add(LmsStrings.current.batchNoteNothing)
                            }
                            if (notes.isNotEmpty()) Text(notes.joinToString("；"), style = DzhzTheme.type.note,
                                color = DzhzTheme.colors.muted)
                            if (state.ok > 0) Text(source.batchDestination(state.courseName),
                                style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
                        }
                        io.github.dzhz.ui.controls.TextLink(text = strings.ackGotIt, onClick = { LmsBatchDownload.dismiss() })
                    }
                }
                LmsBatchDownload.State.Idle -> Unit
            }
        }
    }
}
/** 活动类型的筛选键：学校的原始类型串，老缓存没有它时用认得的类型值。 */
private fun typeKey(a: LmsActivity): String = a.typeValue.ifEmpty { a.type.value }

/** 筛选标签上的说法：认得的类型用中文名，学校新增的类型原样显示。 */
private fun typeLabel(key: String): String =
    LmsActivityType.fromString(key).let { if (it == LmsActivityType.UNKNOWN) key else it.displayName() }

/** 「2026 年 6 月」：按开始时间，没有就按创建时间。 */
private fun monthLabel(a: LmsActivity): String {
    val s = LmsStrings.of(AppLocale.current)
    val raw = a.startTime?.takeIf { it.isNotBlank() } ?: a.createdAt
    if (raw.isBlank()) return s.unknownDate
    val day = formatLmsTime(raw)
    val year = day.take(4)
    val month = day.drop(5).take(2).trimStart('0')
    return if (year.length == 4 && month.isNotEmpty()) s.yearMonth(year, month) else s.unknownDate
}

/** 一组活动连成一整块：组头写「几月 · 几项」，组内用细线隔开，首尾两行圆角。 */
private fun LazyStaggeredGridScope.activityGroups(
    groups: List<Pair<String, List<LmsActivity>>>,
    row: @Composable (LmsActivity, Shape, Boolean) -> Unit,
) {
    groups.forEach { (label, list) ->
        fullLineItem(key = "group_$label") {
            Text(
                LmsStrings.current.groupHeaderCount(label, list.size),
                fontSize = TextSizes.Note,
                fontWeight = FontWeight.Medium,
                color = DzhzTheme.colors.muted,
                modifier = Modifier.animateItem().padding(start = 24.dp, end = 24.dp, top = 14.dp, bottom = 6.dp),
            )
        }
        list.forEachIndexed { i, a ->
            // 换类型筛选：留下的挪位，新出现的淡入
            fullLineItem(key = a.id) { Box(Modifier.animateItem()) { row(a, GroupRowShape(i == 0, i == list.lastIndex), i > 0) } }
        }
    }
}

/** 课程页顶上的大色带：课程卡上那条色带长成的，写着老师、学分、学期。 */
@Composable
private fun CourseHero(course: LmsCourseSummary) {
    val strings = LmsStrings.current
    val facts = listOfNotNull(
        course.instructorNames.takeIf { it.isNotBlank() },
        course.credit.takeIf { it.isNotEmpty() }?.let { strings.creditLabel(it) },
        course.semesterLabel.takeIf { it.isNotBlank() },
    ).joinToString(" · ")
    CourseBand(
        course,
        shape = ContinuousRoundedShape(Corners.Card),
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().height(128.dp),
    ) {
        if (facts.isNotEmpty()) {
            Text(
                facts,
                fontSize = TextSizes.Note,
                fontWeight = FontWeight.Medium,
                color = DzhzTheme.colors.ink.copy(alpha = 0.78f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomStart).padding(start = 16.dp, end = 96.dp, bottom = 14.dp),
            )
        }
    }
}

@Composable
private fun LmsActivityCard(
    activity: LmsActivity,
    /** 用来从标题里去掉重复的课名（见 lmsShortTitle）。 */
    courseName: String,
    shape: Shape = GroupRowShape(first = true, last = true),
    /** 组内非首行：顶上画一道细分隔线。 */
    divider: Boolean = false,
    /** 作业已交过，标「已提交」。 */
    submitted: Boolean = false,
    /** 批量选择时的勾选状态；null 表示不在选择模式。 */
    selected: Boolean? = null,
    enabled: Boolean = true,
    onAskAgent: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Box {
        LmsActivityCardBody(
            activity = activity,
            courseName = courseName,
            shape = shape,
            submitted = submitted,
            selected = selected,
            enabled = enabled,
            onLongPress = onAskAgent?.let { { menuOpen = true } },
            onClick = onClick,
        )
        if (onAskAgent != null) {
            io.github.dzhz.ui.overlay.AppDropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                morph = io.github.dzhz.ui.overlay.MenuMorph.FromRow,
            ) {
                option(LmsStrings.current.askXiaodai) { onAskAgent() }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun LmsActivityCardBody(
    activity: LmsActivity,
    courseName: String,
    shape: Shape,
    submitted: Boolean,
    selected: Boolean?,
    enabled: Boolean,
    onLongPress: (() -> Unit)?,
    onClick: () -> Unit,
) {
    val strings = LmsStrings.current
    val (icon, color) = activityTypeVisual(activity.type)
    val cs = DzhzTheme.colors
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 1.dp)
            .graphicsLayerAlpha(if (enabled) 1f else 0.45f)
            // 点开时这张卡长成活动详情顶上的信息卡（一镜到底）
            .lmsShared(activityCardKey(activity.id), shape)
            .clip(shape)
            // 和课程卡、其他页面的卡片同一个不透明底色：贴在页面底色上看得出边界
            .background(LayerColors.card)
            .appCombinedClickable(onClick = onClick, onLongClick = onLongPress),
    ) {
        // 作业给截止（列表接口带 deadline，缺了退回 end_time）；其余活动给开始时间。都带上标签，
        // 免得把作业的开放时间当成截止（#266）
        val due = activity.deadline?.takeIf { it.isNotBlank() } ?: activity.endTime?.takeIf { it.isNotBlank() }
        // 标题里已经有时间段（课堂录播）的，这一行只写日期，不再重复开始时间
        val titleHasRange = lmsTitleParts(activity.title, courseName).range != null
        val time = if (activity.type == LmsActivityType.HOMEWORK) due?.let { strings.duePrefixTime(formatLmsTime(it)) }
        else activity.startTime?.takeIf { it.isNotBlank() }?.let { formatLmsTime(it) }
            ?.let { if (titleHasRange) it.substringBefore(' ') else it }
        ListRow(
            lmsShortTitle(activity.title, courseName, activity.type.displayName()),
            note = listOfNotNull(activity.type.displayName(), time, strings.topicCount(activity.topicCount).takeIf { activity.type == LmsActivityType.FORUM && activity.topicCount > 0 }).joinToString(" · "),
            leading = { IconTile(icon, color, size = 40.dp) },
            trailing = {
                if (submitted) Tag(strings.tagSubmitted, color = SemanticColors.current.success.foreground) else if (activity.isClosed) Tag(strings.tagEnded)
                if (selected != null && enabled) AppCheckbox(selected, null)
            },
            chevron = selected == null, titleModifier = Modifier.sharedText(activityTitleKey(activity.id)),
        )
    }
}

private fun Modifier.graphicsLayerAlpha(a: Float): Modifier =
    if (a >= 1f) this else this.then(Modifier.alpha(a))
