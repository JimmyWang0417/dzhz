package com.xjtu.toolbox.harmony

import kotlin.test.*

class SnapshotTransactionTest {
    private var disk = mapOf("read" to "1")
    private var locks = 0
    private var writes = 0
    private var descriptor = 4
    private var failRead = false
    private var failWrite = false
    private fun store() = SnapshotTransaction(
        emptyMap(),
        reload = { check(locks == 1 && !failRead); disk },
        persist = { check(locks == 1 && !failWrite); writes++; disk = it },
        acquire = { if (descriptor >= 0) locks++; descriptor },
        release = { assertEquals(descriptor, it); locks-- },
    )

    @Test fun staleOwnerRereadsUnderLockAndCommitsAllKeysOnce() {
        val first = store()
        val second = store()
        first.fresh { first.edit { put("read", "2") } }
        second.fresh {
            assertEquals("2", second.data["read"])
            second.edit { put("new", "3") }
            second.fresh { second.edit { put("cursor", "4") } }
            assertEquals(1, writes)
        }
        assertEquals(2, writes)
        first.fresh { assertEquals(mapOf("read" to "2", "new" to "3", "cursor" to "4"), first.data) }
        assertEquals(0, locks)
        assertEquals(2, writes)
    }

    @Test fun lockOrReadFailureNeverExecutesTheEdit() {
        val store = store()
        descriptor = -1
        assertFailsWith<IllegalStateException> { store.fresh { fail("lock failed") } }
        descriptor = 7
        failRead = true
        assertFailsWith<IllegalStateException> { store.fresh { fail("read failed") } }
        assertEquals(0, locks)
        assertEquals(0, writes)
    }

    @Test fun interruptedOrFailedWriteRollsBackAndAllowsRetry() {
        val store = store()
        assertFailsWith<kotlinx.coroutines.CancellationException> {
            store.fresh {
                store.edit { clear() }
                throw kotlinx.coroutines.CancellationException()
            }
        }
        assertEquals(disk, store.data)
        failWrite = true
        assertFailsWith<IllegalStateException> { store.fresh { store.edit { clear() } } }
        assertEquals(mapOf("read" to "1"), store.data)
        assertEquals(0, locks)
        failWrite = false
        store.fresh { store.edit { put("read", "2") } }
        assertEquals("2", disk["read"])
    }
}
