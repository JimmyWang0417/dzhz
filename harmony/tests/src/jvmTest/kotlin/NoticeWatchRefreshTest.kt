package com.xjtu.toolbox.notification

import com.xjtu.toolbox.home.HomeRefreshPolicy
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.*

class NoticeWatchRefreshTest {
    private val jwc = NotificationSource.JWC
    private val other = NotificationSource.OA
    private val date = LocalDate(2026, 10, 1)
    private val state = NoticeWatchState(keyValueStore("test_notice_watch_mobile").also { it.clear() })
    private var now = 42L
    private var last = 0L
    private var titles = emptyList<String>()
    private val posted = mutableListOf<String>()
    private val watcher = NoticeWatchRefresh(state, { last }, { titles }, { last = it }, { titles = it }, { now })
    private fun page(id: String, source: NotificationSource = jwc) =
        NotificationPage(listOf(Notification(id, "https://example.invalid/$id", source, date = date)), false)
    private suspend fun poll(force: Boolean = false, current: Boolean = true, read: suspend (NotificationSource) -> NotificationPage) =
        watcher.refresh(force, { if (current) it() }, { items -> posted += items.map { it.title } }, read = read)

    @Test fun firstPageIsBaselineThenOnlyFreshNoticesArePosted() = runTest {
        assertEquals("old", poll { page("old") }.newestTitle)
        assertTrue(posted.isEmpty())
        now += HomeRefreshPolicy.NOTICES_MS - 1
        assertTrue(poll { fail("too early") }.usedCache)
        now++
        assertEquals(1, poll { page("new") }.newCount)
        assertEquals(0, poll(true) { page("new") }.newCount)
        assertEquals(listOf("new"), posted)
    }

    @Test fun failedSourcesKeepTheirOwnCursorAndAllFailedPreservesCache() = runTest {
        state.setSources(setOf(jwc, other))
        val failed = NotificationPage(emptyList(), false, failed = true)
        poll { if (it == jwc) page("one") else failed }
        assertEquals(setOf(jwc.name), state.baselinedSources())
        assertEquals(listOf("${jwc.displayName} · one"), titles)
        now++
        assertTrue(poll(true) { failed }.usedCache)
        assertEquals(42L, last)
        poll(true) { if (it == jwc) page("two") else page("old", other) }
        assertEquals(listOf("two"), posted)
        state.setSources(emptySet())
        poll { fail("no selected source") }
        assertTrue(titles.isEmpty())
    }

    @Test fun cancelledOrStaleWorkNeverAdvancesTheCursor() = runTest {
        poll { page("one") }
        now++
        poll(true, current = false) { page("two") }
        assertFailsWith<CancellationException> { poll(true) { throw CancellationException() } }
        assertFailsWith<IllegalStateException> {
            watcher.refresh(true, { it() }, { error("storage") }) { page("two") }
        }
        assertEquals(listOf("one"), titles)
        assertEquals(42L, last)
        assertTrue(posted.isEmpty())
        poll(true) { page("two") }
        assertEquals(listOf("two"), posted)
    }

    @Test fun changedSourcesInvalidateInFlightPage() = runTest {
        poll { state.setSources(setOf(other)); page("stale") }
        assertEquals(0L, last)
        assertTrue(state.baselinedSources().isEmpty())
        assertTrue(titles.isEmpty())
        poll { page("selected", it) }
        assertEquals(setOf(other.name), state.baselinedSources())
    }

    @Test fun sourceChangeRefreshesImmediatelyWithoutDiscardingExistingBaselines() = runTest {
        val prefs = keyValueStore("test_notice_source_change").also { it.clear() }
        val preferences = NoticeWatchState(prefs)
        fun lastSync() = prefs.getString("last_sync_at")?.toLongOrNull() ?: 0L
        val refresh = NoticeWatchRefresh(preferences, ::lastSync,
            saveSync = { prefs.putString("last_sync_at", it.toString()) }, now = { now })
        suspend fun load(force: Boolean = false, read: suspend (NotificationSource) -> NotificationPage) =
            refresh.refresh(force, { it() }, { rows -> posted += rows.map { it.title } }, read = read)

        load { page("jwc") }
        preferences.configure(setOf(jwc), "changed keywords", false)
        assertEquals("jwc", load { fail("same source") }.newestTitle)
        assertEquals(42L, lastSync())
        val late = load(true) {
            preferences.configure(setOf(other), "", false)
            page("stale")
        }
        assertTrue(late.titles.isEmpty())
        assertTrue(preferences.cachedTitles().isEmpty())
        assertEquals(NoticeWatchSchedule.Plan.PERIODIC_AND_INITIAL, NoticeWatchSchedule.plan(preferences, ::lastSync))
        assertEquals("oa", load { page("oa", it) }.newestTitle)
        assertTrue(posted.isEmpty())
        assertEquals(setOf(jwc.name, other.name), preferences.baselinedSources())
        preferences.setSources(setOf(jwc))
        assertEquals(1, load { page("new") }.newCount)
        assertEquals(listOf("new"), posted)
    }

    @Test fun twoIndependentRefreshersCannotPublishTheSameDeltaTwice() = runTest {
        poll { page("baseline") }
        now++
        val background = NoticeWatchRefresh(state, { last }, { titles }, { last = it }, { titles = it }, { now })
        val started = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val late = async {
            background.refresh(true, { it() }, { fail("duplicate commit") }, { _, _ -> fail("duplicate push") }) {
                started.complete(Unit)
                resume.await()
                page("fresh")
            }
        }
        started.await()
        assertEquals(1, poll(true) { page("fresh") }.newCount)
        resume.complete(Unit)
        assertTrue(late.await().usedCache)
        assertEquals(listOf("fresh"), posted)
        assertEquals(listOf("fresh"), titles)
    }

    @Test fun preferencesChangedAfterFetchDiscardOldBatchAndAllowRetry() = runTest {
        poll { page("baseline") }
        now++
        val stale = watcher.refresh(true, { commit -> state.setKeywords("other"); commit() },
            { fail("stale notification") }, { _, _ -> fail("stale notification") }) { page("new") }
        assertTrue(stale.usedCache)
        assertEquals(42L, last)
        var pushed = false
        watcher.refresh(true, { it() }, { items -> posted += items.map { it.title } },
            { batch, _ -> pushed = !batch?.toPush.isNullOrEmpty() }) { page("new") }
        assertFalse(pushed)
        assertEquals(listOf("new"), posted)
    }

    @Test fun overlappingRefreshUsesOneRequest() = runTest {
        var calls = 0
        val results = List(2) { async { poll { calls++; yield(); page("same") } } }.awaitAll()
        assertEquals(1, calls)
        assertEquals(1, results.count { it.usedCache })
    }
}
