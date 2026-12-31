package com.xjtu.toolbox.agent

import com.xjtu.toolbox.agent.l10n.AgentStrings
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.auth.checkSessionGuard
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.error.SessionExpiredFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * 小岱的一次联网查询。取消、换账号、登录失效都只在这里处理，各查询只写取数和排版：
 *
 * - 取完数、交给 [reply]（写缓存、拼文字）之前核对一次还是不是发起时的账号，旧账号的结果不落盘、不回给模型；
 * - 取消、登录失效和换账号原样抛出，由调度循环收尾；
 * - 其余失败交给 [onFailure]：退回缓存，或说明原因。
 *
 * 取数中途不再逐步核对：各端的请求层自己就拒绝旧会话的请求。
 */
suspend fun <T, R> agentLiveQuery(
    current: () -> Boolean = { true },
    read: suspend () -> T,
    onFailure: suspend (Exception) -> R,
    reply: suspend (T) -> R,
): R {
    checkAgentTurn(current)
    val data = try {
        read()
    } catch (e: Exception) {
        e.rethrowIfTurnEnds()
        checkAgentTurn(current)
        return onFailure(e)
    }
    checkAgentTurn(current)
    return reply(data)
}

/** 取消了就停；换了账号就抛 [StaleSessionOperation]。 */
internal suspend fun checkAgentTurn(current: () -> Boolean = { true }) {
    currentCoroutineContext().ensureActive()
    checkSessionGuard()
    if (!current()) throw StaleSessionOperation()
}

/** 这几类失败要停下整轮：当成普通失败会去读缓存，或让模型反复重试登录。 */
internal fun Throwable.rethrowIfTurnEnds() {
    if (this is CancellationException || this is SessionExpiredFailure || this is AccountSwitchedFailure) throw this
}

/** 可有可无的一步：失败当没有。 */
suspend fun <T> optionalRead(read: suspend () -> T): T? = try {
    read()
} catch (e: Exception) {
    e.rethrowIfTurnEnds()
    null
}

/** 失败原因用界面上同一套说法：接口原文里可能带着地址和令牌，不给模型。 */
internal fun agentFailureReason(e: Throwable): String = FriendlyError.of(e, AgentStrings.current.errorActionQuery)

/** 查询失败的回复。见 [agentFailureReason]。 */
fun agentFailure(tool: String, e: Exception?): String =
    ToolReply.failed(tool, e?.let(::agentFailureReason))
