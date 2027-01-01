package com.xjtu.toolbox.attendance

import com.xjtu.toolbox.schedule.termTitle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xjtu.toolbox.attendance.l10n.AttendanceStrings
import com.xjtu.toolbox.cache.SavedPages
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.l10n.UiText
import com.xjtu.toolbox.util.LatestRequest
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** 存在本机、下次打开先显示的那一份（学校当前学期）。 */
@Serializable
internal data class SavedAttendance(
    val studentName: String,
    val terms: List<TermInfo>,
    val termBh: String,
    val records: List<AttendanceWaterRecord>,
    val streams: List<AttendanceStream>,
    val stats: List<CourseAttendanceStat>,
)

data class AttendanceUiState(
    val studentName: String = "",
    val terms: List<TermInfo> = emptyList(),
    /** 页面上这份数据属于哪个学期：只和数据一起提交，切换没成功之前不动。 */
    val termBh: String = "",
    val records: List<AttendanceWaterRecord> = emptyList(),
    val streams: List<AttendanceStream> = emptyList(),
    /** 打卡流水这一栏单独失败（其余两栏照常）；非空时流水页显示失败和重试，而不是「暂无」。 */
    val streamsErrorText: UiText? = null,
    val streamsLoading: Boolean = false,
    val stats: List<CourseAttendanceStat> = emptyList(),
    /** 至少有一个学期的数据成功落地过；之后的失败只提示，不把页面换成错误页。 */
    val loaded: Boolean = false,
    /** 正在切去的学期（菜单先勾上它，数据到了才换）。 */
    val switchingTo: String? = null,
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val errorText: UiText? = null,
    /** 正显示着上次存下来的那份，它是什么时候的；取到新的就清掉。 */
    val savedAt: Long? = null,
) {
    val error: String? get() = errorText?.resolve()
    val streamsError: String? get() = streamsErrorText?.resolve()
    val termName: String? get() = terms.firstOrNull { it.bh == termBh }?.name
    val menuTermBh: String get() = switchingTo ?: termBh
}

sealed interface AttendanceEvent {
    data object AuthExpired : AttendanceEvent
    data class Message(val text: String) : AttendanceEvent
}

/** 考勤（`kq.xjtu.edu.cn`）：姓名 / 学期 / 流水 / 打卡流水 / 统计五件事的编排。 */
class AttendanceViewModel(
    private val source: AttendanceSource,
    private val saved: SavedStateHandle,
    private val pages: SavedPages? = null,
) : ViewModel() {

    private val mutable = MutableStateFlow(AttendanceUiState())
    val state = mutable.asStateFlow()
    private val eventChannel = Channel<AttendanceEvent>(Channel.BUFFERED)
    val events = eventChannel.receiveAsFlow()
    private val requests = LatestRequest(viewModelScope)
    private var savedTerm: String = saved[TERM_KEY] ?: ""

    /** 学校当前的学期；只存它的，翻去看的旧学期不存。 */
    private var currentTerm: String? = null
    private var returningFromCheckIn = false
    private var pendingCheckInDay: String? = null
    private var refreshingCheckInDay: String? = null
    private var loadingTerm = false

    init { load() }

    /** 换学期：数据到了才连同学期一起换上；失败留在原学期并提示（还没有任何数据时才给整页失败）。 */
    fun selectTerm(bh: String) {
        if (bh == mutable.value.menuTermBh) return
        load(term = bh)
    }

    fun load(fromPull: Boolean = false, term: String = mutable.value.menuTermBh.ifBlank { savedTerm }) {
        // restart 会取消流水查询。若切换失败仍留在原学期，结束后自动补回被打断的查询。
        if (pendingCheckInDay == null) pendingCheckInDay = refreshingCheckInDay
        refreshingCheckInDay = null
        loadingTerm = true
        val switching = mutable.value.loaded && term != mutable.value.termBh
        // 正显示着上次那份、没有另选学期：还按打开时那样查，不然学校换了新学期会一直停在旧的
        val asked = if (mutable.value.savedAt != null && !switching) savedTerm else term
        mutable.update {
            it.copy(
                loading = !it.loaded || it.savedAt != null,
                refreshing = it.loaded && (fromPull || switching),
                switchingTo = term.takeIf { switching },
                // restart 会取消上一轮单独拉取的打卡流水，它的 finally 不再写状态。
                streamsLoading = false,
                errorText = null,
            )
        }
        requests.restart {
            try {
                if (!mutable.value.loaded) showSaved(asked)
                val next = fetch(asked)
                if (!isCurrent) return@restart
                if (asked.isBlank()) currentTerm = next.termBh
                savedTerm = next.termBh
                saved[TERM_KEY] = next.termBh
                mutable.value = next
                // 打卡流水没取到的那次不存：不然下次打开会以为没刷过卡
                if (next.termBh == currentTerm && next.streamsErrorText == null) {
                    pages?.write(PAGE_KEY, SavedAttendance(next.studentName, next.terms, next.termBh, next.records, next.streams, next.stats))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isCurrent) return@restart
                if (e is AccountSwitchedFailure || e is SessionExpiredFailure) pendingCheckInDay = null
                val strings = AttendanceStrings.current
                val errorText = FriendlyError.uiText(e) { AttendanceStrings.of(it).actionLoadAttendance }
                val before = mutable.value
                mutable.update { it.copy(loading = false, refreshing = false, switchingTo = null) }
                when {
                    e is SessionExpiredFailure -> eventChannel.send(AttendanceEvent.AuthExpired)
                    !before.loaded -> mutable.update { it.copy(errorText = errorText, termBh = term) }
                    before.switchingTo != null -> {
                        val name = before.terms.firstOrNull { it.bh == before.switchingTo }?.name?.let(::termTitle) ?: strings.termFallbackName
                        eventChannel.send(AttendanceEvent.Message(strings.switchTermFailed(name, errorText.resolve())))
                    }
                    else -> eventChannel.send(AttendanceEvent.Message(strings.refreshFailed(errorText.resolve())))
                }
            } finally {
                if (isCurrent) {
                    loadingTerm = false
                    refreshCheckInIfReady()
                }
            }
        }
    }

    /** 先把上次的摆出来，新的到了整份换掉。指定了学期 [bh] 时，存的正好是它才摆。 */
    private suspend fun LatestRequest.Round.showSaved(bh: String) {
        val last = pages?.read<SavedAttendance>(PAGE_KEY) ?: return
        val page = last.value
        if (!isCurrent || bh.isNotBlank() && bh != page.termBh) return
        currentTerm = page.termBh
        mutable.value = AttendanceUiState(
            studentName = page.studentName, terms = page.terms, termBh = page.termBh, records = page.records,
            streams = page.streams, stats = page.stats, loaded = true, loading = true, savedAt = last.at,
        )
    }

    /** 只重拉打卡流水（它单独失败时），不动另外两栏。 */
    fun retryStreams() {
        val now = mutable.value
        if (!now.loaded || now.streamsLoading) return
        val term = now.terms.firstOrNull { it.bh == now.termBh }
        mutable.update { it.copy(streamsLoading = true, streamsErrorText = null) }
        requests.current.launch {
            // fetchStreams 对会话失效原样抛：这里没人接的话异常进 viewModelScope，Android 上直接闪退，
            // 不闪退也会一直转圈（#1025）
            try {
                val (streams, error) = fetchStreams(term)
                if (isCurrent) mutable.update { it.copy(streams = streams, streamsErrorText = error) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isCurrent) return@launch
                if (e is AccountSwitchedFailure || e is SessionExpiredFailure) pendingCheckInDay = null
                // 失效时页面留着：这一栏同样要说明没取到，不能显示成没有刷卡
                mutable.update {
                    it.copy(streamsErrorText = FriendlyError.uiText(e) { lang -> AttendanceStrings.of(lang).actionLoadStreams })
                }
                if (e is SessionExpiredFailure) eventChannel.send(AttendanceEvent.AuthExpired)
            } finally {
                if (isCurrent) {
                    refreshingCheckInDay = null
                    mutable.update { it.copy(streamsLoading = false) }
                    refreshCheckInIfReady()
                }
            }
        }
    }

    internal fun leavingForCheckIn() {
        returningFromCheckIn = true
    }

    /** 学校受理后可能还没有结算。只替换今天的打卡流水，不推断出勤结果。 */
    internal fun onCheckInResume(day: String = todayOnCampus().toString()) {
        if (!returningFromCheckIn) return
        returningFromCheckIn = false
        pendingCheckInDay = day
        refreshCheckInIfReady()
    }

    /** 返回时可能还在切换学期或重试流水。等当前请求结束后，再核对最终显示的学期。 */
    private fun refreshCheckInIfReady() {
        val day = pendingCheckInDay ?: return
        val now = mutable.value
        if (loadingTerm || now.streamsLoading) return
        pendingCheckInDay = null
        if (!now.loaded || !source.capabilities.streams) return
        val term = now.terms.firstOrNull { it.bh == now.termBh } ?: return
        if ((term.startDate.isBlank() || term.endDate.isBlank()) && term.bh != currentTerm) return
        if (term.startDate > day || term.endDate.isNotBlank() && term.endDate < day) return
        refreshingCheckInDay = day
        if (now.streamsErrorText != null) return retryStreams()
        mutable.update { it.copy(streamsLoading = true) }
        requests.current.launch {
            try {
                val today = source.getStreams(day, day)
                if (!isCurrent) return@launch
                val ids = today.mapNotNull { it.id.takeIf(String::isNotBlank) }.toSet()
                val history = now.streams.filterNot {
                    it.collectTime.trim().replace('/', '-').startsWith(day) || it.id in ids
                }
                mutable.update { it.copy(streams = today + history) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                if (!isCurrent) return@launch
                if (e is AccountSwitchedFailure || e is SessionExpiredFailure) pendingCheckInDay = null
                if (e is AccountSwitchedFailure) return@launch
                if (e is SessionExpiredFailure) eventChannel.send(AttendanceEvent.AuthExpired)
                else {
                    val error = FriendlyError.uiText(e) { AttendanceStrings.of(it).actionLoadStreams }
                    eventChannel.send(AttendanceEvent.Message(AttendanceStrings.current.refreshFailed(error.resolve())))
                }
            } finally {
                if (isCurrent) {
                    refreshingCheckInDay = null
                    mutable.update { it.copy(streamsLoading = false) }
                    refreshCheckInIfReady()
                }
            }
        }
    }

    private suspend fun fetch(requestedBh: String): AttendanceUiState {
        val name = source.getStudentInfo()["name"] as? String ?: ""
        val terms = source.getTermList()
        val bh = requestedBh.ifBlank { source.getTermBh() }
        val term = terms.firstOrNull { it.bh == bh }
        val records = source.getWaterRecords(bh, term?.startDate.orEmpty(), term?.endDate.orEmpty())
        // 统计按整学期记录算；首页接口只有本周，会漏掉前几周的缺勤（#134）
        val stats = source.computeCourseStatsFromRecords(records)
        val (streams, streamsErrorText) = fetchStreams(term)
        return AttendanceUiState(
            studentName = name,
            terms = terms,
            termBh = bh,
            records = records,
            streams = streams,
            streamsErrorText = streamsErrorText,
            stats = stats,
            loaded = true,
            loading = false,
        )
    }

    /** 打卡流水只是原始刷卡数据：拉不到不拖累其它栏，但要记下是失败而不是没有。 */
    private suspend fun fetchStreams(term: TermInfo?): Pair<List<AttendanceStream>, UiText?> = try {
        source.getStreams(term?.startDate.orEmpty(), term?.endDate.orEmpty()) to null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (e is SessionExpiredFailure) throw e
        emptyList<AttendanceStream>() to FriendlyError.uiText(e) { AttendanceStrings.of(it).actionLoadStreams }
    }

    private companion object {
        const val TERM_KEY = "termBh"
        const val PAGE_KEY = "attendance"
    }
}
