// l10n-ignore-file
package com.xjtu.toolbox.auth

import com.xjtu.toolbox.platform.elapsedRealtimeMs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlin.concurrent.Volatile

/** 登录网关要跟网络打交道的几件事，各端各写一份。 */
internal interface GatewayPort {
    /** 手上有没有网关票据。 */
    fun hasTicket(): Boolean

    /** 不提交密码，看能不能接着用：网关还认，或者统一认证还登着、顺手发了新票。网络不通照常抛出。 */
    suspend fun resume(): Boolean

    /** 提交密码登录。 */
    suspend fun login(foreground: Boolean)
}

/**
 * WebVPN 网关自己的登录。网关票据整个账号共用，走网关的站点登录前先过这里。
 *
 * [gate] 和同一份统一认证 cookie 上的站点登录共用，前台优先。
 */
internal class GatewayLogin(
    private val account: AccountLogins,
    private val gate: LoginGate,
    private val port: GatewayPort,
    /** 几条路共用一张网关票据时，登网关要排队：等前一条登完，后面的免密续上就行，不再交一次密码。 */
    private val ticketGate: LoginGate? = null,
    private val now: () -> Long = ::elapsedRealtimeMs,
) {
    /** 0 表示没确认过，或已知失效。进程挂很久后票据会过期，不能一直当它有效。 */
    @Volatile private var confirmedAt = 0L

    val isReady: Boolean get() = confirmedAt != 0L

    private fun isFresh(): Boolean =
        confirmedAt != 0L && now() - confirmedAt in 0 until FRESH_MS && port.hasTicket()

    /** 有业务请求被打回网关登录页，或刚切过网：下次先重新确认。 */
    fun expire() {
        confirmedAt = 0L
    }

    /**
     * 整段在 IO 线程上：看票据要读 cookie，头一次读会打开加密存储，不能落到界面线程。
     *
     * @param foreground 为 false 时不弹窗、不发短信，排在前台后面。
     * @param userInitiated 用户亲手点的，不受失败冷却限制。页面自己取数的不算，否则一页几个请求会挨个去登。
     */
    suspend fun ensure(foreground: Boolean, userInitiated: Boolean = foreground) = withContext(Dispatchers.IO) {
        if (isFresh()) return@withContext
        if (ticketGate == null) confirm(foreground, userInitiated)
        else ticketGate.withLock(foreground) { confirm(foreground, userInitiated) }
    }

    private suspend fun confirm(foreground: Boolean, userInitiated: Boolean) =
        gate.withLock(foreground) {
            checkSessionGuard()
            if (isFresh()) return@withLock
            if (!port.resume()) {
                expire()
                account.requireAllowed(KEY, NAME, userInitiated)
                login(foreground)
                account.succeeded(KEY)
            }
            confirmedAt = now()
        }

    private suspend fun login(foreground: Boolean) {
        try {
            port.login(foreground)
        } catch (e: LoginFailedException) {
            // 网关已登录时会跳回它记住的上次访问地址，那可能是某个业务接口，没带业务会话就回 401、403。
            // 有网关票据就说明网关认了我们；当成失败的话，所有走网关的站点都连不上
            if (port.hasTicket()) return
            account.failed(KEY, NAME, e)
            throw e
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            account.failed(KEY, NAME, e)
            throw e
        }
    }

    companion object {
        const val KEY = "webvpn"
        const val NAME = "WebVPN"

        /** 短信验证弹窗里要说清为什么多了一次登录。 */
        const val MFA_NAME = "WebVPN（非校园网接入）"
        private const val FRESH_MS = 120_000L
    }
}
