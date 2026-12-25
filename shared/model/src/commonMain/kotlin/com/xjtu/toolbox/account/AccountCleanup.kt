package com.xjtu.toolbox.account

import com.xjtu.toolbox.error.UserFacingFailure
import kotlin.coroutines.cancellation.CancellationException

/**
 * 删账号时逐项清本地数据：一项失败不耽误别的，最后用 [finish] 统一交代。
 *
 * 没清干净时账号要留在表里，用户才有机会再删一次；先移除账号的话，残留的数据就再也没有入口可清。
 */
class AccountCleanup {
    @PublishedApi internal var failure: Exception? = null

    inline fun step(block: () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (failure == null) failure = e
        }
    }

    fun finish() {
        failure?.let { throw AccountCleanupIncomplete(it) }
    }
}

class AccountCleanupIncomplete(cause: Exception) :
    Exception("部分本地数据没有删掉，账号已保留，请重启后再删一次", cause), UserFacingFailure
