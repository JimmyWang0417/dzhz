package com.xjtu.toolbox.auth

import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.SiteAuthenticationDeferred
import com.xjtu.toolbox.platform.elapsedRealtimeMs
import com.xjtu.toolbox.platform.synchronizedBlock

/**
 * 这次没登上能不能算到站点头上。密码被拒由 [CasGate] 管；等短信验证、还在冷却是登录往后推；
 * 用户取消验证、切换账号也都不是站点的问题。这些都不进冷却，条件一满足就能再登。
 */
internal fun isSiteLoginFailure(error: Throwable): Boolean = when (error) {
    is PasswordInvalidatedException, is MfaCancelledException, is AccountSwitchedFailure, is SiteAuthenticationDeferred -> false
    else -> true
}

/**
 * 站点登录失败后的冷却：这个站点刚登失败，后台 60 秒内不再试，别的站点不受影响。用户主动点开的不查。
 *
 * 和 [CasGate] 是两回事：闸门按账号管密码提交，这里按站点管「刚失败过、别马上再来」，网络不通、站点出错也算失败。
 * 用开机时长计时，改系统时间不影响。
 */
internal class SiteLoginCooldown(private val now: () -> Long = ::elapsedRealtimeMs) {
    private val failedAt = mutableMapOf<String, Long>()

    /** 还要等多少秒，不用等时为 0。 */
    fun remainingSeconds(siteKey: String): Long = synchronizedBlock(failedAt) {
        val last = failedAt[siteKey] ?: return@synchronizedBlock 0L
        val left = DURATION_MS - (now() - last)
        if (left <= 0L) {
            failedAt.remove(siteKey)
            0L
        } else {
            (left + 999) / 1000
        }
    }

    @Throws(LoginCooldownException::class)
    fun check(siteKey: String, siteName: String) {
        val seconds = remainingSeconds(siteKey)
        if (seconds > 0L) throw LoginCooldownException(siteName.ifEmpty { siteKey }, seconds)
    }

    fun failed(siteKey: String) = synchronizedBlock(failedAt) { failedAt[siteKey] = now() }

    fun cleared(siteKey: String) {
        synchronizedBlock(failedAt) { failedAt.remove(siteKey) }
    }

    fun clear() = synchronizedBlock(failedAt) { failedAt.clear() }

    companion object {
        const val DURATION_MS = 60_000L
    }
}
