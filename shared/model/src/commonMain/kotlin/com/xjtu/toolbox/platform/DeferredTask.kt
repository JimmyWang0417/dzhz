package com.xjtu.toolbox.platform

/** 禁用的任务项仅取消该任务本身，不影响其他已注册任务。 */
data class DeferredTask(val id: Int, val name: String, val intervalMs: Long, val enabled: Boolean) {
    /** 0 表示单次任务；调度器的周期下限绝不能把它改写成轮询任务。 */
    fun intervalFor(minimumPeriodicMs: Long): Long {
        require(intervalMs >= 0 && minimumPeriodicMs >= 0)
        return if (intervalMs == 0L) 0L else intervalMs.coerceAtLeast(minimumPeriodicMs)
    }
}
