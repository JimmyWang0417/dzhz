package com.xjtu.toolbox.lms

import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import androidx.compose.foundation.layout.PaddingValues
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.glass.rememberPageGlass
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.motion.sharedText
import io.github.dzhz.ui.glass.PageScaffold


import com.xjtu.toolbox.platform.Log
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import com.xjtu.toolbox.schedule.CourseColors
import com.xjtu.toolbox.schedule.defaultCourseColor
import com.xjtu.toolbox.auth.LocalAuthExpiry
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.surface.AppCardColor
import io.github.dzhz.ui.controls.AppChipTabRow
import io.github.dzhz.ui.motion.enterOnce
import io.github.dzhz.ui.lists.rememberRetainedLazyStaggeredGridState
import io.github.dzhz.ui.adaptive.AdaptiveCardGrid
import io.github.dzhz.ui.adaptive.fullLineItem
import androidx.compose.foundation.lazy.staggeredgrid.itemsIndexed
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.l10n.UiText
import com.xjtu.toolbox.lms.l10n.LmsStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.launch
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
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
    var isLoading by remember { mutableStateOf(!cache.coursesSynced) }
    var errorText by remember { mutableStateOf<UiText?>(null) }
    // null = 还没选过：有本学期的课就看本学期，否则看全部
    var selectedSemester by remember { mutableStateOf(cache.selectedSemester) }
    val scope = rememberCoroutineScope()
    var openExtra by remember { mutableStateOf<LmsExtra?>(null) }
    val strings = LmsStrings.current
    val common = CommonStrings.current

    // 学期筛选也跟着缓存走，返回时保持用户的选择
    LaunchedEffect(selectedSemester) { cache.selectedSemester = selectedSemester }

    val listState = rememberRetainedLazyStaggeredGridState("lms_courses")
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    // 玻璃顶栏（经典风格下为 null，一切照旧），用法见 ui/glass/GlassTopBar.kt
    val glass = rememberPageGlass()

    fun loadCourses() {
        scope.launch {
            isLoading = true
            errorText = null
            try {
                cache.syncCourses(source)
            } catch (e: Exception) {
                Log.e(TAG, "loadCourses error", e)
                // 失效也记下：待交作业那张卡靠它知道课程没同步成，才会按已有的课接着查
                errorText = FriendlyError.uiText(e) { LmsStrings.of(it).actionLoadCourses }
                if (e is com.xjtu.toolbox.error.SessionExpiredFailure) {
                    authExpiry.onAuthExpired(lmsRoute, hasContent = { cache.courses.isNotEmpty() }, onBack)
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
    LaunchedEffect(cache.homeworkState, cache.coursesSynced, errorText) {
        if (cache.coursesSynced || errorText != null) {
            cache.scanOpenHomework(source, courses.filter { it.semesterLabel == currentSemester }, cache.coursesSynced)
        }
    }

    val semesters = remember(courses) {
        // 新学期在前。不能按字符串排：同一学年里「秋」的码位比「春」大，会把上学期排到下学期前面
        courses.map { it.semesterLabel }.distinct().sortedByDescending { label ->
            val startYear = label.substringBefore('-').toIntOrNull() ?: return@sortedByDescending -1
            startYear * 2 + if (label.endsWith("春")) 1 else 0 // l10n-ignore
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
        title = strings.title,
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
        val errorMsg = errorText?.resolve()
        Box(Modifier.fillMaxSize()) {
            when {
                courses.isEmpty() -> Column(Modifier.fillMaxSize().padding(top = page.top)) {
                    messagesEntry?.invoke(Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when {
                            isLoading -> LoadingState(strings.loadingCourses, modifier = Modifier.align(Alignment.Center))
                            errorMsg != null -> ErrorState(errorMsg, onRetry = { loadCourses() }, modifier = Modifier.align(Alignment.Center))
                            else -> EmptyState(strings.emptyCourses, icon = Icons.Default.School, modifier = Modifier.align(Alignment.Center))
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
                                NoticeBar(
                                    visible = true,
                                    title = strings.hintTitle,
                                    text = strings.hintText,
                                    onClose = onDismissFirstUseHint,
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
                                    label = { it.ifEmpty { common.all } },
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
                                    modifier = Modifier.enterOnce(),
                                )
                            }
                        }
                        fullLineItem(key = "courses_header") {
                            Text(
                                strings.coursesHeader(semester.ifEmpty { strings.allSemesters }, filtered.size),
                                style = DzhzTheme.type.note,
                                fontWeight = FontWeight.Medium,
                                color = DzhzTheme.colors.muted,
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
                                    .enterOnce(),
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
    val strings = LmsStrings.current
    val summary = DzhzTheme.colors.muted
    val urgent = pending.any { it.second.deadlineInstant()?.isWithinDay() == true }
    val accent = if (urgent) DzhzTheme.colors.danger else DzhzTheme.colors.accent
    SolidCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                when {
                    pending.isEmpty() && state != HomeworkState.READY -> Text(
                        if (state == HomeworkState.PARTIAL) strings.duePartial else strings.dueLoading,
                        style = DzhzTheme.type.small, color = summary,
                    )
                    pending.isEmpty() -> {
                        Icon(Icons.Default.CheckCircle, null, tint = DzhzTheme.colors.accent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(strings.dueAllDone, style = DzhzTheme.type.body, fontWeight = FontWeight.Medium)
                    }
                    else -> {
                        Text("${pending.size}", style = DzhzTheme.type.large, fontWeight = FontWeight.Bold, color = accent)
                        Spacer(Modifier.width(6.dp))
                        val label = when (state) {
                            HomeworkState.READY -> strings.dueCountReady
                            HomeworkState.PARTIAL -> strings.dueCountPartial
                            else -> strings.dueCountUpdating
                        }
                        Text(label, style = DzhzTheme.type.small, color = summary)
                    }
                }
            }
            pending.take(3).forEach { (course, activity) -> DueRow(course, activity, onOpenCourse) }
            if (pending.size > 3) {
                Text(strings.dueMoreBelow(pending.size - 3), style = DzhzTheme.type.note, color = summary)
            }
        }
    }
}

@Composable
private fun DueRow(course: LmsCourseSummary, activity: LmsActivity, onOpenCourse: (LmsCourseSummary) -> Unit) {
    val due = activity.deadlineInstant()
    val soon = due?.isWithinDay() == true
    ListRow(
        activity.title, note = course.name, marker = lmsAccent(course), titleLines = 1, noteLines = 1, contentPadding = PaddingValues(vertical = 6.dp),
        trailing = due?.let { { Text(dueLabel(it), style = DzhzTheme.type.note, color = if (soon) DzhzTheme.colors.danger else DzhzTheme.colors.muted) } },
        onClick = { onOpenCourse(course) },
    )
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
    val summary = DzhzTheme.colors.muted
    val strings = LmsStrings.current
    SolidCard(
        modifier = modifier.fillMaxWidth(),
        onClick = onClick,
        color = AppCardColor,
        padding = PaddingValues(),
    ) {
        CourseBand(
            course,
            shape = RoundedCornerShape(topStart = Corners.Card, topEnd = Corners.Card),
            modifier = Modifier.fillMaxWidth().height(64.dp),
            glyphSize = 26.dp,
        )
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(
                course.name,
                style = DzhzTheme.type.body,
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
                style = DzhzTheme.type.note,
                color = summary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(10.dp))
            if (pending.isNotEmpty()) {
                val due = pending.first().deadlineInstant()
                val text = strings.tilePendingCount(pending.size) + (due?.let { strings.tilePendingDueSuffix(dueLabel(it)) } ?: "")
                if (due?.isWithinDay() == true) Tag(text, color = DzhzTheme.colors.danger) else Tag(text)
            } else {
                Text(
                    listOfNotNull(
                        course.credit.takeIf { it.isNotEmpty() }?.let { strings.creditLabel(it) },
                        course.semesterLabel.takeIf { showSemester },
                    ).joinToString(" · "),
                    style = DzhzTheme.type.note,
                    color = summary,
                    maxLines = 1,
                    modifier = Modifier.padding(vertical = 3.dp),
                )
            }
        }
    }
}
