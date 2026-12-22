package com.xjtu.toolbox.sports

import com.xjtu.toolbox.home.HomeRefreshState
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.home.MobileHomeSummaries
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Clock

/** 页面先更新摘要。后台刷新可能还持有队列锁，等它结束后只给仍显示的成绩打戳。 */
internal suspend fun HomeRefreshState.publishFitness(
    cache: ScheduleCacheStore,
    stat: HomeStat,
    publishIfCurrent: (() -> Unit) -> Unit,
    now: Long = Clock.System.now().toEpochMilliseconds(),
) {
    val route = AppRoute.Fitness
    var written = false
    publishIfCurrent {
        MobileHomeSummaries.push(cache, route, stat.value, stat.detail, stat.lines, stat.count)
        written = true
    }
    if (!written) return
    lock.withLock {
        val matches = withContext(Dispatchers.Default) {
            var same = false
            publishIfCurrent { same = MobileHomeSummaries.read(cache, route.id) == stat }
            same
        }
        if (matches) mark(route.id, now)
    }
}
