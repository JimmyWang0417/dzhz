package com.xjtu.toolbox.judge

import androidx.compose.runtime.getValue
import com.xjtu.toolbox.error.FriendlyError
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.l10n.UiText
import com.xjtu.toolbox.score.l10n.ScoreStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class JudgeViewModel<Q>(
    private val source: JudgeSource<Q>,
    /**
     * 每次成功拉到列表（进页、下拉刷新、评完、一键评教、撤回之后）报一次还剩几门 / 评完几门：
     * 宿主据此当场更新收纳里的「评教未完成」和首页摘要，不必等首页一周一次的刷新。
     */
    private val onLoaded: (unfinished: Int, finished: Int) -> Unit = { _, _ -> },
) : ViewModel() {
    var isLoading by mutableStateOf(true); private set
    var isRefreshing by mutableStateOf(false); private set
    var errorText by mutableStateOf<UiText?>(null); private set
    val errorMessage: String? get() = errorText?.resolve()
    var unfinished by mutableStateOf<List<Q>>(emptyList()); private set
    var finished by mutableStateOf<List<Q>>(emptyList()); private set

    var isAutoJudging by mutableStateOf(false); private set
    var progress by mutableIntStateOf(0); private set
    var total by mutableIntStateOf(0); private set
    /** 一键评教的进度 / 结果说明，用户可关掉。 */
    var autoJudgeMessageText by mutableStateOf<UiText?>(null)
    var autoJudgeMessage: String
        get() = autoJudgeMessageText?.resolve().orEmpty()
        set(value) {
            autoJudgeMessageText = value.takeIf { it.isNotEmpty() }?.let { UiText.raw(it) }
        }
    var undoingKey by mutableStateOf<String?>(null); private set

    val confirmText get() = source.confirmText
    val canUndo get() = source.undo != null
    /** 见 [JudgeSource.canSubmit]：false 时屏上不出现提交/撤回按钮。 */
    val canSubmit get() = source.canSubmit
    fun card(q: Q) = source.card(q)

    private val authExpiredChannel = Channel<Unit>(Channel.CONFLATED)
    val authExpired = authExpiredChannel.receiveAsFlow()

    init { load() }

    /** [silent]：下拉刷新时保住当前列表，只转指示器。 */
    fun load(silent: Boolean = false) {
        if (silent) isRefreshing = true else isLoading = true
        errorText = null
        viewModelScope.launch {
            try {
                val (u, f) = source.load()
                unfinished = u
                finished = f
                runCatching { onLoaded(u.size, f.size) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 会话失效判 :core 的标记接口（:shared:data 的 AuthExpiredException 实现了它）——
                // `catch` 抓不了接口，所以先抓 Exception 再判。
                if (e is SessionExpiredFailure) authExpiredChannel.send(Unit)
                // 手上已有列表时（下拉刷新）只提示一句，别把整页换成错误页（#1026）
                else if (unfinished.isNotEmpty() || finished.isNotEmpty()) {
                    com.xjtu.toolbox.platform.showFailure(FriendlyError.of(e, ScoreStrings.current.actionRefresh))
                } else errorText = FriendlyError.uiText(e) { ScoreStrings.of(it).actionLoad }
            } finally {
                isLoading = false
                isRefreshing = false
            }
        }
    }

    fun autoJudgeAll() {
        if (isAutoJudging) return
        val list = unfinished
        isAutoJudging = true
        total = list.size
        progress = 0
        autoJudgeMessageText = UiText.dynamic { ScoreStrings.of(it).judgePreparing }
        viewModelScope.launch {
            var failed = 0
            var lastError: UiText? = null
            try {
                source.prepare()
                for ((index, q) in list.withIndex()) {
                    val name = source.card(q).course
                    autoJudgeMessageText = UiText.dynamic { ScoreStrings.of(it).judgeProgressItem(name, index + 1, list.size) }
                    progress = index
                    try {
                        source.judge(q)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed++
                        lastError = UiText.dynamic { lang -> "$name: ${FriendlyError.of(e, ScoreStrings.of(lang).actionJudge, lang)}" }
                    }
                    progress = index + 1
                    delay(300) // 间隔避免被限流
                }
                autoJudgeMessageText = UiText.dynamic { lang ->
                    val s = ScoreStrings.of(lang)
                    if (failed == 0) s.judgeAllDone else s.judgePartialDone(list.size - failed, failed, lastError?.resolve(lang).orEmpty())
                }
                load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                autoJudgeMessageText = FriendlyError.uiText(e) { ScoreStrings.of(it).actionJudge }
            } finally {
                isAutoJudging = false
            }
        }
    }

    fun undo(q: Q) {
        val undo = source.undo ?: return
        undoingKey = source.card(q).key
        viewModelScope.launch {
            try {
                val error = undo(q)
                // 撤回失败只提示，列表留着（#1026）
                if (error == null) load(silent = true) else com.xjtu.toolbox.platform.showFailure(ScoreStrings.current.judgeUndoFailed(error))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                com.xjtu.toolbox.platform.showFailure(FriendlyError.of(e, ScoreStrings.current.actionUndo))
            } finally {
                undoingKey = null
            }
        }
    }
}
