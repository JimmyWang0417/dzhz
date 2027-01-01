@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.harmony.rdb.*
import com.xjtu.toolbox.platform.ReplayDatabase
import com.xjtu.toolbox.platform.ReplayRow
import com.xjtu.toolbox.platform.RowDocuments
import kotlinx.cinterop.*
import kotlinx.coroutines.Job
import platform.posix.free

/** The caller serializes complete transactions, including the lifetime of each cursor. */
internal class ReplayRdb(partition: String, lifetime: Job? = null, collection: Boolean = false) : ReplayDatabase {
    override val readsOwnWrites = replay_has_transactions() != 0
    private val name = if (collection) "rows_$partition.db" else "replays_$partition.db"
    private var handle: COpaquePointer? = null
    private var closed = false

    init {
        require(partition.length == 64 && partition.all { it in "0123456789abcdef" })
        lifetime?.invokeOnCompletion { close() }
    }

    private fun db(): COpaquePointer {
        check(!closed)
        return handle ?: checkNotNull(replay_open(Host.databaseDirectory, name)).also { handle = it }
    }

    fun close() = com.xjtu.toolbox.platform.synchronizedBlock(this) {
        closed = true
        handle?.let { replay_close(it) }
        handle = null
    }

    override fun begin() = check(replay_begin(db()) == 0)
    override fun commit() = check(replay_commit(db()) == 0)
    override fun rollback() {
        val connection = db()
        val status = replay_rollback(connection)
        if (status != 0) {
            // A connection with an unresolved transaction cannot serve the next edit.
            handle = null
            val closeStatus = replay_close(connection)
            error("RDB rollback failed ($status, close $closeStatus)")
        }
    }
    override fun execute(sql: String) = check(replay_exec(db(), sql) == 0)
    override fun <T> query(sql: String, read: (ReplayRow) -> T): List<T> {
        val cursor = checkNotNull(replay_query(db(), sql))
        return try {
            val count = replay_count(cursor)
            check(count >= 0)
            val row = object : ReplayRow {
                override fun long(column: Int) = memScoped {
                    val value = alloc<LongVar>()
                    check(replay_long(cursor, column, value.ptr) == 0)
                    value.value
                }
                override fun text(column: Int): String {
                    val bytes = checkNotNull(replay_text(cursor, column))
                    return try { bytes.reinterpret<ByteVar>().toKString() } finally { free(bytes) }
                }
            }
            List(count) {
                check(replay_next(cursor) == 0)
                read(row)
            }
        } finally { replay_destroy(cursor) }
    }
}

internal fun collectionStore(name: String, path: String, retainCorrupt: Boolean):
    com.xjtu.toolbox.platform.KeyValueStore {
    val format = com.xjtu.toolbox.platform.CollectionRows.layout(name)
        ?: return com.xjtu.toolbox.platform.FileStore(path, retainCorrupt, storeName = name)
    val legacy = com.xjtu.toolbox.platform.FileStore(path, retainCorrupt, storeName = name, notifyObserver = false)
    val partition = com.xjtu.toolbox.auth.casSha256(name.encodeToByteArray()).toHexString()
    val onWrite: (() -> Unit)? = if (com.xjtu.toolbox.platform.isWrittenAtExcludedStore(name)) {
        null
    } else {
        { com.xjtu.toolbox.platform.notifyKeyValueStoreWrite(name) }
    }
    return RowDocuments(ReplayRdb(partition, collection = true), legacy, format).withWriteObserver(onWrite)
}
