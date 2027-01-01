package com.xjtu.toolbox.lms

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.platform.synchronizedBlock

class KtorLmsExpired : Exception(SharedDataStrings.current.authSessionExpired), SessionExpiredFailure
class KtorLmsBusyException(message: String) : Exception(message)

/** A web login or logout can change the embedded WebView even when the user cancels the page.
 * Reject earlier responses, then verify the LMS account on the next request. */
open class KtorLmsIdentity(
    private val onBusy: (String) -> Nothing = { throw KtorLmsBusyException(it) },
    private val onExpired: () -> Nothing = { throw KtorLmsExpired() },
) {
    private val lock = Any()
    private var owner: Int? = null
    private var generation = 0L
    private var validated = -1L
    private var browsing = 0

    fun beginWeb(): Unit = synchronizedBlock(lock) {
        browsing++
        generation++
    }

    fun endWeb(): Unit = synchronizedBlock(lock) {
        if (browsing == 0) return@synchronizedBlock
        browsing--
        generation++
    }

    suspend fun verify(profile: suspend () -> Int?): Long {
        val (version, alreadyVerified) = synchronizedBlock(lock) {
            if (browsing != 0) onBusy(SharedDataStrings.current.ktorLmsIdentityCloseCampusWebPageFirst)
            generation to (validated == generation)
        }
        if (alreadyVerified) return version
        // Never hold the identity lock over network I/O. A web login may invalidate the result.
        val result = profile()
        synchronizedBlock(lock) {
            checkVersionLocked(version)
            val user = result?.takeIf { it > 0 } ?: onExpired()
            if (owner != null && owner != user) onExpired()
            owner = user
            validated = version
        }
        return version
    }

    fun checkProfile(version: Long, user: Int?): Int = synchronizedBlock(lock) {
        checkVersionLocked(version)
        user?.takeIf { it == owner } ?: onExpired()
    }

    fun checkVersion(version: Long) = synchronizedBlock(lock) { checkVersionLocked(version) }

    private fun checkVersionLocked(version: Long) {
        if (version != generation || browsing != 0) onBusy(SharedDataStrings.current.ktorLmsIdentityCampusPageChangedTryAgain)
    }
}
