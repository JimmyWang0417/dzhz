package com.xjtu.toolbox.home

/** 首页和收纳共用的源有效期。调用方只在已具备登录条件时请求提前刷新。 */
object HomeRefreshPolicy {
    const val NOTICES_MS = 4 * 60 * 60 * 1000L
    const val LMS_MS = 24 * 60 * 60 * 1000L
    private const val FORCE_MIN_MS = 30_000L

    fun interval(normalMs: Long, early: Boolean): Long = if (early) minOf(normalMs, FORCE_MIN_MS) else normalMs

    fun due(now: Long, last: Long?, interval: Long, coldWithoutContent: Boolean = false): Boolean =
        last == null || coldWithoutContent || now - last >= interval
}
