package com.xjtu.toolbox.inbox

import com.xjtu.toolbox.app.l10n.AppStrings
import android.content.Context
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.library.AppLibrarySession
import com.xjtu.toolbox.library.LibraryApi
import com.xjtu.toolbox.library.LibraryStatus

/** `:app` 侧那条「图书馆座位补拉」—— `:data` 的 [AppInboxSource] 收的那条构造参数就是它。 */
fun appInboxLibraryBooking(context: Context, sessionManager: SessionManager?): suspend () -> Unit {
    val epoch = AccountContext.switchEpoch
    val account = AccountContext.activeAccountId
    fun current() = epoch == AccountContext.switchEpoch && account == AccountContext.activeAccountId
    return booking@{
        val manager = sessionManager ?: return@booking
        if (!current()) return@booking
        refreshInboxBooking(query = {
            val site = manager.ensureSite(LoginType.LIBRARY, userInitiated = true)
            if (!current()) throw kotlinx.coroutines.CancellationException(AppStrings.current.authAccountSwitched)
            LibraryApi(AppLibrarySession(site)).fetchMyBooking()
        }) { if (current()) LibraryStatus.publish(context, it, account) }
    }
}
