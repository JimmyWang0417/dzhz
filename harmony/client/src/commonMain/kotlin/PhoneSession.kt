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
internal class LmsIdentity {
    private var owner: Int? = null
    private var generation = 0L
    private var validated = -1L
    private var browsing = 0

    fun beginWeb() {
        browsing++
        generation++
    }

    fun endWeb() {
        browsing--
        generation++
    }

    suspend fun verify(profile: suspend () -> Int?): Long {
        if (browsing != 0) throw HostError("请先关闭校园网页")
        val version = generation
        if (validated != version) {
            val user = profile()?.takeIf { it > 0 } ?: throw Expired()
            checkVersion(version)
            if (owner != null && owner != user) throw Expired()
            owner = user
            validated = version
        }
        return version
    }

    fun checkProfile(version: Long, user: Int?): Int {
        checkVersion(version)
        return user?.takeIf { it == owner } ?: throw Expired()
    }

    fun checkVersion(version: Long) {
        if (version != generation || browsing != 0) throw HostError("校园网页已切换，请重试")
    }
}
