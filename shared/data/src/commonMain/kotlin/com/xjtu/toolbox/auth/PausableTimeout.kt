package com.xjtu.toolbox.auth

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/**
 * 像 `withTimeoutOrNull(limitMs)`，但 [paused] 为 true 的时段不计时：登录的总时限只该卡网络，
 * 不该把用户收短信、输验证码的时间也算进去。到点照样取消 [block]（等它收尾完）再返回 null。
 */
suspend fun <T> withTimeoutPausedWhile(
    limitMs: Long,
    paused: StateFlow<Boolean>,
    timeSource: TimeSource = TimeSource.Monotonic,
    block: suspend CoroutineScope.() -> T,
): T? = coroutineScope {
    val work = async { block() }
    var timedOut = false
    val timer = launch {
        var left = limitMs.milliseconds
        while (true) {
            paused.first { !it }
            val mark = timeSource.markNow()
            if (withTimeoutOrNull(left) { paused.first { it } } == null) break
            left -= mark.elapsedNow()
            if (!left.isPositive()) break
        }
        timedOut = true
        work.cancel()
    }
    try {
        work.await()
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive()
        if (!timedOut) throw e
        null
    } finally {
        timer.cancel()
    }
}
