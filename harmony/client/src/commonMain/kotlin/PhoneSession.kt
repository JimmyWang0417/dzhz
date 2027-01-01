package com.xjtu.toolbox.harmony


class HostError(message: String) : Exception(message)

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

/** A web login or logout can change ArkWeb even when the user cancels the page.
 * Reject earlier responses, then verify the LMS account on the next request. */
internal class LmsIdentity : com.xjtu.toolbox.lms.KtorLmsIdentity(
    onBusy = { throw HostError(it) },
    onExpired = { throw Expired() },
)
