package com.xjtu.toolbox.lms

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.ensureSite
import kotlin.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 用户在待办页下拉：不看间隔马上查，允许登录。返回值同 [LmsDueCollector.requeryPending]。 */
suspend fun LmsDueCollector.requeryForUser(account: String, manager: SessionManager): Boolean {
    val epoch = AccountContext.switchEpoch
    return withContext(Dispatchers.IO) {
        requeryPending(
            account,
            todos = { LmsApi(manager.ensureSite(LoginType.LMS, userInitiated = true)).getTodos() },
            ttl = Duration.ZERO,
            isCurrent = { AccountContext.activeAccountId == account && AccountContext.switchEpoch == epoch },
        )
    }
}
