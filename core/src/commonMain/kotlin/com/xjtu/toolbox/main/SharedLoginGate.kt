package com.xjtu.toolbox.main

import com.xjtu.toolbox.core.l10n.CoreStrings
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
import io.github.dzhz.ui.page.LocalPageVisible
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlin.time.Clock
import kotlin.time.TimeSource

/** 页面里等登录的上限：过了先把话说清楚，登录本身接着在后台跑。 */
private const val GATE_WAIT_MS = 15_000L

/** One account binding supplies both page and payment login. Only the host starts the task. */
class MobileLoginSession(
    internal val sessionKey: Any?,
    internal val accountId: String?,
    internal val hasCredentials: () -> Boolean,
    internal val isSiteReady: (LoginType) -> Boolean,
    internal val awaitingMfaInput: StateFlow<Boolean>?,
    internal val startLogin: (LoginType) -> (suspend () -> SiteLoginGateResult),
)

/** 等待超时只停止页面计时，不取消宿主持有的登录任务。 */
@Composable
internal fun SharedLoginGate(
    type: LoginType,
    title: String,
    cached: Boolean,
    session: MobileLoginSession,
    onBack: (() -> Unit)? = null,
    asCard: Boolean = false,
    content: @Composable () -> Unit,
) {
    val sessionKey = session.sessionKey
    val accountId = session.accountId
    val awaitingMfaInput = session.awaitingMfaInput
    val pageVisible = LocalPageVisible.current
    // 切账号可能复用同一会话宿主，不能沿用上一个账号的状态。
    var ready by remember(sessionKey, accountId, type) { mutableStateOf(session.isSiteReady(type)) }
    if (ready || cached) {
        if (!ready && session.hasCredentials()) {
            LaunchedEffect(sessionKey, accountId, type) {
                snapshotFlow { pageVisible.value }.first { it }
                val awaitResult = session.startLogin(type)
                if (awaitResult().ok) ready = true
            }
        }
        content()
        return
    }
    var failure by remember(sessionKey, accountId, type) { mutableStateOf<String?>(null) }
    var waiting by remember(sessionKey, accountId, type) { mutableStateOf(true) }
    var lockedUntil by remember(sessionKey, accountId, type) { mutableLongStateOf(0L) }
    var attempt by remember(sessionKey, accountId, type) { mutableIntStateOf(0) }
    LaunchedEffect(sessionKey, accountId, type, attempt) {
        failure = null
        waiting = true
        if (awaitingMfaInput == null || !session.hasCredentials()) {
            failure = LOGIN_REQUIRED_MESSAGE
            waiting = false
            return@LaunchedEffect
        }
        snapshotFlow { pageVisible.value }.first { it }
        val awaitResult = session.startLogin(type)
        val outcome = awaitSiteLoginGateResult(awaitingMfaInput, awaitResult) { timedOut ->
            waiting = false
            if (timedOut) failure = CoreStrings.current.loginGateTimeout(type.label)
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
        onRetry = if (session.hasCredentials()) { { attempt++ } } else null,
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
