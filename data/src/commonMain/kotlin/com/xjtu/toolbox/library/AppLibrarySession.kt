package com.xjtu.toolbox.library

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.SiteSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** 把 Android 侧的 CAS 会话（[SiteSession]）包成 `:data` 的 [LibrarySession]。 */
class AppLibrarySession(private val site: SiteSession) : LibrarySession {

    private val epoch = AccountContext.switchEpoch
    private val account = AccountContext.activeAccountId

    override val client: OkHttpClient get() = site.client

    override suspend fun fetch(request: Request): Response = site.executeWithReAuth(request, accountEpoch = epoch)

    override suspend fun submitOnce(request: Request): Response =
        site.executeWithReAuth(request, followRedirects = false, accountEpoch = epoch, replayOnAuthFailure = false)

    override fun authExpired(siteName: String) = AuthExpiredException(siteName)

    override fun onMyPage(html: String, finalUrl: String, booking: MyBookingInfo?) = LibraryPageLog.record(html, finalUrl, booking, account)
}

/** 顺手把「我的预约」页上的预约卡和当前状态记进 [LibraryLog]。解析、写盘都在后台，不拖调用方。 */
object LibraryPageLog {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun record(html: String, finalUrl: String, booking: MyBookingInfo?, account: String? = AccountContext.activeAccountId) {
        if (account.isNullOrBlank()) return
        scope.launch {
            runCatching {
                LibraryLog.recordCards(account, LibraryPages.parseCards(html, finalUrl))
                LibraryLog.recordStatus(account, booking?.area, booking?.seatId, booking?.statusText)
            }
        }
    }
}
