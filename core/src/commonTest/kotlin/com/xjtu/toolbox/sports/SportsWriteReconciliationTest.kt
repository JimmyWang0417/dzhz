package com.xjtu.toolbox.sports

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SportsWriteReconciliationTest {
    private class Journal(override val coordinationKey: Any) : SportsWriteJournal() {
        var persisted: String? = null
        var unreadable = false
        override fun read(): String? {
            check(!unreadable)
            return persisted
        }
        override fun write(text: String) {
            check(!unreadable)
            persisted = text
        }
    }

    @Test
    fun twoPagesCannotSubmitWhileOneAttemptIsInProgress() {
        val journal = Journal("fixture-account")
        val first = SportsWriteStore(journal)
        val second = SportsWriteStore(journal)
        val selected = PendingSportsWrite("course", "c1", "t1", attempt = "attempt-1")
        assertNull(first.begin(selected))
        try {
            assertEquals(selected, second.begin(selected.copy(attempt = "attempt-2")))
            assertFalse(second.clear(selected))
        } finally {
            first.finish(selected)
        }
        assertEquals(selected, SportsWriteStore(journal).read())
    }

    @Test
    fun changingCorruptContentsInvalidatesAnOldRecoveryDialog() {
        val journal = Journal("corrupt-fixture")
        journal.persisted = "{broken"
        val store = SportsWriteStore(journal)
        val old = assertNotNull(store.read())
        assertEquals("unknown", old.kind)
        journal.persisted = "{changed"
        assertFalse(store.clear(old))
        assertTrue(store.clear(assertNotNull(store.read())))
        assertNull(store.read())
    }

    @Test
    fun anUnreadableJournalBlocksSubmissionAndCannotBeClearedInTheUi() {
        val journal = Journal("unreadable-fixture")
        journal.unreadable = true
        val store = SportsWriteStore(journal)
        val blocked = assertNotNull(store.read())
        assertEquals("unknown", blocked.kind)
        assertEquals(blocked, store.begin(PendingSportsWrite("favorite", "c1", attempt = "attempt-1")))
        assertFalse(store.clear(blocked))
    }

    @Test
    fun failedAcknowledgementLeavesAttemptForReconciliationAfterRestart() {
        val journal = Journal("failed-ack-fixture")
        val original = SportsWriteStore(journal)
        val pending = PendingSportsWrite("course", "fixture-course", "2026-2027-1", attempt = "first")
        assertNull(original.begin(pending))
        journal.unreadable = true
        assertFalse(original.finish(pending, clear = true))
        assertFalse(original.isExecuting(pending))
        journal.unreadable = false

        val restarted = SportsWriteStore(journal)
        assertEquals(pending, restarted.read())
        assertEquals(pending, restarted.begin(pending.copy(attempt = "second")))
        assertTrue(restarted.clear(pending))
        assertNull(SportsWriteStore(journal).read())
    }
}
