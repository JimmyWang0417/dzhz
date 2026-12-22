package com.xjtu.toolbox.notification

import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.platform.DeferredTask
import kotlinx.coroutines.ensureActive

/** Work identifiers are stable across process death. No credentials or owner names enter the system queue. */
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

    /** Recheck ownership and switch revision on both sides of the network suspension. */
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
