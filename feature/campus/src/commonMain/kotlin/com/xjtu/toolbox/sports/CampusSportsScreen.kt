package com.xjtu.toolbox.sports

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.fitness.CampusSportsSource
import com.xjtu.toolbox.fitness.FitnessScore
import com.xjtu.toolbox.fitness.FitnessScreen
import com.xjtu.toolbox.fitness.FitnessSource
import com.xjtu.toolbox.fitness.FitnessStandardSex
import com.xjtu.toolbox.fitness.FitnessStandardYear
import com.xjtu.toolbox.fitness.FitnessYear
import com.xjtu.toolbox.fitness.SportsCourseAction
import com.xjtu.toolbox.fitness.SportsCourseDetail
import com.xjtu.toolbox.fitness.SportsCourseList
import com.xjtu.toolbox.fitness.SportsCourses
import com.xjtu.toolbox.fitness.SportsField
import com.xjtu.toolbox.fitness.SportsFitnessDocument
import com.xjtu.toolbox.fitness.SportsFitnessRecord
import com.xjtu.toolbox.fitness.SportsInformation
import com.xjtu.toolbox.fitness.SportsRunKind
import com.xjtu.toolbox.fitness.SportsRunRecord
import com.xjtu.toolbox.fitness.SportsRunRecords
import com.xjtu.toolbox.fitness.SportsTerm
import com.xjtu.toolbox.fitness.SportsWriteUncertainException
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.util.TermYears
import io.github.dzhz.ui.controls.AppChipTabRow
import io.github.dzhz.ui.controls.AppCheckbox
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.IconTile
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.DropRefresh
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.glass.GlassIconMenu
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.ReportScrollPosition
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import io.github.dzhz.ui.glass.rememberReportedLazyListState
import io.github.dzhz.ui.lists.FieldRow
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.lists.PageList
import io.github.dzhz.ui.motion.HeroMesh
import io.github.dzhz.ui.motion.SkeletonList
import io.github.dzhz.ui.motion.drillSeeThrough
import io.github.dzhz.ui.motion.drillTransform
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.page.DockedPageTabs
import io.github.dzhz.ui.platform.BackHandler
import io.github.dzhz.ui.surface.AppCardColor
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.theme.DzhzTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate

/** 跨平台校园体育聚合页宿主契约，供 Android / HarmonyOS 等各端壳接入。 */
interface CampusSportsHost {
    val sports: CampusSportsSource
    val fitness: FitnessSource
    val accountKey: String
    val onBack: () -> Unit

    fun onScoreLoaded(year: FitnessYear, score: FitnessScore) = Unit
    fun onOpenWeb(url: String) = Unit
    val onOpenPortalWeb: (() -> Unit)? get() = null

    suspend fun loadTermStart(term: SportsTerm): LocalDate? = null
    suspend fun loadEnrollYear(): Int? = null
    fun isCurrent(): Boolean = true

    val liveRunNote: String? get() = null
    val onStartLiveRun: (() -> Unit)? get() = null
    val liveRunActive: Boolean get() = false
    val liveRunContent: (@Composable (onClose: (ran: Boolean) -> Unit) -> Unit)? get() = null

    /** 可选的乐跑总览扩展区块（例如鸿蒙端实验性后台定位桥开关）。 */
    val runOverviewExtras: (@Composable () -> Unit)? get() = null

    /** 可选的会话失效回调；为空时回退到 [LocalAuthExpiry]。 */
    val onAuthExpired: ((hasContent: () -> Boolean) -> Unit)? get() = null
}

/** 校园体育多级目录路由。 */
sealed interface CampusSportsDest {
    data object Home : CampusSportsDest
    data object Fitness : CampusSportsDest
    data object Standards : CampusSportsDest
    data class Notices(val page: Int = 1) : CampusSportsDest
    data class Notice(val id: String) : CampusSportsDest
    data object Graduation : CampusSportsDest
    data object QrCode : CampusSportsDest
    data class FitnessItem(val year: String, val item: Int) : CampusSportsDest
    data class Courses(val term: String = "", val list: SportsCourseList = SportsCourseList.MINE) : CampusSportsDest
    data class Course(val id: String, val term: String) : CampusSportsDest
    data class CourseScore(val id: String, val term: String) : CampusSportsDest
    data class Run(val term: String = "", val records: Boolean = false) : CampusSportsDest
    data class RunRecord(val record: SportsRunRecord) : CampusSportsDest
    data object RunRules : CampusSportsDest
}

private fun CampusSportsDest.saveKey(): String = when (this) {
    is CampusSportsDest.RunRecord -> "record_${record.id}_${record.year}"
    else -> toString()
}

private fun CampusSportsDest.panelKey(): String = when (this) {
    is CampusSportsDest.Run -> "run"
    is CampusSportsDest.Courses -> "courses"
    is CampusSportsDest.Notices -> "notices"
    else -> saveKey()
}

@Composable
private fun CampusSportsDest.title(): String {
    val s = CampusStrings.current
    return when (this) {
        CampusSportsDest.Home -> s.campusSportsTitleHome
        CampusSportsDest.Fitness -> s.campusSportsTitleFitness
        CampusSportsDest.Standards -> s.campusSportsTitleStandards
        is CampusSportsDest.Notices -> s.campusSportsTitleNotices
        is CampusSportsDest.Notice -> s.campusSportsTitleNoticeDetail
        CampusSportsDest.Graduation -> s.campusSportsTitleGraduation
        CampusSportsDest.QrCode -> s.campusSportsTitleQrcode
        is CampusSportsDest.FitnessItem -> s.campusSportsTitleFitnessItem
        is CampusSportsDest.Courses -> s.campusSportsTitleCourses
        is CampusSportsDest.Course -> s.campusSportsTitleCourseDetail
        is CampusSportsDest.CourseScore -> s.campusSportsTitleCourseScore
        is CampusSportsDest.Run -> if (records) s.campusSportsTabRunRecords else s.campusSportsTabRunScore
        is CampusSportsDest.RunRecord -> s.campusSportsTabRunRecords
        CampusSportsDest.RunRules -> s.campusSportsTitleRunRules
    }
}

internal sealed interface CampusSportsPageData {
    data class Notices(val value: List<SportsFitnessRecord>) : CampusSportsPageData
    data class Document(val value: SportsFitnessDocument) : CampusSportsPageData
    data class QrCode(val value: String) : CampusSportsPageData
    data class Courses(val value: SportsCourses) : CampusSportsPageData
    data class Course(val value: SportsCourseDetail) : CampusSportsPageData
    data class Information(val value: SportsInformation) : CampusSportsPageData
    data class Run(
        val terms: List<SportsTerm>,
        val term: String,
        val score: SportsInformation?,
        val records: SportsRunRecords?,
        val recordsError: String? = null,
        val start: LocalDate? = null,
        val calendarError: String? = null,
        val scoreError: String? = null,
    ) : CampusSportsPageData
}

internal data class CampusSportsPageState(
    val data: CampusSportsPageData? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val loadingMore: Boolean = false,
)

internal data class CampusSportsConfirmation(
    val detail: SportsCourseDetail,
    val action: SportsCourseAction,
)

private data class CampusSportsNavFrame(
    val destination: CampusSportsDest,
    val depth: Int,
    val visit: Int,
    val savedStates: SaveableStateHolder,
    val liveRun: Boolean = false,
) {
    val key: Pair<Int, String> get() = visit to if (liveRun) "live_run" else destination.panelKey()
}

internal class CampusSportsController(
    private val currentHost: () -> CampusSportsHost,
    private val writeStore: CampusSportsWriteStore,
    private val scope: CoroutineScope,
) {
    private val host: CampusSportsHost get() = currentHost()
    private val pages = mutableStateMapOf<CampusSportsDest, CampusSportsPageState>()
    private var dataEpoch = 0
    private var pendingWrite by mutableStateOf(writeStore.read())
    private var reviewedDestination by mutableStateOf<CampusSportsDest?>(null)

    val unknownWrite: Boolean get() = pendingWrite?.kind == "unknown"
    val canConfirmWriteReview: Boolean
        get() = writeUncertain && !unknownWrite &&
            reviewedDestination == destination &&
            pendingWrite?.let { !writeStore.isExecuting(it) } == true
    val canRecoverUnknownWrite: Boolean
        get() = writeUncertain && unknownWrite &&
            pendingWrite?.let { it.attempt.startsWith("corrupt:") && !writeStore.isExecuting(it) } == true
    val writeReleaseCandidate: PendingCampusSportsWrite?
        get() = pendingWrite.takeIf { canConfirmWriteReview || canRecoverUnknownWrite }

    private var history = listOf<CampusSportsDest>(CampusSportsDest.Home)
    val navigationDepth: Int get() = history.size
    var destination by mutableStateOf<CampusSportsDest>(CampusSportsDest.Home)
        private set
    var moduleVisit by mutableIntStateOf(0)
        private set

    var confirmation by mutableStateOf<CampusSportsConfirmation?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var confirmError by mutableStateOf<String?>(null)
        private set
    var authExpired by mutableStateOf(false)
        private set
    var writeUncertain by mutableStateOf(pendingWrite != null)
        private set

    val state: CampusSportsPageState get() = stateFor(destination)

    fun stateFor(target: CampusSportsDest): CampusSportsPageState = pages[cacheKey(target)] ?: CampusSportsPageState()

    private fun cacheKey(target: CampusSportsDest): CampusSportsDest {
        val normalized = if (target is CampusSportsDest.Run) target.copy(records = false) else target
        if (normalized in pages) return normalized
        return pages.entries.firstOrNull { (key, st) ->
            when {
                normalized is CampusSportsDest.Run && key is CampusSportsDest.Run ->
                    normalized.term.isNotBlank() && (st.data as? CampusSportsPageData.Run)?.term == normalized.term
                normalized is CampusSportsDest.Courses && key is CampusSportsDest.Courses ->
                    normalized.term.isNotBlank() && key.list == normalized.list &&
                        (st.data as? CampusSportsPageData.Courses)?.value?.termId == normalized.term
                else -> false
            }
        }?.key ?: normalized
    }

    fun courseOptions(): SportsCourses? =
        pages.values.mapNotNull { (it.data as? CampusSportsPageData.Courses)?.value }.firstOrNull()

    fun runOptions(): CampusSportsPageData.Run? =
        pages.values.mapNotNull { it.data as? CampusSportsPageData.Run }.firstOrNull()

    fun consumeAuthExpiry() {
        authExpired = false
    }

    fun enter(target: CampusSportsDest) {
        if (busy) return
        moduleVisit++
        confirmation = null
        open(
            when (target) {
                is CampusSportsDest.Run -> CampusSportsDest.Run()
                is CampusSportsDest.Courses -> CampusSportsDest.Courses()
                else -> target
            },
        )
    }

    fun open(target: CampusSportsDest, replace: Boolean = false) {
        if (busy) return
        history = if (replace) history.dropLast(1) + target else history + target
        destination = target
        load()
    }

    fun back(onExit: () -> Unit) {
        if (busy) return
        confirmation = null
        if (history.size == 1) onExit() else {
            history = history.dropLast(1)
            destination = history.last()
            load()
        }
    }

    fun load(refresh: Boolean = false) {
        if (busy) return
        val currentPending = writeStore.read()
        if (pendingWrite != currentPending) reviewedDestination = null
        pendingWrite = currentPending
        writeUncertain = currentPending != null
        val target = destination
        if (target == CampusSportsDest.Home || target == CampusSportsDest.Fitness || target == CampusSportsDest.Standards) return
        val key = cacheKey(target)
        val old = pages[key] ?: CampusSportsPageState()
        if (old.loading || (!refresh && old.data != null)) return
        val epoch = dataEpoch
        val pending = pendingWrite
        val reviewable = pending != null && !writeStore.isExecuting(pending)
        if (refresh) reviewedDestination = null
        pages[key] = old.copy(loading = true, error = null)
        scope.launch {
            val s = CampusStrings.current
            try {
                val data = fetch(target, old.data, s)
                if (epoch != dataEpoch || !host.isCurrent()) return@launch
                val complete = data !is CampusSportsPageData.Run ||
                    (data.scoreError == null && data.recordsError == null && data.calendarError == null)
                val latestPending = writeStore.read()
                pendingWrite = latestPending
                writeUncertain = latestPending != null
                if (latestPending != pending) reviewedDestination = null
                else if (refresh && reviewable && destination == target && complete && pending.canReview(target, data)) {
                    reviewedDestination = target
                }
                pages[key] = CampusSportsPageState(data)
                if (refresh && destination == target && complete) {
                    dataEpoch++
                    val kept = pages[key]
                    pages.clear()
                    if (kept != null) pages[key] = kept
                    showBriefMessage(s.campusSportsRefreshed)
                }
            } catch (cancel: CancellationException) {
                if (epoch == dataEpoch) pages[key] = old
                throw cancel
            } catch (e: Exception) {
                if (epoch == dataEpoch) {
                    handleFailure(e)
                    pages[key] = old.copy(error = FriendlyError.of(e, s.campusSportsLoadAction))
                }
            }
        }
    }

    private suspend fun fetch(
        target: CampusSportsDest,
        previous: CampusSportsPageData?,
        s: com.xjtu.toolbox.campus.l10n.CampusStringsTable,
    ): CampusSportsPageData = when (target) {
        is CampusSportsDest.Courses -> CampusSportsPageData.Courses(host.sports.courses(target.term, target.list))
        is CampusSportsDest.Course -> CampusSportsPageData.Course(host.sports.course(target.id, target.term))
        is CampusSportsDest.CourseScore -> CampusSportsPageData.Information(host.sports.courseScore(target.id, target.term))
        is CampusSportsDest.Run -> fetchRun(target, previous, s)
        is CampusSportsDest.RunRecord -> CampusSportsPageData.Information(host.sports.runDetail(target.record))
        CampusSportsDest.RunRules -> CampusSportsPageData.Information(host.sports.runRules())
        is CampusSportsDest.Notices -> CampusSportsPageData.Notices(host.sports.fitnessNotices(target.page))
        is CampusSportsDest.Notice -> CampusSportsPageData.Document(host.sports.fitnessNotice(target.id))
        CampusSportsDest.Graduation -> CampusSportsPageData.Information(host.sports.graduationScore())
        CampusSportsDest.QrCode -> CampusSportsPageData.QrCode(host.sports.fitnessQrCode())
        is CampusSportsDest.FitnessItem -> CampusSportsPageData.Information(host.sports.fitnessItem(target.year, target.item))
        CampusSportsDest.Home, CampusSportsDest.Fitness, CampusSportsDest.Standards -> error("No remote page")
    }

    private suspend fun fetchRun(
        target: CampusSportsDest.Run,
        previous: CampusSportsPageData?,
        s: com.xjtu.toolbox.campus.l10n.CampusStringsTable,
    ): CampusSportsPageData.Run {
        val enrollYear = try {
            host.loadEnrollYear()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            if (e is SessionExpiredFailure) throw e
            null
        }
        val terms = TermYears.sinceEnroll(host.sports.runTerms(target.records), enrollYear) { it.name.ifBlank { it.id } }
        val term = target.term.ifBlank { (terms.firstOrNull { it.current } ?: terms.firstOrNull())?.id.orEmpty() }
        if (term.isBlank()) return CampusSportsPageData.Run(terms, "", null, null)

        var scoreError: String? = null
        val score = try {
            host.sports.runScore(term)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            if (e is SessionExpiredFailure) throw e
            scoreError = FriendlyError.of(e, s.campusSportsReadRunScore)
            null
        }

        var recordsError: String? = null
        val records = try {
            host.sports.runRecords(term, 1)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            if (e is SessionExpiredFailure) throw e
            recordsError = FriendlyError.of(e, s.campusSportsReadRunRecords)
            null
        }

        if (records != null && records.items.isEmpty() && (score?.runCounts?.points ?: 0.0) > 0) {
            recordsError = s.campusSportsRecordsMissingDetail
        }

        var calendarError: String? = null
        val start = try {
            terms.firstOrNull { it.id == term }?.let { host.loadTermStart(it) }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            calendarError = FriendlyError.of(e, s.campusSportsReadTermStart)
            null
        }

        val previousRun = (previous as? CampusSportsPageData.Run)?.takeIf {
            it.term == term && (it.score != null || it.records != null)
        }
        return if ((scoreError != null || recordsError != null) && previousRun != null &&
            (records == null || previousRun.records != null)
        ) {
            previousRun.copy(
                scoreError = scoreError?.let { s.campusSportsShowingCached(it) }
                    ?: previousRun.scoreError.takeIf { previousRun.score == null },
                recordsError = recordsError?.let { s.campusSportsShowingCached(it) }
                    ?: previousRun.recordsError.takeIf { previousRun.records == null },
                start = if (calendarError == null) start else previousRun.start,
                calendarError = calendarError,
            )
        } else {
            CampusSportsPageData.Run(terms, term, score, records, recordsError, start, calendarError, scoreError)
        }
    }

    fun moreRecords() {
        val target = destination as? CampusSportsDest.Run ?: return
        val key = cacheKey(target)
        val old = pages[key] ?: return
        val page = old.data as? CampusSportsPageData.Run ?: return
        val records = page.records ?: return
        if (old.loading || busy || !records.hasMore) return
        val epoch = dataEpoch
        pages[key] = old.copy(loading = true, loadingMore = true, error = null)
        scope.launch {
            val s = CampusStrings.current
            try {
                val more = host.sports.runRecords(page.term, records.page + 1)
                if (epoch != dataEpoch || !host.isCurrent()) return@launch
                val added = more.items.any { row -> records.items.none { it.id == row.id && it.year == row.year } }
                val merged = records.copy(
                    items = (records.items + more.items).distinctBy { it.id to it.year },
                    page = more.page,
                    hasMore = more.hasMore && added,
                )
                pages[key] = CampusSportsPageState(
                    page.copy(
                        records = merged,
                        recordsError = if (more.hasMore && !added) s.campusSportsDupPageError else page.recordsError,
                    ),
                )
            } catch (cancel: CancellationException) {
                if (epoch == dataEpoch) pages[key] = old
                throw cancel
            } catch (e: Exception) {
                if (epoch == dataEpoch) {
                    handleFailure(e)
                    pages[key] = old.copy(error = FriendlyError.of(e, s.campusSportsLoadMoreRecordsAction))
                }
            }
        }
    }

    fun enterFitnessService(moduleName: String, target: CampusSportsDest) {
        if (busy) return
        if (target == CampusSportsDest.Standards) {
            enter(target)
            return
        }
        busy = true
        scope.launch {
            val s = CampusStrings.current
            try {
                val module = host.sports.fitnessModules().firstOrNull {
                    it.name == moduleName || (moduleName == "体测二维码" && it.id == "1415") // l10n-ignore
                }
                if (module?.message?.isNotBlank() == true) {
                    showBriefMessage(module.message)
                } else {
                    busy = false
                    enter(target)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                handleFailure(e)
                showFailure(FriendlyError.of(e, s.campusSportsReadModuleStatus))
            } finally {
                busy = false
            }
        }
    }

    fun confirmCourse(detail: SportsCourseDetail, action: SportsCourseAction) {
        if (!busy && !writeUncertain) confirmation = CampusSportsConfirmation(detail, action)
    }

    fun dismissConfirmation() {
        if (!busy) {
            confirmation = null
            confirmError = null
        }
    }

    fun confirmReviewedWrite(expected: PendingCampusSportsWrite? = pendingWrite, recoverUnknown: Boolean = false) {
        if (busy || !(canConfirmWriteReview || (recoverUnknown && canRecoverUnknownWrite))) return
        val s = CampusStrings.current
        try {
            val cleared = expected != null && writeStore.clear(expected)
            pendingWrite = writeStore.read()
            writeUncertain = pendingWrite != null
            reviewedDestination = null
            showBriefMessage(if (cleared) s.campusSportsReleasedMsg else s.campusSportsReleaseConflictMsg)
        } catch (e: Exception) {
            showFailure(FriendlyError.of(e, s.campusSportsReleaseLimit))
        }
    }

    fun submit(passCode: String = "") {
        val selected = confirmation ?: return
        if (busy || writeUncertain) return
        busy = true
        confirmError = null
        val s = CampusStrings.current
        scope.launch {
            var started = false
            var acknowledged = false
            var write: PendingCampusSportsWrite? = null
            try {
                if (!host.isCurrent()) return@launch
                val pendingValue = pendingFor(selected)
                ensureActive()
                if (!host.isCurrent()) return@launch
                write = pendingValue
                val existing = writeStore.begin(pendingValue)
                if (existing != null) {
                    pendingWrite = existing
                    writeUncertain = true
                    confirmation = null
                    showBriefMessage(s.campusSportsPendingWriteOtherPage)
                    return@launch
                }
                pendingWrite = pendingValue
                started = true
                reviewedDestination = null
                dataEpoch++
                pages.keys.toList().forEach { key ->
                    pages[key] = pages.getValue(key).copy(loading = false, loadingMore = false)
                }
                host.sports.courseAction(selected.detail, selected.action, passCode)
                acknowledged = true
                val cleared = writeStore.finish(pendingValue, clear = true)
                pendingWrite = writeStore.read()
                writeUncertain = pendingWrite != null
                confirmation = null
                dataEpoch++
                pages.clear()
                showBriefMessage(if (cleared) s.campusSportsActionSuccess else s.campusSportsReleaseConflictMsg)
            } catch (cancel: CancellationException) {
                writeUncertain = pendingWrite != null
                throw cancel
            } catch (e: Exception) {
                handleFailure(e)
                if (started && (acknowledged || e is SportsWriteUncertainException || !host.isCurrent())) {
                    writeUncertain = true
                    confirmation = null
                } else if (started) {
                    try {
                        val cleared = write?.let { writeStore.finish(it, clear = true) } == true
                        pendingWrite = writeStore.read()
                        writeUncertain = pendingWrite != null
                        if (!cleared || writeUncertain) confirmation = null
                    } catch (_: Exception) {
                        writeUncertain = true
                        confirmation = null
                    }
                }
                val message = FriendlyError.of(e, s.campusSportsCourseBusinessAction)
                if (confirmation != null) confirmError = message else showBriefMessage(message)
            } finally {
                if (started) write?.let { writeStore.finish(it) }
                busy = false
            }
            if (!writeUncertain) load()
        }
    }

    private suspend fun pendingFor(selected: CampusSportsConfirmation): PendingCampusSportsWrite = PendingCampusSportsWrite(
        kind = if (selected.action == SportsCourseAction.FAVORITE) "favorite" else "course",
        id = selected.detail.course.id,
        term = selected.detail.termId,
        before = if (selected.action == SportsCourseAction.FAVORITE) {
            selected.detail.favorite.toString()
        } else {
            host.sports.courses(selected.detail.termId, SportsCourseList.MINE)
                .items.any { it.id == selected.detail.course.id }.toString()
        },
        attempt = randomCampusSportsAttemptId(),
    )

    private fun handleFailure(error: Exception) {
        if (error is SessionExpiredFailure) authExpired = true
    }
}

/** 共享校园体育聚合页。账号或数据源改变时，旧页面的请求与控制器一起退出。 */
@Composable
fun SharedCampusSportsScreen(host: CampusSportsHost) {
    key(host.accountKey, host.sports) { CampusSportsContent(host) }
}

@Composable
private fun CampusSportsContent(host: CampusSportsHost) {
    val authExpiry = LocalAuthExpiry.current
    val scope = rememberCoroutineScope()
    val latestHost by rememberUpdatedState(host)
    val controller = remember {
        CampusSportsController({ latestHost }, CampusSportsWriteStore.forAccount(host.accountKey), scope)
    }

    LaunchedEffect(controller.authExpired) {
        if (controller.authExpired) {
            controller.consumeAuthExpiry()
            val hasContent = { controller.state.data != null }
            val handler = host.onAuthExpired
            if (handler != null) handler(hasContent)
            else authExpiry.onAuthExpired(AppRoute.Fitness, hasContent = hasContent, host.onBack)
        }
    }

    val directoryStates = rememberSaveableStateHolder()
    val moduleStates = key(controller.moduleVisit) { rememberSaveableStateHolder() }

    val liveRun = host.liveRunActive && host.liveRunContent != null
    BackHandler(enabled = !liveRun) {
        controller.back(host.onBack)
    }

    val target = controller.destination
    val isDirectory = target == CampusSportsDest.Home
    val frame = CampusSportsNavFrame(
        destination = target,
        depth = controller.navigationDepth + if (liveRun) 1 else 0,
        visit = if (isDirectory && !liveRun) 0 else controller.moduleVisit,
        savedStates = if (isDirectory && !liveRun) directoryStates else moduleStates,
        liveRun = liveRun,
    )
    val seeThrough = drillSeeThrough()

    AnimatedContent(
        targetState = frame,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            if (initialState.liveRun || targetState.liveRun) {
                // Avoid alpha transitions over native WebGL WebView surfaces.
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                drillTransform(initialState.depth, targetState.depth, seeThrough)
            }
        },
        contentKey = { it.key },
        label = "campusSportsPage",
    ) { shown ->
        shown.savedStates.SaveableStateProvider(if (shown.liveRun) "live_run" else shown.destination.panelKey()) {
            when {
                shown.liveRun -> {
                    host.liveRunContent?.invoke { ran ->
                        if (ran && host.isCurrent()) {
                            controller.load(refresh = true)
                        }
                    }
                }
                shown.destination == CampusSportsDest.Fitness -> {
                    FitnessScreen(
                        source = host.fitness,
                        onBack = { controller.back(host.onBack) },
                        onScoreLoaded = { year, score ->
                            if (host.isCurrent()) host.onScoreLoaded(year, score)
                        },
                        onItemClick = { year, item ->
                            controller.open(CampusSportsDest.FitnessItem(year.yearNum, item))
                        },
                    )
                }
                else -> {
                    CampusSportsPageScaffold(
                        host = host,
                        controller = controller,
                        target = shown.destination,
                    )
                }
            }
        }
    }
}

@Composable
private fun CampusSportsPageScaffold(
    host: CampusSportsHost,
    controller: CampusSportsController,
    target: CampusSportsDest,
) {
    val s = CampusStrings.current
    val state = controller.stateFor(target)
    val runTerm = (state.data as? CampusSportsPageData.Run)?.term ?: (target as? CampusSportsDest.Run)?.term.orEmpty()
    var runKind by rememberSaveable(runTerm) { mutableStateOf<SportsRunKind?>(null) }
    var runMonth by rememberSaveable(runTerm) { mutableStateOf("") }
    var standardSex by rememberSaveable(target.panelKey()) { mutableStateOf(FitnessStandardSex.MALE) }
    var standardYear by rememberSaveable(target.panelKey()) { mutableStateOf(FitnessStandardYear.JUNIOR) }
    var releaseCandidate by remember(controller) { mutableStateOf<PendingCampusSportsWrite?>(null) }
    var schoolRecordsChecked by remember(controller, releaseCandidate) { mutableStateOf(false) }
    var releaseRiskAccepted by remember(controller, releaseCandidate) { mutableStateOf(false) }

    val scroll = rememberGlassTopAppBarScrollBehavior()
    val listState = if (target is CampusSportsDest.Run) {
        val lists = key(runTerm) { rememberLazyListState() to rememberLazyListState() }
        (if (target.records) lists.second else lists.first).also { ReportScrollPosition(it, scroll) }
    } else {
        rememberReportedLazyListState(scroll)
    }

    val runOptions = (target as? CampusSportsDest.Run)?.let { state.data as? CampusSportsPageData.Run ?: controller.runOptions() }
    val courseOptions = (target as? CampusSportsDest.Courses)?.let { (state.data as? CampusSportsPageData.Courses)?.value ?: controller.courseOptions() }
    val terms = runOptions?.terms ?: courseOptions?.terms.orEmpty()
    val selectedTerm = when (target) {
        is CampusSportsDest.Run -> target.term.ifBlank { runOptions?.term.orEmpty() }
        is CampusSportsDest.Courses -> target.term.ifBlank { courseOptions?.termId.orEmpty() }
        else -> ""
    }

    PageScaffold(
        title = target.title(),
        subtitle = terms.firstOrNull { it.id == selectedTerm }?.name,
        onBack = { controller.back(host.onBack) },
        scrollBehavior = scroll,
        actions = {
            if (target is CampusSportsDest.Run) {
                GlassToolbarActionButton(onClick = { controller.open(CampusSportsDest.RunRules) }) {
                    Icon(Icons.Outlined.Info, contentDescription = s.campusSportsRunRulesDesc)
                }
            }
            if (terms.size > 1) {
                var termMenuOpen by remember { mutableStateOf(false) }
                GlassIconMenu(
                    expanded = termMenuOpen,
                    onExpandedChange = { termMenuOpen = it },
                    icon = { Icon(Icons.Filled.DateRange, contentDescription = s.campusSportsSwitchTermDesc) },
                ) {
                    terms.forEach { term ->
                        option(term.name, selected = term.id == selectedTerm, enabled = !controller.busy) {
                            if (term.id == selectedTerm) return@option
                            when (target) {
                                is CampusSportsDest.Run -> controller.open(target.copy(term = term.id), replace = true)
                                is CampusSportsDest.Courses -> controller.open(target.copy(term = term.id), replace = true)
                                else -> Unit
                            }
                        }
                    }
                }
            }
            val openPortalWeb = host.onOpenPortalWeb
            if (openPortalWeb != null && (target == CampusSportsDest.Home || target is CampusSportsDest.Courses)) {
                GlassToolbarActionButton(onClick = openPortalWeb) {
                    Icon(Icons.Outlined.OpenInNew, contentDescription = s.campusSportsOpenInWeb)
                }
            }
        },
        bottomContent = if (target is CampusSportsDest.Run) {
            {
                DockedPageTabs(
                    tabs = listOf(s.campusSportsTabRunScore, s.campusSportsTabRunRecords),
                    selectedTabIndex = if (target.records) 1 else 0,
                    onTabSelected = { idx ->
                        val records = idx == 1
                        if (records != target.records) {
                            controller.open(target.copy(term = selectedTerm, records = records), replace = true)
                        }
                    },
                )
            }
        } else {
            null
        },
    ) { page ->
        val top = page.top
        DropRefresh(
            refreshing = state.loading && !state.loadingMore && state.data != null,
            onRefresh = { controller.load(refresh = true) },
            scrollBehavior = scroll,
            topPadding = top,
            modifier = Modifier.fillMaxSize(),
        ) {
            PageList(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = top + 12.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (controller.writeUncertain) {
                    item("pending-write") {
                        NoticeBar(
                            text = if (controller.unknownWrite) s.campusSportsUnknownWriteBody else s.campusSportsPendingWriteBody,
                            title = s.campusSportsPendingWriteTitle,
                            tone = NoticeTone.Warning,
                            trailing = controller.writeReleaseCandidate?.let { candidate ->
                                {
                                    PillButton(
                                        text = if (controller.unknownWrite) s.campusSportsRecoverLog else s.campusSportsReleaseLimit,
                                        onClick = { releaseCandidate = candidate },
                                        small = true,
                                    )
                                }
                            },
                        )
                    }
                }
                if (target == CampusSportsDest.Home) {
                    val startLiveRun = host.onStartLiveRun
                    if (startLiveRun != null) {
                        item("live-run") { SportsStartRunButton(host.liveRunNote, startLiveRun) { controller.busy } }
                    }
                    sportsServiceDirectory(campusSportsHomeGroups(controller, s), !controller.busy)
                }
                if (target == CampusSportsDest.Standards) {
                    sportsFitnessStandards(
                        sex = standardSex,
                        year = standardYear,
                        onSex = { standardSex = it },
                        onYear = { standardYear = it },
                    )
                }
                if (target is CampusSportsDest.Courses) {
                    sportsCourseFilters(courseOptions?.termId.orEmpty(), target, controller)
                }
                if (state.loading && state.data == null) {
                    item("loading") {
                        SkeletonList(
                            Modifier.semantics { contentDescription = s.campusSportsLoadingSection },
                            rows = 4,
                            rowHeight = 96.dp,
                        )
                    }
                }
                state.error?.let { message ->
                    item("page-error") {
                        ErrorState(message, onRetry = { controller.load(refresh = true) })
                    }
                }
                when (val data = state.data) {
                    is CampusSportsPageData.Notices -> if (target is CampusSportsDest.Notices) {
                        sportsFitnessNotices(data.value, target, controller)
                    }
                    is CampusSportsPageData.Document -> item("notice-doc") {
                        SportsDocument(data.value, host::onOpenWeb)
                    }
                    is CampusSportsPageData.QrCode -> item("fitness-qr") {
                        SportsQrCodePlate(data.value)
                    }
                    is CampusSportsPageData.Courses -> if (target is CampusSportsDest.Courses) {
                        sportsCoursesList(data.value, target, controller)
                    }
                    is CampusSportsPageData.Course -> sportsCourseDetail(data.value, controller)
                    is CampusSportsPageData.Information -> item("info-block") {
                        if (target == CampusSportsDest.RunRules || target is CampusSportsDest.RunRecord) {
                            RunInformation(data.value, rules = target == CampusSportsDest.RunRules)
                        } else {
                            SportsFields(data.value.fields, data.value.title)
                        }
                    }
                    is CampusSportsPageData.Run -> if (target is CampusSportsDest.Run) {
                        sportsRunContent(
                            page = data,
                            target = target,
                            controller = controller,
                            kind = runKind,
                            onKind = { runKind = it },
                            month = runMonth,
                            onMonth = { runMonth = it },
                            overviewExtras = host.runOverviewExtras,
                        )
                    }
                    null -> Unit
                }
            }
        }

        CampusSportsConfirmationDialog(controller)

        RoundDialog(
            show = releaseCandidate != null,
            title = s.campusSportsReleaseDialogTitle,
            onDismissRequest = { releaseCandidate = null },
        ) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(if (controller.unknownWrite) s.campusSportsReleaseUnknownBody else s.campusSportsReleaseKnownBody)
                Text(s.campusSportsReleaseRiskNote, style = DzhzTheme.type.small, color = DzhzTheme.colors.muted)
                AppCheckbox(schoolRecordsChecked, { schoolRecordsChecked = it }, s.campusSportsReleaseCheckVerified)
                AppCheckbox(releaseRiskAccepted, { releaseRiskAccepted = it }, s.campusSportsReleaseCheckRisk)
                DialogButtons(
                    confirm = s.campusSportsReleaseConfirm,
                    onConfirm = {
                        val candidate = releaseCandidate
                        releaseCandidate = null
                        controller.confirmReviewedWrite(candidate, recoverUnknown = candidate?.kind == "unknown")
                    },
                    cancel = s.campusSportsReleaseCancel,
                    onCancel = { releaseCandidate = null },
                    danger = true,
                    enabled = schoolRecordsChecked && releaseRiskAccepted && !controller.busy,
                )
            }
        }
    }
}

@Composable
internal fun SportsFilters(tabs: List<String>, selectedTabIndex: Int, onTabSelected: (Int) -> Unit) {
    if (tabs.isEmpty()) return
    AppChipTabRow(
        options = tabs.indices.toList(),
        selected = selectedTabIndex.coerceIn(tabs.indices),
        onSelect = onTabSelected,
        label = { tabs[it] },
        containerColor = Color.Unspecified,
        bleed = 16.dp,
    )
}

@Composable
internal fun SportsHero(label: String, value: String, summary: String) {
    SolidCard(Modifier.fillMaxWidth()) {
        Box {
            HeroMesh(base = AppCardColor, accent = DzhzTheme.colors.accent, modifier = Modifier.matchParentSize())
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(label, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
                Text(value, style = DzhzTheme.type.large, fontWeight = FontWeight.Bold)
                Text(summary, style = DzhzTheme.type.small)
            }
        }
    }
}

@Composable
internal fun SportsSectionTitle(title: String) {
    Text(
        title,
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        style = DzhzTheme.type.note,
        color = DzhzTheme.colors.muted,
        fontWeight = FontWeight.Medium,
    )
}

@Composable
internal fun SportsCard(content: @Composable ColumnScope.() -> Unit) {
    SolidCard(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
internal fun SportsChoice(
    title: String,
    summary: String = "",
    onClick: () -> Unit,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    SolidCard(Modifier.fillMaxWidth(), onClick = onClick.takeIf { enabled }) {
        ListRow(
            title = title,
            note = summary,
            chevron = enabled,
            titleLines = Int.MAX_VALUE,
            noteLines = Int.MAX_VALUE,
            leading = icon?.let { image -> @Composable { IconTile(image, DzhzTheme.colors.accent, size = 40.dp) } },
        )
    }
}

@Composable
internal fun SportsFields(fields: List<SportsField>, title: String = "") {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title.isNotBlank()) SportsSectionTitle(title)
        SolidCard(Modifier.fillMaxWidth()) {
            Column {
                if (fields.isEmpty()) {
                    Text(CampusStrings.current.campusSportsNoInfo, Modifier.padding(16.dp), style = DzhzTheme.type.small)
                }
                fields.forEach {
                    FieldRow(it.label, it.value, Modifier.padding(horizontal = 16.dp, vertical = 10.dp), stacked = true)
                }
            }
        }
    }
}
