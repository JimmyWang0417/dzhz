package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.lms.KtorLmsBusyException
import kotlinx.coroutines.CancellationException

class HostError(message: String) : Exception(message)

internal fun phoneErrorMessage(error: Throwable, fallback: String): String = when (error) {
    is CancellationException -> throw error
    is SessionExpiredFailure -> FriendlyError.of(error)
    is HostError, is KtorLmsBusyException -> error.message?.takeIf { it.isNotBlank() } ?: fallback
    else -> fallback
}

/** Bind cold-start deliveries to the first usable account, even if consumption is deferred. */
internal class LaunchSession(private val currentEpoch: () -> Long) {
    private var initial: Long? = null

    fun restored(epoch: Long) {
        if (initial == null && epoch == currentEpoch()) initial = epoch
    }

    fun generation(): Long = initial?.let { currentEpoch() - it } ?: 0L

    fun decode(owner: Long, read: () -> String?): String? {
        if (owner != generation()) return null
        return read()?.takeIf { owner == generation() }
    }
}

// AccountContext.suffixFor("session-3") is "_session_3". The number is process-local,
// so no namespace carrying that suffix is safe to reopen after another launch.
private val privateSuffix = Regex("_session_[0-9]+$")

internal fun isPhoneSessionStore(name: String): Boolean =
    privateSuffix.containsMatchIn(name) || name == "agent_page_sessions"

internal fun obsoletePhoneCache(name: String): Boolean =
    privateSuffix.containsMatchIn(name) && name.substringBeforeLast("_session_") in setOf(
        "schedule_diff", "schedule_unscheduled", "course_colors_seen", "library_log", "lms_submit_log",
    )
