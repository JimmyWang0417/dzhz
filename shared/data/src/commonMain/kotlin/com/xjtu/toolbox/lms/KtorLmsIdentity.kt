package com.xjtu.toolbox.lms

import com.xjtu.toolbox.error.SessionExpiredFailure

class KtorLmsExpired : Exception("登录态已失效"), SessionExpiredFailure
class KtorLmsBusyException(message: String) : Exception(message)

/** A web login or logout can change the embedded WebView even when the user cancels the page.
 * Reject earlier responses, then verify the LMS account on the next request. */
open class KtorLmsIdentity(
    private val onBusy: (String) -> Nothing = { throw KtorLmsBusyException(it) },
    private val onExpired: () -> Nothing = { throw KtorLmsExpired() },
) {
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
        if (browsing != 0) onBusy("请先关闭校园网页")
        val version = generation
        if (validated != version) {
            val user = profile()?.takeIf { it > 0 } ?: onExpired()
            checkVersion(version)
            if (owner != null && owner != user) onExpired()
            owner = user
            validated = version
        }
        return version
    }

    fun checkProfile(version: Long, user: Int?): Int {
        checkVersion(version)
        return user?.takeIf { it == owner } ?: onExpired()
    }

    fun checkVersion(version: Long) {
        if (version != generation || browsing != 0) onBusy("校园网页已切换，请重试")
    }
}
