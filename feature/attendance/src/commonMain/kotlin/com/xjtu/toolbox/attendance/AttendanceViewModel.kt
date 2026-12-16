package com.xjtu.toolbox.attendance

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.util.LatestRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AttendanceUiState(
    val studentName: String = "",
    val terms: List<TermInfo> = emptyList(),
    /** 页面上这份数据属于哪个学期：只和数据一起提交，切换没成功之前不动。 */
    val termBh: String = "",
    val records: List<AttendanceWaterRecord> = emptyList(),
    val streams: List<AttendanceStream> = emptyList(),
    /** 打卡流水这一栏单独失败（其余两栏照常）；非空时流水页显示失败和重试，而不是「暂无」。 */
    val streamsError: String? = null,
    val streamsLoading: Boolean = false,
    val stats: List<CourseAttendanceStat> = emptyList(),
    /** 至少有一个学期的数据成功落地过；之后的失败只提示，不把页面换成错误页。 */
    val loaded: Boolean = false,
    /** 正在切去的学期（菜单先勾上它，数据到了才换）。 */
    val switchingTo: String? = null,
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val error: String? = null,
) {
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
) : ViewModel() {

    private val mutable = MutableStateFlow(AttendanceUiState())
    val state = mutable.asStateFlow()
    private val eventChannel = Channel<AttendanceEvent>(Channel.BUFFERED)
    val events = eventChannel.receiveAsFlow()
    private val requests = LatestRequest(viewModelScope)
    private var savedTerm: String = saved[TERM_KEY] ?: ""

    init { load() }

    /** 换学期：数据到了才连同学期一起换上；失败留在原学期并提示（还没有任何数据时才给整页失败）。 */
    fun selectTerm(bh: String) {
        if (bh == mutable.value.menuTermBh) return
        load(term = bh)
    }

    fun load(fromPull: Boolean = false, term: String = mutable.value.menuTermBh.ifBlank { savedTerm }) {
        val switching = mutable.value.loaded && term != mutable.value.termBh
        mutable.update {
            it.copy(
                loading = !it.loaded,
                refreshing = it.loaded && (fromPull || switching),
                switchingTo = term.takeIf { switching },
                error = null,
            )
        }
        requests.restart {
            try {
                val next = fetch(term)
                if (!isCurrent) return@restart
                savedTerm = next.termBh
                saved[TERM_KEY] = next.termBh
                mutable.value = next
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isCurrent) return@restart
                val message = FriendlyError.of(e, "加载考勤")
                val before = mutable.value
                mutable.update { it.copy(loading = false, refreshing = false, switchingTo = null) }
                when {
                    e is SessionExpiredFailure -> eventChannel.send(AttendanceEvent.AuthExpired)
                    !before.loaded -> mutable.update { it.copy(error = message, termBh = term) }
                    before.switchingTo != null -> {
                        val name = before.terms.firstOrNull { it.bh == before.switchingTo }?.name ?: "该学期"
                        eventChannel.send(AttendanceEvent.Message("切换到$name 失败：$message"))
                    }
                    else -> eventChannel.send(AttendanceEvent.Message("刷新失败：$message"))
                }
            }
        }
    }

    /** 只重拉打卡流水（它单独失败时），不动另外两栏。 */
    fun retryStreams() {
        val now = mutable.value
        if (!now.loaded || now.streamsLoading) return
        val term = now.terms.firstOrNull { it.bh == now.termBh }
        mutable.update { it.copy(streamsLoading = true, streamsError = null) }
        requests.current.launch {
            // fetchStreams 对会话失效原样抛：这里没人接的话异常进 viewModelScope，Android 上直接闪退，
            // 不闪退也会一直转圈（#1025）
            try {
                val (streams, error) = fetchStreams(term)
                if (isCurrent) mutable.update { it.copy(streams = streams, streamsError = error) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isCurrent) return@launch
                if (e is SessionExpiredFailure) eventChannel.send(AttendanceEvent.AuthExpired)
                else mutable.update { it.copy(streamsError = FriendlyError.of(e, "加载打卡流水")) }
            } finally {
                if (isCurrent) mutable.update { it.copy(streamsLoading = false) }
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
        val (streams, streamsError) = fetchStreams(term)
        return AttendanceUiState(
            studentName = name,
            terms = terms,
            termBh = bh,
            records = records,
            streams = streams,
            streamsError = streamsError,
            stats = stats,
            loaded = true,
            loading = false,
        )
    }

    /** 打卡流水只是原始刷卡数据：拉不到不拖累其它栏，但要记下是失败而不是没有。 */
    private suspend fun fetchStreams(term: TermInfo?): Pair<List<AttendanceStream>, String?> = try {
        source.getStreams(term?.startDate.orEmpty(), term?.endDate.orEmpty()) to null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (e is SessionExpiredFailure) throw e
        emptyList<AttendanceStream>() to FriendlyError.of(e, "加载打卡流水")
    }

    private companion object {
        const val TERM_KEY = "termBh"
    }
}