package com.xjtu.toolbox.mobile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.xjtu.toolbox.account.attendanceSite
import com.xjtu.toolbox.attendance.AttendanceApi
import com.xjtu.toolbox.card.CampusCardSnapshot
import com.xjtu.toolbox.card.CampusCardSource
import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.fitness.FitnessSource
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.jwapp.TermScore
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.schedule.JwxtScheduleSource
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.termreport.MusicState
import com.xjtu.toolbox.termreport.ReportArchive
import com.xjtu.toolbox.termreport.ReportExport
import com.xjtu.toolbox.termreport.ReportFiles
import com.xjtu.toolbox.termreport.ReportPageEnv
import com.xjtu.toolbox.termreport.ReportViewerSurface
import com.xjtu.toolbox.termreport.ReportWebContent
import com.xjtu.toolbox.termreport.ReportWebEvents
import com.xjtu.toolbox.termreport.ReportWebPage
import com.xjtu.toolbox.termreport.StudentYears
import com.xjtu.toolbox.termreport.TermMajorRecord
import com.xjtu.toolbox.termreport.TermReportEnv
import com.xjtu.toolbox.termreport.TermReportHost
import com.xjtu.toolbox.termreport.TermReportMeta
import com.xjtu.toolbox.termreport.TermReportScreen
import com.xjtu.toolbox.termreport.playReportMusic
import com.xjtu.toolbox.util.AppJson
import io.github.dzhz.ui.page.LocalPageVisible
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import androidx.compose.runtime.snapshotFlow

/**
 * 学期手账 / 年度手账入口。
 * 将 `ReportPageEnv` + `ReportViewerSurface` + `MusicOutput` 适配到 `origin/dev` 的 `TermReportScreen`，
 * 让鸿蒙端 `ReportViewer.ohos.kt` 的 `DzhzReportSurface` 槽位原样保留。
 */
@Composable
internal fun KtorTermReportPage(context: KtorPageContext) {
    val workspace = context.workspace
    val demo = context.demo
    var logo by remember(workspace) { mutableStateOf<String?>(null) }
    var installDate by remember(workspace) { mutableStateOf<LocalDate?>(null) }
    LaunchedEffect(workspace) {
        installDate = runCatching { workspace.platform.report.loadInstallDate() }.getOrNull()
        logo = runCatching { workspace.platform.report.loadLogoDataUri() }.getOrNull()
    }
    val env: TermReportEnv = if (demo != null) {
        remember(workspace, demo) { KtorDemoTermReportEnv(demo) { installDate } }
    } else {
        if (!workspace.isLoggedIn) return KtorNoDemoPage(DataStrings.current.ktorPageTermReport, context)
        val schedule = workspace.ktorSchedule ?: return KtorNoDemoPage(DataStrings.current.ktorPageTermReport, context)
        val pageEnv = remember(workspace) {
            workspace.platform.report.createEnvironment(
                accountId = workspace.accountId,
                accountType = workspace.accountType,
                schedule = schedule,
                card = workspace.card,
                epoch = workspace.epoch,
                archives = workspace.reportArchives,
                installedAt = { installDate },
            )
        }
        remember(workspace, pageEnv) { KtorTermReportEnvAdapter(workspace, pageEnv) }
    }
    val host = remember(workspace, env) {
        KtorTermReportHost(workspace, env) { logo }
    }
    TermReportScreen(host = host, onBack = context.back, onNavigate = context.open)
}

private class KtorTermReportHost(
    private val workspace: KtorWorkspace,
    override val env: TermReportEnv,
    private val logoProvider: () -> String?,
) : TermReportHost {
    override val debugTools: Boolean get() = workspace.platform.appPreview

    override fun logoDataUri(): String? = logoProvider()

    @Composable
    override fun Music(
        songId: Long,
        playing: Boolean,
        onStateChange: (MusicState) -> Unit,
        onFailed: () -> Unit,
    ) {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val visible = LocalPageVisible.current
        val currentPlaying by rememberUpdatedState(playing)
        var attempt by remember(songId) { mutableIntStateOf(0) }
        LaunchedEffect(songId, lifecycle, visible, attempt) {
            val enabled = lifecycle.currentStateFlow.combine(snapshotFlow { currentPlaying && visible.value }) { stage, shown ->
                shown && stage.isAtLeast(Lifecycle.State.RESUMED)
            }
            playReportMusic(
                songId = songId,
                enabled = enabled,
                request = workspace.platform.report::publicRedirect,
                create = { workspace.platform.report.createMusicOutput(workspace::isCurrent) },
                state = onStateChange,
                failed = {
                    onFailed()
                    attempt++
                },
            )
        }
    }

    @Composable
    override fun Web(content: ReportWebContent, events: ReportWebEvents, modifier: Modifier) {
        // 渲染进程退出会关掉这次 Web。重新打开时连同原生端令牌一起重建。
        val scope = rememberCoroutineScope()
        val surface = remember(workspace, content.html) {
            workspace.platform.report.createViewer(scope, workspace::isCurrent)
        }
        val bridgePage = remember(surface) { KtorReportWebPage(surface, scope) }
        val currentEvents by rememberUpdatedState(events)
        DisposableEffect(surface, bridgePage) {
            surface.setRendererGoneListener { currentEvents.onGone() }
            currentEvents.onPage(bridgePage)
            onDispose {
                surface.setRendererGoneListener(null)
                currentEvents.onPage(null)
            }
        }
        surface.Mount(
            html = remember(content.html) { content.prepared() },
            annual = content.paper,
            modifier = modifier,
            onLoad = { currentEvents.onLoaded(bridgePage) },
        )
    }
}

private class KtorReportWebPage(
    private val surface: ReportViewerSurface,
    private val scope: kotlinx.coroutines.CoroutineScope,
) : ReportWebPage {
    override fun eval(script: String, onResult: ((String?) -> Unit)?) {
        // Keep evaluation isolated to the approved native report surface actions.
        when {
            "__setPrivate" in script && "__slideParts" in script -> {
                if (onResult == null) return
                val modern = surface.modern
                if (modern != null) onResult(modern.toString())
                else scope.launch {
                    val ready = snapshotFlow { surface.modern }.filterNotNull().first()
                    if (surface.isAttached) onResult(ready.toString())
                }
            }
            "__openToc" in script || "openContents" in script || "toc" in script -> {
                surface.openContents()
                onResult?.invoke("true")
            }
            "__setPrivate(" in script || "setPrivacy" in script -> {
                val masked = when {
                    "__setPrivate(true)" in script -> true
                    "__setPrivate(false)" in script -> false
                    else -> "true" in script
                }
                surface.setPrivate(masked) { ok -> onResult?.invoke(ok.toString()) }
            }
            else -> onResult?.invoke(null)
        }
    }

    override suspend fun shareCurrent(title: String) = surface.shareCurrent(title)

    override suspend fun exportAll(album: String, onProgress: (Int, Int) -> Unit): ReportExport {
        val exported = surface.exportAll(album, onProgress)
        return ReportExport(
            saved = exported.savedCount,
            failedPages = exported.failedPages,
            share = { title ->
                scope.launch {
                    try {
                        exported.share(title)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        showFailure(DataStrings.current.ktorSaveFailedRetry)
                    }
                }
            },
        )
    }
}

private class KtorTermReportEnvAdapter(
    private val workspace: KtorWorkspace,
    private val delegate: ReportPageEnv,
) : TermReportEnv {
    override fun cache(account: String?): ScheduleCacheStore = delegate.cache(account)

    override fun reports(account: String?): ReportFiles = KtorArchiveFiles(
        term = delegate.termArchive(account),
        year = delegate.yearArchive(account),
        isYear = false,
    )

    override suspend fun customCourseCount(account: String?, termCode: String): Int =
        delegate.customCourseCount(account, termCode)

    override fun fitness(account: String?): HomeStat? = delegate.fitness(account)
    override fun saveFitness(stat: HomeStat, account: String?) = delegate.saveFitness(stat, account)
    override fun installDate(): LocalDate? = delegate.installDate()
    override fun majorHistory(account: String?): List<TermMajorRecord> = delegate.majorHistory(account)
    override suspend fun cardSnapshot(account: String?): CampusCardSnapshot? = delegate.cardSnapshot(account)

    override suspend fun jwxt(): JwxtScheduleSource? = delegate.scheduleForReport()

    override suspend fun cacheSchedule(
        jwxt: JwxtScheduleSource,
        cache: ScheduleCacheStore,
        termCode: String,
        isCurrent: () -> Boolean,
    ) {
        delegate.fillReportSchedule(cache, termCode, isCurrent)
    }

    override suspend fun attendance(): AttendanceApi? = try {
        AttendanceApi(workspace.accounts.attendanceSite(workspace.epoch, interactive = false))
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        null
    }

    override suspend fun scores(): List<TermScore>? = delegate.gradesForReport()
    override suspend fun campusCard(): CampusCardSource? = delegate.campusCardForReport()
    override suspend fun fitnessSource(): FitnessSource? = delegate.fitnessForReport()
    override fun studentYears(account: String?): StudentYears? = delegate.studentYears(account)
    override fun birthday(account: String?): LocalDate? = delegate.birthday(account)
    override suspend fun refreshStudentYears(account: String?): StudentYears? = delegate.refreshStudentYears(account)
}

private class KtorDemoTermReportEnv(
    private val demo: DemoScheduleHost,
    private val installedAt: () -> LocalDate?,
) : TermReportEnv {
    private val rootFiles = KtorMemoryReportFiles()
    private var fitnessStat: HomeStat? = null

    override fun cache(account: String?): ScheduleCacheStore = demo.cache(account)
    override fun reports(account: String?): ReportFiles = rootFiles
    override suspend fun customCourseCount(account: String?, termCode: String): Int =
        demo.customCourses.getByTerm(account.orEmpty(), termCode).size
    override fun fitness(account: String?): HomeStat? = fitnessStat
    override fun saveFitness(stat: HomeStat, account: String?) { fitnessStat = stat }
    override fun installDate(): LocalDate? = installedAt()
    override fun majorHistory(account: String?): List<TermMajorRecord> = emptyList()
    override suspend fun cardSnapshot(account: String?): CampusCardSnapshot? = null
    override suspend fun jwxt(): JwxtScheduleSource? = null
    override suspend fun cacheSchedule(
        jwxt: JwxtScheduleSource,
        cache: ScheduleCacheStore,
        termCode: String,
        isCurrent: () -> Boolean,
    ) = Unit
    override suspend fun attendance(): AttendanceApi? = null
    override suspend fun scores(): List<TermScore>? = demo.student.scores.getGrade(null)
    override suspend fun campusCard(): CampusCardSource? = demo.student.campusCard
    override suspend fun fitnessSource(): FitnessSource? = null
    override fun studentYears(account: String?): StudentYears =
        StudentYears(demo.student.grade, demo.student.schoolingYears)
    override fun birthday(account: String?): LocalDate? = null
    override suspend fun refreshStudentYears(account: String?): StudentYears =
        StudentYears(demo.student.grade, demo.student.schoolingYears)
}

private class KtorMemoryReportFiles(
    private val files: MutableMap<String, String> = mutableMapOf(),
    private val folders: MutableMap<String, KtorMemoryReportFiles> = mutableMapOf(),
) : ReportFiles {
    override fun read(name: String): String? = files[name]

    override fun write(name: String, text: String) {
        files[name] = text
    }

    override fun delete(name: String) {
        files.remove(name)
        if (name.endsWith(".html")) {
            val stem = name.removeSuffix(".html")
            if (stem.isNotEmpty()) files.remove("$stem.meta.json")
        }
    }

    override fun names(): List<String> = files.keys.toList()

    override fun folder(name: String): ReportFiles = folders.getOrPut(name) { KtorMemoryReportFiles() }
}

private class KtorArchiveFiles(
    private val term: ReportArchive,
    private val year: ReportArchive,
    private val isYear: Boolean,
) : ReportFiles {
    private val target get() = if (isYear) year else term

    override fun read(name: String): String? = when {
        name.endsWith(".html") -> {
            val stem = name.removeSuffix(".html")
            if (isYear) stem.toIntOrNull()?.let(year::loadYear) else term.loadTerm(stem)
        }
        name.endsWith(".meta.json") && !isYear -> {
            val stem = name.removeSuffix(".meta.json")
            if (stem.isNotEmpty()) term.readDocument(name) else null
        }
        else -> target.readDocument(name)
    }

    override fun write(name: String, text: String) {
        when {
            name.endsWith(".html") -> {
                val stem = name.removeSuffix(".html")
                if (isYear) stem.toIntOrNull()?.let { year.saveYear(it, text) }
                else term.saveTerm(stem, text, null)
            }
            name.endsWith(".meta.json") && !isYear -> {
                val stem = name.removeSuffix(".meta.json")
                if (stem.isNotEmpty() && runCatching { AppJson.decodeFromString<TermReportMeta>(text) }.isSuccess) {
                    term.writeDocument(name, text)
                }
            }
        }
    }

    override fun delete(name: String) {
        if (name.isBlank()) return
        target.removeDocument(name)
        if (!isYear && name.endsWith(".html")) {
            val stem = name.removeSuffix(".html")
            if (stem.isNotEmpty()) target.removeDocument("$stem.meta.json")
        }
    }

    override fun names(): List<String> =
        if (isYear) year.years().map { "$it.html" }
        else term.termCodes().map { "$it.html" }

    override fun folder(name: String): ReportFiles =
        if (name == "year") KtorArchiveFiles(term, year, isYear = true) else this
}
