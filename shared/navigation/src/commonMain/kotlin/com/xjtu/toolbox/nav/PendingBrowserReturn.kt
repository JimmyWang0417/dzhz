package com.xjtu.toolbox.nav

import com.xjtu.toolbox.account.AccountContext

/** 浏览器关闭不区分网页提交和取消，两种情况都只读回查一次。 */
class PendingBrowserReturn(private val epoch: () -> Long = { AccountContext.switchEpoch }) {
    private val owner = epoch()
    private var pending: String? = null

    fun isCurrent() = owner == epoch()

    fun mark(id: String, currentId: String? = id): Boolean {
        if (!isCurrent() || id.isBlank() || id != currentId) return false
        pending = id
        return true
    }

    fun take(visible: Boolean, resumed: Boolean): String? {
        if (!isCurrent()) pending = null
        if (!visible || !resumed) return null
        return pending.also { pending = null }
    }
}
