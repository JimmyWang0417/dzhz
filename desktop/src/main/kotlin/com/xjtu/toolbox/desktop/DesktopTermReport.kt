package com.xjtu.toolbox.desktop

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.ThemedLoader
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.auth.siteKey
import com.xjtu.toolbox.card.CampusCardSnapshot
import com.xjtu.toolbox.desktop.jiaocai1.desktopCacheRoot
import com.xjtu.toolbox.desktop.l10n.DesktopStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings
import com.xjtu.toolbox.desktop.web.AppWindow
import com.xjtu.toolbox.desktop.web.TermReportPage
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.platform.dataRootDir
import com.xjtu.toolbox.platform.secureKeyValueStore
import com.xjtu.toolbox.schedule.KeyValueCustomCourseStore
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.readAs
import com.xjtu.toolbox.schedule.writeAs
import com.xjtu.toolbox.termreport.FillState
import com.xjtu.toolbox.termreport.FillStep
import com.xjtu.toolbox.termreport.KnownTerm
import com.xjtu.toolbox.termreport.MISSING_LABEL_KEYS
import com.xjtu.toolbox.termreport.TermDataFill
import com.xjtu.toolbox.termreport.TermMajorRecord
import com.xjtu.toolbox.termreport.SiteTermReportEnv
import com.xjtu.toolbox.termreport.TermReportMeta
import com.xjtu.toolbox.termreport.TermReportStore
import com.xjtu.toolbox.termreport.TermStatus
import com.xjtu.toolbox.termreport.loadTermReport
import com.xjtu.toolbox.termreport.termLabel
import com.xjtu.toolbox.termreport.termStatus
import com.xjtu.toolbox.termreport.toHtml
import io.github.dzhz.ui.controls.PillButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import java.io.File

/** 学期总结在桌面上的落点：键值缓存、数据目录与本机登录会话；手机上读 DataCache / Room 的那几处在这里是桌面自己的存储。 */
internal class DesktopTermReportEnv(private val auth: DesktopAuth) : SiteTermReportEnv() {

    override fun cache(account: String?): ScheduleCacheStore = desktopAccountCache(account)

    override fun reportsDir(account: String?): File = File(dataRootDir(), "term_reports${AccountContext.suffixFor(account)}")

    override suspend fun customCourseCount(account: String?, termCode: String): Int =
        KeyValueCustomCourseStore(secureKeyValueStore(DesktopScheduleHost.CUSTOM_COURSE_STORE))
            .getByTerm(account.orEmpty(), termCode).size

    // 桌面没有首页那份推送摘要：补到的体测成绩存在这一份缓存里
    override fun fitness(account: String?): HomeStat? = cache(account).readAs<HomeStat>(FITNESS_KEY, Long.MAX_VALUE)

    override fun saveFitness(stat: HomeStat, account: String?) = cache(account).writeAs(FITNESS_KEY, stat)

    override fun installDate(): LocalDate? = null

    override fun majorHistory(account: String?): List<TermMajorRecord> = emptyList()

    override suspend fun cardSnapshot(account: String?): CampusCardSnapshot? = null

    override suspend fun site(type: LoginType): SiteSession? =
        runCatching { auth.sessionManager.ensureSite(type.siteKey(), silent = true) }
            .onFailure { if (it is CancellationException) throw it }.getOrNull()

    override suspend fun manager(): SessionManager? = auth.sessionManager

    private companion object {
        const val FITNESS_KEY = "term_report_fitness"
    }
}

/** 已生成并在独立窗口里打开着的一份总结。 */
private class Opened(val term: KnownTerm?, val code: String, val html: String, val page: TermReportPage, val window: AppWindow)

/**
 * 学期总结：补齐本机不全的数据、生成 HTML，放进本机回环页，在独立的浏览器窗口里看；
 * 主窗口只给入口、进度与「保存 HTML」。背景音乐只有手机上有（那首歌要联网取，桌面页面不放）。
 */
@Composable
internal fun DesktopTermReportScreen(auth: DesktopAuth, onBack: () -> Unit) {
    com.xjtu.toolbox.ui.components.ReportPrivacyNotice(onDecline = onBack)
    val strings = DesktopStrings.current
    val common = CommonStrings.current
    val env = remember(auth) { DesktopTermReportEnv(auth) }
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<TermStatus?>(null) }
    var saved by remember { mutableStateOf(TermReportStore.codes(env)) }
    var busy by remember { mutableStateOf(false) }
    var steps by remember { mutableStateOf<List<FillStep>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var missing by remember { mutableStateOf<List<String>>(emptyList()) }
    var opened by remember { mutableStateOf<Opened?>(null) }
    val profile = remember { File(desktopCacheRoot(), "app-window") }

    LaunchedEffect(Unit) { status = termStatus() }
    DisposableEffect(Unit) {
        onDispose {
            opened?.window?.close()
            opened?.page?.close()
        }
    }

    fun open(term: KnownTerm?, code: String, html: String) {
        opened?.window?.close()
        opened?.page?.close()
        val page = TermReportPage(html)
        opened = Opened(term, code, html, page, AppWindow.open(page.url(), profile, width = 480, height = 860))
    }

    fun generate(term: KnownTerm) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                val filler = TermDataFill(env, term)
                val plan = filler.plan()
                var progress = plan
                steps = progress
                for (i in plan.indices) {
                    progress = progress.toMutableList().also { it[i] = it[i].copy(state = FillState.RUNNING) }
                    steps = progress
                    val done = filler.runStep(plan[i])
                    progress = progress.toMutableList().also { it[i] = done }
                    steps = progress
                }
                steps = emptyList()
                val report = loadTermReport(env, term)
                val html = report.toHtml(topInsetPx = 64, bottomInsetPx = 44)
                val keptOld = withContext(Dispatchers.IO) {
                    // 有数据没取到、又比存着的那份缺得多：只给看，不覆盖原来的存档
                    val lacking = report.missing.map { it.first }
                    val keep = TermReportMeta.keepsOld(TermReportStore.load(env, term.code) != null, TermReportStore.meta(env, term.code), lacking, progress)
                    if (!keep) {
                        TermReportStore.save(env, term.code, html, TermReportMeta(title = termLabel(term.code), updatedAt = System.currentTimeMillis(), missing = lacking))
                    }
                    keep
                }
                if (keptOld) com.xjtu.toolbox.platform.showBriefMessage(strings.termReportKeptOld)
                missing = report.missing.map { it.first }.filter { MISSING_LABEL_KEYS[it] != null }
                saved = TermReportStore.codes(env)
                open(term, term.code, html)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = FriendlyError.of(e, strings.actionGenerateTermReport)
            } finally {
                steps = emptyList()
                busy = false
            }
        }
    }

    fun openArchived(code: String) {
        val html = TermReportStore.load(env, code) ?: return
        open(null, code, html)
    }

    Column(
        Modifier.fillMaxSize().background(Color(0xFF16122E)).verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PillButton(text = common.back, onClick = onBack)
        Text(strings.termReportTitle, color = Color.White.copy(alpha = 0.7f))
        val s = status
        val ended = s?.ended
        when {
            s == null -> Box(Modifier.fillMaxWidth().padding(vertical = 96.dp), Alignment.Center) { ThemedLoader() }
            ended == null -> {
                Text(strings.termReportNotReadyTitle, color = Color.White, style = DzhzTheme.type.large)
                Text(
                    s.current?.let { (t, week) -> strings.termReportNotReadyCurrent(t.name, week, t.weeks) }
                        ?: strings.termReportNoEndedTerm,
                    color = Color.White.copy(alpha = 0.9f),
                )
            }
            else -> {
                Text(if (ended.code in saved) strings.termReportEndedSavedTitle(ended.name) else strings.termReportEndedTitle(ended.name), color = Color.White, style = DzhzTheme.type.large)
                Text(
                    strings.termReportIntro,
                    color = Color.White.copy(alpha = 0.9f),
                )
                PillButton(if (busy) strings.termReportOrganizing else if (ended.code in saved) strings.termReportRegenerate else strings.termReportStart, onClick = { generate(ended) }, enabled = !busy, primary = true)
            }
        }
        steps.forEach { step ->
            Text(
                "${step.label}：" + when (step.state) {
                    FillState.WAITING -> strings.termReportStepWaiting
                    FillState.RUNNING -> strings.termReportStepRunning
                    FillState.DONE -> strings.termReportStepDone(step.note)
                    FillState.SKIPPED -> strings.termReportStepSkipped(step.note)
                    FillState.UNAVAILABLE -> strings.termReportStepUnavailable(step.note)
                    FillState.EMPTY -> strings.termReportStepEmpty(step.note)
                    FillState.FAILED -> strings.termReportStepFailed(step.note)
                },
                color = Color.White.copy(alpha = 0.85f),
            )
        }
        error?.let { Text(it, color = Color(0xFFFFB4A9)) }

        opened?.let { o ->
            Column(
                Modifier.fillMaxWidth().background(Color.White.copy(alpha = 0.08f)).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.Start,
            ) {
                Text(
                    if (o.window.dedicated) strings.termReportOpenedWindow(termLabel(o.code))
                    else strings.termReportOpenedBrowser(termLabel(o.code)),
                    color = Color.White,
                )
                if (missing.isNotEmpty()) Text(strings.termReportMissingHint(missing.joinToString(strings.termReportListSeparator)), color = Color.White.copy(alpha = 0.7f))
                PillButton(strings.mergeGameReopen, onClick = { open(o.term, o.code, o.html) }, primary = true)
                PillButton(text = strings.termReportSaveHtml, onClick = {
                    val saving = DesktopFileDialogs.saveBytes(strings.termReportSaveDialogTitle, "term-report-${o.code}.html", o.html.toByteArray(Charsets.UTF_8))
                    com.xjtu.toolbox.platform.showFailure(
                        when {
                            saving.isFailure -> strings.termReportSaveWriteFailed
                            else -> saving.getOrNull()?.let { strings.savedToPath(it.path) } ?: strings.termReportSaveCancelled
                        },
                    )
                })
            }
        }
        val older = saved.filter { it != ended?.code }
        if (older.isNotEmpty()) {
            Text(strings.termReportPastHeading, color = Color.White.copy(alpha = 0.7f))
            older.forEach { code -> PillButton(text = termLabel(code), onClick = { openArchived(code) }, modifier = Modifier.fillMaxWidth()) }
        }
    }
}
