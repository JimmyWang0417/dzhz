package com.xjtu.toolbox.lms

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.util.LatestRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

/** 页面不可见就作废当前请求，返回时无需等待旧请求完成。仅在 UI 线程调度。 */
internal class LmsDetailRequests(scope: CoroutineScope, private val visibleSession: () -> Boolean) {
    private val epoch = AccountContext.switchEpoch
    val account = AccountContext.activeAccountId
    private val requests = LatestRequest(scope)
    private var active: Job? = null

    fun ownsAccount() = account == AccountContext.activeAccountId && epoch == AccountContext.switchEpoch

    fun load(block: suspend (valid: () -> Boolean) -> Unit) {
        if (active?.isActive == true || !ownsAccount() || !visibleSession()) return
        active = requests.restart {
            val context = currentCoroutineContext()
            val valid = { isCurrent && context.isActive && ownsAccount() && visibleSession() }
            if (valid()) block(valid)
        }
    }

    fun cancel() {
        requests.cancel()
        active = null
    }
}
