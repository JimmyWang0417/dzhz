package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.app.l10n.AppStrings
import androidx.compose.ui.input.pointer.pointerInput
import com.xjtu.toolbox.util.recoverFromRendererGone
import com.xjtu.toolbox.util.todayOnCampus
import com.xjtu.toolbox.platform.keyValueStore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.widthIn
import com.xjtu.toolbox.schedule.JwxtScheduleApi
import com.xjtu.toolbox.auth.LoginType
import android.annotation.SuppressLint
import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.MusicOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Share
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.drawToBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.card.shareImage
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.appRouteOf
import io.github.dzhz.ui.platform.BackHandler
import com.xjtu.toolbox.platform.showBriefMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import com.xjtu.toolbox.ui.components.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import io.github.dzhz.ui.overlay.RoundDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 正在看的那份总结。[termCode] 非空表示支持随时按最新缓存刷新重算（包括往期补分）。 */
private data class Viewing(
    val html: String,
    val term: KnownTerm?,
    val termCode: String? = term?.code,
    val missing: List<Pair<String, AppRoute>>? = emptyList(),
    /** false = 预览模式（调试用的示例或指定学期），刷新时不覆盖存档。 */
    val archive: Boolean = true,
    /** 年度总结：哪一年（学期总结为 null）。 */
    val year: Int? = null,
) {
    /** 导出相册名、分享标题用。 */
    val title: String get() = year?.let { AppStrings.current.homeAnnualReportYear(it) } ?: AppStrings.current.termReportScreenSemesterReview(term?.name ?: termCode.orEmpty()).trim()
}

/** WebView 的内容只留在导航条目的内存中。 */
private class TermReportViewerState : ViewModel() {
    var viewing by mutableStateOf<Viewing?>(null)
}

/**
 * 学期总结（#282）。
 * - 所有已结束的学期均支持生成、归档与随时刷新重算（晚出成绩或被小学期挤进往期也能补上）；
 */
@Composable
fun TermReportScreen(onBack: () -> Unit, onNavigate: (AppRoute) -> Unit) {
    val context = LocalContext.current
    val env = remember(context) { AndroidTermReportEnv(context) }
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    // 把原生状态栏 + 顶栏按钮高度折算成 CSS 像素传给 HTML，避免顶部内容被原生控件遮挡
    val statusBarDp = with(density) { WindowInsets.statusBars.getTop(density).toDp().value }
    val navBarDp = with(density) { WindowInsets.navigationBars.getBottom(density).toDp().value }
    val htmlTopInset = (statusBarDp + 72f).toInt().coerceAtLeast(80)
    val htmlBottomInset = (navBarDp + 52f).toInt().coerceAtLeast(52)

    var status by remember { mutableStateOf<TermStatus?>(null) }
    /** 最近结束的学期成绩出了几门（见 [TermReportGrades]）：没出齐就在按钮下面说一声。 */
    var progress by remember { mutableStateOf<TermReportGrades.Progress?>(null) }
    var saved by remember { mutableStateOf(TermReportStore.codes(env)) }
    var savedYears by remember { mutableStateOf(YearReportStore.years(env)) }
    /** 现在能看哪一年的年度总结（北京时间 12 月 26 日起是当年的）。 */
    val reportYear = remember { YearReportSchedule.availableYear() }
    var metas by remember { mutableStateOf<Map<String, TermReportMeta>>(emptyMap()) }
    val account = AccountContext.activeAccountId
    val viewer = viewModel(key = "term-report:${account.orEmpty()}") { TermReportViewerState() }
    val viewing = viewer.viewing
    // 首次打开先过隐私授权；不同意就退出手账
    com.xjtu.toolbox.ui.components.ReportPrivacyNotice(onDecline = onBack)
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    /** 结果读到后才清掉待补项，返回较早或重算被打断时仍可重试。 */
    var pendingSourceId by rememberSaveable(account) { mutableStateOf<String?>(null) }
    var viewedCode by rememberSaveable(account) { mutableStateOf<String?>(null) }
    var viewedArchive by rememberSaveable(account) { mutableStateOf(false) }

    fun display(report: Viewing?) {
        viewer.viewing = report
        viewedCode = report?.termCode
        viewedArchive = report?.archive == true
        if (report == null) pendingSourceId = null
    }

    fun openArchived(code: String) {
        val html = TermReportStore.load(env, code) ?: return
        display(
            Viewing(
                html = html,
                term = status?.allEnded?.firstOrNull { it.code == code },
                termCode = code,
                missing = null,
            )
        )
    }

    fun reloadSaved() {
        val codes = TermReportStore.codes(env)
        saved = codes
        savedYears = YearReportStore.years(env)
        metas = codes.mapNotNull { c -> TermReportStore.meta(env, c)?.let { c to it } }.toMap()
    }

    LaunchedEffect(Unit) {
        reloadSaved()
        // 往期列表带上往年的学期（从 2025-2026 春季起，内置表），可以补生成
        val s = termStatus(history = true)
        status = s
        progress = s.ended?.let { t ->
            runCatching {
                TermReportGrades.ensureCredits(env.cache(account), env.site(LoginType.JWXT)?.let { JwxtScheduleApi(it) }, t)
                TermReportGrades.progress(env, account, t)
            }.getOrNull()
        }
    }

    /** 非空 = 正在补数据，盖一层加载窗。 */
    var fillSteps by remember { mutableStateOf<List<FillStep>?>(null) }
    var fillJob by remember { mutableStateOf<Job?>(null) }
    var showJob by remember { mutableStateOf<Job?>(null) }
    var skipping by remember { mutableStateOf(false) }

    /**
     * 先补齐本机不全的数据（加载窗里逐项显示，可跳过），再生成。[archive] 为 false 时不存进往期。
     * 整个过程只有一个协程：返回 / 关闭取消它，finally 里把加载窗和 busy 一并收掉，不会卡住。
     */
    fun show(
        archive: Boolean = true,
        fillMissing: Boolean = true,
        pendingSource: AppRoute? = null,
        resolve: suspend () -> KnownTerm?,
    ) {
        if (busy) return
        busy = true
        error = null
        showJob = scope.launch {
            try {
                val term = resolve() ?: run {
                    if (viewer.viewing == null) display(null)
                    error = AppStrings.current.termReportScreenSemesterNotFound
                    // 查看器（刷新路径）里没有错误位，单独提示失败原因。
                    showBriefMessage(AppStrings.current.termReportScreenCannotRefreshBecauseSemesterWas)
                    return@launch
                }
                var pendingFill: List<FillStep>? = null
                if (pendingSource != null) {
                    val ready = withTimeoutOrNull(2_500L) {
                        // 子页面可能还在写缓存，只等用户刚去加载的这一项。
                        while (!cachedReportHasBlock(env, term, pendingSource, account)) delay(200)
                        true
                    }
                    if (AccountContext.activeAccountId != account) return@launch
                    if (ready != true) {
                        // 体测页只把最新那一条推到首页，往年学期等不到：按这学期去拉一次（刚在体测页登录过）
                        if (pendingSource != AppRoute.Fitness) return@launch
                        pendingFill = listOf(FillStep(TermDataFill.FITNESS, AppStrings.current.siteFitness))
                    }
                }
                val filler = if (fillMissing || pendingFill != null) TermDataFill(env, term) else null
                val plan = pendingFill ?: filler?.plan().orEmpty()
                var filled = plan
                if (filler != null && plan.isNotEmpty()) {
                    var steps = plan
                    fillSteps = steps
                    val job = launch {
                        for (i in plan.indices) {
                            steps = steps.toMutableList().also { it[i] = it[i].copy(state = FillState.RUNNING) }
                            fillSteps = steps
                            val done = filler.runStep(plan[i])
                            steps = steps.toMutableList().also { it[i] = done }
                            fillSteps = steps
                        }
                        delay(500) // 让最后一项的结果看得见再关
                    }
                    fillJob = job
                    job.join() // 点了「跳过」只取消这个子任务，这里照常往下生成
                    fillJob = null
                    fillSteps = null
                    filled = steps
                    // 回来补拉没成，下面会因为这块还缺着而静默返回：先说一声为什么
                    if (pendingFill != null) steps.firstOrNull()?.takeIf { it.state != FillState.DONE }
                        ?.let { showBriefMessage(AppStrings.current.termReportScreenCouldNotLoadFitnessResults(it.note.ifBlank { AppStrings.current.termReportScreenSkipped })) }
                }
                runCatching {
                    val r = loadTermReport(
                        env, term,
                        refreshProjectStory = fillMissing,
                        refreshCalendar = pendingSource == null,
                    )
                    if (pendingSource != null &&
                        (AccountContext.activeAccountId != account || r.missing.any { it.second == pendingSource })
                    ) return@launch
                    val html = r.toHtml(topInsetPx = htmlTopInset, bottomInsetPx = htmlBottomInset, logoDataUri = TermReportExport.logoDataUri(context))
                    val missing = r.missing.map { it.first }
                    val keepOld = archive && pendingSource == null && withContext(Dispatchers.IO) {
                        TermReportMeta.keepsOld(TermReportStore.load(env, term.code) != null, TermReportStore.meta(env, term.code), missing, filled)
                    }
                    if (keepOld) showBriefMessage(AppStrings.current.termReportKeptOld)
                    // 自动补全仅更新这次查看的报告，避免用不完整的缓存覆盖原存档。
                    if (archive && pendingSource == null && !keepOld) {
                        val meta = TermReportMeta(
                            title = r.mainTitle().name,
                            summary = buildList {
                                r.grades?.let { add("GPA %.2f".format(it.gpa)) }
                                r.courses?.let { add(AppStrings.current.termReportScreenCourses(it.courses)) }
                                r.card?.let { add("¥%.0f".format(it.spend)) }
                            }.joinToString(" · "),
                            updatedAt = System.currentTimeMillis(),
                            // 只看这份报告真正用到的成绩缓存（后台记下的「已出分」不一定已经进了缓存）
                            gradesComplete = runCatching { TermReportGrades.progress(env, account, term, includeRecorded = false).complete }.getOrDefault(false),
                            missing = missing,
                        )
                        withContext(Dispatchers.IO) { TermReportStore.save(env, term.code, html, meta) }
                    }
                    // 学校那边就没有的那几块，不再提示「去加载」
                    val unavailable = unavailableBlocks(AccountContext.activeAccountId, term.code)
                    Viewing(html, term, term.code, r.missing.filterNot { MISSING_LABEL_KEYS[it.first] in unavailable }, archive)
                }.onSuccess {
                    display(it)
                    pendingSourceId = null
                    reloadSaved()
                    // 自动补项只刷新当前手账，主动生成后再重算往期列表。
                    if (pendingSource == null) runCatching { status = termStatus(history = true) }
                    if (archive && pendingSource != null) showBriefMessage(AppStrings.current.termReportScreenAddedMissingSectionKeptPrevious)
                }.onFailure { e ->
                    if (e is CancellationException) throw e
                    if (archive && viewer.viewing == null) openArchived(term.code)
                    val message = FriendlyError.of(e, AppStrings.current.termReportScreenCreateSemesterReview)
                    if (viewer.viewing != null) {
                        showBriefMessage(message)
                    } else {
                        display(null)
                        error = message
                    }
                }
            } finally {
                fillSteps = null
                fillJob = null
                skipping = false
                busy = false
            }
        }
    }

    fun show(term: KnownTerm, archive: Boolean = true) = show(archive) { term }

    fun cancelShow() {
        showJob?.cancel()
        showJob = null
    }

    fun openYear(year: Int) {
        val html = YearReportStore.load(env, year) ?: return
        display(Viewing(html, null, null, emptyList(), archive = true, year = year))
    }

    /** 年度总结：先补整年的流水、成绩、年级学制（加载窗逐项显示，可跳过），再生成、存档。 */
    fun showYear(year: Int, archive: Boolean = true) {
        if (busy) return
        busy = true
        error = null
        // 生成期间切了账号：结果只属于发起时那个账号，不存、不显示
        val startAccount = AccountContext.activeAccountId
        val startEpoch = AccountContext.switchEpoch
        fun switched() = AccountContext.activeAccountId != startAccount || AccountContext.switchEpoch != startEpoch
        showJob = scope.launch {
            try {
                val filler = YearDataFill(env, year)
                val plan = filler.plan()
                var filled = plan
                if (plan.isNotEmpty()) {
                    var steps = plan
                    fillSteps = steps
                    val job = launch {
                        for (i in plan.indices) {
                            steps = steps.toMutableList().also { it[i] = it[i].copy(state = FillState.RUNNING) }
                            fillSteps = steps
                            val done = filler.runStep(plan[i])
                            steps = steps.toMutableList().also { it[i] = done }
                            fillSteps = steps
                        }
                        delay(500)
                    }
                    fillJob = job
                    job.join()
                    fillJob = null
                    fillSteps = null
                    filled = steps
                }
                runCatching {
                    if (switched()) return@launch
                    val r = loadYearReport(env, year)
                    val html = r.toHtml(htmlTopInset, htmlBottomInset, TermReportExport.logoDataUri(context))
                    if (switched()) return@launch
                    // 有数据没取到时不覆盖已有的那份：缓存清过之后，盖掉就补不回来了
                    val incomplete = YearDataFill.incomplete(filled)
                    val keepOld = archive && incomplete && withContext(Dispatchers.IO) { YearReportStore.load(env, year) != null }
                    if (keepOld) showBriefMessage(AppStrings.current.termReportKeptOld)
                    else if (archive) withContext(Dispatchers.IO) { YearReportStore.save(env, startAccount, year, html) }
                    Viewing(html, null, null, emptyList(), archive, year = year)
                }.onSuccess {
                    if (switched()) return@onSuccess
                    display(it)
                    reloadSaved()
                    // 年度手账补数据时会从教务补往年的学期：往期列表重算一次，不用退出重进
                    runCatching { status = termStatus(history = true) }
                }.onFailure { e ->
                    if (e is CancellationException) throw e
                    val message = FriendlyError.of(e, AppStrings.current.termReportScreenCreateYearReview)
                    if (viewer.viewing != null) showBriefMessage(message) else error = message
                }
            } finally {
                fillSteps = null
                fillJob = null
                skipping = false
                busy = false
            }
        }
    }

    LaunchedEffect(viewing) {
        val archived = viewing?.takeIf { it.missing == null } ?: return@LaunchedEffect
        val code = archived.termCode ?: return@LaunchedEffect
        val term = archived.term ?: cachedReportTerm(code) ?: resolveTerm(env, code)
        val missing = if (term == null) emptyList() else cachedReportMissing(env, term)
        if (viewer.viewing === archived) viewer.viewing = archived.copy(term = term, missing = missing)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val code = viewedCode
        val pending = pendingSourceId?.let(::appRouteOf)
        if (code != null && !busy && (pending != null || viewer.viewing == null)) {
            if (viewedArchive && viewer.viewing == null) openArchived(code)
            if (pending != null || viewer.viewing == null) {
                show(viewedArchive, fillMissing = false, pendingSource = pending) {
                    viewer.viewing?.term ?: cachedReportTerm(code) ?: resolveTerm(env, code)
                }
            }
        }
    }

    fun closeReport() {
        cancelShow()
        display(null)
    }

    BackHandler(enabled = viewing != null || fillSteps != null || viewedCode != null) {
        if (fillSteps != null) cancelShow() else closeReport()
    }
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF171B42), Color(0xFF221A4C), Color(0xFF120F28))))) {
        val v = viewing
        if (v != null) {
            ReportViewer(
                v,
                busy = busy,
                onRefresh = {
                    val t = v.term
                    val code = v.termCode
                    when {
                        v.year != null -> showYear(v.year, v.archive)
                        t != null -> show(t, v.archive)
                        code != null -> show(v.archive) { resolveTerm(env, code) }
                    }
                },
                onLoad = { route ->
                    if (!busy && v.termCode != null) {
                        pendingSourceId = route.id
                        onNavigate(route)
                    }
                },
                onRendererGone = ::closeReport,
            )
        } else if (viewedCode != null && busy) {
            Column(Modifier.align(Alignment.Center).padding(24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Body(AppStrings.current.termReportScreenRestoringReview)
                ReportProgress()
            }
        } else {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 68.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // 顶部视觉徽章，与报告内页插画风呼应
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Brush.linearGradient(listOf(Color(0xFF6366F1), Color(0xFFA855F7)))),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                    Column {
                        Text(AppStrings.current.tipTermReportTitle, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Small(AppStrings.current.termReportScreenProcessedPhoneNothingUploaded)
                    }
                }

                // 年度手账揭晓前一个月：先放一张预告卡（只画过去了几个月，不剧透内容）
                val today = remember { todayOnCampus() }
                val yearDaysLeft = (YearReportSchedule.unlockDate(today.year).toEpochDays() - today.toEpochDays()).toInt()
                if (today.year >= FIRST_REPORT_YEAR && yearDaysLeft in 1..TEASER_DAYS) {
                    YearTeaser(today.year, today.monthNumber, yearDaysLeft)
                }

                // 年度总结：北京时间 12 月 26 日起，纸质年历风格的入口卡放在最上面
                if (reportYear >= FIRST_REPORT_YEAR) {
                    YearCard(reportYear, saved = reportYear in savedYears, enabled = !busy,
                        onOpen = { if (reportYear in savedYears) openYear(reportYear) else showYear(reportYear) },
                        onRefresh = { showYear(reportYear) })
                }

                val s = status
                val ended = s?.ended
                val current = s?.current
                // 主操作卡片
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(Brush.linearGradient(listOf(Color.White.copy(alpha = 0.13f), Color.White.copy(alpha = 0.06f))))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(24.dp))
                        .padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    when {
                        s == null -> {
                            Body(AppStrings.current.termReportScreenCheckingAcademicCalendar)
                            ReportProgress()
                        }
                        ended == null && current != null -> {
                            // 学期进行中：周柱只画进度（过了几周），高低留到揭晓那天
                            val (t, week) = current
                            Big(AppStrings.current.homeWeekProgress(week, t.weeks))
                            WeekProgress(week, t.weeks)
                            Body(AppStrings.current.termReportScreenProgressReviewAvailableAfterSemester(t.name, t.endDate.monthNumber, t.endDate.dayOfMonth))
                        }
                        ended == null -> {
                            Big(AppStrings.current.homeNotReadyYet)
                            Body(AppStrings.current.termReportNoEndedTerm)
                        }
                        ended.code in saved -> {
                            val meta = metas[ended.code]
                            // 存档时成绩还没出齐、现在出齐了：打开就按最新成绩重算一份（提醒里说的「完整的一份」）
                            val stale = meta?.gradesComplete == false && progress?.takeIf { it.term.code == ended.code }?.complete == true
                            Big(AppStrings.current.termReportScreenReview(ended.name))
                            if (meta != null) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Badge("「${meta.title}」", accent = true)
                                    if (meta.summary.isNotBlank()) Badge(meta.summary)
                                }
                            }
                            Body(if (stale) AppStrings.current.termReportScreenAllGradesOpenReviewInclude else AppStrings.current.termReportScreenRefreshIncludeAnyGradesPosted)
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Pill(AppStrings.current.termReportScreenViewReview, enabled = !busy) {
                                    // 点的时候再查一次成绩进度：页面开着期间后台可能刚记下最后几门
                                    scope.launch {
                                        val p = runCatching { TermReportGrades.progress(env, account, ended) }.getOrNull()
                                        if (p != null) progress = p
                                        if (meta?.gradesComplete == false && p?.complete == true) show(ended) else openArchived(ended.code)
                                    }
                                }
                                Pill(AppStrings.current.degreeRecalculate, filled = false, enabled = !busy) { show(ended) }
                            }
                        }
                        else -> {
                            Big(AppStrings.current.termReportScreenHasEnded(ended.name))
                            Body(AppStrings.current.termReportScreenTimetableAttendanceGradesCampusMeals)
                            Pill(AppStrings.current.termReportScreenOpenJournal, enabled = !busy) { show(ended) }
                            progress?.takeIf { it.term.code == ended.code && !it.complete && it.expected.isNotEmpty() }?.let {
                                Small(AppStrings.current.termReportScreenWaitingGradesWeLlLet(it.missing.size))
                            }
                        }
                    }
                    // 不做期中「抢先预览」：学期结束时揭晓才有仪式感
                    if (current != null && ended != null) {
                        Small(AppStrings.current.termReportScreenProgressWeekComeBackAfter(current.first.name, current.second, current.first.weeks))
                    }
                }

                if (busy && fillSteps == null) {
                    Body(AppStrings.current.termReportScreenPreparingSemesterReview)
                    ReportProgress()
                }

                error?.let { Body(it, color = Color(0xFFFFB4A9)) }

                // 调试版专用：示例数据预览 + 指定学期真实数据
                if (com.xjtu.toolbox.BuildConfig.DEBUG) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pill(AppStrings.current.termReportScreenSampleDataDebug, filled = false, enabled = !busy) {
                            val demo = demoTermReport()
                            display(Viewing(demo.toHtml(htmlTopInset, htmlBottomInset, TermReportExport.logoDataUri(context)), null, null, archive = false))
                        }
                        Pill(AppStrings.current.termReportScreenActualDataDebug(DEBUG_TERM), filled = false, enabled = !busy) {
                            show(archive = false) { resolveTerm(env, DEBUG_TERM) }
                        }
                        Pill(AppStrings.current.termReportScreenSampleYearReviewDebug, filled = false, enabled = !busy) {
                            val demo = demoYearReport()
                            display(Viewing(demo.toHtml(htmlTopInset, htmlBottomInset, TermReportExport.logoDataUri(context)), null, null, emptyList(), archive = false, year = demo.year))
                        }
                        Pill(AppStrings.current.termReportScreenActualDataDebugDetail(todayOnCampus().year), filled = false, enabled = !busy) {
                            showYear(todayOnCampus().year, archive = false)
                        }
                    }
                }

                // 往期回顾：合并已存档 + 校历中所有已结束的历史学期，支持补生成与随时重算
                val historyCodes = buildList {
                    addAll(saved)
                    status?.allEnded?.forEach { if (it.code !in this) add(it.code) }
                }.filter { it != ended?.code }.sortedDescending()

                val pastYears = savedYears.filter { it != reportYear }
                if (historyCodes.isNotEmpty() || pastYears.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Small(AppStrings.current.termReportScreenPastReviews)
                    pastYears.forEach { y ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                                .background(Color(0xFFF6F0E4).copy(alpha = 0.92f))
                                .clickable(enabled = !busy, role = Role.Button) { openYear(y) }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(AppStrings.current.homeAnnualReportYear(y), color = Color(0xFF2B2622), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Icon(Icons.Default.ChevronRight, contentDescription = null, tint = Color(0xFF2B2622).copy(alpha = 0.5f), modifier = Modifier.size(20.dp))
                        }
                    }
                    historyCodes.forEach { code ->
                        val isSaved = code in saved
                        val meta = metas[code]
                        val known = status?.allEnded?.firstOrNull { it.code == code }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(Color.White.copy(alpha = if (isSaved) 0.11f else 0.06f))
                                .border(1.dp, Color.White.copy(alpha = if (isSaved) 0.14f else 0.08f), RoundedCornerShape(18.dp))
                                .clickable(enabled = !busy, role = Role.Button) {
                                    if (isSaved && known != null && meta?.gradesComplete == false) {
                                        // 存档时成绩没出齐的往期：现在出齐了就按最新成绩重算，没出齐照旧打开存档
                                        scope.launch {
                                            val p = runCatching { TermReportGrades.progress(env, account, known) }.getOrNull()
                                            if (p?.complete == true) show(known, archive = true) else openArchived(code)
                                        }
                                    } else if (isSaved) openArchived(code)
                                    else if (known != null) show(known, archive = true)
                                    else show(archive = true) { resolveTerm(env, code) }
                                }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(termLabel(code), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                when {
                                    meta != null -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text("「${meta.title}」", color = Color(0xFFFDE68A), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                        if (meta.summary.isNotBlank()) Text(meta.summary, color = Color.White.copy(alpha = 0.65f), fontSize = 12.sp)
                                    }
                                    isSaved -> Small(AppStrings.current.termReportScreenTapRevisit)
                                    else -> Small(AppStrings.current.termReportScreenUnopenedTapPrepareSemesterReview)
                                }
                            }
                            if (!isSaved) Badge(AppStrings.current.termReportScreenCreate)
                            Icon(Icons.Default.ChevronRight, contentDescription = null, tint = Color.White.copy(alpha = 0.6f), modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
        RoundButton(Icons.Default.Close, AppStrings.current.close, Modifier.statusBarsPadding().padding(12.dp)) {
            when {
                fillSteps != null -> cancelShow()
                viewing != null || (viewedCode != null && busy) -> closeReport()
                else -> onBack()
            }
        }
        fillSteps?.let { steps ->
            FillOverlay(
                steps,
                skipping = skipping,
                onSkip = { if (!skipping) { skipping = true; fillJob?.cancel() } },
                onCancel = ::cancelShow,
            )
        }
    }
}

private const val DEBUG_TERM = "2025-2026-2"

/** 盒子 2026 年才有，更早的年度总结没有数据可看。 */
private const val FIRST_REPORT_YEAR = 2026

/** 年度总结的入口：米白纸面、一排 12 个月的色点、大大的年份，和学期总结的深色卡一眼分开。 */
@Composable
private fun YearCard(year: Int, saved: Boolean, enabled: Boolean, onOpen: () -> Unit, onRefresh: () -> Unit) {
    val ink = Color(0xFF2B2622)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(listOf(Color(0xFFFBF7EE), Color(0xFFF0E6D3))))
            .clickable(enabled = enabled, role = Role.Button, onClick = onOpen)
            .padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            MONTH_DOT_COLORS.forEach { c -> Box(Modifier.size(10.dp).clip(CircleShape).background(c)) }
        }
        Text("$year", color = ink, fontSize = 56.sp, fontWeight = FontWeight.Black, lineHeight = 58.sp)
        Text(if (saved) AppStrings.current.termReportScreenYearReviewTapRevisit else AppStrings.current.termReportScreenYearReviewReadyRead, color = ink.copy(alpha = 0.75f), fontSize = 14.sp)
        if (saved) {
            Text(AppStrings.current.degreeRecalculate, color = ink.copy(alpha = 0.55f), fontSize = 13.sp,
                modifier = Modifier.clip(CircleShape).clickable(enabled = enabled, onClick = onRefresh).padding(vertical = 4.dp))
        }
    }
}

/** 年度手账揭晓前多少天开始放预告卡。 */
private const val TEASER_DAYS = 30

/** 年度手账预告：12 个月的色点，过去的亮着、没到的是虚圈；不剧透任何数。 */
@Composable
private fun YearTeaser(year: Int, month: Int, daysLeft: Int) {
    val ink = Color(0xFF2B2622)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(listOf(Color(0xFFFBF7EE), Color(0xFFF0E6D3))))
            .padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            MONTH_DOT_COLORS.forEachIndexed { i, c ->
                val passed = i + 1 <= month
                Box(
                    Modifier.size(10.dp).clip(CircleShape)
                        .background(if (passed) c else Color.Transparent)
                        .border(1.dp, if (passed) c else ink.copy(alpha = 0.25f), CircleShape),
                )
            }
        }
        Text("$year", color = ink, fontSize = 56.sp, fontWeight = FontWeight.Black, lineHeight = 58.sp)
        Text(
            AppStrings.current.termReportScreenYearReviewOpensDecember + if (daysLeft == 1) AppStrings.current.termReportScreenAvailableTomorrow else AppStrings.current.termReportScreenDaysLeft(daysLeft),
            color = ink.copy(alpha = 0.75f), fontSize = 14.sp,
        )
        Text(AppStrings.current.termReportScreenYearXjtuAlmostReadyRead, color = Color(0xFFD9534F), fontSize = 15.sp, fontFamily = FontFamily.Serif)
    }
}

/** 学期进行中的周柱：过了的周亮起，没到的是一道淡线。 */
@Composable
private fun WeekProgress(week: Int, total: Int) {
    Row(
        Modifier.fillMaxWidth().height(28.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        repeat(total.coerceAtLeast(1)) { i ->
            val passed = i + 1 <= week
            Box(
                Modifier.weight(1f).height(if (passed) 28.dp else 3.dp).clip(RoundedCornerShape(3.dp))
                    .background(if (passed) Color(0xFFA5B4FC).copy(alpha = if (i + 1 == week) 1f else 0.6f) else Color.White.copy(alpha = 0.18f)),
            )
        }
    }
}

private val MONTH_DOT_COLORS = listOf(
    0xFFD9534F, 0xFFE07B39, 0xFFD9A21B, 0xFF7FA83A, 0xFF2F9E6E, 0xFF1F9A94,
    0xFF2F80C8, 0xFF4A5CC4, 0xFF7D52C2, 0xFFB84A90, 0xFF8C6146, 0xFF47546A,
).map { Color(it) }

@Composable
internal fun FillOverlay(steps: List<FillStep>, skipping: Boolean, onSkip: () -> Unit, onCancel: () -> Unit) {
    val finished = steps.count { it.state != FillState.WAITING && it.state != FillState.RUNNING }
    val active = steps.firstOrNull { it.state == FillState.RUNNING }
    val status = when {
        skipping || finished == steps.size -> AppStrings.current.termReportScreenPreparingReport
        active == null -> AppStrings.current.judgePreparing
        else -> AppStrings.current.termReportScreenLoading(active.label)
    }
    RoundDialog(
        show = true,
        title = AppStrings.current.termReportScreenPreparingSemesterReviewDetail,
        onDismissRequest = onCancel,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("$status  $finished/${steps.size}", modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            if (skipping || finished == steps.size) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            else LinearProgressIndicator(progress = finished.toFloat() / steps.size.coerceAtLeast(1), modifier = Modifier.fillMaxWidth())
            Column(Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            steps.forEach { s ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val colors = MiuixTheme.colorScheme
                    Icon(
                        when (s.state) {
                            FillState.DONE -> Icons.Default.Check
                            FillState.FAILED -> Icons.Default.ErrorOutline
                            FillState.RUNNING -> Icons.Default.ChevronRight
                            else -> Icons.Default.Remove
                        },
                        contentDescription = when (s.state) {
                            FillState.DONE -> AppStrings.current.undoCompleted
                            FillState.FAILED -> AppStrings.current.termReportScreenCouldNotLoad
                            FillState.RUNNING -> AppStrings.current.termReportScreenLoadingDetail
                            FillState.WAITING -> AppStrings.current.termReportStepWaiting
                            else -> AppStrings.current.termReportScreenSkipped
                        },
                        tint = when (s.state) {
                            FillState.DONE, FillState.RUNNING -> colors.primary
                            FillState.FAILED -> colors.error
                            else -> colors.onSurfaceVariantSummary
                        },
                        modifier = Modifier.size(20.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(s.label, fontSize = 15.sp)
                        if (s.note.isNotBlank()) Text(s.note, color = colors.onSurfaceVariantSummary, fontSize = 12.sp)
                    }
                }
            }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TextButton(AppStrings.current.cancel, onCancel, modifier = Modifier.weight(1f))
                TextButton(AppStrings.current.termReportScreenSkipMissingData, onSkip, enabled = !skipping && finished < steps.size, modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary())
            }
        }
    }
}

@Composable
private fun ReportProgress(modifier: Modifier = Modifier) {
    LinearProgressIndicator(
        modifier = modifier.fillMaxWidth(), height = 2.dp,
        colors = ProgressIndicatorDefaults.progressIndicatorColors(
            foregroundColor = Color(0xFFC7D2FE), backgroundColor = Color.White.copy(alpha = 0.12f),
        ),
    )
}

/**
 * 存下来的 HTML 用 WebView 原样展示，铺满全屏；右上角一个胶囊操作条（刷新、音乐、目录、分享）。
 * 这页不放小岱悬浮球、页面上也不压提示条，保持沉浸；缺数据时胶囊里多一个小图标，点开才给去加载的入口。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ReportViewer(
    v: Viewing,
    busy: Boolean,
    onRefresh: () -> Unit,
    onLoad: (AppRoute) -> Unit,
    /** 页面的渲染进程没了：这份 WebView 不能再用，关掉报告。 */
    onRendererGone: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var webView by remember { mutableStateOf<WebView?>(null) }
    // 背景音乐默认开；进页自动取直链播放，自动加载失败时静默回退到关闭态，手动点开失败才弹提示
    var musicOn by remember { mutableStateOf(true) }
    var musicManual by remember { mutableStateOf(false) }
    var musicState by remember { mutableStateOf(MusicState.OFF) }
    key(v.year != null) {
        // 学期、年度各一首；换了一份看，播放器跟着换
        BackgroundMusic(
            songId = if (v.year != null) YEAR_SONG_ID else TERM_SONG_ID,
            playing = musicOn,
            onStateChange = { musicState = it },
            onFailed = {
                if (musicOn && musicManual) showBriefMessage(AppStrings.current.termReportScreenCouldNotLoadBackgroundMusic)
                musicOn = false
                musicState = MusicState.OFF
            },
        )
    }
    var sharing by remember { mutableStateOf(false) }
    /** 开场序幕每个学期只放一次：看过的再打开直接进封面（给 body 加 nointro）。 */
    val introKey = "intro:" + (v.year?.let { "year-$it" } ?: v.termCode ?: "demo")
    val introSeen = remember(introKey) { keyValueStore("term_report_ui").getString(introKey) != null }
    /** 分享时把 GPA、消费额这类数字打码。 */
    var hideNumbers by remember { mutableStateOf(false) }
    /**
     * 这份页面支不支持打码和逐页导出：升级前存的旧总结没有这两个接口。null = 还没加载完。
     * 不支持的不让打码开关显示「开」、不让导出，免得以为打了码其实是明文。
     */
    val pageModern = remember { mutableStateOf<Boolean?>(null) }
    val privacyOn = hideNumbers && pageModern.value == true
    /** 一键导出进行到第几张。 */
    var exportProgress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val loadingMusic = musicOn && musicState == MusicState.LOADING
    val toolbarStatus = listOfNotNull(
        AppStrings.current.termReportScreenRefreshingReport.takeIf { busy },
        AppStrings.current.termReportScreenLoadingMusic.takeIf { loadingMusic },
        exportProgress?.let { (done, total) -> AppStrings.current.termReportScreenExporting(done, total) } ?: AppStrings.current.termReportScreenPreparingShare.takeIf { sharing },
    ).joinToString(" · ")
    val missing = v.missing.orEmpty()
    Column(Modifier.fillMaxSize().background(Color(0xFF101426))) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        // 缺省 WRAP_CONTENT 时页面视口高度为 0，`height:100%` 的滚动容器塌掉，整页空白
                        layoutParams = android.view.ViewGroup.LayoutParams(
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        // 年度总结是米白纸面：底色跟着换，加载前不闪一下深色
                        setBackgroundColor(if (v.year != null) 0xFFF6F0E4.toInt() else 0xFF101426.toInt())
                        settings.javaScriptEnabled = true
                        // 锁定网页文字缩放为 100%，避免系统超大字体把单页排版撑爆
                        settings.textZoom = 100
                        // 报告里的链接（去 GitHub 点星）交给浏览器，不在报告里跳走
                        webViewClient = object : android.webkit.WebViewClient() {
                            // 不接这一条，渲染进程被系统回收时整个 App 会跟着退出
                            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail?): Boolean {
                                webView = null
                                return view.recoverFromRendererGone(onRendererGone)
                            }

                            override fun onPageFinished(view: WebView, url: String?) {
                                view.evaluateJavascript(
                                    "typeof window.__setPrivate==='function'&&typeof window.__slideParts==='function'",
                                ) { pageModern.value = it == "true" }
                            }

                            override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean {
                                // 只放 https 出去（去 GitHub 点星）；别的协议一律不跳
                                if (request.url.scheme == "https") {
                                    runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, request.url)) }
                                }
                                return true
                            }
                        }
                        // 揭晓、盖章那一下的触感：网页里 DzHaptic.tick()
                        addJavascriptInterface(object {
                            @android.webkit.JavascriptInterface
                            fun tick() {
                                post { if (io.github.dzhz.ui.hapticsAllowed(context)) performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM) }
                            }
                        }, "DzHaptic")
                        webView = this
                    }
                },
                update = {
                    if (it.tag != v.html) {
                        it.tag = v.html
                        // 按当前状态给 body 加 class：看过开场的跳过开场；刷新前开着打码的，重新载入后也还打着码
                        // native：顶栏已有目录按钮，网页自己那个藏起来
                        val html = withBodyClasses(v.html, listOfNotNull("native", "nointro".takeIf { introSeen }, "private".takeIf { hideNumbers }))
                        pageModern.value = null
                        it.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
                        keyValueStore("term_report_ui").putString(introKey, "1")
                    }
                },
                onRelease = { runCatching { it.destroy() } },
                modifier = Modifier.fillMaxSize(),
            )
            // 截图期间吃掉所有触摸：手一滑就会把别的页、翻页中间那一帧截进去
            if (sharing) {
                Box(Modifier.matchParentSize().pointerInput(Unit) {
                    awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
                })
            }
            Column(
                Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(12.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    Modifier.clip(CircleShape)
                        .background(Color(0xFF101426).copy(alpha = 0.56f))
                        .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (missing.isNotEmpty()) Box {
                        var open by remember { mutableStateOf(false) }
                        ToolbarIconButton(Icons.Default.Info, AppStrings.current.termReportScreenMissing(missing.joinToString("、") { it.first }), tint = Color(0xFFFDE68A)) { open = true }
                        MissingMenu(open, missing, busy, onDismiss = { open = false }) { route -> open = false; onLoad(route) }
                    }
                    if (v.year != null) {
                        ToolbarIconButton(Icons.Default.Refresh, AppStrings.current.termReportScreenUpdateYearReviewLatestRecords, enabled = !busy && !sharing, onClick = onRefresh)
                    } else if (v.term != null || v.termCode != null) {
                        ToolbarIconButton(Icons.Default.Refresh, AppStrings.current.termReportScreenRefreshIncludeRecentGrades, enabled = !busy && !sharing, onClick = onRefresh)
                    }
                    ToolbarIconButton(
                        icon = if (musicOn) Icons.Default.MusicNote else Icons.Default.MusicOff,
                        label = if (musicOn) AppStrings.current.termReportScreenTurnBackgroundMusicOff else AppStrings.current.termReportScreenTurnBackgroundMusic,
                        tint = if (musicState == MusicState.PLAYING) Color(0xFFFDE68A) else Color.White,
                    ) {
                        musicManual = true
                        musicOn = !musicOn
                    }
                    // 章节目录（页面上不再常驻页码胶囊）
                    ToolbarIconButton(Icons.AutoMirrored.Filled.List, AppStrings.current.termReportScreenChapters, enabled = webView != null && !sharing) {
                        webView?.evaluateJavascript("window.__openToc && window.__openToc()", null)
                    }
                    Box {
                        var shareMenu by remember { mutableStateOf(false) }
                        ToolbarIconButton(Icons.Default.Share, AppStrings.current.browserShare, enabled = webView != null && !busy && !sharing) { shareMenu = true }
                        ShareMenu(
                            expanded = shareMenu,
                            onDismiss = { shareMenu = false },
                            hideNumbers = privacyOn,
                            modern = pageModern.value != false,
                            onToggleHide = {
                                val want = !privacyOn
                                // 先让网页真的打上（或取消）码，确认成功了才改开关
                                webView?.evaluateJavascript(
                                    "(window.__setPrivate&&(window.__setPrivate($want),document.body.classList.contains('private')===$want))===true",
                                ) { ok -> if (ok == "true") hideNumbers = want else showBriefMessage(AppStrings.current.termReportScreenRefreshOlderReviewEnableMasking) }
                            },
                            onShareCurrent = {
                                shareMenu = false
                                val w = webView ?: return@ShareMenu
                                if (hideNumbers && pageModern.value != true) {
                                    showBriefMessage(AppStrings.current.termReportScreenRefreshOlderReviewMaskDetails)
                                    return@ShareMenu
                                }
                                sharing = true
                                scope.launch {
                                    try {
                                        val bmp = TermReportExport.captureCurrent(context, w)
                                        shareImage(context, bmp.asImageBitmap(), "term-report.png", AppStrings.current.termReportScreenShare(if (v.year != null) AppStrings.current.termReportScreenYearReview else AppStrings.current.routeTermReport))
                                    } finally {
                                        sharing = false
                                    }
                                }
                            },
                            onExportAll = {
                                shareMenu = false
                                val w = webView ?: return@ShareMenu
                                if (pageModern.value != true) {
                                    showBriefMessage(AppStrings.current.termReportScreenRefreshOlderReviewEnableBulk)
                                    return@ShareMenu
                                }
                                sharing = true
                                scope.launch {
                                    try {
                                        val album = v.title
                                        val r = TermReportExport.exportAll(context, w, album) { done, total -> exportProgress = done to total }
                                        when {
                                            r.saved.isEmpty() -> showBriefMessage(AppStrings.current.cardSaveImageFailed)
                                            r.failedPages.isNotEmpty() -> showBriefMessage(
                                                AppStrings.current.termReportScreenSavedImagesPageFailedTry(r.saved.size, r.failedPages.joinToString("、")),
                                            )
                                            else -> showBriefMessage(AppStrings.current.termReportScreenSavedImagesAlbum(r.saved.size, album))
                                        }
                                        if (r.saved.isNotEmpty()) {
                                            TermReportExport.shareAll(context, r.saved, AppStrings.current.termReportScreenShare(if (v.year != null) AppStrings.current.termReportScreenYearReview else AppStrings.current.routeTermReport))
                                        }
                                    } finally {
                                        exportProgress = null
                                        sharing = false
                                    }
                                }
                            },
                        )
                    }
                }
                if (toolbarStatus.isNotEmpty()) {
                    Text(
                        "$toolbarStatus…", color = Color.White, fontSize = 12.sp,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF101426).copy(alpha = 0.85f))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        }
    }
}

/** 顶栏胶囊下面弹出的一张深色小卡（分享菜单、缺数据说明共用）。 */
@Composable
private fun ToolbarPopup(expanded: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    if (!expanded) return
    androidx.compose.ui.window.Popup(
        alignment = Alignment.TopEnd,
        offset = androidx.compose.ui.unit.IntOffset(0, with(LocalDensity.current) { 52.dp.roundToPx() }),
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.PopupProperties(focusable = true),
    ) {
        Column(
            Modifier.widthIn(min = 220.dp, max = 300.dp).clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF1B1F3B)).border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp))
                .padding(vertical = 6.dp),
            content = content,
        )
    }
}

@Composable
private fun PopupRow(text: String, sub: String? = null, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(text, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            if (sub != null) Text(sub, color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp)
        }
        trailing?.invoke()
    }
}

/** 分享：这一页 / 全部导出到相册 / 打码开关。 */
@Composable
private fun ShareMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    hideNumbers: Boolean,
    /** false = 升级前存的旧总结：不支持打码和一键导出，提示刷新。 */
    modern: Boolean,
    onToggleHide: () -> Unit,
    onShareCurrent: () -> Unit,
    onExportAll: () -> Unit,
) = ToolbarPopup(expanded, onDismiss) {
    PopupRow(AppStrings.current.termReportScreenSharePage, onClick = onShareCurrent)
    PopupRow(AppStrings.current.termReportScreenExportAllImages, sub = if (modern) AppStrings.current.termReportScreenSaveOneImagePerPage else AppStrings.current.termReportScreenRefreshOlderReviewUseFeature, onClick = onExportAll)
    PopupRow(AppStrings.current.termReportScreenHideGpaSpending, sub = if (modern) AppStrings.current.termReportScreenMaskDetailsSharedExportedImages else AppStrings.current.termReportScreenRefreshOlderReviewUseFeature, trailing = {
        Text(if (hideNumbers) AppStrings.current.termReportScreenDateLabel else AppStrings.current.termReportScreenOff, color = if (hideNumbers) Color(0xFFFDE68A) else Color.White.copy(alpha = 0.6f), fontSize = 13.sp)
    }, onClick = onToggleHide)
}

/** 缺数据：说清楚哪几块没读到，给去加载的入口（加载完回来会自动补进这份报告）。 */
@Composable
private fun MissingMenu(
    expanded: Boolean,
    missing: List<Pair<String, AppRoute>>,
    busy: Boolean,
    onDismiss: () -> Unit,
    onLoad: (AppRoute) -> Unit,
) = ToolbarPopup(expanded, onDismiss) {
    Text(
        AppStrings.current.termReportScreenCouldNotLoadMaySigned(missing.joinToString("、") { it.first }),
        color = Color.White.copy(alpha = 0.75f), fontSize = 13.sp,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
    )
    missing.forEach { (name, route) -> PopupRow(AppStrings.current.termReportScreenLoad(name), onClick = { if (!busy) onLoad(route) }) }
}

@Composable
private fun ToolbarIconButton(icon: ImageVector, label: String, tint: Color = Color.White, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = label, tint = tint.copy(alpha = if (enabled) 1f else 0.45f), modifier = Modifier.size(20.dp)) }
}

@Composable
private fun RoundButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.size(40.dp).clip(CircleShape).background(Color(0xFF101426).copy(alpha = 0.56f))
            .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = label, tint = Color.White) }
}

@Composable
private fun Badge(text: String, accent: Boolean = false) = Text(
    text,
    color = if (accent) Color(0xFFFDE68A) else Color.White.copy(alpha = 0.85f),
    fontSize = 12.sp,
    fontWeight = FontWeight.Medium,
    modifier = Modifier
        .clip(CircleShape)
        .background(if (accent) Color(0xFFFDE68A).copy(alpha = 0.16f) else Color.White.copy(alpha = 0.12f))
        .padding(horizontal = 10.dp, vertical = 4.dp),
)

@Composable
private fun Big(text: String) = Text(text, color = Color.White, fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold)

@Composable
private fun Body(text: String, color: Color = Color.White.copy(alpha = 0.9f)) =
    Text(text, color = color, fontSize = 15.sp, lineHeight = 22.sp)

@Composable
private fun Small(text: String) = Text(text, color = Color.White.copy(alpha = 0.68f), fontSize = 12.sp)

@Composable
private fun Pill(text: String, filled: Boolean = true, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        text,
        color = when {
            !enabled -> Color.White.copy(alpha = 0.55f)
            filled -> Color(0xFF1B1F4B)
            else -> Color.White
        },
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clip(CircleShape)
            .background(if (enabled && filled) Color.White else Color.White.copy(alpha = if (enabled) 0.15f else 0.08f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 11.dp),
    )
}
