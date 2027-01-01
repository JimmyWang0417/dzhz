package com.xjtu.toolbox.sports

import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import com.xjtu.toolbox.fitness.CampusSportsSource
import com.xjtu.toolbox.fitness.FitnessSource
import com.xjtu.toolbox.platform.ProcessSnapshotStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CampusSportsControllerTest {
    private class Journal : ProcessSnapshotStore {
        var raw: String? = null
        var failPublish = false
        override fun <T> withFreshSnapshot(block: () -> T): T {
            val before = raw
            val result = block()
            if (failPublish) {
                raw = before
                error("publish failed")
            }
            return result
        }
        override fun getString(key: String) = raw
        override fun putString(key: String, value: String?) { raw = value }
        override fun contains(key: String) = raw != null
        override fun clear() { raw = null }
        override fun remove(key: String) = clear()
        override fun getBoolean(key: String, default: Boolean) = default
        override fun putBoolean(key: String, value: Boolean) = error("unused")
        override fun getInt(key: String, default: Int) = default
        override fun putInt(key: String, value: Int) = error("unused")
        override fun getStringSet(key: String): Set<String>? = null
        override fun putStringSet(key: String, value: Set<String>) = error("unused")
    }

    private class Host : CampusSportsHost {
        var enrollYearReads = 0
        var sportsReads = 0
        override val accountKey = "fixture"
        override val onBack: () -> Unit = {}
        override val fitness: FitnessSource get() = error("unused")
        override val sports: CampusSportsSource
            get() {
                sportsReads++
                error("request should have been cancelled")
            }
        override suspend fun loadEnrollYear(): Int {
            enrollYearReads++
            throw CancellationException("left page")
        }
    }

    private val attempt = PendingCampusSportsWrite("favorite", id = "course", term = "term", attempt = "first")

    @Test
    fun failedPublicationDoesNotLeaveAnExecutingWrite() {
        val journal = Journal()
        val store = CampusSportsWriteStore("publish", journal)
        journal.failPublish = true
        assertFailsWith<IllegalStateException> { store.begin(attempt) }
        assertFalse(store.isExecuting(attempt))
        journal.failPublish = false
        assertNull(store.begin(attempt))
        assertTrue(store.finish(attempt, clear = true))
        assertNull(store.read())
    }

    @Test
    fun finishAndRecoveryAreBoundToTheExactRecord() {
        val journal = Journal()
        val store = CampusSportsWriteStore("guard", journal)
        assertNull(store.begin(attempt))
        assertFalse(store.finish(attempt.copy(attempt = "other"), clear = true))
        assertTrue(store.isExecuting(attempt))
        journal.raw = "{invalid"
        assertFalse(store.finish(attempt, clear = true))
        val first = assertNotNull(store.read())
        assertEquals("unknown", first.kind)
        assertEquals(64, first.attempt.removePrefix("corrupt:").length)
        journal.raw = "{different"
        assertFalse(store.clear(first))
        assertTrue(store.clear(assertNotNull(store.read())))
        assertNull(store.read())
    }

    @Test
    fun cancellationDuringEnrollmentLookupStopsWorkAndUsesLatestHost() = runTest {
        val initial = Host()
        val latest = Host()
        var host = initial
        val controller = CampusSportsController({ host }, CampusSportsWriteStore("run", Journal()), this)
        host = latest
        controller.open(CampusSportsDest.Run())
        testScheduler.runCurrent()
        assertEquals(0, initial.enrollYearReads)
        assertEquals(1, latest.enrollYearReads)
        assertEquals(0, latest.sportsReads)
        assertFalse(controller.state.loading)
        assertNull(controller.state.error)
    }

    @Test
    fun changingFromKnownToCorruptPendingWriteInvalidatesRecoveryState() = runTest {
        val journal = Journal()
        val store = CampusSportsWriteStore("recover", journal)
        assertNull(store.begin(attempt))
        store.finish(attempt)
        val host = Host()
        val controller = CampusSportsController({ host }, store, this)
        val observed = mutableListOf<Boolean>()
        backgroundScope.launch { snapshotFlow { controller.canRecoverUnknownWrite }.collect { observed += it } }
        testScheduler.runCurrent()
        journal.raw = "{broken"
        controller.load()
        Snapshot.sendApplyNotifications()
        testScheduler.runCurrent()
        assertEquals(listOf(false, true), observed)
        assertTrue(controller.writeUncertain)
    }
}
