package com.xjtu.toolbox.sports

import android.app.Application
import com.xjtu.toolbox.fitness.*
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SportsWriteStoreTest {
    @Test fun corruptAndUnknownVersionJournalsCanOnlyReleaseTheExactAccountSnapshot() {
        val firstJournal = SportsWriteJournal().apply { write("synthetic corrupt bytes") }
        val other = SportsWriteStore(SportsWriteJournal().apply { write("synthetic corrupt bytes") })
        val first = SportsWriteStore(firstJournal)
        val snapshot = requireNotNull(first.read())
        assertEquals("unknown", snapshot.kind)
        assertTrue(snapshot.attempt.startsWith("corrupt:"))
        assertFalse(other.clear(snapshot))
        firstJournal.write("""{"version":99,"kind":"unsupported-operation"}""")
        assertFalse(first.clear(snapshot))
        val replacement = requireNotNull(first.read())
        assertTrue(first.clear(replacement))
        assertNull(first.read())
        assertNotNull(other.read())
    }

    @Test fun unreadableOrUnwritableStorageCannotBeSilentlyReleased() {
        val unreadable = SportsWriteStore(object : SportsWriteJournal() {
            override fun read(): String = throw IOException("synthetic read failure")
        })
        assertFalse(unreadable.clear(requireNotNull(unreadable.read())))
        val unwritable = SportsWriteStore(object : SportsWriteJournal() {
            override fun read(): String = "corrupt bytes"
            override fun write(text: String) { throw IOException("synthetic write failure") }
        })
        val snapshot = requireNotNull(unwritable.read())
        assertThrows(IOException::class.java) { unwritable.clear(snapshot) }
        assertEquals(snapshot, unwritable.read())
    }

    @Test fun restoredJournalOnlyOffersManualReviewOnRelevantPages() {
        val journal = SportsWriteJournal()
        val store = SportsWriteStore(journal)
        val pending = PendingSportsWrite("course", "course", "term", before = "false")
        store.save(pending)
        assertEquals(pending, SportsWriteStore(journal).read())
        val mine = SportsPage.Courses(SportsCourses(emptyList(), "term", emptyList()))
        assertTrue(pending.canReview(SportsDestination.Courses("term", SportsCourseList.MINE), mine))
        assertFalse(pending.canReview(SportsDestination.Notices(), SportsPage.Notices(emptyList())))
        store.save(null)
        assertNull(SportsWriteStore(journal).read())
    }

    @Test fun retiredBookingAndExemptionJournalsNoLongerBlockCourses() {
        val journal = SportsWriteJournal().apply {
            write("""{"kind":"book","id":"class","date":"2026-12-05","time":"10:00","appointment":"a","attempt":"x"}""")
        }
        assertNull(SportsWriteStore(journal).read())
        assertEquals("null", journal.read())
        journal.write("""{"kind":"exemption","term":"2026","previousIds":["r"],"attempt":"y"}""")
        assertNull(SportsWriteStore(journal).read())
        assertEquals("null", journal.read())
    }

    @Test fun unrelatedCourseDetailCannotOfferManualReview() {
        val pending = PendingSportsWrite("favorite", "course", "term")
        val page = SportsPage.Course(CampusSportsViewModelTest.FakeSource().detail)
        assertTrue(pending.canReview(SportsDestination.Course("course", "term"), page))
        assertFalse(pending.canReview(SportsDestination.Course("other", "term"), page))
        assertFalse(pending.canReview(SportsDestination.Course("course", "other"), page))
    }

    @Test fun failedAtomicReplacementDoesNotPublishAClearToNewStoreInstances() {
        val folder = java.nio.file.Files.createTempDirectory("sports-journal-").toFile()
        val file = java.io.File(folder, "pending.json")
        try {
            val pending = PendingSportsWrite("favorite", "course", "term", before = "false")
            SportsWriteStore(FileSportsWriteJournal(file)).save(pending)
            val failing = SportsWriteStore(FileSportsWriteJournal(file, replace = { _, _ -> throw IOException("synthetic disk failure") }))
            assertThrows(IOException::class.java) { failing.save(null) }
            assertEquals(pending, failing.read())
            assertEquals(pending, SportsWriteStore(FileSportsWriteJournal(file)).read())
            SportsWriteStore(FileSportsWriteJournal(file)).save(null)
            assertNull(SportsWriteStore(FileSportsWriteJournal(file)).read())
            assertTrue(folder.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
        } finally { folder.deleteRecursively() }
    }

    @Test fun twoPageInstancesCannotOverwriteEachOthersUnresolvedWrite() {
        val journal = SportsWriteJournal()
        val first = SportsWriteStore(journal)
        val second = SportsWriteStore(journal)
        val original = PendingSportsWrite("favorite", "first", "term", before = "false", attempt = "attempt-1")
        val competing = PendingSportsWrite("favorite", "second", "term", before = "false", attempt = "attempt-2")
        assertNull(first.begin(original))
        assertEquals(original, second.begin(competing))
        assertEquals(original, first.read())
        assertFalse(second.clear(competing))
        assertFalse(second.clear(original))
        assertTrue(first.finish(original, clear = true))
        assertNull(second.read())
    }

    @Test fun staleReviewCannotClearALaterIdenticalBusinessAttempt() {
        val journal = SportsWriteJournal()
        val store = SportsWriteStore(journal)
        val old = PendingSportsWrite("favorite", "course", "term", before = "false", attempt = "attempt-old")
        val newer = old.copy(attempt = "attempt-new")
        assertNull(store.begin(old))
        assertTrue(store.finish(old, clear = true))
        assertNull(store.begin(newer))
        assertFalse(store.clear(old))
        assertEquals(newer, store.read())
        assertTrue(store.finish(newer, clear = true))
    }

    @Test fun separateFileStoresProtectAnExecutingAttemptUntilItsOwnerFinishes() {
        val folder = java.nio.file.Files.createTempDirectory("sports-executing-").toFile()
        try {
            val file = java.io.File(folder, "pending.json")
            val first = SportsWriteStore(FileSportsWriteJournal(file))
            val second = SportsWriteStore(FileSportsWriteJournal(file))
            val pending = PendingSportsWrite("favorite", "course", "term", before = "false", attempt = "live")
            assertNull(first.begin(pending))
            assertTrue(second.isExecuting(pending))
            assertFalse(second.clear(pending))
            first.finish(pending)
            assertFalse(second.isExecuting(pending))
            assertEquals(pending, second.read())
            assertTrue(second.clear(pending))
        } finally { folder.deleteRecursively() }
    }

    @Test fun aClearedFileDoesNotResurrectALegacyPreferenceJournal() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val account = "legacy-journal-test"
        val name = "sports_pending_write${com.xjtu.toolbox.account.AccountContext.suffixFor(account)}"
        context.getSharedPreferences(name, android.content.Context.MODE_PRIVATE).edit()
            .putString("pending", """{"kind":"favorite","id":"course","term":"term","before":"false"}""").commit()
        val store = SportsWriteStore.forAccount(context, account)
        assertNotNull(store.read())
        store.save(null)
        assertNull(SportsWriteStore.forAccount(context, account).read())
    }

    @Test fun restoredAttemptIsUncertainAndFailedFinishKeepsTheJournalRecoverable() {
        val folder = java.nio.file.Files.createTempDirectory("sports-restored-").toFile()
        try {
            val file = java.io.File(folder, "pending.json")
            val pending = PendingSportsWrite("favorite", "course", "term", before = "false", attempt = "restored")
            SportsWriteStore(FileSportsWriteJournal(file)).save(pending)
            val restored = SportsWriteStore(FileSportsWriteJournal(file))
            assertFalse(restored.isExecuting(pending))
            assertEquals(pending, restored.read())
            assertTrue(restored.clear(pending))
            var failReplacement = false
            val failing = SportsWriteStore(FileSportsWriteJournal(file, replace = { from, to ->
                if (failReplacement) throw IOException("synthetic disk failure")
                java.nio.file.Files.move(from.toPath(), to.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            }))
            assertNull(failing.begin(pending))
            failReplacement = true
            assertThrows(IOException::class.java) { failing.finish(pending, clear = true) }
            assertFalse(restored.isExecuting(pending))
            assertEquals(pending, restored.read())
            assertTrue(restored.clear(pending))
        } finally { folder.deleteRecursively() }
    }
}
