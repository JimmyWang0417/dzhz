package com.xjtu.toolbox.notification

import com.xjtu.toolbox.library.MyBookingInfo
import com.xjtu.toolbox.util.nowOnCampus
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Schedule from the first observation. Hosts keep outstanding checks across page refreshes. */
object LibraryReminderPlan {
    const val CHECK_IN = "入馆签到"
    const val RETURN = "中途返回"
    const val RESTORE = "restore"
    const val MAX_RETURN_CHECKS = 12
    const val MAX_ERROR_RETRIES = 5
    const val BACKOFF_SECONDS = 10L
    const val RETURN_INTERVAL_MINUTES = 20L
    private const val FIRST_MINUTES = 15L
    private const val LAST_MINUTES = 25L

    data class Check(val action: String, val attempt: Int, val delayMinutes: Long)
    data class Decision(val booking: MyBookingInfo?, val action: String?, val next: Check?)

    fun isMealTime(minuteOfDay: Int) =
        minuteOfDay in 11 * 60 until 13 * 60 + 30 || minuteOfDay in 17 * 60 until 19 * 60 + 30

    fun returnDelayMinutes(minuteOfDay: Int) =
        RETURN_INTERVAL_MINUTES + if (isMealTime(minuteOfDay)) 30L else 0L

    fun initial(
        booking: MyBookingInfo?,
        minuteOfDay: Int = nowOnCampus().let { it.hour * 60 + it.minute },
    ): List<Check> = buildList {
        val pending = booking?.actionUrls?.keys.orEmpty()
        if (CHECK_IN in pending) add(Check(CHECK_IN, 1, FIRST_MINUTES))
        if (RETURN in pending) add(Check(RETURN, 1, returnDelayMinutes(minuteOfDay)))
    }

    fun pendingAction(action: String, pending: Set<String>): String? = when (action) {
        RESTORE -> listOf(CHECK_IN, RETURN).firstOrNull { it in pending }
        CHECK_IN, RETURN -> action.takeIf { it in pending }
        else -> null
    }

    fun title(action: String) = "图书馆座位要$action"

    fun text(action: String, seat: String?) = buildString {
        seat?.takeIf { it.isNotBlank() }?.let { append("座位 $it · ") }
        append(if (action == CHECK_IN) "超时没签到今天就不能再线上预约了" else "还没返座，记得回去签一下")
    }

    /** A null result leaves existing notifications untouched. Only a confirmed empty booking or
     * completed action cancels one. Failed reads propagate so the host can apply its retry policy. */
    suspend fun check(
        action: String,
        attempt: Int,
        current: () -> Boolean,
        fetch: suspend () -> Result<MyBookingInfo?>?,
    ): Decision? {
        val valid = when (action) {
            CHECK_IN -> attempt in 1..2
            RETURN -> attempt in 1..MAX_RETURN_CHECKS
            RESTORE -> attempt == 1
            else -> false
        }
        currentCoroutineContext().ensureActive()
        if (!valid || !current()) return null
        val response = fetch() ?: return null
        currentCoroutineContext().ensureActive()
        if (!current()) return null
        val booking = response.getOrThrow()
        val pending = pendingAction(action, booking?.actionUrls?.keys.orEmpty())
        val next = when {
            pending == null || action == RESTORE -> null
            action == CHECK_IN && attempt == 1 -> Check(CHECK_IN, 2, LAST_MINUTES - FIRST_MINUTES)
            action == RETURN && attempt < MAX_RETURN_CHECKS -> Check(RETURN, attempt + 1, RETURN_INTERVAL_MINUTES)
            else -> null
        }
        return Decision(booking, pending, next)
    }
}
