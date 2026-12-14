package com.xjtu.toolbox.util

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * 「只认最新一轮」的请求闸门：换条件（换学期、换来源、改筛选、刷新）就 [restart] 开新一轮，旧一轮的
 * 首屏、翻页、子请求一起作废；结果落地前用拿到的 [Round.isCurrent] 核对，过期的直接丢掉。
 *
 * 解决的是同一类毛病：先发的请求后回来，把旧条件的数据写进新条件的页面（混入旧列表、页码跳过、
 * 缓存写错键、loading 被别人清掉）。只取消协程不够——请求可能已经回来、正在落地，所以还要核对。
 *
 * 只在主线程用（ViewModel 的 viewModelScope）。
 */
class LatestRequest(private val scope: CoroutineScope) {
    private var generation = 0L
    private val jobs = mutableListOf<Job>()

    /** 一轮请求的凭证：[isCurrent] 为假时这一轮已被更新的条件取代，结果不许落地。 */
    inner class Round internal constructor(private val id: Long) {
        val isCurrent: Boolean get() = id == generation

        /** 在这一轮里再发一个请求（翻页、子请求）；换轮时和首屏一起取消。 */
        fun launch(block: suspend Round.() -> Unit): Job? {
            if (!isCurrent) return null
            return scope.launch { block() }.also { track(it) }
        }
    }

    /** 当前这一轮（翻页时用它发请求，保证和首屏同属一轮）。 */
    val current: Round get() = Round(generation)

    /** 作废旧一轮（取消它所有还在跑的请求），开新一轮并在其中跑 [block]。 */
    fun restart(block: suspend Round.() -> Unit): Job {
        generation++
        jobs.forEach { it.cancel() }
        jobs.clear()
        val round = Round(generation)
        return scope.launch { round.block() }.also { track(it) }
    }

    /** 只作废，不开新的（离开页面、清空条件）。 */
    fun cancel() {
        generation++
        jobs.forEach { it.cancel() }
        jobs.clear()
    }

    private fun track(job: Job) {
        jobs.removeAll { it.isCompleted }
        jobs += job
    }
}
