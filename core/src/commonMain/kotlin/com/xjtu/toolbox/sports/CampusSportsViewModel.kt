package com.xjtu.toolbox.sports

import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.fitness.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlin.uuid.Uuid
import kotlin.uuid.ExperimentalUuidApi
import com.xjtu.toolbox.core.l10n.CoreStrings

sealed interface SportsDestination {
    data object Home : SportsDestination
    data object Fitness : SportsDestination
    data object Standards : SportsDestination
    data class Notices(val page: Int = 1) : SportsDestination
    data class Notice(val id: String) : SportsDestination
    data object Graduation : SportsDestination
    data object QrCode : SportsDestination
    data class FitnessItem(val year: String, val item: Int) : SportsDestination
    data class Courses(val term: String = "", val list: SportsCourseList = SportsCourseList.MINE) : SportsDestination
    data class Course(val id: String, val term: String) : SportsDestination
    data class CourseScore(val id: String, val term: String) : SportsDestination
    data class Run(val term: String = "", val records: Boolean = false) : SportsDestination
    data class RunRecord(val record: SportsRunRecord) : SportsDestination
    data object RunRules : SportsDestination
}

sealed interface SportsPage {
    data class Notices(val value: List<SportsFitnessRecord>) : SportsPage
    data class Document(val value: SportsFitnessDocument) : SportsPage
    data class QrCode(val value: String) : SportsPage
    data class Courses(val value: SportsCourses) : SportsPage
    data class Course(val value: SportsCourseDetail) : SportsPage
    data class Information(val value: SportsInformation) : SportsPage
    data class Run(val terms: List<SportsTerm>, val term: String, val score: SportsInformation?,
        val records: SportsRunRecords?, val recordsError: String? = null,
        val start: LocalDate? = null, val calendarError: String? = null, val scoreError: String? = null) : SportsPage
}

/** 乐跑默认学期的成绩和记录：先显示上次的。选课名额一直在变，不存。 */ // l10n-ignore
@kotlinx.serialization.Serializable
internal data class SavedRun(val terms: List<SportsTerm>, val term: String, val score: SportsInformation?,
    val records: SportsRunRecords?, val start: LocalDate?)

data class SportsPageState(
    val data: SportsPage? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val loadingMore: Boolean = false,
    /** 正显示着上次存下来的那份，它是什么时候的。 */ // l10n-ignore
    val savedAt: Long? = null,
)

data class SportsConfirmation(val detail: SportsCourseDetail, val action: SportsCourseAction)

class CampusSportsViewModel(
    private var source: CampusSportsSource,
    private val writeStore: SportsWriteStore = SportsWriteStore(),
    /** 入学那一年（档案里的年级）；乐跑学期只列这一学年以后的（#940），不知道就不筛。 */ // l10n-ignore
    private val enrollYear: () -> Int? = { null },
    private val savedPages: com.xjtu.toolbox.cache.SavedPages? = null,
    private val termStart: suspend (SportsTerm) -> LocalDate? = { null },
) : ViewModel() {
    private val pages = mutableStateMapOf<SportsDestination, SportsPageState>()
    private var dataEpoch = 0
    private var pendingWrite = writeStore.read()
    private var reviewedDestination by mutableStateOf<SportsDestination?>(null)
    val canConfirmWriteReview: Boolean get() = writeUncertain && !unknownWrite &&
        reviewedDestination == destination && pendingWrite?.let { !writeStore.isExecuting(it) } == true
    val unknownWrite: Boolean get() = pendingWrite?.kind == "unknown"
    val canRecoverUnknownWrite: Boolean get() = writeUncertain && unknownWrite &&
        pendingWrite?.let { it.attempt.startsWith("corrupt:") && !writeStore.isExecuting(it) } == true
    val writeReleaseCandidate: PendingSportsWrite? get() =
        pendingWrite.takeIf { canConfirmWriteReview || canRecoverUnknownWrite }
    private var history = listOf<SportsDestination>(SportsDestination.Home)
    val navigationDepth: Int get() = history.size
    var destination by mutableStateOf<SportsDestination>(SportsDestination.Home)
        private set
    var moduleVisit by mutableIntStateOf(0)
        private set
    val state: SportsPageState get() = stateFor(destination)
    fun stateFor(target: SportsDestination): SportsPageState = pages[cacheKey(target)] ?: SportsPageState()
    // 成绩和记录使用同一个学期快照。默认学期查询与解析后的具体学期号也复用同一缓存。
    private fun cacheKey(target: SportsDestination): SportsDestination {
        val normalized = if (target is SportsDestination.Run) target.copy(records = false) else target
        if (normalized in pages) return normalized
        return pages.entries.firstOrNull { (key, state) ->
            when {
                normalized is SportsDestination.Run && key is SportsDestination.Run ->
                    normalized.term.isNotBlank() && (state.data as? SportsPage.Run)?.term == normalized.term
                normalized is SportsDestination.Courses && key is SportsDestination.Courses ->
                    normalized.term.isNotBlank() && key.list == normalized.list &&
                        (state.data as? SportsPage.Courses)?.value?.termId == normalized.term
                else -> false
            }
        }?.key ?: normalized
    }

    fun courseOptions(): SportsCourses? = pages.values.mapNotNull { (it.data as? SportsPage.Courses)?.value }.firstOrNull()
    fun runOptions(): SportsPage.Run? = pages.values.mapNotNull { it.data as? SportsPage.Run }.firstOrNull()
    var confirmation by mutableStateOf<SportsConfirmation?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    /** 办理确认弹窗里的提交错误；其余结果一律走 [showBriefMessage]。 */ // l10n-ignore
    var confirmError by mutableStateOf<String?>(null)
        private set
    var authExpired by mutableStateOf(false)
        private set
    var writeUncertain by mutableStateOf(pendingWrite != null)
        private set

    /** Relogin can replace SiteSession while the account and its reconciliation journal stay the same. */
    fun updateSource(value: CampusSportsSource) {
        if (source === value || busy) return
        source = value
        dataEpoch++
        confirmation = null
        reviewedDestination = null
        authExpired = false
        pages.keys.toList().forEach { key ->
            pages[key] = pages.getValue(key).copy(loading = false, loadingMore = false)
        }
        load(refresh = true)
    }

    /** Directory entry starts a fresh module visit; tab changes and detail navigation use open(). */
    fun enter(target: SportsDestination) {
        if (busy) return
        moduleVisit++
        confirmation = null
        open(when (target) {
            is SportsDestination.Run -> SportsDestination.Run()
            is SportsDestination.Courses -> SportsDestination.Courses()
            else -> target
        })
    }

    fun open(target: SportsDestination, replace: Boolean = false) {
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
        if (target == SportsDestination.Home || target == SportsDestination.Fitness || target == SportsDestination.Standards) return
        val key = cacheKey(target)
        val old = pages[key] ?: SportsPageState()
        if (old.loading || (!refresh && old.data != null && old.savedAt == null)) return
        val epoch = dataEpoch
        val requestSource = source
        val pending = pendingWrite
        val reviewable = pending != null && !writeStore.isExecuting(pending)
        if (refresh) reviewedDestination = null
        pages[key] = old.copy(loading = true, error = null)
        viewModelScope.launch {
            var shown = old
            try {
                if (target == SportsDestination.Run() && old.data == null) savedPages?.read<SavedRun>(RUN_PAGE)?.let { last ->
                    if (epoch != dataEpoch) return@let
                    val run = last.value
                    // 接着加载：正在更新的这一轮不因为已经有东西显示就停
                    shown = SportsPageState(SportsPage.Run(run.terms, run.term, run.score, run.records, start = run.start), savedAt = last.at)
                    pages[key] = shown.copy(loading = true)
                }
                val data = fetch(target, shown.data, requestSource)
                if (epoch != dataEpoch) return@launch
                val complete = data !is SportsPage.Run ||
                    data.scoreError == null && data.recordsError == null && data.calendarError == null
                val latestPending = writeStore.read()
                pendingWrite = latestPending
                writeUncertain = latestPending != null
                if (latestPending != pending) reviewedDestination = null
                // A matching business state cannot prove that the school finished this attempt.
                else if (refresh && reviewable && destination == target && complete && pending.canReview(target, data)) {
                    reviewedDestination = target
                }
                // 成绩、记录没取全就还留着上次那份：时间也留着，不当成刚取到的
                val last = shown.data as? SportsPage.Run
                val stillSaved = data is SportsPage.Run && last != null &&
                    data.score === last.score && data.records === last.records
                pages[key] = SportsPageState(data, savedAt = shown.savedAt.takeIf { stillSaved })
                if (refresh && destination == target && complete) {
                    // A detail refresh alone cannot resolve an uncertain write: reload its parent lists too.
                    dataEpoch++
                    pages.keys.filter { it != key }.forEach { pages.remove(it) }
                    showBriefMessage(CoreStrings.current.sportsRefreshed)
                }
                // 存盘会让出线程，放在页面状态都换好之后
                if (target == SportsDestination.Run() && complete && data is SportsPage.Run) {
                    savedPages?.write(RUN_PAGE, SavedRun(data.terms, data.term, data.score, data.records, data.start))
                }
            } catch (e: CancellationException) {
                if (epoch == dataEpoch) pages[key] = shown
                throw e
            } catch (e: Exception) {
                if (epoch == dataEpoch) {
                    failure(e)
                    pages[key] = shown.copy(error = FriendlyError.of(e, CoreStrings.current.sportsLoadAction))
                }
            }
        }
    }

    private suspend fun fetch(target: SportsDestination, previous: SportsPage?, source: CampusSportsSource): SportsPage = when (target) {
        is SportsDestination.Courses -> SportsPage.Courses(source.courses(target.term, target.list))
        is SportsDestination.Course -> SportsPage.Course(source.course(target.id, target.term))
        is SportsDestination.CourseScore -> SportsPage.Information(source.courseScore(target.id, target.term))
        is SportsDestination.Run -> fetchRun(target, previous, source)
        is SportsDestination.RunRecord -> SportsPage.Information(source.runDetail(target.record))
        SportsDestination.RunRules -> SportsPage.Information(source.runRules())
        else -> fetchFitness(target, source)
    }

    private suspend fun fetchFitness(target: SportsDestination, source: CampusSportsSource): SportsPage = when (target) {
        is SportsDestination.Notices -> SportsPage.Notices(source.fitnessNotices(target.page))
        is SportsDestination.Notice -> SportsPage.Document(source.fitnessNotice(target.id))
        SportsDestination.Graduation -> SportsPage.Information(source.graduationScore())
        SportsDestination.QrCode -> SportsPage.QrCode(source.fitnessQrCode())
        is SportsDestination.FitnessItem -> SportsPage.Information(source.fitnessItem(target.year, target.item))
        else -> error("No remote fitness page")
    }

    private suspend fun fetchRun(target: SportsDestination.Run, previous: SportsPage?, source: CampusSportsSource): SportsPage.Run {
        val terms = com.xjtu.toolbox.util.TermYears.sinceEnroll(source.runTerms(target.records), enrollYear()) { it.name.ifBlank { it.id } }
        val term = target.term.ifBlank { (terms.firstOrNull { it.current } ?: terms.firstOrNull())?.id.orEmpty() }
        if (term.isBlank()) return SportsPage.Run(terms, "", null, null)
        var scoreError: String? = null
        val score = try { source.runScore(term) } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            if (e is SessionExpiredFailure) throw e
            scoreError = FriendlyError.of(e, CoreStrings.current.sportsReadRunScore)
            null
        }
        var recordsError: String? = null
        val records = try { source.runRecords(term, 1) } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            if (e is SessionExpiredFailure) throw e
            recordsError = FriendlyError.of(e, CoreStrings.current.sportsReadRunRecords)
            null
        }
        if (records != null && records.items.isEmpty() && (score?.runCounts?.points ?: 0.0) > 0) {
            recordsError = CoreStrings.current.sportsRecordsMissingDetail
        }
        var calendarError: String? = null
        val start = try {
            terms.firstOrNull { it.id == term }?.let { termStart(it) }
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            if (e is AccountSwitchedFailure) throw e
            calendarError = FriendlyError.of(e, CoreStrings.current.sportsReadTermStart)
            null
        }
        val previousRun = (previous as? SportsPage.Run)?.takeIf {
            it.term == term && (it.score != null || it.records != null)
        }
        return if ((scoreError != null || recordsError != null) && previousRun != null &&
            (records == null || previousRun.records != null)) {
            // Score and records are one snapshot; a partial refresh must not mix their totals.
            previousRun.copy(
                scoreError = scoreError?.let { CoreStrings.current.sportsShowingCached(it) }
                    ?: previousRun.scoreError.takeIf { previousRun.score == null },
                recordsError = recordsError?.let { CoreStrings.current.sportsShowingCached(it) }
                    ?: previousRun.recordsError.takeIf { previousRun.records == null },
                start = if (calendarError == null) start else previousRun.start,
                calendarError = calendarError,
            )
        } else {
            SportsPage.Run(terms, term, score, records, recordsError, start, calendarError, scoreError)
        }
    }

    fun moreRecords() {
        val target = destination as? SportsDestination.Run ?: return
        val key = cacheKey(target)
        val old = pages[key] ?: return
        val page = old.data as? SportsPage.Run ?: return
        val records = page.records ?: return
        if (old.loading || busy || old.savedAt != null || !records.hasMore) return
        val epoch = dataEpoch
        val requestSource = source
        pages[key] = old.copy(loading = true, loadingMore = true, error = null)
        viewModelScope.launch {
            try {
                val more = requestSource.runRecords(page.term, records.page + 1)
                if (epoch != dataEpoch) return@launch
                val added = more.items.any { row -> records.items.none { it.id == row.id && it.year == row.year } }
                val merged = records.copy(
                    items = (records.items + more.items).distinctBy { it.id to it.year },
                    page = more.page, hasMore = more.hasMore && added,
                )
                pages[key] = SportsPageState(page.copy(records = merged,
                    recordsError = if (more.hasMore && !added) CoreStrings.current.sportsDupPageError else page.recordsError))
            } catch (e: CancellationException) {
                if (epoch == dataEpoch) pages[key] = old
                throw e
            } catch (e: Exception) {
                if (epoch == dataEpoch) {
                    failure(e)
                    pages[key] = old.copy(error = FriendlyError.of(e, CoreStrings.current.sportsLoadMoreRecordsAction))
                }
            }
        }
    }

    fun confirmCourse(detail: SportsCourseDetail, action: SportsCourseAction) {
        if (!busy && !writeUncertain) confirmation = SportsConfirmation(detail, action)
    }

    fun consumeAuthExpiry() { authExpired = false }

    fun confirmReviewedWrite(expected: PendingSportsWrite? = pendingWrite, recoverUnknown: Boolean = false) {
        if (busy || !(canConfirmWriteReview || recoverUnknown && canRecoverUnknownWrite)) return
        try {
            val reviewed = expected
            val cleared = reviewed != null && writeStore.clear(reviewed)
            pendingWrite = writeStore.read()
            writeUncertain = pendingWrite != null
            reviewedDestination = null
            showBriefMessage(if (cleared) CoreStrings.current.sportsReleasedMsg
                else CoreStrings.current.sportsReleaseConflictMsg)
        } catch (e: Exception) { showFailure(FriendlyError.of(e, "解除本机办理限制")) } // l10n-ignore
    }

    fun enterFitnessService(name: String, target: SportsDestination) {
        if (busy) return
        if (target == SportsDestination.Standards) { enter(target); return }
        busy = true
        viewModelScope.launch {
            try {
                val module = source.fitnessModules().firstOrNull { it.name == name || name == "体测二维码" && it.id == "1415" } // l10n-ignore
                if (module?.message?.isNotBlank() == true) showBriefMessage(module.message)
                else {
                    busy = false
                    enter(target)
                }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                failure(e)
                showFailure(FriendlyError.of(e, "读取学校功能状态")) // l10n-ignore
            } finally { busy = false }
        }
    }

    fun dismissConfirmation() {
        if (!busy) { confirmation = null; confirmError = null }
    }

    fun submit(passCode: String = "") {
        val selected = confirmation ?: return
        if (busy || writeUncertain) return
        busy = true
        confirmError = null
        viewModelScope.launch {
            var started = false
            var acknowledged = false
            var write: PendingSportsWrite? = null
            try {
                val pendingWriteValue = pendingFor(selected)
                write = pendingWriteValue
                // Persist before calling the source: a lost page/process must not enable a replay.
                val existing = writeStore.begin(pendingWriteValue)
                if (existing != null) {
                    pendingWrite = existing
                    writeUncertain = true
                    confirmation = null
                    showBriefMessage("另一个体育页面尚有未核对的办理，请先刷新相关学校记录。") // l10n-ignore
                    return@launch
                }
                pendingWrite = pendingWriteValue
                started = true
                reviewedDestination = null
                dataEpoch++
                pages.keys.toList().forEach { key -> pages[key] = pages.getValue(key).copy(loading = false, loadingMore = false) }
                source.courseAction(selected.detail, selected.action, passCode)
                acknowledged = true
                writeStore.finish(pendingWriteValue, clear = true)
                pendingWrite = writeStore.read()
                writeUncertain = pendingWrite != null
                confirmation = null
                dataEpoch++
                pages.clear()
                showBriefMessage("操作成功") // l10n-ignore
            } catch (e: CancellationException) {
                writeUncertain = pendingWrite != null
                throw e
            } catch (e: Exception) {
                failure(e)
                if (started && (acknowledged || e is SportsWriteUncertainException || e is AccountSwitchedFailure)) {
                    writeUncertain = true
                    confirmation = null
                } else if (started) {
                    try {
                        write?.let { writeStore.finish(it, clear = true) }
                        pendingWrite = writeStore.read()
                        writeUncertain = pendingWrite != null
                    } catch (storageError: Exception) {
                        writeUncertain = true
                        confirmation = null
                    }
                }
                val message = FriendlyError.of(e, "办理校园体育业务") // l10n-ignore
                if (confirmation != null) confirmError = message else showBriefMessage(message)
            } finally {
                if (started) write?.let { writeStore.finish(it) }
                busy = false
            }
            if (!writeUncertain) load()
        }
    }

    @OptIn(ExperimentalUuidApi::class)
    private suspend fun pendingFor(selected: SportsConfirmation): PendingSportsWrite = PendingSportsWrite(
        if (selected.action == SportsCourseAction.FAVORITE) "favorite" else "course",
        selected.detail.course.id, selected.detail.termId,
        before = if (selected.action == SportsCourseAction.FAVORITE) selected.detail.favorite.toString()
            else source.courses(selected.detail.termId, SportsCourseList.MINE).items.any { it.id == selected.detail.course.id }.toString(),
    ).copy(attempt = Uuid.random().toString())

    private fun failure(error: Exception) {
        if (error is SessionExpiredFailure) authExpired = true
    }
}

private const val RUN_PAGE = "sports_run"
