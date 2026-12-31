package com.xjtu.toolbox.lms

import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.elapsedRealtimeMs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * 没有后台排程的端（桌面、网页服务端、iOS）读作业截止之前先静默查一轮学堂，这里管多久查一次。
 *
 * 失败也记时间：学堂登不上时，读缓存的入口不该每次都卡在重登上。
 * 同一时刻只跑一轮，后到的调用等前一轮写完再读缓存。
 */
class LmsDueRefresh(private val now: () -> Long = ::elapsedRealtimeMs) {
    private val lock = Mutex()
    private val lastAt = mutableMapOf<String, Long>()

    /** 距这个账号上次查过超过 [ttl]、且 [allowed] 时跑一次 [collect]，返回这次是否真的跑了。不允许时不记时间。 */
    suspend fun ifStale(
        account: String,
        ttl: Duration = TTL,
        allowed: () -> Boolean = { true },
        collect: suspend () -> Unit,
    ): Boolean {
        if (account.isEmpty()) return false
        return lock.withLock {
            val at = now()
            val last = lastAt[account]
            if (last != null && at - last < ttl.inWholeMilliseconds) return@withLock false
            if (!allowed()) return@withLock false
            lastAt[account] = at
            try {
                collect()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("LmsDue", "Failed to collect LMS deadlines: ${e.message}")
            }
            true
        }
    }

    companion object {
        /** 两次采集的最短间隔：一轮只一个请求，可以勤一些。 */
        val TTL: Duration = 15.minutes
    }
}
