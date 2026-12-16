package com.xjtu.toolbox.harmony

import androidx.compose.runtime.mutableStateListOf
import com.xjtu.toolbox.account.AccountContext

class HostError(message: String) : Exception(message)

// AccountContext.suffixFor("session-3") is "_session_3". The number is process-local,
// so no namespace carrying that suffix is safe to reopen after another launch.
private val privateSuffix = Regex("_session_[0-9]+$")

internal fun isPhoneSessionStore(name: String): Boolean =
    privateSuffix.containsMatchIn(name) || name == "library_favorites" || name == "agent_page_sessions"

internal fun obsoletePhoneCache(name: String): Boolean =
    privateSuffix.containsMatchIn(name) && name.substringBeforeLast("_session_") in setOf(
        "schedule_diff", "schedule_unscheduled", "course_colors_seen", "library_log", "lms_submit_log",
    )

/** One ArkWeb controller owns a set of independently verified sites. */
internal class PhoneSession<T>(val epoch: Long = AccountContext.switchEpoch) {
    private val verified = mutableStateListOf<T>()
    val sites: List<T> get() = verified
    val current: Boolean get() = AccountContext.switchEpoch == epoch
    var needsReset = false
        private set

    fun verified(site: T): Boolean {
        if (!current || needsReset) return false
        AccountContext.activeAccountId = "session-$epoch"
        if (site !in verified) verified.add(site)
        return true
    }

    // Revoking access is not consent to discard local data or to log out unrelated sites.
    fun expire(site: T): Boolean {
        if (!current || !verified.remove(site)) return false
        needsReset = true
        return true
    }
}

internal fun endPhoneSession(clear: (String?) -> Unit): Long {
    val previous = AccountContext.activeAccountId
    val epoch = AccountContext.advanceSwitchEpoch()
    AccountContext.activeAccountId = null
    clear(previous)
    return epoch
}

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

    fun checkVersion(version: Long) {
        if (version != generation || browsing != 0) throw HostError("校园网页已切换，请重试")
    }
}
