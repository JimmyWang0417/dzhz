// l10n-ignore-file
package com.xjtu.toolbox.auth

import com.xjtu.toolbox.platform.elapsedRealtimeMs
import com.xjtu.toolbox.platform.synchronizedBlock
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.IOException
import kotlin.concurrent.Volatile

/**
 * 一个站点登录要跟网络、存储打交道的几件事，各端各写一份。[R] 是访问站点走的那条路（直连或网关），
 * 带着这条路自己的 cookie。
 */
internal interface SiteLoginPort<R : Any> {
    /** 定下现在该走哪条路；走网关的先把网关登好。参数见 [GatewayLogin.ensure]。 */
    suspend fun prepare(foreground: Boolean, userInitiated: Boolean): R

    /** 读出 [route] 上存着的登录凭证，返回把它装进内存的动作；没有或已过期返回 null。 */
    suspend fun restore(route: R): (() -> Unit)? = null

    /** false = 明确失效，null = 本站没有探活手段。网络不通抛 [IOException]。 */
    suspend fun probe(route: R): Boolean? = null

    /** 登录，返回把凭证装进内存的动作。装入和「已登录」的标记要一起生效，否则途中被清掉会出现登着却没有凭证。 */
    suspend fun login(route: R, silent: Boolean): () -> Unit

    /** 存下 [route] 上现在这份凭证。 */
    fun save(route: R) = Unit

    /** 清掉内存里的凭证。 */
    fun clear()

    /** 删掉 [route] 上存着的凭证。 */
    fun removeSaved(route: R) = Unit
}

/**
 * 一个站点在一个账号会话里的登录状态，各端同一份规则：
 *
 * - 刚确认过有效的直接用；存着上次凭证的先探活，确认失效才重新登录；
 * - 同一站点的登录排队，一批请求同时发现失效时只登一次（见 [loginEpoch]）；不同站点互不等待；
 * - 登录或探活途中换了路（切网、改连接模式），结果属于原来那条路，按新的一条重来；
 * - 会话关掉（切号）或站点注销后，在途的操作一律取消。
 */
internal class SiteLoginState<R : Any>(
    private val siteKey: String,
    private val siteName: String,
    private val account: AccountLogins,
    private val port: SiteLoginPort<R>,
    /** 登没登上变了，宿主可以更新界面上的状态。 */
    private val onChanged: () -> Unit = {},
    private val now: () -> Long = ::elapsedRealtimeMs,
) {
    /** 站点自己的存续：账号会话关掉时跟着关，插件站点注销时只关自己。 */
    val lifetime = Job(account.lifetime)
    private val guard = Any()
    private val loginLock = Mutex()

    @Volatile var route: R? = null
        private set

    @Volatile var hasLogin: Boolean = false
        private set

    /** 每登成一次加一。请求发出前记下，发现失效时若已经变了，说明别人刚登过，直接用新的。 */
    @Volatile var loginEpoch: Long = 0L
        private set

    @Volatile private var validatedAt = 0L

    /** [route] 上存着的凭证还没取过。 */
    @Volatile private var restorePending = true

    /** 会话近期确认有效：现在取数不会触发登录。没确认过时 [validatedAt] 是 0，不能拿来算时长。 */
    val recentlyValidated: Boolean
        get() = hasLogin && validatedAt != 0L && isRecentSiteValidation(now() - validatedAt) && lifetime.isActive

    /** 换到 [target] 这条路。两条路上存着的凭证都留着，换回来可以接着用。 */
    fun bind(target: R) = synchronizedBlock(guard) {
        if (route === target) return@synchronizedBlock
        reset()
        route = target
        restorePending = true
    }

    /** 现在这条路不能用了：登录态作废，途中的登录也不算数，下次重新选路。[stillCurrent] 为假说明已经登好新的，不动。 */
    fun unbind(stillCurrent: () -> Boolean = { true }) = synchronizedBlock(guard) {
        if (!stillCurrent()) return@synchronizedBlock
        reset()
        route = null
    }

    /** 登录态已失效：连存着的一起丢掉。 */
    fun invalidate() = synchronizedBlock(guard) {
        reset()
        restorePending = false
        route?.let(port::removeSaved)
    }

    /** 站点注销：不再接受新的操作，在途的取消，存着的凭证删掉。 */
    fun close() {
        lifetime.cancel()
        invalidate()
    }

    private fun reset() {
        hasLogin = false
        validatedAt = 0L
        port.clear()
        onChanged()
    }

    /** 会话还开着时执行 [block]；途中切了账号或站点注销了，就取消它并说明原因。 */
    suspend fun <T> whileOpen(block: suspend () -> T): T = lifetime.whileActive(::closedFailure, block)

    private fun closedFailure(): IOException =
        if (account.isOpen) AuthExpiredException(siteName, "$siteName 站点已注销") else AccountSwitchedException(siteName)

    /**
     * 让站点处于能用的登录状态。
     *
     * @param force 看着还有效也重新登录。
     * @param staleEpoch 调用方发现失效时的 [loginEpoch]；期间别人已经登过就不再登。
     * @param userInitiated 用户正在等，不受失败冷却限制。
     * @param silent 后台：不弹窗、不发短信。
     */
    suspend fun ensure(
        force: Boolean = false,
        staleEpoch: Long = -1L,
        userInitiated: Boolean = false,
        silent: Boolean = false,
    ) {
        checkSessionGuard()
        if (!force && recentlyValidated) return
        whileOpen {
            while (!tryEnsure(force, staleEpoch, userInitiated, silent)) {
                currentCoroutineContext().ensureActive()
                checkSessionGuard()
            }
        }
    }

    /** 返回 false：途中换了路，要按新的一条重来。 */
    private suspend fun tryEnsure(force: Boolean, staleEpoch: Long, userInitiated: Boolean, silent: Boolean): Boolean {
        account.requireAllowed(siteKey, siteName, userInitiated)
        val target = port.prepare(foreground = !silent, userInitiated)
        return loginLock.withLock {
            checkSessionGuard()
            restore(target)
            if (route !== target) return@withLock false
            // 等锁期间别人可能刚登完
            if (!force && recentlyValidated) return@withLock true
            if (force && staleEpoch >= 0 && hasLogin && loginEpoch > staleEpoch) return@withLock true
            if (!force && hasLogin) {
                val valid = try {
                    port.probe(target)
                } catch (e: IOException) {
                    currentCoroutineContext().ensureActive()
                    // 探不通不等于失效，先照用；真失效了业务请求会发现
                    account.trace("WARN", siteKey, "会话探活网络异常，暂时复用现有状态：${e.message ?: e::class.simpleName}")
                    return@withLock route === target
                }
                // 换出去又换回来，或刚被判失效，凭证都已经清掉
                if (route !== target || !hasLogin) return@withLock false
                // 真探过才续存；没有探活手段的只在登录时存，存着的年龄就是会话年龄
                if (valid != false) return@withLock confirm(target, save = valid == true)
                invalidate()
            }
            // 等锁期间前一个可能刚登失败，再查一次，免得一群后台请求挨个重登
            account.requireAllowed(siteKey, siteName, userInitiated)
            invalidate()
            login(target, silent)
        }
    }

    private suspend fun login(target: R, silent: Boolean): Boolean {
        val adopt = try {
            port.login(target, silent).also { checkSessionGuard() }
        } catch (e: Throwable) {
            port.clear() // 登到一半写下的凭证不能留
            if (e is IOException) {
                // 被取消打断的请求也抛 IOException，不算没登上
                currentCoroutineContext().ensureActive()
                account.failed(siteKey, siteName, e)
            }
            throw e
        }
        val committed = confirm(target, save = true) {
            adopt()
            hasLogin = true
            loginEpoch++
        }
        if (committed) {
            account.succeeded(siteKey)
            onChanged()
        } else {
            port.clear()
        }
        return committed
    }

    /** 记下刚确认过有效。途中换了路或站点注销了就不记，也不存盘，返回 false。 */
    private fun confirm(target: R, save: Boolean, commit: () -> Unit = {}): Boolean = synchronizedBlock(guard) {
        val current = route === target && lifetime.isActive
        if (current) {
            commit()
            validatedAt = now()
            if (save) port.save(target)
        }
        current
    }

    private suspend fun restore(target: R) {
        if (!restorePending) return
        val adopt = port.restore(target)
        synchronizedBlock(guard) {
            if (route !== target || !restorePending) return@synchronizedBlock
            restorePending = false
            if (adopt == null) return@synchronizedBlock
            adopt()
            hasLogin = true // validatedAt 仍是 0：用之前先探活
        }
    }
}
