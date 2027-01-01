package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.platform.SnapshotTransaction
import kotlin.test.*

class SnapshotTransactionTest {
    private var disk = mapOf("read" to "1")
    private var locks = 0
    private var writes = 0
    private var descriptor = 4
    private var failRead = false
    private var failWrite = false
    private fun store() = SnapshotTransaction(
        { emptyMap() },
        reload = { check(locks == 1 && !failRead); disk },
        persist = { next, commit -> check(locks == 1 && !failWrite); commit(); writes++; disk = next },
        acquire = {
            locks += if (descriptor >= 0) 1 else 0
            descriptor
        },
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

    @Test fun directEditsPreserveExternalWritesAndSkipNoOps() {
        val first = store()
        val second = store()
        assertTrue(first.data.isEmpty())
        second.edit { put("external", "value") }
        assertTrue(first.editIfChanged { put("local", "value") })
        assertFalse(second.editIfChanged { put("local", "value") })
        assertEquals(mapOf("read" to "1", "external" to "value", "local" to "value"), disk)
        assertEquals(2, writes)
        failWrite = true
        assertFailsWith<IllegalStateException> { first.edit { clear() } }
        assertEquals(disk, first.data)
        assertEquals(0, locks)
    }

    @Test fun sessionOnlyEditsNeverOpenAFileOrReloadOverPendingKeys() {
        val memory = SnapshotTransaction(
            initial = { emptyMap() }, reload = { error("reload") }, persist = { _, _ -> error("persist") },
            acquire = { error("lock") }, release = { error("release") }, memoryOnly = true,
        )
        memory.edit { put("a", "1") }
        memory.edit { put("b", "2") }
        assertEquals(mapOf("a" to "1", "b" to "2"), memory.data)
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

    @Test fun erasingUnreadableDataUsesTheSameLockAndDoesNotRewriteTheFile() {
        val store = store()
        store.fresh { assertEquals(disk, store.data) }
        failRead = true
        store.erasePartition {
            assertEquals(1, locks)
            disk = emptyMap()
        }
        assertTrue(store.data.isEmpty())
        assertEquals(0, writes)
        assertEquals(0, locks)
        failRead = false
        store.fresh { assertTrue(store.data.isEmpty()) }
    }

    @Test fun failedOrNestedEraseDoesNotPublishEmptyDataAndCanBeRetried() {
        val store = store()
        store.fresh {
            assertFailsWith<IllegalStateException> { store.erasePartition { fail("nested") } }
        }
        descriptor = -1
        assertFailsWith<IllegalStateException> { store.erasePartition { fail("no lock") } }
        descriptor = 5
        assertFailsWith<IllegalStateException> { store.erasePartition { error("unlink") } }
        assertEquals(disk, store.data)
        assertEquals(0, locks)
        store.erasePartition { disk = emptyMap() }
        assertTrue(store.data.isEmpty())
        assertEquals(0, locks)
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
