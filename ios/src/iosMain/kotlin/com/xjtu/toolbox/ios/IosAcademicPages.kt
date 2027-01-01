package com.xjtu.toolbox.ios

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.attendance.AttendanceScreen
import com.xjtu.toolbox.attendance.faceCheckInLauncher
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.AuthExpiryHandler
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.calendar.CalendarImageSaveResult
import com.xjtu.toolbox.calendar.SchoolCalendarImageSlot
import com.xjtu.toolbox.calendar.SchoolCalendarScreen
import com.xjtu.toolbox.campus.IosCampusSession
import com.xjtu.toolbox.campus.attendanceRecords
import com.xjtu.toolbox.campus.courseLinks
import com.xjtu.toolbox.campus.degreeProgress
import com.xjtu.toolbox.campus.faceCheckins
import com.xjtu.toolbox.campus.fitnessScores
import com.xjtu.toolbox.campus.iosSchoolCalendar
import com.xjtu.toolbox.campus.schoolCourses
import com.xjtu.toolbox.campus.scores
import com.xjtu.toolbox.campus.transcripts
import com.xjtu.toolbox.campus.undergraduateJudge
import com.xjtu.toolbox.degree.DegreeScreen
import com.xjtu.toolbox.demo.DemoScoreSupplement
import com.xjtu.toolbox.dzpz.TranscriptSaveSink
import com.xjtu.toolbox.dzpz.TranscriptScreen
import com.xjtu.toolbox.fitness.FitnessScreen
import com.xjtu.toolbox.iclassface.IclassfaceScreen
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.judge.JudgeListScreen
import com.xjtu.toolbox.judge.JudgeViewModel
import com.xjtu.toolbox.judge.QmsQuestionnaire
import com.xjtu.toolbox.jwapp.JwappScoreScreen
import com.xjtu.toolbox.jwapp.StoreJwappScoreCache
import com.xjtu.toolbox.media.DownloadedFile
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.profile.CertificatesScreen
import com.xjtu.toolbox.schedule.ScheduleScreen
import com.xjtu.toolbox.schedule.ScheduleWallpaperEditor
import com.xjtu.toolbox.schedule.SchoolCourseScreen
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.glass.PageScaffold
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.main.PageFrame
import com.xjtu.toolbox.main.SchedulePageHeader
import com.xjtu.toolbox.schedule.CustomCourseDraft
import com.xjtu.toolbox.ios.l10n.IosStrings

/** 日程。不等登录：先画本机缓存，教务由宿主自己静默登。按钮和分段条送给外壳的顶栏画。 */
@Composable
internal fun IosScheduleContent(context: IosPageContext, frame: PageFrame, header: SchedulePageHeader) {
    val demo = context.demo
    val draftRev by IosPluginSignals.scheduleDraftRevision.collectAsState()
    var pendingDraft by remember(context.workspace) { mutableStateOf<CustomCourseDraft?>(null) }
    LaunchedEffect(context.workspace, draftRev) {
        val draft = ensureIosPluginHost(context.workspace).consumePendingScheduleDraft()
        if (draft != null) pendingDraft = draft
    }
    // 会话过期时留在这一页：下次刷新会重新登录教务，退回首页反而看不到已有的课表
    val expiry = remember { AuthExpiryHandler { _, _ -> showBriefMessage(IosStrings.current.academicAuthExpiredRefresh) } }

    CompositionLocalProvider(LocalAuthExpiry provides expiry) {
        Box(Modifier.fillMaxSize().nestedScroll(frame.scrollBehavior.nestedScrollConnection)) {
            ScheduleScreen(
                host = context.workspace.schedule,
                onBack = {},
                onActionsChange = { header.actions = it },
                onBottomContentChange = { header.bottomContent = it },
                contentBottomPadding = frame.bottomPadding,
                contentTopPadding = frame.topPadding,
                topAppBarScrollBehavior = frame.scrollBehavior,
                onNavigate = context.open,
                pendingCustomDraft = pendingDraft,
                onConsumeCustomDraft = { pendingDraft = null },
                wallpaperEditor = if (demo != null) null else { courses, week, dismiss ->
                    ScheduleWallpaperEditor(
                        courses = courses,
                        week = week,
                        onDismiss = dismiss,
                        screen = LocalWindowInfo.current.containerSize,
                        saveImage = ::saveWallpaperToPhotos,
                    )
                },
                systemCalendarPanel = if (demo != null) null else { onIcs, onExport, dismiss ->
                    IosScheduleCalendarPanel(onIcs, onExport, dismiss)
                },
            )
        }
    }
}

/** 成绩。也不等登录：先画上次的，取数时再登移动教务。 */
@Composable
internal fun IosScorePage(context: IosPageContext) {
    val demo = context.demo
    if (demo != null) {
        JwappScoreScreen(
            source = demo.student.scores,
            onBack = context.back,
            onOpenTranscript = { context.open(AppRoute.Transcript) },
            jwxt = remember(demo) { DemoScoreSupplement(demo.student) },
            sampleReport = true,
        )
        return
    }
    IosAccountPage(context) { session ->
        val scores = remember(session) { session.scores() }
        JwappScoreScreen(
            source = scores.source,
            onBack = context.back,
            onOpenTranscript = if (session.accountType == AccountType.UNDERGRADUATE) {
                { context.open(AppRoute.Transcript) }
            } else null,
            jwxt = scores.supplement,
            cache = remember(context.workspace) { StoreJwappScoreCache(context.workspace.cache, Dispatchers.IO) },
        )
    }
}

/** 电子成绩单。 */
@Composable
internal fun IosTranscriptPage(context: IosPageContext) {
    if (context.demo != null) return IosNoDemoPage(IosStrings.current.academicTranscriptTitle, context)
    IosSiteGate(context, LoginType.DZPZ) { session ->
        TranscriptScreen(
            source = remember(session) { session.transcripts() },
            onBack = context.back,
            saveSink = remember(context.workspace) { IosTranscriptSaver(IosFiles(context.workspace)) },
        )
    }
}

/** 存进下载管理，再弹系统分享面板：打印、另存、发给别人都在里面。 */
private class IosTranscriptSaver(private val files: IosFiles) : TranscriptSaveSink {
    override val actionLabel get() = IosStrings.current.academicTranscriptSaveShare
    override val hint get() = IosStrings.current.academicTranscriptHint
    override val locationLabel get() = IosStrings.current.academicLocationDownloads

    override suspend fun save(filename: String, bytes: ByteArray) {
        val saved = try {
            files.save(filename, "application/pdf", bytes, DownloadedFile.CATEGORY_TRANSCRIPT)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            showFailure(IosStrings.current.academicSaveCheckSpace)
            return
        }
        files.shareUri(saved.uri)
    }
}

/** 学业进度。在修课程读日程页的那份缓存。 */
@Composable
internal fun IosDegreePage(context: IosPageContext) {
    val demo = context.demo
    if (demo != null) {
        DegreeScreen(source = demo.degree, onBack = context.back)
        return
    }
    IosSiteGate(context, LoginType.JWXT) { session ->
        DegreeScreen(
            source = remember(session) { session.degreeProgress(context.workspace.cache) },
            onBack = context.back,
        )
    }
}

/** 全校课表。 */
@Composable
internal fun IosSchoolCoursePage(context: IosPageContext) {
    val demo = context.demo
    if (demo != null) {
        SchoolCourseScreen(source = demo.student.schoolCourses, onBack = context.back)
        return
    }
    IosSiteGate(context, LoginType.JWXT) { session ->
        SchoolCourseScreen(source = remember(session) { session.schoolCourses() }, onBack = context.back)
    }
}

/** 学生评教。研究生评教走教务的旧系统，取数还只有安卓和桌面有。 */
@Composable
internal fun IosJudgePage(context: IosPageContext) {
    if (context.demo != null) return IosNoDemoPage(IosStrings.current.academicJudgeTitle, context)
    if (context.session?.accountType == AccountType.POSTGRADUATE) {
        PageScaffold(title = IosStrings.current.academicJudgeTitle, onBack = context.back) { page ->
            EmptyState(
                title = IosStrings.current.academicJudgePgUnsupportedTitle,
                subtitle = IosStrings.current.academicJudgePgUnsupportedSubtitle,
                modifier = Modifier.fillMaxSize().padding(top = page.top),
            )
        }
        return
    }
    IosSiteGate(context, LoginType.QMS) { session ->
        val vm: JudgeViewModel<QmsQuestionnaire> = viewModel(key = "judge-qms") {
            JudgeViewModel(session.undergraduateJudge()) { unfinished, _ -> publishJudgeTodo(session, unfinished) }
        }
        JudgeListScreen(IosStrings.current.academicJudgeTitle, vm, context.back)
    }
}

/** 每次拉到列表都更新收纳里的「评教未完成」，评完当场撤掉。 */
private fun publishJudgeTodo(session: IosCampusSession, unfinished: Int) = session.publishIfCurrent {
    val todos = if (unfinished > 0) {
        listOf(OwnInbox.todo(InboxCategories.JUDGE, "judge", IosStrings.current.academicJudgeInboxTitle, IosStrings.current.academicJudgeInboxTodo(unfinished), AppRoute.Judge.id))
    } else emptyList()
    InboxStore.setTodos(InboxCategories.JUDGE, todos, session.accountId)
}

/** 考勤。查到的流水存在本机，课表上的角标读同一份。 */
@Composable
internal fun IosAttendancePage(context: IosPageContext) {
    val demo = context.demo
    val openCheckins = { context.open(AppRoute.Iclassface) }
    if (demo != null) {
        AttendanceScreen(source = demo.student.attendance, onBack = context.back, onOpenIclassface = openCheckins)
        return
    }
    IosSiteGate(context, LoginType.ATTENDANCE) { session ->
        AttendanceScreen(
            source = remember(session) { session.attendanceRecords(onChanged = IosSignals::scheduleChanged) },
            onBack = context.back,
            onOpenIclassface = openCheckins,
            onOpenFaceCheckIn = faceCheckInLauncher(session.accountType) { context.open(AppRoute.FaceCheckIn) },
            replayLinks = remember(session) { session.courseLinks() },
            onNavigate = { context.open(it) },
        )
    }
}

/** 快速考勤流水。 */
@Composable
internal fun IosIclassfacePage(context: IosPageContext) {
    if (context.demo != null) return IosNoDemoPage(IosStrings.current.academicAttendanceStreamsTitle, context)
    IosSiteGate(context, LoginType.ICLASSFACE) { session ->
        IclassfaceScreen(source = remember(session) { session.faceCheckins() }, onBack = context.back)
    }
}

/** 校历，公开数据，不用登录。 */
@Composable
internal fun IosSchoolCalendarPage(context: IosPageContext) {
    val demo = context.demo
    if (demo != null) {
        SchoolCalendarScreen(source = demo.schoolCalendar, onBack = context.back)
        return
    }
    val files = remember(context.workspace) { IosFiles(context.workspace) }
    SchoolCalendarScreen(
        source = remember { iosSchoolCalendar() },
        onBack = context.back,
        calendarImage = { year ->
            SchoolCalendarImageSlot(year, IosCalendarImages) { image, bytes ->
                files.save(image.fileName, image.mimeType, bytes)
                CalendarImageSaveResult.Saved
            }
        },
    )
}

/** 体测成绩。 */
@Composable
internal fun IosFitnessPage(context: IosPageContext) {
    if (context.demo != null) return IosNoDemoPage(IosStrings.current.academicPeTestTitle, context)
    IosSiteGate(context, LoginType.FITNESS) { session ->
        FitnessScreen(source = remember(session) { session.fitnessScores() }, onBack = context.back)
    }
}

/** 证明材料：静态清单，点开走内置浏览器。 */
@Composable
internal fun IosCertificatesPage(context: IosPageContext) = CertificatesScreen(
    accountType = context.workspace.accountType,
    onBack = context.back,
    onOpenExternal = ::openInSafari,
    onNavigate = context.open,
)

/** 有账号就画、取数时才登录的页面。账号切换的一瞬间拿不到会话，说明一声。 */
@Composable
private fun IosAccountPage(context: IosPageContext, content: @Composable (IosCampusSession) -> Unit) {
    val session = context.session
    if (session != null) content(session)
    else IosPageBox { ErrorState(message = IosStrings.current.commonSignInRequired, onRetry = null, modifier = Modifier.fillMaxSize()) }
}
