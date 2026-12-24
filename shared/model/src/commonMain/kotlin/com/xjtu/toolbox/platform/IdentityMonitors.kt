@file:OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)

package com.xjtu.toolbox.platform

import kotlinx.coroutines.internal.SynchronizedObject
import kotlinx.coroutines.internal.synchronized

/**
 * Native 的 `synchronized` 需要 `SynchronizedObject`，共享调用方传入的是任意 `Any`。
 * 只在查找和释放时持有登记锁，等待者也计入引用，最后一次退出即释放业务对象。
 */
class IdentityMonitors {
    private class Entry(val key: Any) {
        val monitor = SynchronizedObject()
        var users = 0
    }

    private val registry = SynchronizedObject()
    private val active = mutableListOf<Entry>()

    /** 当前活跃（已持有或等待中）的锁对象数量。 */
    val size: Int get() = synchronized(registry) { active.size }

    /** 按对象身份（`===`）获取 [key] 对应的监视器并执行 [block]。 */
    fun <T> withLock(key: Any, block: () -> T): T {
        val entry = synchronized(registry) {
            val found = active.firstOrNull { it.key === key } ?: Entry(key).also(active::add)
            found.users++
            found
        }
        return try {
            synchronized(entry.monitor) { block() }
        } finally {
            synchronized(registry) {
                if (--entry.users == 0) active.remove(entry)
            }
        }
    }
}
