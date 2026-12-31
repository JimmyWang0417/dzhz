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

/** 首页和收纳共用的源有效期。调用方只在已具备登录条件时请求提前刷新。 */
object HomeRefreshPolicy {
    const val FAILURE_RETRY_MS = 30L * 60 * 1000
    const val EMPTY_RETRY_MS = 60L * 60 * 1000

    fun retryStamp(now: Long, ttlMs: Long, failed: Boolean): Long =
        now - ttlMs + if (failed) FAILURE_RETRY_MS else EMPTY_RETRY_MS

    /** [failedAt] 那次失败后还没歇够 [FAILURE_RETRY_MS]。系统时间被往回调过时不算，免得一直等到追上。 */
    fun failedRecently(now: Long, failedAt: Long?): Boolean =
        failedAt != null && now - failedAt in 0 until FAILURE_RETRY_MS

    /**
     * 成功和失败分开记时刻的源现在该不该取。[early] 是用户要求提前刷新、并且取数不会登录：有效期缩短，也不等失败退避，
     * 但离上次成败都要够 [FORCE_MIN_MS]。系统时间被往回调过的当作该取。
     */
    fun shouldFetch(now: Long, succeededAt: Long, failedAt: Long?, normalMs: Long, early: Boolean): Boolean {
        if (!early && failedRecently(now, failedAt)) return false
        val last = if (early) maxOf(succeededAt, failedAt ?: 0L) else succeededAt
        return now - last !in 0 until interval(normalMs, early)
    }

    const val NOTICES_MS = 4 * 60 * 60 * 1000L
    const val LMS_MS = 24 * 60 * 60 * 1000L
    private const val FORCE_MIN_MS = 30_000L

    fun interval(normalMs: Long, early: Boolean): Long = if (early) minOf(normalMs, FORCE_MIN_MS) else normalMs

    fun due(now: Long, last: Long?, interval: Long, coldWithoutContent: Boolean = false): Boolean =
        last == null || coldWithoutContent || now - last >= interval
}
