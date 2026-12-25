package com.xjtu.toolbox.home

import com.xjtu.toolbox.error.CampusAuthenticationBlocked
import com.xjtu.toolbox.error.SiteAuthenticationDeferred
import com.xjtu.toolbox.error.AccountSwitchedFailure
import kotlinx.coroutines.CancellationException

/** 取消继续交给协程。限流、密码失效和切号终止整轮，交互验证与站点冷却只跳过当前源。 */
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

    const val NOTICES_MS = 4 * 60 * 60 * 1000L
    const val LMS_MS = 24 * 60 * 60 * 1000L
    private const val FORCE_MIN_MS = 30_000L

    fun interval(normalMs: Long, early: Boolean): Long = if (early) minOf(normalMs, FORCE_MIN_MS) else normalMs

    fun due(now: Long, last: Long?, interval: Long, coldWithoutContent: Boolean = false): Boolean =
        last == null || coldWithoutContent || now - last >= interval
}
