package com.xjtu.toolbox.ios

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull

/** Swift 只通知属性变了。地址、标题、进度都从当前 WebView 重读，不接受脚本传值。 */
class IosBrowserEvents internal constructor() {
    private val changes = Channel<Unit>(Channel.CONFLATED)

    fun changed() {
        changes.trySend(Unit)
    }

    internal fun close() = changes.close()

    /**
     * sync 返回是否仍在加载。WebKit 不一定通知所有站内历史变更，保留低频核对；
     * 没接入 Swift 观察器的宿主按原来的周期取值。
     */
    internal suspend fun monitor(observed: Boolean, sync: () -> Boolean) {
        while (true) {
            val loading = sync()
            val interval = when {
                observed -> 5_000L
                loading -> 100L
                else -> 400L
            }
            val change = withTimeoutOrNull(interval) { changes.receiveCatching() }
            if (change?.isClosed == true) return
        }
    }
}
