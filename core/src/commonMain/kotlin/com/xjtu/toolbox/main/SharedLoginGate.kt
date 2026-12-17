package com.xjtu.toolbox.main

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SiteLoginGateResult
import com.xjtu.toolbox.auth.withTimeoutPausedWhile
import com.xjtu.toolbox.ui.components.LocalPageVisible
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlin.time.Clock
import kotlin.time.TimeSource

/** 页面里等登录的上限：过了先把话说清楚，登录本身接着在后台跑。 */
private const val GATE_WAIT_MS = 15_000L

/**
 * 页内站点门禁。[cached] 由调用方按路由和当前联网状态计算。
 *
 * [sessionKey] 和 [accountId] 标识当前会话与账号，[isSiteReady] 用来读取这组标识下的初始站点状态。
 * [awaitingMfaInput] 为 null 表示会话尚不可用，其值为 true 时暂停页面的等待计时。
 * [startLogin] 启动或接入由宿主持有的登录任务，返回可重复等待同一任务的函数。
 * 页面离开或等待超时时，只取消对结果的等待。
 */
@Composable
fun SharedLoginGate(
    type: LoginType,
    title: String,
    cached: Boolean,
    sessionKey: Any?,
    accountId: String?,
    hasCredentials: () -> Boolean,
    isSiteReady: () -> Boolean,
    awaitingMfaInput: StateFlow<Boolean>?,
    startLogin: () -> (suspend () -> SiteLoginGateResult),
    onBack: (() -> Unit)? = null,
    asCard: Boolean = false,
    content: @Composable () -> Unit,
) {
    val pageVisible = LocalPageVisible.current
    // 切账号可能复用同一会话宿主，不能沿用上一个账号的状态。
    var ready by remember(sessionKey, accountId) { mutableStateOf(isSiteReady()) }
    if (ready || cached) {
        if (!ready && hasCredentials()) {
            LaunchedEffect(accountId) {
                snapshotFlow { pageVisible.value }.first { it }
                val awaitResult = startLogin()
                if (awaitResult().ok) ready = true
            }
        }
        content()
        return
    }
    var failure by remember(accountId) { mutableStateOf<String?>(null) }
    var waiting by remember(accountId) { mutableStateOf(true) }
    var lockedUntil by remember(accountId) { mutableLongStateOf(0L) }
    var attempt by remember(accountId) { mutableIntStateOf(0) }
    LaunchedEffect(sessionKey, accountId, attempt) {
        failure = null
        waiting = true
        if (awaitingMfaInput == null || !hasCredentials()) {
            failure = LOGIN_REQUIRED_MESSAGE
            waiting = false
            return@LaunchedEffect
        }
        snapshotFlow { pageVisible.value }.first { it }
        val awaitResult = startLogin()
        val outcome = awaitSiteLoginGateResult(awaitingMfaInput, awaitResult) { timedOut ->
            waiting = false
            if (timedOut) failure = "${type.label}连接超时"
        }
        if (outcome.ok) {
            ready = true
        } else {
            failure = outcome.error
            lockedUntil = Clock.System.now().toEpochMilliseconds() + outcome.retryAfterSeconds * 1000L
        }
    }
    // 冷却还剩几秒；0 = 可以重试
    val lockedFor by produceState(0L, lockedUntil) {
        while (true) {
            value = ((lockedUntil - Clock.System.now().toEpochMilliseconds() + 999L) / 1000L).coerceAtLeast(0L)
            if (value == 0L) break
            delay(500L)
        }
    }
    SiteLoginGate(
        title = title, service = type.label, failure = failure, onBack = onBack, asCard = asCard,
        waiting = waiting, lockedFor = lockedFor,
        onRetry = if (hasCredentials()) { { attempt++ } } else null,
    )
}

internal suspend fun awaitSiteLoginGateResult(
    awaitingMfaInput: StateFlow<Boolean>,
    awaitResult: suspend () -> SiteLoginGateResult,
    timeSource: TimeSource = TimeSource.Monotonic,
    onInitialWaitFinished: (timedOut: Boolean) -> Unit,
): SiteLoginGateResult {
    val quick = withTimeoutPausedWhile(GATE_WAIT_MS, awaitingMfaInput, timeSource) { awaitResult() }
    onInitialWaitFinished(quick == null)
    return quick ?: awaitResult()
}
