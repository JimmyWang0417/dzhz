package com.xjtu.toolbox.schedule

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.lists.FieldRow
import io.github.dzhz.ui.lists.ExpandBody
import io.github.dzhz.ui.lists.ExpandArrow
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.School
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.attendance.WaterType
import com.xjtu.toolbox.ui.components.GapNote
import io.github.dzhz.ui.controls.IconTile
import io.github.dzhz.ui.controls.SoftIcons
import io.github.dzhz.ui.feedback.LoadingArc
import io.github.dzhz.ui.surface.LayerColors
import io.github.dzhz.ui.theme.SemanticColors
import kotlinx.datetime.LocalDate
import com.xjtu.toolbox.util.todayOnCampus
import com.xjtu.toolbox.campusmap.CampusMaps
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.l10n.ScheduleStrings
import com.xjtu.toolbox.schedule.l10n.ScheduleStringsTable

/** 一次具体的上课：哪一天、第几周。 */
data class Occurrence(val date: LocalDate, val week: Int)

/**
 * 课程详情的下钻区：教材 → 全文、思源学堂、这一次课的考勤。
 * 两套日程布局共用，布局开关只换摆法不换能力。
 *
 * [occurrence] 决定给多少东西：有具体日期时只给那一天的，
 * 没有日期时（学期总览）不给考勤——离开某一次就没有意义。
 * 每一项各自异步、各自失败。
 */
@Composable
fun CourseLinkSections(
    /** 宿主槽位：思源学堂入口与考勤那两档都从它来（教材匹配是纯逻辑，不占槽位）。 */
    host: ScheduleHost,
    course: CourseItem,
    textbooks: List<TextbookItem>,
    /**
     * 教材没取到时的原因，null 表示没问题。
     *
     * 没有它的话，"这门课没有指定教材"和"教材这次没请求成功"在这里
     * 长得一模一样——都是不显示教材那一行，而后者是该说一声的。
     */
    textbooksProblem: String?,
    /** 当前选中的教务学期码，如 `2025-2026-2`。 */
    termCode: String,
    /** 这一次课是哪一天、第几周；学期总览给不出，传 null。 */
    occurrence: Occurrence?,
    onRequestTextbooks: () -> Unit,
    onNavigate: (AppRoute) -> Unit,
) {
    // 自定义日程没有课程号、也不在教务的教材/考勤里，整块跳过。
    if (course.courseType == "日程") return // l10n-ignore
    val strings = ScheduleStrings.current


    LaunchedEffect(course.courseName) {
        if (textbooks.isEmpty()) onRequestTextbooks()
    }

    val mine = remember(course.courseName, textbooks) {
        TextbookLinks.textbooksFor(course.courseName, textbooks, course.courseCode)
    }

    // 教材不再自动去全文库找对应的书：全文库把 ISBN 和索书号检索都下线了
    // （检索页源码原话「此处注释了普通搜索的索书号和ISBN号」），只剩书名可查，
    // 而同名多版本无从分辨——《固体物理学》库里黄昆 2009 和陆栋 2010 并存，
    // 认错版本就是给人翻开另一本书。要读全文请走首页的「教材全文」自行检索。

    // 本端没有考勤这一档（见 ScheduleCapability.ATTENDANCE）：「本次考勤」那一行本来就不会出现，
    // 在它该在的位置说一句。学期总览（occurrence == null）本来就不说“本次”，那里也不提。
    val attendanceGap = if (ScheduleCapability.ATTENDANCE !in host.honored && occurrence != null) {
        host.gapNote(ScheduleCapability.ATTENDANCE)
    } else {
        null
    }
    // 考勤跟角标共用开关：要单独登录一次考勤站点，没开的人不该为点开一门课付这个代价。
    val attendanceEnabled = ScheduleCapability.ATTENDANCE in host.honored && host.attendanceBadgeEnabled
    // 键要能区分课：宽屏右栏切换选中的课时这块会被复用；只用课程号的话，网页端（课程号都为空）
    // 或同一门课一周两次时，会一直显示上一节课的考勤。
    var record by remember(course, occurrence) {
        mutableStateOf<com.xjtu.toolbox.attendance.AttendanceWaterRecord?>(null)
    }
    LaunchedEffect(course, occurrence, attendanceEnabled, termCode) {
        val week = occurrence?.week ?: return@LaunchedEffect
        if (!attendanceEnabled) return@LaunchedEffect
        // 用户点开了详情正在等，豁免站点级失败冷却。
        // 传空表 = 不新增封存标记（详情面板不知道哪些学期已结束）。
        record = host.courseLinks
            ?.attendanceMarks(termCode, finishedTerms = emptyList(), userInitiated = true)
            ?.recordOn(course, week)
    }

    // ── 思源学堂：这门课的活动、作业、课件都在那边 ──
    // 按课程号配，配不上就不给入口——给错课比不给更糟。
    var lmsCourse by remember(course.courseCode, course.courseName) {
        mutableStateOf<com.xjtu.toolbox.lms.LmsCourseSummary?>(null)
    }
    LaunchedEffect(course.courseCode, course.courseName) {
        lmsCourse = if (ScheduleCapability.LMS_LINK in host.honored) host.courseLinks?.lmsCourseFor(course) else null
    }

    val links = host.courseLinks
    val replaySession = occurrence
        ?.takeIf { ScheduleCapability.LMS_LINK in host.honored && it.date <= todayOnCampus() && !course.isUserCreated && !course.isExam }
        ?.let { LessonSession(course, it.date) }
    var replay by remember(links, replaySession) { mutableStateOf<LessonReplayLink?>(null) }
    var replayLoading by remember(links, replaySession) { mutableStateOf(links != null && replaySession != null) }
    LaunchedEffect(links, replaySession) {
        replay = replaySession?.let { links?.lessonReplayFor(it) }
        replayLoading = false
    }

    val hasBook = mine.isNotEmpty()
    // 教材没取到时要说一声，所以它也算"这一区有东西"。
    val bookProblem = textbooksProblem?.takeIf { !hasBook }
    // 地图上找得到这栋楼才给入口
    val building = remember(course.location) { course.location.takeIf { it.isNotBlank() }?.let { CampusMaps.find(it)?.second } }
    if (!hasBook && bookProblem == null && record == null && lmsCourse == null && attendanceGap == null && building == null && replay?.activityId == null && !replayLoading) return

    // 自成一列、行距统一 6dp。以前这些行和「间隔 + 分割线 + 间隔」直接散在外层 Column 里，
    // 外层每项之间又有 10dp，叠出一条莫名的分割线和大段空白。
    Column(Modifier.fillMaxWidth().animateContentSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    attendanceGap?.let { GapNote(it) }
    // 本次考勤：一行一句话。
    record?.let { r ->
        val colors = SemanticColors.current
        LinkRow(
            icon = Icons.Default.FactCheck,
            tint = when (r.status) {
                WaterType.ABSENCE -> colors.danger.foreground
                WaterType.LATE -> colors.warning.foreground
                WaterType.NORMAL -> colors.success.foreground
                WaterType.LEAVE, WaterType.UNKNOWN -> DzhzTheme.colors.muted
            },
            title = strings.attendanceThisSession(attendanceStatusName(r.status, strings)),
            subtitle = null,
            onClick = null,
        )
    }

    val activityId = replay?.activityId
    val replayCourseId = replay?.courseId
    val hasReplay = activityId != null && replayCourseId != null
    val onReplayClick: (() -> Unit)? = if (hasReplay) {
        { onNavigate(AppRoute.Lms(replayCourseId, activityId)) }
    } else {
        null
    }
    AnimatedVisibility(visible = replayLoading || hasReplay) {
        SolidCard(Modifier.fillMaxWidth(), color = courseDetailTileColor()) {
            ListRow(
                title = if (hasReplay) strings.lmsLessonReplay else strings.lmsLessonReplayLoading,
                leading = {
                    if (hasReplay) {
                        IconTile(SoftIcons.PlayCircle.duo, DzhzTheme.colors.accent, size = 34.dp)
                    } else {
                        // 与 IconTile(34.dp) 同宽同高，避免加载完成时整行高度跳变。
                        Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                            LoadingArc(size = 18.dp, color = DzhzTheme.colors.accent)
                        }
                    }
                },
                chevron = hasReplay,
                onClick = onReplayClick,
            )
        }
    }

    // ── 教材 ──
    //
    // 每本都列，且带上作者、出版社、版次、ISBN、定价。
    // 之前这里只显示第一本的书名加一句"等 N 本"，而完整的教材信息只在经典布局的
    // 教材页里有——换到分级布局的用户等于看不到出版社和 ISBN，买书时正需要这两样。
    bookProblem?.let {
        LinkRow(
            icon = Icons.AutoMirrored.Filled.MenuBook,
            tint = DzhzTheme.colors.muted,
            title = strings.textbookFetchFailed,
            subtitle = it,
            onClick = null,
        )
    }

    if (hasBook) {
        mine.forEach { book ->
            TextbookRow(book = book)
        }
    }

    building?.let {
        LinkRow(
            icon = Icons.Default.Map,
            tint = DzhzTheme.colors.accent,
            title = strings.campusMap,
            subtitle = it.name,
            onClick = { onNavigate(AppRoute.CampusMap(it.name)) },
        )
    }

    // 思源学堂：活动、作业、课件，以及思源自己的回放，都从这里进。
    lmsCourse?.let { lc ->
        LinkRow(
            icon = Icons.Default.School,
            tint = DzhzTheme.colors.accent,
            title = strings.lmsTitle,
            subtitle = listOfNotNull(
                lc.name.takeIf { it.isNotBlank() && it != course.courseName },
                lc.instructors.firstOrNull()?.name?.takeIf { it.isNotBlank() },
            ).joinToString("  ·  ").ifBlank { strings.lmsSubtitleDefault },
            onClick = { onNavigate(AppRoute.Lms(lc.id)) },
        )
    }
    }
}

/**
 * 详情里各块的底色，和面板底差一级。
 */
@Composable
internal fun courseDetailTileColor(): Color = LayerColors.card

/**
 * 一本书的身份：归一化后的 ISBN，没有 ISBN 的退回书名。
 *
 * 同一本书在两批 [TextbookItem] 里是不同实例，展开状态必须按内容认而不是按引用，
 * 否则教材列表一刷新，用户展开的那本就自己收起来了。
 */
private fun bookKey(book: TextbookItem): String =
    book.isbn.filter { it.isDigit() || it.equals('X', ignoreCase = true) }
        .takeIf { it.length >= 10 } ?: book.textbookName.trim()

/**
 * 一本教材。
 *
 * **点开看详情这件事不依赖任何网络结果**：作者、出版社、版次、ISBN、定价
 * 全都来自教务的教材报表，已经在手里了，展开即看，不依赖任何网络结果。
 */
@Composable
private fun TextbookRow(book: TextbookItem) {
    val strings = ScheduleStrings.current
    var expanded by remember(bookKey(book)) { mutableStateOf(false) }
    // 标题行和展开的详情同在一块里：展开的内容属于这本书，不该漂在块外面。
    SolidCard(Modifier.fillMaxWidth(), color = courseDetailTileColor()) {
        ListRow(
            book.textbookName.ifBlank { strings.textbookUnnamed },
            note = textbookSummary(book).orEmpty(),
            titleLines = 1,
            noteLines = 3,
            leading = { Icon(Icons.AutoMirrored.Filled.MenuBook, null, Modifier.size(18.dp), tint = DzhzTheme.colors.muted) },
            trailing = { ExpandArrow(expanded) },
            onClickLabel = if (expanded) strings.actionCollapse else strings.actionExpand,
            onClick = { expanded = !expanded },
        )
        ExpandBody(expanded) {
            // 详情逐项列，不再挤进一行副标题：买书时要抄的就是这几项。左边和书名对齐
            Column(
                Modifier.fillMaxWidth().padding(start = 48.dp, end = 16.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                textbookFields(book, strings).forEach { (label, value) -> FieldRow(label, value, selectable = true) }
            }
        }
    }
}

/** 报表里"无教材"的行会带一串 978000000000 的假 ISBN，原样显示会让人以为真有这本书。 */
private fun realIsbn(book: TextbookItem): String? =
    book.isbn.trim().takeIf { it.isNotBlank() && !it.startsWith("978000000000") }

/** 收起时的副行：作者 · 出版社，其余留给展开后的详情。 */
private fun textbookSummary(book: TextbookItem): String? = listOfNotNull(
    book.author.trim().takeIf { it.length >= 2 },
    book.publisher.trim().takeIf { it.isNotBlank() },
).joinToString("  ·  ").takeIf { it.isNotBlank() }

/** 展开后逐项列出的教材信息，空字段不占行。 */
private fun textbookFields(book: TextbookItem, strings: ScheduleStringsTable): List<Pair<String, String>> = listOfNotNull(
    book.author.trim().takeIf { it.length >= 2 }?.let { strings.textbookAuthor to it },
    book.publisher.trim().takeIf { it.isNotBlank() }?.let { strings.textbookPublisher to it },
    book.edition.trim().takeIf { it.isNotBlank() }?.let { strings.textbookEdition to it },
    realIsbn(book)?.let { "ISBN" to it },
    book.price.trim().takeIf { it.isNotBlank() }?.let { strings.textbookPrice to "¥$it" },
)

@Composable
private fun LinkRow(
    icon: ImageVector,
    tint: Color,
    title: String,
    subtitle: String?,
    /** null = 这一行只是陈述事实，点不动（比如「本次考勤：正常」）。 */
    onClick: (() -> Unit)?,
) = SolidCard(Modifier.fillMaxWidth(), color = courseDetailTileColor()) {
    ListRow(
        title,
        note = subtitle.orEmpty(),
        titleLines = 1,
        noteLines = 3,
        leading = { Icon(icon, null, Modifier.size(18.dp), tint = tint) },
        chevron = onClick != null,
        onClick = onClick,
    )
}

