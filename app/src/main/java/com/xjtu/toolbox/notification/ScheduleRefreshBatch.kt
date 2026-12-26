package com.xjtu.toolbox.notification

import com.xjtu.toolbox.weather.CampusWeather
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 启动时多个入口看到的同一份数据。切回原账号也算新一代。 */
internal data class ScheduleRefreshVersion(
    val account: String?,
    val accountEpoch: Long,
    val demoGeneration: Long,
    val timetable: Int,
    val weather: CampusWeather?,
    val venueOrders: Int,
)

/** 只共享还没结束的一轮。没有冷却时间，下一次回到前台仍校准时钟和权限。 */
internal class ScheduleRefreshBatch {
    private var current: Pair<ScheduleRefreshVersion, Job>? = null

    fun request(scope: CoroutineScope, version: ScheduleRefreshVersion, refresh: suspend () -> Unit): Job {
        val job = synchronized(this) {
            current?.let { (previous, running) ->
                if (previous == version && !running.isCompleted && !running.isCancelled) return running
            }
            scope.launch(start = CoroutineStart.LAZY) { refresh() }.also { current = version to it }
        }
        job.invokeOnCompletion {
            synchronized(this) { if (current?.second === job) current = null }
        }
        job.start()
        return job
    }

    /** 撤销/显式更新照常执行；后到的启动请求不能再并到撤销之前的任务。 */
    @Synchronized
    fun invalidate() {
        current = null
    }
}
