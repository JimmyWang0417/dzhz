package com.xjtu.toolbox.harmony

/** The caller serializes local access. A nested edit joins the outer snapshot. */
internal class SnapshotTransaction(
    initial: Map<String, String>,
    private val reload: () -> Map<String, String>,
    private val persist: (Map<String, String>) -> Unit,
    private val acquire: () -> Int,
    private val release: (Int) -> Unit,
) {
    var data = initial
        private set
    private var active = false

    fun edit(change: MutableMap<String, String>.() -> Unit) {
        if (active) data = data.toMutableMap().apply(change)
        else {
            val next = data.toMutableMap().apply(change)
            persist(next)
            data = next
        }
    }

    fun <T> fresh(block: () -> T): T {
        if (active) return block()
        val descriptor = acquire()
        check(descriptor >= 0) { "无法锁定本地存储" }
        try {
            val original = reload()
            data = original
            active = true
            try {
                val result = block()
                if (data != original) persist(data)
                return result
            } catch (failure: Throwable) {
                data = original
                throw failure
            } finally {
                active = false
            }
        } finally {
            release(descriptor)
        }
    }
}
