// l10n-ignore-file
package com.xjtu.toolbox.library

import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.CasLoginPages
import com.xjtu.toolbox.error.SessionExpiredFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 查询失败绝不能当作预约已取消的证据。 */
object LibraryBookingQuery {
    /** A newer read or action took precedence. The submitted mutation must not be retried. */
    class Superseded : IllegalStateException("Booking query superseded")

    class Page(val html: String, val finalUrl: String)

    fun isRedirectedToLogin(body: String, finalUrl: String): Boolean =
        body.contains("id=\"loginForm\"") || body.contains("name=\"execution\"") ||
        body.contains("cas/login") || finalUrl.contains("login.xjtu.edu.cn") ||
        CasLoginPages.isAuthFailureResponse(body)

    suspend fun fetch(
        knownAreaNames: Set<String>,
        read: suspend (String) -> Page,
        onRecognized: (String, String, MyBookingInfo?) -> Unit = { _, _, _ -> },
    ): Result<MyBookingInfo?> {
        var lastError: Exception? = null
        for (path in LibraryRequests.bookingPages) {
            currentCoroutineContext().ensureActive()
            try {
                val page = read(path)
                currentCoroutineContext().ensureActive()
                if (isRedirectedToLogin(page.html, page.finalUrl)) continue
                val booking = when (val result = LibraryPages.parseMyPage(page.html, page.finalUrl, knownAreaNames)) {
                    is LibraryPages.MyPage.Booked -> result.info
                    LibraryPages.MyPage.NoBooking -> null
                    LibraryPages.MyPage.Unrecognized -> continue
                }
                currentCoroutineContext().ensureActive()
                try {
                    onRecognized(page.html, page.finalUrl, booking)
                } catch (e: Superseded) {
                    currentCoroutineContext().ensureActive()
                    return Result.failure(e)
                } catch (e: Exception) {
                    // 保存历史记录失败不能使学校接口的有效响应失效。
                    if (e is CancellationException || e is AccountSwitchedException || e is SessionExpiredFailure) throw e
                }
                return Result.success(booking)
            } catch (e: Exception) {
                if (e is CancellationException || e is AccountSwitchedException) throw e
                currentCoroutineContext().ensureActive()
                if (e is SessionExpiredFailure) return Result.failure(e)
                lastError = e
            }
        }
        return Result.failure(lastError ?: IllegalStateException("预约页面认不出来"))
    }
}
