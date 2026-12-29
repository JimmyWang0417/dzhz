package com.xjtu.toolbox.auth

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.IOException

/**
 * MFA 询问上下文。UI 层观察 [SessionManager.activeMfaRequest] 弹窗，
 * 用户输入验证码后调用 [submit]，取消则调用 [cancel]。验证码被服务端拒绝时 [rejections] 递增，弹窗保留让用户重输。
 */
class MfaRequest(
    val siteKey: String,
    override val siteName: String,
    val mfaContext: MFAContext,
) : MfaDialogRequest {
    /** 这一次询问的编号：同一个站点前后两次询问，隔着网络也分得清。 */
    @OptIn(ExperimentalUuidApi::class)
    val id: String = Uuid.random().toString()

    override suspend fun getPhoneNumber(): String =
        withContext(Dispatchers.IO) { mfaContext.getPhoneNumber() }

    private val codes = Channel<String?>(Channel.CONFLATED)
    private val _rejections = MutableStateFlow(0)
    override val rejections: StateFlow<Int> = _rejections

    override fun submit(code: String): Boolean = codes.trySend(code).isSuccess
    override fun cancel(): Boolean = codes.trySend(null).isSuccess
    internal suspend fun awaitCode(): String? = codes.receive()
    internal fun reject() { _rejections.value++ }
}

/** 每个会话维护一个 MFA 询问队列，跨页面切换保持不丢。 */
class MfaCoordinator : MfaDialogSource {
    private val _activeMfaRequest = MutableStateFlow<MfaRequest?>(null)
    override val activeMfaRequest: StateFlow<MfaRequest?> = _activeMfaRequest

    private val mfaMutex = Mutex()

    private val _awaitingMfaInput = MutableStateFlow(false)
    /** 正在等用户输验证码（不含校验验证码那次请求）；登录的总时限在这段时间里暂停。 */
    val awaitingMfaInput: StateFlow<Boolean> = _awaitingMfaInput

    /** 当前挂着的 [MfaDialogHost] 数，0 表示没有 UI 能接住 MFA 询问。 */
    private val mfaHosts = MutableStateFlow(0)

    internal fun requireHost() {
        if (mfaHosts.value == 0) throw IOException(SharedDataStrings.current.authMfaNoHost)
    }

    override fun attachMfaHost(): () -> Unit {
        mfaHosts.update { it + 1 }
        val detached = MutableStateFlow(false)
        return {
            if (detached.compareAndSet(false, true)) {
                mfaHosts.update { it - 1 }
            }
        }
    }

    /**
     * [LoginState.REQUIRE_MFA] 时调用：弹窗向用户要短信验证码并当场校验，验证码不对就留在弹窗里
     * 让用户重输（最多 [MFA_MAX_ATTEMPTS] 次）。同一时刻仅一个 MFA 询问在挂起。
     *
     * 每次等待都有超时：没有弹窗宿主的页面发起的询问永远等不到输入，而登录占着这一边的
     * [LoginGate]，无限期挂起会把同一边其余站点的登录一起锁死。
     *
     * @return true 验证通过；false 用户取消或等待超时。
     * @throws IOException 没有能弹窗的界面、网络失败，或验证码错得太多次。
     */
    suspend fun verifyMfaWithUser(siteKey: String, siteName: String, ctx: MFAContext): Boolean {
        return mfaMutex.withLock {
            requireHost()
            val req = MfaRequest(siteKey, siteName, ctx)
            _activeMfaRequest.value = req
            try {
                requireHost()
                repeat(MFA_MAX_ATTEMPTS) {
                    val code = awaitCodeWithTimeout(req) ?: return@withLock false
                    try {
                        withContext(Dispatchers.IO) { ctx.verifyCode(code) }
                        return@withLock true
                    } catch (e: IOException) {
                        throw e
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        req.reject() // 服务端明确拒绝了这个验证码，弹窗留着让用户重输
                    }
                }
                throw IOException(SharedDataStrings.current.authMfaTooManyAttempts)
            } finally {
                _activeMfaRequest.value = null
            }
        }
    }

    private suspend fun awaitCodeWithTimeout(req: MfaRequest): String? {
        _awaitingMfaInput.value = true
        return try {
            kotlinx.coroutines.withTimeoutOrNull(MFA_WAIT_TIMEOUT_MS) { req.awaitCode() }
        } finally {
            _awaitingMfaInput.value = false
        }
    }

    private companion object {
        /** [verifyMfaWithUser] 每次等输入的最长时间，留够用户看到弹窗、收短信、输入。 */
        private const val MFA_WAIT_TIMEOUT_MS = 150_000L
        private const val MFA_MAX_ATTEMPTS = 3
    }
}
