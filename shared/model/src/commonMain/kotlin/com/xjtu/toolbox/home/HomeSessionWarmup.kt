package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.siteKey

/** 常用站点先按既有使用记录排名截断。不可探活的站点不递补，底栏则保留用户顺序。 */
object HomeSessionWarmup {
    const val SITE_COUNT = 4
    const val FOREGROUND_INTERVAL_MS = 10 * 60_000L

    fun rankedSites(keys: List<String>): List<LoginType> =
        keys.take(SITE_COUNT).mapNotNull { key -> LoginType.entries.find { it.siteKey() == key } }.distinct()
}
