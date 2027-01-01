package com.xjtu.toolbox.platform

/** Keep the file lock through the row commit. A read-only row operation need not open the file. */
interface RowSnapshotStore : ProcessSnapshotStore {
    fun <T> withRowCommit(commit: () -> Unit, block: () -> T): T
    fun hasPendingChange(key: String): Boolean
    /** Atomically reads and clears whether a deferred write should notify observers outside locks. */
    fun consumePendingWrite(): Boolean = false
}

/** The caller serializes local access. A nested edit joins the outer snapshot. */
class SnapshotTransaction(
    private val initial: () -> Map<String, String>,
    private val reload: () -> Map<String, String>,
    private val persist: (Map<String, String>, () -> Unit) -> Unit,
    private val acquire: () -> Int,
    private val release: (Int) -> Unit,
    private val memoryOnly: Boolean = false,
) {
    private var cached: Map<String, String>? = null
    private var active = false
    private var descriptor = -1
    private var original: Map<String, String>? = null

    val data: Map<String, String>
        get() {
            if (active) loadLocked()
            return cached ?: initial().also { cached = it }
        }

    fun peekData(): Map<String, String>? = cached

    private fun loadLocked() {
        if (original != null) return
        if (descriptor < 0) descriptor = acquire()
        check(descriptor >= 0) { "无法锁定本地存储" }
        original = reload()
        cached = original
    }

    fun hasPendingChange(key: String) = original?.let { it[key] != data[key] } ?: false

    /** Explicit partition removal must work even when the previous snapshot cannot be decoded. */
    fun erasePartition(remove: () -> Unit) {
        check(!active)
        val lock = acquire()
        check(lock >= 0) { "无法锁定本地存储" }
        try {
            remove()
            cached = emptyMap()
        } finally {
            release(lock)
        }
    }

    fun edit(change: MutableMap<String, String>.() -> Unit) {
        editIfChanged(change)
    }

    /** Run the mutation against the current disk snapshot, never a copy made before locking. */
    fun editIfChanged(change: MutableMap<String, String>.() -> Unit): Boolean {
        if (!memoryOnly && !active) return fresh { editIfChanged(change) }
        val current = data
        val next = current.toMutableMap().apply(change)
        if (next == current) return false
        cached = next
        return true
    }

    fun <T> fresh(block: () -> T): T {
        if (!active) return withCommit({}) {
            loadLocked()
            block()
        }
        loadLocked()
        return block()
    }

    fun <T> withCommit(commit: () -> Unit, block: () -> T): T {
        check(!active)
        active = true
        try {
            val result = block()
            if (original != null && cached != original) persist(data, commit) else commit()
            return result
        } catch (failure: Throwable) {
            original?.let { cached = it }
            throw failure
        } finally {
            active = false
            original = null
            val lock = descriptor
            descriptor = -1
            if (lock >= 0) release(lock)
        }
    }
}
