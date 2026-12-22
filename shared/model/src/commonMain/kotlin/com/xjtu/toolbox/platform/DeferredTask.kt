package com.xjtu.toolbox.platform

/** A disabled entry cancels only that task. Other registrations are left untouched. */
data class DeferredTask(val id: Int, val name: String, val intervalMs: Long, val enabled: Boolean) {
    /** Zero is a one-shot request. A scheduler's periodic minimum must never turn it into a poll. */
    fun intervalFor(minimumPeriodicMs: Long): Long {
        require(intervalMs >= 0 && minimumPeriodicMs >= 0)
        return if (intervalMs == 0L) 0L else intervalMs.coerceAtLeast(minimumPeriodicMs)
    }
}
