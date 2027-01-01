package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.CasGate
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.MfaRequiredException
import com.xjtu.toolbox.auth.SilentReAuth
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.auth.withSessionGuard
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.Log
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/** 首页一格的数据从哪来、多久取一次。 */
class HomeStatSource(
    val route: AppRoute,
    val ttlMs: Long,
    /** 要哪个站点的会话；null 是公开的。 */
    val login: LoginType? = null,
    /** 随状态变的间隔，默认就是 [ttlMs]。 */
    val ttlNow: () -> Long = { ttlMs },
    /** 没到期时先用一个请求问有没有变化，有就提前重取。参数用来打开站点。 */
    val changed: (suspend (open: suspend () -> SiteChannel) -> Boolean)? = null,
    /** 参数是登录好的站点，公开的来源是 null。返回 null 是取到了但没有内容；内容存在别处的返回空的 [HomeStat]。 */
    val fetch: suspend (SiteChannel?) -> HomeStat?,
)

/** 学校各站点的会话。全程静默：要短信验证就抛 [MfaRequiredException]，绝不弹窗、不发短信。 */
interface HomeSites {
    /** 有凭据，密码没被拒过，也不在统一认证的冷却期。 */
    val canLogin: Boolean

    /** 近期确认有效，现在取数不会登录。 */
    fun recentlyValidated(type: LoginType): Boolean

    /** 每登成一次加一；还没有会话是 null。 */
    fun loginEpoch(type: LoginType): Long?

    suspend fun open(type: LoginType): SiteChannel
}

/** 某一端、某个账号的首页取数环境，在要求刷新的那一刻建。账号换了就作废，整轮停下。 */
interface HomeStatsHost {
    val accountId: String?
    val local: HomeLocalData
    val store: HomeStatStore
    val sources: List<HomeStatSource>

    /** 没登录是 null，只取公开的。 */
    val sites: HomeSites?

    fun isCurrent(): Boolean

    fun isOnline(): Boolean

    /** 有一格变了，让首页重读。 */
    suspend fun onChanged()

    /** 各格取完、没有在等短信验证，接着做的事。 */
    suspend fun afterRound() {}
}

/**
 * 首页后台刷新：只取到期的来源，逐个串行，取到一项更新一项。整个 App 一份，同一时刻只跑一轮。
 */
object HomeStatsRefresher {
    private const val TAG = "HomeStatsRefresh"

    /** 上一个来源刚登录过时，下一个来源前的间隔，免得统一认证判为异常访问。 */
    private const val GAP_MS = 1_500L

    private val lock = Mutex()

    /** 正在跑的那一轮。 */
    @Volatile
    private var running: HomeStatsHost? = null

    /**
     * 本进程的第一轮里，当前没有任何内容的来源不等退避：用户重开 App 正是在期待它再试一次。
     * 已有内容的照常按间隔走，不会每次冷启动都全量重取。
     */
    @Volatile
    var firstRunInProcess = true

    /**
     * 跑一轮。[force] 是用户下拉，[focus] 是刚从哪一页回来：这两种会等正在跑的那一轮，其余的遇到就跳过；
     * 正在跑的已经作废（刚换过账号）时也等它收尾。返回跑了没有。
     */
    suspend fun refreshDue(host: HomeStatsHost, force: Boolean = false, focus: AppRoute? = null): Boolean {
        if (force || focus != null || running?.isCurrent() == false) lock.lock() else if (!lock.tryLock()) return false
        running = host
        try {
            // 从界面事件进来时，第一个挂起点之前就会读缓存文件，整轮放到后台线程
            withContext(Dispatchers.IO) { if (host.isCurrent()) Round(host, force, focus).run() }
            return true
        } finally {
            running = null
            lock.unlock()
        }
    }

    private class Round(private val host: HomeStatsHost, private val force: Boolean, private val focus: AppRoute?) {
        private val store = host.store
        private val sites = host.sites

        /** 上一个来源可能刚和统一认证打过交道；出了异常时保守地也算。 */
        private var justLoggedIn = false

        /** 账号要短信验证。换个站点一样要验证，这一轮不再替用户登录，等用户自己点开。 */
        private var awaitingUser = false

        suspend fun run() {
            val coldStart = firstRunInProcess
            val shown = if (coldStart) collectHomeStats(host.local, store, failureNotices = false).keys else emptySet()
            if (!host.isCurrent()) return
            firstRunInProcess = false
            val canLogin = sites?.canLogin == true
            for (source in host.sources.sortedBy { HomeStatRoutes.orderOf(it.route) }) {
                if (source.login != null && !canLogin) continue
                if (!refresh(source, retryNow = coldStart && source.route.id !in shown)) return
            }
            if (awaitingUser) host.onChanged() else if (host.isCurrent()) host.afterRound()
        }

        /** 返回 false 就停下整轮。 */
        private suspend fun refresh(source: HomeStatSource, retryNow: Boolean): Boolean {
            val route = source.route
            val login = source.login
            val validated = login == null || sites?.recentlyValidated(login) == true
            // 等过短信验证、现在用户已经验证过的，不等退避，直接补上
            val waited = login != null && store.isVerificationPending(route)
            val verified = waited && !CasGate.needsVerification(host.accountId)
            if (!verified && !retryNow && !isDue(source, validated) && !hasChanged(source)) return true
            if (awaitingUser && !validated) {
                if (!waited) store.markVerificationPending(route)
                return true
            }
            if (justLoggedIn) delay(GAP_MS)
            if (!host.isCurrent()) return false
            justLoggedIn = login != null
            try {
                val stat = silently { source.fetch(login?.let { open(it) }) }
                if (!host.isCurrent()) return false
                check(store.push(route, stat) || route.id != LMS) { "思源首页摘要保存失败" } // l10n-ignore
                when {
                    stat == null -> store.markEmpty(route)
                    stat.needsRetry -> store.markFailed(route)
                    else -> store.markFetched(route)
                }
                // 有了结果才撤标记：冷却、断网、中途取消的，下一轮还要直接补
                if (waited) store.clearVerificationPending(route)
                host.onChanged()
                return true
            } catch (_: StaleSessionOperation) {
                return false
            } catch (_: MfaRequiredException) {
                if (!host.isCurrent()) return false
                awaitingUser = true
                store.markFailed(route)
                store.markVerificationPending(route)
                host.onChanged()
                return true
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                // 页面还在，是会话被换掉了
                if (error is CancellationException && error !is TimeoutCancellationException) return false
                return failed(source, error, waited)
            }
        }

        private suspend fun failed(source: HomeStatSource, error: Exception, waited: Boolean): Boolean {
            val route = source.route
            if (error !is TimeoutCancellationException) when (homeRefreshFailure(error)) {
                HomeRefreshFailure.STOP -> return false
                // 站点冷却只有一分钟，不记失败
                HomeRefreshFailure.SKIP -> return true
                HomeRefreshFailure.RETRY -> Unit
            }
            if (!host.isCurrent()) return false
            val online = host.isOnline()
            if (route.id == LMS) {
                store.markLmsUnavailable(online)
                host.onChanged()
            }
            // 手机没网不是来源的问题：不记失败，整轮停下，网络回来再跑
            if (!online) return false
            store.markFailed(route)
            if (waited) store.clearVerificationPending(route)
            Log.w(TAG, "${route.id} 没取成，半小时后再试：${error.message}") // l10n-ignore
            return true
        }

        /** 提前刷新绝不为此登录：只有会话近期确认有效的才提前取，否则照原来的间隔和退避走。 */
        private fun isDue(source: HomeStatSource, validated: Boolean): Boolean {
            val log = store.log(source.route)
            val early = validated && (force || source.route.id == focus?.id)
            return HomeRefreshPolicy.shouldFetch(store.now(), log.succeededAt, log.rest, source.ttlNow(), early)
        }

        /** 刚失败过、正在歇的不问；半小时内就要整张重取的也不问。 */
        private suspend fun hasChanged(source: HomeStatSource): Boolean {
            val changed = source.changed ?: return false
            val login = source.login ?: return false
            val log = store.log(source.route)
            if (awaitingUser || log.rest != null || !host.isOnline()) return false
            if (store.now() - log.succeededAt >= source.ttlNow() - HomeRefreshPolicy.FAILURE_RETRY_MS) return false
            val verifying = CasGate.needsVerification(host.accountId)
            return try {
                silently {
                    changed {
                        if (justLoggedIn) delay(GAP_MS)
                        open(login)
                    }
                }
            } catch (_: StaleSessionOperation) {
                false
            } finally {
                // 问的这一下撞上了短信验证，这一轮也不再登录
                if (!verifying && CasGate.needsVerification(host.accountId)) awaitingUser = true
            }
        }

        private suspend fun open(type: LoginType): SiteChannel {
            val sites = checkNotNull(sites)
            val before = sites.loginEpoch(type)
            justLoggedIn = true
            return sites.open(type).also { justLoggedIn = it.loginEpoch != before }
        }

        /** 取数途中会话失效也静默重登；账号换了，还没发出的请求不再发。 */
        private suspend fun <T> silently(block: suspend () -> T): T =
            withSessionGuard(host::isCurrent) { withContext(SilentReAuth()) { block() } }
    }

    private val LMS = AppRoute.Lms().id
}
