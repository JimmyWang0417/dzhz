// l10n-ignore-file
package com.xjtu.toolbox.auth

import com.xjtu.toolbox.platform.elapsedRealtimeMs
import com.xjtu.toolbox.platform.synchronizedBlock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.io.IOException

/**
 * 一个账号的登录会话里各站点共用的部分：会话还在不在、密码是不是被拒了、哪个站点刚登失败过。
 *
 * 每个账号一份。切号、退出时整份 [close]：在途的登录和请求随之取消，结果交不到下一个账号手里，
 * 也不会把旧账号的失败记到新账号头上。
 */
internal class AccountLogins(
    /** [passwordRejectedBy] 变了，宿主再来读。不直接给值：拒绝和解除先后脚到时，晚到的旧值会盖掉新的。 */
    private val onRejectionChanged: () -> Unit = {},
    val trace: (level: String, siteKey: String, message: String) -> Unit = { _, _, _ -> },
    now: () -> Long = ::elapsedRealtimeMs,
) {
    val lifetime = Job()
    private val cooldown = SiteLoginCooldown(now)
    private val guard = Any()
    private var rejectedBy: String? = null

    val isOpen: Boolean get() = lifetime.isActive

    /** 触发熔断的站点名；没有熔断时为 null。 */
    val passwordRejectedBy: String? get() = synchronizedBlock(guard) { rejectedBy }

    fun close() {
        lifetime.cancel()
    }

    suspend fun <T> whileOpen(siteName: String, block: suspend () -> T): T =
        lifetime.whileActive({ AccountSwitchedException(siteName) }, block)

    @Throws(PasswordInvalidatedException::class)
    fun requirePassword() {
        passwordRejectedBy?.let { throw PasswordInvalidatedException(it, "密码已失效，请更新") }
    }

    /**
     * 现在能不能去登。密码被明确拒过的，换密码或用户亲手确认之前都不再提交；
     * 刚失败过的站点只挡后台，用户主动点开的不挡，否则表现就是「点了没反应」。
     */
    fun requireAllowed(siteKey: String, siteName: String, userInitiated: Boolean) {
        requirePassword()
        if (userInitiated) return
        try {
            cooldown.check(siteKey, siteName)
        } catch (e: LoginCooldownException) {
            trace("WARN", siteKey, "登录失败冷却中，${e.retryAfterSeconds} 秒后可重试")
            throw e
        }
    }

    fun succeeded(siteKey: String) = cooldown.cleared(siteKey)

    /** 记下一次没登上：密码被拒就熔断，站点自己的问题进冷却，等短信、取消验证这类两样都不算。 */
    fun failed(siteKey: String, siteName: String, error: IOException) {
        if (!isOpen) return
        if (error is PasswordInvalidatedException) reject(siteKey, siteName)
        else if (isSiteLoginFailure(error)) {
            cooldown.failed(siteKey)
            trace("ERROR", siteKey, "登录失败，进入 60 秒冷却：${error.message ?: error::class.simpleName}")
        }
    }

    /** 换了密码，或用户亲手确认过这组密码。 */
    fun liftRejection() {
        val lifted = synchronizedBlock(guard) { (rejectedBy != null).also { rejectedBy = null } }
        if (lifted) onRejectionChanged()
    }

    private fun reject(siteKey: String, siteName: String) {
        val name = siteName.ifEmpty { siteKey }
        val first = synchronizedBlock(guard) { (rejectedBy == null).also { if (it) rejectedBy = name } }
        if (!first) return
        trace("ERROR", siteKey, "凭据被判定无效：$name")
        onRejectionChanged()
    }
}

/**
 * 会话还开着时执行 [block]。途中被关掉就取消它，并用 [closed] 告诉调用方原因，
 * 而不是让调用方以为是自己被取消了。关掉引出的网络错误也算在内。
 */
internal suspend fun <T> Job.whileActive(closed: () -> IOException, block: suspend () -> T): T {
    if (!isActive) throw closed()
    return try {
        coroutineScope {
            val operation = currentCoroutineContext().job
            val registration = invokeOnCompletion { operation.cancel() }
            try {
                block()
            } finally {
                registration.dispose()
            }
        }
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive()
        throw if (isActive) e else closed()
    } catch (e: IOException) {
        throw if (isActive) e else closed()
    }
}
