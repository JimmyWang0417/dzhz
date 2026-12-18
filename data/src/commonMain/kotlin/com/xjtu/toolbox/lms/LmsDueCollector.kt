package com.xjtu.toolbox.lms

import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.platform.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import kotlin.time.toKotlinInstant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * 思源作业与测试的截止，以学校的待办（`/api/todos`）为准：一次请求拿到所有没交的作业、测试和截止，
 * 不再逐门课拉活动、逐条查交没交。写进 [LmsDueStore]，待办、日程「接下来」、截止提醒都读它。
 *
 * Android 的截止提醒 Worker 与首页刷新直接调 [collect]；桌面和 serve 没有后台排程，读缓存前调 [refreshIfStale]。
 */
object LmsDueCollector {
    private const val TAG = "LmsDue"

    /** 桌面、serve 两次采集的最短间隔：一轮只一个请求，可以勤一些。 */
    val REFRESH_TTL: Duration = 15.minutes

    private val refreshLock = Mutex()
    private val lastRefresh = HashMap<String, Long>()

    /**
     * 拉一次学校待办并落盘，返回其中的作业（不含测试）。
     *
     * 待办只列没交的：之前记过、这次不在了、截止还没到的就是交了，标成已交；截止已过的不在待办里很正常，原样留着
     * （超过保留期后清掉）。[isCurrent] 仍为真才落盘（拉取途中切了账号就作废）。待办拉不到时抛出，旧记录不动。
     */
    suspend fun collect(
        api: LmsApi,
        account: String,
        publish: (() -> Unit) -> Unit = { it() },
        isCurrent: () -> Boolean,
    ): List<LmsDue> {
        return collectLmsDeadlines(account, api::getTodos, publish, isCurrent)
    }

    internal fun merge(todos: List<LmsTodo>, stored: List<LmsDue>, now: Instant): List<LmsDue> =
        LmsDeadlineCache.merge(todos, stored, now.toKotlinInstant())

    /**
     * 距上次采集超过 [ttl] 才跑一轮，返回这次是否真的跑了。
     *
     * 失败也记时间：学堂登不上时，读缓存的入口不该每次都卡在重登上。
     * 同一时刻只跑一轮，后到的调用等前一轮写完再读缓存。
     */
    suspend fun refreshIfStale(
        account: String,
        site: suspend () -> SiteSession,
        ttl: Duration = REFRESH_TTL,
        isCurrent: () -> Boolean = { true },
    ): Boolean {
        if (account.isEmpty()) return false
        return refreshLock.withLock {
            val now = System.currentTimeMillis()
            val last = lastRefresh[account]
            if (last != null && now - last < ttl.inWholeMilliseconds) return@withLock false
            lastRefresh[account] = now
            try {
                collect(LmsApi(site()), account, isCurrent = isCurrent)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "作业截止采集失败：${e.message}")
            }
            true
        }
    }

    /** 测试用：清掉节流记录。 */
    internal fun resetRefreshClock() {
        lastRefresh.clear()
    }

    /** 截止已过（解析不了不算过）。 */
    internal fun isPast(d: LmsDue, now: Instant) =
        LmsDeadlineCache.isPast(d, now.toKotlinInstant())
}
