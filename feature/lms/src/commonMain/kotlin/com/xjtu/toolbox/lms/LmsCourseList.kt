package com.xjtu.toolbox.lms

import com.xjtu.toolbox.ui.components.LoadingState
import com.xjtu.toolbox.ui.components.ErrorState
import com.xjtu.toolbox.ui.components.EmptyState
import com.xjtu.toolbox.ui.input.cardShowsIndication
import com.xjtu.toolbox.ui.input.appPressFeedbackType
import com.xjtu.toolbox.ui.components.sharedText
import com.xjtu.toolbox.ui.glass.PageScaffold


import com.xjtu.toolbox.platform.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Assignment
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import com.xjtu.toolbox.schedule.CourseColors
import com.xjtu.toolbox.schedule.defaultCourseColor
import com.xjtu.toolbox.auth.LocalAuthExpiry
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.AppChipTabRow
import com.xjtu.toolbox.ui.components.AppInsetColor
import com.xjtu.toolbox.ui.components.enterOnce
import com.xjtu.toolbox.ui.components.rememberRetainedLazyStaggeredGridState
import com.xjtu.toolbox.ui.adaptive.AdaptiveCardGrid
import com.xjtu.toolbox.ui.adaptive.fullLineItem
import androidx.compose.foundation.lazy.staggeredgrid.itemsIndexed
import com.xjtu.toolbox.ui.glass.*
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.xjtu.toolbox.ui.glass.rememberCouiTopAppBarScrollBehavior
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private const val TAG = "LmsScreen"

/** 学期胶囊里「全部」的键。 */
private const val ALL_SEMESTERS = ""

// ════════════════════════════════════════
//  页面 1 — 课程列表
// ════════════════════════════════════════

@Composable
internal fun CourseListPage(
    source: LmsSource,
    cache: LmsPageCache,
    onBack: () -> Unit,
    onCourseSelected: (LmsCourseSummary) -> Unit,
    /** 打开学堂消息与公告；null = 本端没有这一块。 */
    onOpenMessages: (() -> Unit)? = null,
    showFirstUseHint: Boolean = false,
    onDismissFirstUseHint: () -> Unit = {},
) {
    val authExpiry = LocalAuthExpiry.current
    val lmsRoute = LocalLmsRoute.current
    val courses = cache.courses
    var isLoading by remember { mutableStateOf(cache.courses.isEmpty()) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    // null = 还没选过：有本学期的课就看本学期，否则看全部
    var selectedSemester by remember { mutableStateOf(cache.selectedSemester) }
    val scope = rememberCoroutineScope()
    var openExtra by remember { mutableStateOf<LmsExtra?>(null) }

    // 学期筛选也跟着缓存走，返回时保持用户的选择
    LaunchedEffect(selectedSemester) { cache.selectedSemester = selectedSemester }

    val listState = rememberRetainedLazyStaggeredGridState("lms_courses")
    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
    // 玻璃顶栏（经典风格下为 null，一切照旧），用法见 ui/glass/GlassTopBar.kt
    val glass = rememberPageGlass()

    fun loadCourses() {
        scope.launch {
            isLoading = true
            errorMsg = null
            try {
                cache.syncCourses(source)
            } catch (e: Exception) {
                if (e is com.xjtu.toolbox.error.SessionExpiredFailure) {
                    authExpiry.onAuthExpired(lmsRoute, onBack)
                } else {
                    Log.e(TAG, "loadCourses error", e)
                    errorMsg = com.xjtu.toolbox.error.FriendlyError.of(e, "加载课程")
                }
            } finally {
                isLoading = false
            }
        }
    }

    // 本次已刷新过就不再请求——返回上一层应当是「回到原样」而不是重新加载
    LaunchedEffect(Unit) { if (!cache.coursesSynced) loadCourses() }

    val currentSemester = remember { currentLmsSemester(todayOnCampus()) }
    LaunchedEffect(source) { cache.loadHomework(source) }
    LaunchedEffect(cache.homeworkState, cache.coursesSynced, errorMsg) {
        if (cache.coursesSynced || errorMsg != null) {
            cache.scanOpenHomework(source, courses.filter { it.semesterLabel == currentSemester }, cache.coursesSynced)
        }
    }

    val semesters = remember(courses) {
        // 新学期在前。不能按字符串排：同一学年里「秋」的码位比「春」大，会把上学期排到下学期前面
        courses.map { it.semesterLabel }.distinct().sortedByDescending { label ->
            val startYear = label.substringBefore('-').toIntOrNull() ?: return@sortedByDescending -1
            startYear * 2 + if (label.endsWith("春")) 1 else 0
        }
    }
    val semester = selectedSemester ?: currentSemester.takeIf { it in semesters } ?: ALL_SEMESTERS
    val pendingByCourse = courses.filter { it.semesterLabel == currentSemester }.associate { it.id to cache.pendingOf(it.id) }

    val filtered = remember(courses, semester, pendingByCourse) {
        (if (semester == ALL_SEMESTERS) courses else courses.filter { it.semesterLabel == semester })
            // 有作业要交的排前面，按最近截止；其余保持原顺序
            .sortedBy { pendingByCourse[it.id]?.firstOrNull()?.deadlineInstant()?.toEpochMilliseconds() ?: Long.MAX_VALUE }
    }

    PageScaffold(
        title = "思源学堂",
        onBack = onBack,
        scrollBehavior = scrollBehavior,
        actions = {
            LmsExtrasMenu(if (source.supportsLearningRecords) listOf(LmsExtra.RECENT_COURSES) else emptyList()) { openExtra = it }
        },
    ) { page ->
        LmsExtraSheet(openExtra, onDismiss = { openExtra = null }) {
            LmsRecentCourses(source) { course ->
                openExtra = null
                onCourseSelected(course)
            }
        }
        // 消息入口不依赖课程：没课、课程拉不下来时学校公告照样能看
        val messagesEntry: (@Composable (Modifier) -> Unit)? = onOpenMessages?.let { open ->
            { mod ->
                LaunchedEffect(Unit) { runCatching { cache.messages.refreshUnread(source) } }
                MessagesEntryCard(unread = cache.messages.unreadTotal, onClick = open, modifier = mod)
            }
        }
        Box(Modifier.fillMaxSize()) {
            when {
                courses.isEmpty() -> Column(Modifier.fillMaxSize().padding(top = page.top)) {
                    messagesEntry?.invoke(Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when {
                            isLoading -> LoadingState("加载课程列表…", modifier = Modifier.align(Alignment.Center))
                            errorMsg != null -> ErrorState(errorMsg!!, onRetry = { loadCourses() }, modifier = Modifier.align(Alignment.Center))
                            else -> EmptyState("暂无课程", icon = Icons.Default.School, modifier = Modifier.align(Alignment.Center))
                        }
                    }
                }
                else -> {
                    // 课程排成名片墙：手机两列、宽屏更多列；整行的条目（提示、消息、学期、待交）跨满一行
                    AdaptiveCardGrid(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = page.top + 6.dp, bottom = 16.dp),
                        spacing = 12.dp,
                        tileMinWidth = 150.dp,
                    ) {
                        if (showFirstUseHint) {
                            fullLineItem(key = "lms_hint") {
                                com.xjtu.toolbox.ui.components.DismissibleTipBanner(
                                    visible = true,
                                    title = "思源学堂提示",
                                    text = "可看课程、作业、课件和回放。课件会存入下载管理，活动结束后将关闭下载。",
                                    onDismiss = onDismissFirstUseHint,
                                )
                            }
                        }
                        if (messagesEntry != null) fullLineItem(key = "messages") { messagesEntry(Modifier) }
                        if (semesters.size > 1) {
                            fullLineItem(key = "semesters") {
                                AppChipTabRow(
                                    options = listOf(ALL_SEMESTERS) + semesters,
                                    selected = semester,
                                    onSelect = { selectedSemester = it },
                                    label = { it.ifEmpty { "全部" } },
                                    bleed = 16.dp,
                                )
                            }
                        }
                        // 本学期的待交一览
                        if (semester == currentSemester) {
                            fullLineItem(key = "todos") {
                                DueOverviewCard(
                                    state = cache.homeworkState,
                                    pending = filtered.flatMap { c -> pendingByCourse[c.id].orEmpty().map { c to it } }
                                        .sortedBy { it.second.deadlineInstant()?.toEpochMilliseconds() ?: Long.MAX_VALUE },
                                    onOpenCourse = onCourseSelected,
                                    modifier = Modifier.enterOnce(0),
                                )
                            }
                        }
                        fullLineItem(key = "courses_header") {
                            Text(
                                "${semester.ifEmpty { "全部学期" }} · ${filtered.size} 门课",
                                style = MiuixTheme.textStyles.footnote1,
                                fontWeight = FontWeight.Medium,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                modifier = Modifier.padding(start = 8.dp, top = 4.dp),
                            )
                        }
                        itemsIndexed(filtered, key = { _, course -> course.id }) { index, course ->
                            LmsCourseTile(
                                course,
                                pending = pendingByCourse[course.id].orEmpty(),
                                showSemester = semester == ALL_SEMESTERS,
                                // 扫完作业重排时滑到新位置，不原地跳；入场先后按屏幕位置（见 enterOnce）
                                modifier = Modifier
                                    .animateItem(fadeInSpec = null, fadeOutSpec = null)
                                    .enterOnce(1 + index),
                            ) { onCourseSelected(course) }
                        }
                    }
                }
            }
        }
    }
}
/** 课程主色：用户在课表或这里改过就用改过的，否则与课表一样按课名取默认色。 */
internal fun lmsAccent(course: LmsCourseSummary): Color = CourseColors.of(course.name) ?: defaultCourseColor(course.name)

private fun Instant.isWithinDay(): Boolean = this - Clock.System.now() < 24.hours

/** 本学期没交的作业一览（没接屁岱时）：几项待交 + 最近的三项，点一项进那门课。 */
@Composable
private fun DueOverviewCard(
    state: HomeworkState,
    pending: List<Pair<LmsCourseSummary, LmsActivity>>,
    onOpenCourse: (LmsCourseSummary) -> Unit,
    modifier: Modifier = Modifier,
) {
    val summary = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val urgent = pending.any { it.second.deadlineInstant()?.isWithinDay() == true }
    val accent = if (urgent) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.primary
    Card(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = 20.dp,
        colors = CardDefaults.defaultColors(color = AppCardColor),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                when {
                    pending.isEmpty() && state != HomeworkState.READY -> Text(
                        if (state == HomeworkState.PARTIAL) "部分作业未能查到" else "正在查询待交作业…",
                        style = MiuixTheme.textStyles.body2, color = summary,
                    )
                    pending.isEmpty() -> {
                        Icon(Icons.Default.CheckCircle, null, tint = MiuixTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("本学期的作业都交了", style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.Medium)
                    }
                    else -> {
                        Text("${pending.size}", style = MiuixTheme.textStyles.title2, fontWeight = FontWeight.Bold, color = accent)
                        Spacer(Modifier.width(6.dp))
                        val label = when (state) {
                            HomeworkState.READY -> "项作业待交"
                            HomeworkState.PARTIAL -> "项作业待交 · 部分未查到"
                            else -> "项作业待交 · 更新中…"
                        }
                        Text(label, style = MiuixTheme.textStyles.body2, color = summary)
                    }
                }
            }
            pending.take(3).forEach { (course, activity) -> DueRow(course, activity, onOpenCourse) }
            if (pending.size > 3) {
                Text("还有 ${pending.size - 3} 项，见下面各门课", style = MiuixTheme.textStyles.footnote2, color = summary)
            }
        }
    }
}

@Composable
private fun DueRow(course: LmsCourseSummary, activity: LmsActivity, onOpenCourse: (LmsCourseSummary) -> Unit) {
    val due = activity.deadlineInstant()
    val soon = due?.isWithinDay() == true
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AppInsetColor)
            .clickable { onOpenCourse(course) }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(lmsAccent(course)))
        Column(Modifier.padding(start = 10.dp, end = 8.dp).weight(1f)) {
            Text(activity.title, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(course.name, style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        due?.let {
            Text(
                dueLabel(it),
                style = MiuixTheme.textStyles.footnote1,
                fontWeight = if (soon) FontWeight.Bold else FontWeight.Normal,
                color = if (soon) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

/**
 * 一门课的名片：顶上一条课程色带（学科图标、水印和光斑，和课表同色；点开时飞成课程页顶上的大色带），下面课名两行、老师一行，
 * 底下一行是待交作业（最近截止的那项）或学分 / 学期。各行位置固定，同一排卡片一样高。
 */
@Composable
private fun LmsCourseTile(
    course: LmsCourseSummary,
    pending: List<LmsActivity>,
    showSemester: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val accent = lmsAccent(course)
    val summary = MiuixTheme.colorScheme.onSurfaceVariantSummary
    Card(
        modifier = modifier.fillMaxWidth(),
        onClick = onClick,
        pressFeedbackType = appPressFeedbackType(),
        showIndication = cardShowsIndication(),
        cornerRadius = com.xjtu.toolbox.ui.theme.AppCorner.Card,
        colors = CardDefaults.defaultColors(color = AppCardColor),
    ) {
        CourseBand(
            course,
            height = 64.dp,
            shape = RoundedCornerShape(topStart = com.xjtu.toolbox.ui.theme.AppCorner.Card, topEnd = com.xjtu.toolbox.ui.theme.AppCorner.Card),
            modifier = Modifier.fillMaxWidth().height(64.dp),
            glyphSize = 26.dp,
        )
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(
                course.name,
                style = MiuixTheme.textStyles.body1,
                fontWeight = FontWeight.Medium,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                // 点开时课名飞成课程页的大标题
                modifier = Modifier.sharedText(courseTitleKey(course.id)),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                course.instructorNames,
                style = MiuixTheme.textStyles.footnote1,
                color = summary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(10.dp))
            if (pending.isNotEmpty()) {
                val due = pending.first().deadlineInstant()
                val tint = if (due?.isWithinDay() == true) MiuixTheme.colorScheme.error else accent
                Row(
                    Modifier.clip(RoundedCornerShape(com.xjtu.toolbox.ui.theme.AppCorner.Chip)).background(tint.copy(alpha = 0.12f))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.AutoMirrored.Filled.Assignment, null, tint = tint, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "${pending.size} 项待交" + (due?.let { " · ${dueLabel(it)}" } ?: ""),
                        style = MiuixTheme.textStyles.footnote2,
                        fontWeight = FontWeight.Medium,
                        color = tint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Text(
                    listOfNotNull(
                        course.credit.takeIf { it.isNotEmpty() }?.let { "$it 学分" },
                        course.semesterLabel.takeIf { showSemester },
                    ).joinToString(" · "),
                    style = MiuixTheme.textStyles.footnote2,
                    color = summary,
                    maxLines = 1,
                    modifier = Modifier.padding(vertical = 3.dp),
                )
            }
        }
    }
}
