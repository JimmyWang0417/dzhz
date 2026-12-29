package com.xjtu.toolbox.schedule

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 仅课表变更消息触发。考试提醒也打开日程，不能按路由判断。 */
object ScheduleChangeFocus {
    const val EXTRA = "schedule_change_summary"
    class Request(val key: String)
    private val pending = MutableStateFlow<Request?>(null)
    val requests = pending.asStateFlow()

    fun request(summaryHash: Int) = request(summaryHash.toString())
    fun request(key: String) { pending.value = Request(key) }
    fun clear() { pending.value = null }
    fun consume(request: Request) = pending.compareAndSet(request, null)
}
