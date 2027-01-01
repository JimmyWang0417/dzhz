package com.xjtu.toolbox.home

import com.xjtu.toolbox.error.CampusAuthenticationBlocked
import com.xjtu.toolbox.error.SiteAuthenticationDeferred
import com.xjtu.toolbox.error.AccountSwitchedFailure
import kotlinx.coroutines.CancellationException

/**
 * 取消继续交给协程。限流、密码失效和切号终止整轮，站点冷却只跳过当前源。
 * 要短信验证也归在跳过里，但换个站点一样要验证：调用方应先认出它，这一轮不再替用户登录。
 */
enum class HomeRefreshFailure { STOP, SKIP, RETRY }

fun homeRefreshFailure(error: Exception): HomeRefreshFailure = when (error) {
    is CancellationException -> throw error
    is AccountSwitchedFailure, is CampusAuthenticationBlocked -> HomeRefreshFailure.STOP
    is SiteAuthenticationDeferred -> HomeRefreshFailure.SKIP
    else -> HomeRefreshFailure.RETRY
}

/** 没取到内容之后歇一阵：[at] 是那次的时刻，[forMs] 是歇多久。 */
data class HomeRest(val at: Long, val forMs: Long)

/** 首页和收纳共用的源有效期。系统时间被往回调过的一律当作该取，免得一直等到追上。 */
object HomeRefreshPolicy {
    /** 失败多是一时的（网关抖动、系统维护），不按正常间隔等，也不每次进首页都试。 */
    const val FAILURE_RETRY_MS = 30L * 60 * 1000

    /** 取到了但没有内容。和取数逻辑出错在外面看不出分别，所以也不等满正常间隔。 */
    const val EMPTY_RETRY_MS = 60L * 60 * 1000

    const val NOTICES_MS = 4 * 60 * 60 * 1000L
    const val LMS_MS = 24 * 60 * 60 * 1000L
    private const val FORCE_MIN_MS = 30_000L

    /** [failedAt] 那次失败后还没歇够 [FAILURE_RETRY_MS]。 */
    fun failedRecently(now: Long, failedAt: Long?): Boolean =
        failedAt != null && now - failedAt in 0 until FAILURE_RETRY_MS

    /**
     * 这个源现在该不该取。[rest] 是成功之后又有一次没取到内容，歇够了就再取，不管 [normalMs]。
     * [early] 是用户要求提前刷新、并且取数不会登录：不等 [rest]，但离上次取都要够 [FORCE_MIN_MS]。
     */
    fun shouldFetch(now: Long, succeededAt: Long, rest: HomeRest?, normalMs: Long, early: Boolean): Boolean = when {
        early -> now - maxOf(succeededAt, rest?.at ?: 0L) !in 0 until minOf(normalMs, FORCE_MIN_MS)
        rest != null -> now - rest.at !in 0 until rest.forMs
        else -> now - succeededAt !in 0 until normalMs
    }
}
