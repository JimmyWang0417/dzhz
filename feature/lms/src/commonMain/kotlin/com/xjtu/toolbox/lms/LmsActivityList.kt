package com.xjtu.toolbox.lms

import com.xjtu.toolbox.ui.components.TextLinkDefaults
import com.xjtu.toolbox.ui.components.TextLink
import com.xjtu.toolbox.ui.components.LoadingState
import com.xjtu.toolbox.ui.components.ErrorState
import com.xjtu.toolbox.ui.components.EmptyState
import com.xjtu.toolbox.ui.input.appCombinedClickable
import com.xjtu.toolbox.ui.components.sharedText
import androidx.compose.ui.graphics.Shape

import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope


import androidx.compose.foundation.ExperimentalFoundationApi

import com.xjtu.toolbox.ui.glass.PageScaffold

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import com.xjtu.toolbox.schedule.CourseColorDialog
import com.xjtu.toolbox.auth.LocalAuthExpiry
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjtu.toolbox.ui.components.AppSegmentedTabs
import com.xjtu.toolbox.ui.components.rememberRetainedLazyStaggeredGridState
import com.xjtu.toolbox.ui.adaptive.AdaptiveCardGrid
import com.xjtu.toolbox.ui.adaptive.fullLineItem
import androidx.compose.foundation.lazy.staggeredgrid.items
import com.xjtu.toolbox.ui.glass.*
import com.xjtu.toolbox.ui.glass.CouiToolbarActionButton
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.launch
import com.xjtu.toolbox.ui.components.LinearProgressIndicator
import com.xjtu.toolbox.ui.components.Switch
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import com.xjtu.toolbox.ui.glass.rememberCouiTopAppBarScrollBehavior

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
    onAskAgent: ((com.xjtu.toolbox.agent.AgentForward) -> Unit)? = null,
) {
    val authExpiry = LocalAuthExpiry.current
    val lmsRoute = LocalLmsRoute.current
    val activities = cache.activities[course.id].orEmpty()
    val bulletins = cache.bulletins[course.id].orEmpty()
    var isLoading by remember { mutableStateOf(cache.activities[course.id] == null && cache.bulletins[course.id] == null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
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
    var openExtra by remember { mutableStateOf<LmsExtra?>(null) }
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
    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
    // 玻璃顶栏（经典风格下为 null，一切照旧），用法见 ui/glass/GlassTopBar.kt

    fun loadActivities() {
        scope.launch {
            isLoading = true
            errorMsg = null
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
                    errorMsg = com.xjtu.toolbox.error.FriendlyError.of(e, "加载课程内容")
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
            .let { (todo, done) -> listOf("待交" to todo, "已交" to done) }.filter { it.second.isNotEmpty() }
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
                CouiToolbarActionButton(onClick = { pickColor = true }) {
                    Icon(Icons.Default.Palette, contentDescription = "课程颜色", tint = lmsAccent(course))
                }
                // 批量下载要能把文件落下来（`source.saveDownload` = 取字节 + 写下载位置）：
                // serve 形态两样都没有 ⇒ 这一档整个不出现 —— 与「课堂回放」那一行
                // 按 `supportsVideoQueue` 收口同一条规矩（点了会失败的东西不摆出来）。
                // 位置固定留着：这一页能不能批量下载随分类变（切到「公告」就不能），按钮出没会把左边的调色盘挤来挤去。
                // 不能用时走按钮原生的禁用态（图标变灰、不响应），不设透明度：玻璃按钮半透明时投影画不出来；
                // 「下载 / 关闭」两个图标原地交叉淡化
                if (activities.any { source.canBatch(it.type) } && source.supportsDownload) {
                    val batchAvailable = filter !is CourseContentFilter.Bulletin
                    CouiToolbarActionButton(
                        enabled = batchAvailable,
                        onClick = {
                            selecting = !selecting
                            if (!selecting) picked.clear()
                        },
                    ) {
                        androidx.compose.animation.Crossfade(selecting, label = "batchIcon") { on ->
                            Icon(
                                if (on) Icons.Default.Close else Icons.Default.Download,
                                contentDescription = if (on) "退出批量下载" else "批量下载",
                            )
                        }
                    }
                }
                // 批量选择时不给打开：去了网页再回来，勾选就没了
                LmsExtrasMenu(courseExtras(source, course.id), enabled = !selecting) { openExtra = it }
            }
        },
        bottomContent = {
            com.xjtu.toolbox.ui.components.DockedPageTabs(
                tabs = filters.map {
                    when (it) {
                        CourseContentFilter.All -> "全部"
                        CourseContentFilter.Bulletin -> "公告"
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
                visible = filters.size > 2,
            )
        },
    ) { page ->
        // 去网页前先收起，半屏页不盖在网页上
        val openUrl: ((String) -> Unit)? = onOpenUrl?.let { open -> { url -> openExtra = null; open(url) } }
        LmsExtraSheet(openExtra, onDismiss = { openExtra = null }) { extra ->
            when (extra) {
                LmsExtra.ATTENDANCE -> LmsClassroomSection(source, course.id, attendance = true, openUrl)
                LmsExtra.INTERACTION -> LmsClassroomSection(source, course.id, attendance = false, openUrl)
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
        com.xjtu.toolbox.ui.components.PageBottomTabsHost(
            tabs = filters.map {
                when (it) {
                    CourseContentFilter.All -> "全部"
                    CourseContentFilter.Bulletin -> "公告"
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
            visible = filters.size > 2 && !selecting,
            modifier = Modifier.fillMaxSize(),
        ) {
        Box(Modifier.fillMaxSize()) {
            val hasContent = activities.isNotEmpty() || bulletins.isNotEmpty()
            when {
                // 两边都到了才出列表：先回来的一边单独露面，另一边再插进来，整页会跳
                isLoading && (cache.activities[course.id] == null || cache.bulletins[course.id] == null) ->
                    LoadingState("加载课程内容…", modifier = Modifier.align(Alignment.Center))
                errorMsg != null && !hasContent -> ErrorState(errorMsg!!, onRetry = { loadActivities() }, modifier = Modifier.align(Alignment.Center))
                !hasContent -> EmptyState("暂无活动或公告", modifier = Modifier.align(Alignment.Center))
                else -> {
                    // 宽屏卡片分两三列（见 AdaptiveCardGrid）；卡片自带外边距，间距给 0
                    AdaptiveCardGrid(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = tabContentPadding(PaddingValues(top = page.top, bottom = 16.dp)),
                        spacing = 0.dp,
                        horizontalSpacing = 0.dp,
                    ) {
                        // 课程色带：从课程卡飞过来的那一块（一镜到底）
                        fullLineItem(key = "hero") { CourseHero(course) }
                        errorMsg?.let { message ->
                            fullLineItem(key = "activity_retry") {
                                TextLink(
                                    text = "$message · 重试",
                                    onClick = { loadActivities() },
                                    modifier = Modifier.fillMaxWidth(),
                                    contentPadding = TextLinkDefaults.TouchPadding,
                                )
                            }
                        }
                        val batch = batchState
                        if (batch !is LmsBatchDownload.State.Idle) fullLineItem(key = "batch") {
                            BatchProgressCard(batch, source)
                        }
                        fullLineItem(key = "count") {
                            val countLabel = when {
                                selecting -> "勾选要下载的活动（课件、作业、回放）"
                                else -> {
                                    val count = when (filter) {
                                        CourseContentFilter.All -> activities.size + bulletins.size
                                        CourseContentFilter.Bulletin -> sortedBulletins.size
                                        is CourseContentFilter.Category -> filteredActivities.size
                                    }
                                    "共 $count 个项目"
                                }
                            }
                            Text(
                                countLabel,
                                fontSize = 12.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                            )
                        }
                        if (typesInCategory.size > 1 && !selecting) {
                            fullLineItem(key = "type_filter") {
                                com.xjtu.toolbox.ui.components.AppChipTabRow(
                                    options = listOf("") + typesInCategory,
                                    selected = typeFilter.orEmpty(),
                                    onSelect = { cache.selectedTypes[typeFilterKey] = it.ifEmpty { null } },
                                    label = { if (it.isEmpty()) "全部" else typeLabel(it) },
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
                                        divider = divider,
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
                                        divider = divider,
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
                        if (selecting) fullLineItem(key = "select_bar_space") { Spacer(Modifier.height(88.dp)) }
                    }
                }
            }
            if (selecting) {
                // 底部操作条：全选当前筛选下能下的 / 开始下载
                val pickable = filteredActivities.filter { source.canBatch(it.type) }
                val allPicked = pickable.isNotEmpty() && pickable.all { it.id in picked }
                Row(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(com.xjtu.toolbox.ui.components.AppCardColor)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    com.xjtu.toolbox.ui.components.TextLink(
                        text = if (allPicked) "取消全选" else "全选",
                        onClick = {
                            if (allPicked) picked.removeAll(pickable.map { it.id }.toSet())
                            else pickable.forEach { if (it.id !in picked) picked.add(it.id) }
                        },
                    )
                    Spacer(Modifier.weight(1f))
                    Text("已选 ${picked.size}", style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    Spacer(Modifier.width(12.dp))
                    Button(
                        onClick = { showBatchDialog = true },
                        enabled = picked.isNotEmpty() && !LmsBatchDownload.isRunning,
                        colors = ButtonDefaults.buttonColorsPrimary(),
                    ) {
                        Text(if (LmsBatchDownload.isRunning) "下载中" else "下载", color = MiuixTheme.colorScheme.onPrimary)
                    }
                }
            }
        }
        }
    }
}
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
    BackHandler(onBack = onDismiss)
    top.yukonga.miuix.kmp.overlay.OverlayDialog(
        show = true,
        title = "批量下载 $count 个活动",
        summary = source.batchDestination(),
        onDismissRequest = onDismiss,
    ) {
        Column {
            if (!source.chooseDownloadLocation) {
                BatchOptionRow("按活动分文件夹", "关掉就全放在课程文件夹里", perActivity) { perActivity = it }
            }
            BatchOptionRow("课件与作业附件", "老师上传的文件", uploads) { uploads = it }
            if (hasHomework) {
                BatchOptionRow("我的提交", "自己交过的作业文件", submissions) { submissions = it }
                BatchOptionRow("批阅附件", "老师批改后的标注版", marked) { marked = it }
            }
            if (hasLesson && source.supportsVideoQueue) {
                BatchOptionRow("课堂回放", "视频较大，加入下载管理排队下载", replays) { replays = it }
            }
            Spacer(Modifier.height(16.dp))
            Row {
                TextButton(text = "取消", onClick = onDismiss, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(12.dp))
                TextButton(
                    text = "开始下载",
                    onClick = {
                        onStart(LmsBatchDownload.Options(perActivity, uploads, submissions && hasHomework, marked && hasHomework, replays && hasLesson && source.supportsVideoQueue))
                    },
                    enabled = uploads || (hasHomework && (submissions || marked)) || (hasLesson && replays),
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}
@Composable
private fun BatchOptionRow(title: String, summary: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MiuixTheme.textStyles.body2)
            Text(summary, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
internal fun LmsSource.batchDestination(course: String? = null): String = when {
    chooseDownloadLocation -> if (course == null) "逐份选择附件保存位置" else "附件已保存到所选位置"
    course == null -> "存到「${publicPathLabel()}课程名/」"
    else -> "在「${publicPathLabel()}${LmsBatchDownload.sanitize(course)}」"
}

@Composable
private fun BatchProgressCard(state: LmsBatchDownload.State, source: LmsSource) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        colors = CardDefaults.defaultColors(color = com.xjtu.toolbox.ui.components.AppCardColor),
    ) {
        Column(Modifier.padding(14.dp)) {
            when (state) {
                is LmsBatchDownload.State.Collecting -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("正在整理 ${state.courseName}（${state.done + 1}/${state.total}）",
                            style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        com.xjtu.toolbox.ui.components.TextLink(text = "停止", onClick = { LmsBatchDownload.cancel() })
                    }
                    Text(state.current, style = MiuixTheme.textStyles.footnote1, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(progress = null, modifier = Modifier.fillMaxWidth())
                }
                is LmsBatchDownload.State.Downloading -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("正在下载 ${state.done}/${state.total}" + if (state.failed > 0) "，失败 ${state.failed}" else "",
                            style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        com.xjtu.toolbox.ui.components.TextLink(text = "停止", onClick = { LmsBatchDownload.cancel() })
                    }
                    Text(state.current, style = MiuixTheme.textStyles.footnote1, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = if (state.total == 0) null else state.done.toFloat() / state.total,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                is LmsBatchDownload.State.Finished -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                (if (state.cancelled) "已停止" else "下载完成") + "：${state.ok} 个文件",
                                style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium,
                            )
                            val notes = buildList {
                                if (state.unrecorded > 0) add("${state.unrecorded} 个文件已保存但未写入下载记录")
                                if (state.forbidden > 0) add("${state.forbidden} 个活动已结束、学堂关闭了下载")
                                if (state.failed - state.forbidden > 0) add("${state.failed - state.forbidden} 个失败")
                                if (state.detailFailed > 0) add("${state.detailFailed} 个活动没加载出来，没能下载")
                                if (state.videosQueued > 0) add("${state.videosQueued} 段回放已加入下载管理")
                                if (state.videosFailed > 0) add("${state.videosFailed} 段回放未能加入下载管理")
                                if (!state.cancelled && state.ok == 0 && state.failed == 0 && state.videosFailed == 0 && state.videosQueued == 0 && state.detailFailed == 0) add("选中的活动里没有可下载的文件")
                            }
                            if (notes.isNotEmpty()) Text(notes.joinToString("；"), style = MiuixTheme.textStyles.footnote1,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                            if (state.ok > 0) Text(source.batchDestination(state.courseName),
                                style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                        }
                        com.xjtu.toolbox.ui.components.TextLink(text = "知道了", onClick = { LmsBatchDownload.dismiss() })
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
    val raw = a.startTime?.takeIf { it.isNotBlank() } ?: a.createdAt
    if (raw.isBlank()) return "未注明时间"
    val day = formatLmsTime(raw)
    val year = day.take(4)
    val month = day.drop(5).take(2).trimStart('0')
    return if (year.length == 4 && month.isNotEmpty()) "$year 年 $month 月" else "未注明时间"
}

/** 一组活动连成一整块：组头写「几月 · 几项」，组内用细线隔开，首尾两行圆角。 */
private fun LazyStaggeredGridScope.activityGroups(
    groups: List<Pair<String, List<LmsActivity>>>,
    row: @Composable (LmsActivity, Shape, Boolean) -> Unit,
) {
    groups.forEach { (label, list) ->
        fullLineItem(key = "group_$label") {
            Text(
                "$label · ${list.size} 项",
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.animateItem().padding(start = 24.dp, end = 24.dp, top = 14.dp, bottom = 6.dp),
            )
        }
        list.forEachIndexed { i, a ->
            val top = if (i == 0) 20.dp else 4.dp
            val bottom = if (i == list.lastIndex) 20.dp else 4.dp
            // 换类型筛选：留下的挪位，新出现的淡入
            fullLineItem(key = a.id) { Box(Modifier.animateItem()) { row(a, RoundedCornerShape(top, top, bottom, bottom), i > 0) } }
        }
    }
}

/** 课程页顶上的大色带：课程卡上那条色带长成的，写着老师、学分、学期。 */
@Composable
private fun CourseHero(course: LmsCourseSummary) {
    val facts = listOfNotNull(
        course.instructorNames.takeIf { it.isNotBlank() },
        course.credit.takeIf { it.isNotEmpty() }?.let { "$it 学分" },
        course.semesterLabel.takeIf { it.isNotBlank() },
    ).joinToString(" · ")
    CourseBand(
        course,
        height = 128.dp,
        shape = RoundedCornerShape(com.xjtu.toolbox.ui.theme.AppCorner.Card),
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().height(128.dp),
    ) {
        if (facts.isNotEmpty()) {
            Text(
                facts,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.78f),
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
    shape: Shape = RoundedCornerShape(20.dp),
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
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    Box {
        LmsActivityCardBody(
            activity = activity,
            courseName = courseName,
            shape = shape,
            divider = divider,
            submitted = submitted,
            selected = selected,
            enabled = enabled,
            onLongPress = onAskAgent?.let {
                {
                    haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                    menuOpen = true
                }
            },
            onClick = onClick,
        )
        if (onAskAgent != null) {
            com.xjtu.toolbox.ui.components.AppDropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                morph = com.xjtu.toolbox.ui.components.MenuMorph.FromRow,
            ) {
                com.xjtu.toolbox.ui.components.AppDropdownMenuItem(
                    text = { Text("问小岱") },
                    onClick = {
                        menuOpen = false
                        onAskAgent()
                    },
                )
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
    divider: Boolean,
    submitted: Boolean,
    selected: Boolean?,
    enabled: Boolean,
    onLongPress: (() -> Unit)?,
    onClick: () -> Unit,
) {
    val (icon, color) = activityTypeVisual(activity.type)
    val cs = MiuixTheme.colorScheme
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 1.dp)
            .graphicsLayerAlpha(if (enabled) 1f else 0.45f)
            // 点开时这张卡长成活动详情顶上的信息卡（一镜到底）
            .lmsShared(activityCardKey(activity.id), shape)
            .clip(shape)
            // 和课程卡、其他页面的卡片同一个不透明底色：贴在页面底色上看得出边界
            .background(com.xjtu.toolbox.ui.components.AppCardColor)
            .appCombinedClickable(onClick = onClick, onLongClick = onLongPress),
    ) {
        if (divider) Box(Modifier.padding(start = 68.dp).fillMaxWidth().height(0.5.dp).background(cs.onSurface.copy(alpha = 0.08f)))
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(color.copy(alpha = 0.13f)), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = color, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(lmsShortTitle(activity.title, courseName, activity.type.displayName()), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = cs.onSurface,
                    modifier = Modifier.sharedText(activityTitleKey(activity.id)),
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                // 作业给截止（列表接口带 deadline，缺了退回 end_time）；其余活动给开始时间。都带上标签，
                // 免得把作业的开放时间当成截止（#266）
                val due = activity.deadline?.takeIf { it.isNotBlank() } ?: activity.endTime?.takeIf { it.isNotBlank() }
                // 标题里已经有时间段（课堂录播）的，这一行只写日期，不再重复开始时间
                val titleHasRange = lmsTitleParts(activity.title, courseName).range != null
                val time = if (activity.type == LmsActivityType.HOMEWORK) due?.let { "截止 " + formatLmsTime(it) }
                else activity.startTime?.takeIf { it.isNotBlank() }?.let { formatLmsTime(it) }
                    ?.let { if (titleHasRange) it.substringBefore(' ') else it }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically) {
                    Text(activity.type.displayName(), fontSize = 12.sp, color = color)
                    time?.let { Text(it, fontSize = 12.sp, color = cs.onSurfaceVariantSummary) }
                    if (activity.type == LmsActivityType.FORUM && activity.topicCount > 0) Pill("${activity.topicCount} 帖", color)
                    when {
                        submitted -> Pill("已提交", Color(0xFF16A34A))
                        activity.isClosed -> Pill("已结束", cs.onSurfaceVariantSummary)
                    }
                }
            }
            if (selected != null) {
                if (enabled) Checkbox(
                    state = androidx.compose.ui.state.ToggleableState(selected),
                    onClick = null,
                )
            } else {
                Icon(Icons.Default.ChevronRight, null, tint = cs.onSurfaceVariantSummary)
            }
        }
    }
}
private fun Modifier.graphicsLayerAlpha(a: Float): Modifier =
    if (a >= 1f) this else this.then(Modifier.alpha(a))
