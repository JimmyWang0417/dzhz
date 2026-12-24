package com.xjtu.toolbox.notification

import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.platform.DeferredTask
import kotlinx.coroutines.ensureActive

/** 任务标识跨进程重启保持稳定；凭据与所有者名称绝不进入系统队列。 */
enum class CampusWatch(val kind: ReminderKind, val taskId: Int, val intervalHours: Long, val noticeId: Int) {
    GRADES(ReminderKind.GRADE, 4, 6, 3102),
    BALANCE(ReminderKind.CAMPUS_CARD, 5, 4, 3103),
    TIMETABLE(ReminderKind.SCHEDULE, 6, 4, 3300),
    LEARNING(ReminderKind.LMS, 7, 1, 3400);

    val kinds get() = if (this == LEARNING) listOf(kind, ReminderKind.LMS_MESSAGE) else listOf(kind)

    companion object {
        const val BALANCE_SAMPLE_SIZE = 50
        fun eligible(account: String?) = !account.isNullOrBlank() && account != DEMO_ACCOUNT_ID
    }

    val workName get() = if (this == LEARNING) "lms_deadline" else kind.key + "_watch"

    fun registration(account: String?, enabled: Boolean) = DeferredTask(
        taskId, workName, intervalHours * 3600000, enabled && eligible(account),
    )

    /** 在网络挂起前后均重新校验账号归属与切换代次。 */
    suspend fun <T, R> check(
        active: () -> Boolean,
        query: suspend () -> T,
        publish: (T) -> R?,
    ): R? {
        if (!active()) return null
        val reading = query()
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (!active()) return null
        return publish(reading)?.takeIf { active() }
    }
}
