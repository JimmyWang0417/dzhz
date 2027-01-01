package com.xjtu.toolbox.notification

import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.noticeCardRoute
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.*

class NoticeCardTest {
    private val day = LocalDate(2026, 12, 31)
    private val source = NotificationSource.JWC
    private val items = (1..12).map { Notification("N$it", "https://example.test/$it", source, date = day) }

    @Test fun monthAndYearRollover() {
        val entry = NoticeCard.entries(items, false).first()
        assertEquals("今天", entry.dayLabel(day))
        assertEquals("昨天", entry.dayLabel(LocalDate(2027, 1, 1)))
        assertEquals("12/31", entry.dayLabel(LocalDate(2027, 1, 2)))
        assertEquals("", entry.copy(day = null).dayLabel(day))
    }

    @Test fun visibleRowsShareTitleAndRouteRules() {
        val entries = NoticeCard.entries(items, true)
        assertEquals(10, entries.size)
        assertEquals("${source.displayName} · N1", entries.first().title)
        assertEquals(AppRoute.Browser(items.first().link), entries.first().noticeCardRoute())
        val bad = NoticeCard.entries(listOf(items.first().copy(link = "file:///example")), false)
        assertEquals(AppRoute.Notification, bad.single().noticeCardRoute())
    }

    @Test fun selectedSourcesOnlyAndNoStaleRowReuse() = runTest {
        val store = keyValueStore("test_notice_form").also { it.clear() }
        val state = NoticeWatchState(store)
        state.configure(setOf(source), "unmatched keyword", false)
        var revision = 0
        val watcher = NoticeWatchRefresh(state, { 0 }, saveSync = {}, cardRevision = { (++revision).toString() })
        suspend fun load(current: Boolean) = watcher.refresh(true, { if (current) it() }, {}) {
            assertEquals(source, it)
            NotificationPage(items, false)
        }
        load(true)
        val card = NoticeWatchState(store).card()
        assertEquals(10, card.entries.size)
        val ref = card.reference(0)
        assertEquals(card.entries.first(), card.resolve(ref))
        load(false)
        assertEquals(card, state.card())
        load(true)
        assertEquals(AppRoute.Notification, state.card().resolve(ref).noticeCardRoute())
        assertNull(state.card().resolve(""))
        state.setSources(setOf(NotificationSource.OA))
        assertTrue(state.card().entries.isEmpty())
        state.setSources(emptySet())
        assertEquals("还没选要看的栏目", state.card().emptyTitle)
    }
}
