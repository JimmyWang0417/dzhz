package com.xjtu.toolbox.inbox

import android.content.Context
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.error.AuthenticationCancelled
import com.xjtu.toolbox.home.HomeStats
import com.xjtu.toolbox.library.AppLibrarySession
import com.xjtu.toolbox.library.LibraryApi
import com.xjtu.toolbox.library.LibraryStatus
import com.xjtu.toolbox.lms.LmsDueCollector
import com.xjtu.toolbox.lms.requeryForUser
import com.xjtu.toolbox.nav.AppRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** `:app` 侧那条「图书馆座位补拉」—— `:data` 的 [AppInboxSource] 收的那条构造参数就是它。 */
fun appInboxLibraryBooking(context: Context, sessionManager: SessionManager?): suspend () -> Unit = booking@{
    val manager = sessionManager ?: return@booking
    runCatching {
        val library = LibraryApi(AppLibrarySession(manager.ensureSite(LoginType.LIBRARY, userInitiated = true)))
        val askedAt = System.currentTimeMillis()
        LibraryStatus.publish(context, library.fetchMyBooking().getOrThrow(), fetchedAtMs = askedAt)
    }
        // 查不到就留着上次的；用户取消了登录验证要让调用方知道，后面的不再登
        .onFailure { if (it is AuthenticationCancelled) throw it }
}

/** 待办页下拉时现查一次还没交的作业。有新作业或改了截止的，首页「思源」那张卡下一轮也重取。 */
fun appInboxHomework(context: Context, sessionManager: SessionManager?, account: String): suspend () -> Unit = requery@{
    val manager = sessionManager ?: return@requery
    if (LmsDueCollector.requeryForUser(account, manager)) {
        withContext(Dispatchers.IO) { HomeStats.store(context, account).invalidate(AppRoute.Lms()) }
    }
}
