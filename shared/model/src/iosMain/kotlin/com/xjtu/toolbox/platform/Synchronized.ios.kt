package com.xjtu.toolbox.platform

import platform.Foundation.NSRecursiveLock

/**
 * iOS：全进程只用一把递归锁，粒度很粗（不同 [lock] 之间也会互斥）。
 * 能避免锁顺序死锁；热路径不多，骨架阶段够用。TODO 需要时按 lock 对象分锁。
 */
private val globalLock = NSRecursiveLock()

actual fun <T> synchronizedBlock(lock: Any, block: () -> T): T {
    globalLock.lock()
    try {
        return block()
    } finally {
        globalLock.unlock()
    }
}
