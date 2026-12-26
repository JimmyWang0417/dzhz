package com.xjtu.toolbox.notification

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate

class NoticeDeltaTest {
    private val today = LocalDate(2026, 10, 21)
    private val source = NotificationSource.JWC
    private fun item(id: String, day: Int) = Notification(id, "https://example.invalid/$id", source,
        date = LocalDate(2026, 10, day))

    @Test
    fun failedFirstFetchDoesNotBaselineAServiceOrReplayItsHistoryOnRecovery() {
        val failed = noticeDelta(emptyList(), emptySet(), emptyList(), emptySet(), emptyMap(), today)
        assertTrue(failed.baselined.isEmpty())
        val recovery = noticeDelta(listOf(item("old", 1)), setOf(source), failed.seen, failed.baselined, failed.latestDates, today)
        assertTrue(recovery.fresh.isEmpty())
        assertTrue(source.name in recovery.baselined)
    }

    @Test
    fun anOldPinnedArticleDoesNotBecomeNewAfterItsLinkIsEvicted() {
        val delta = noticeDelta(listOf(item("pinned", 1), item("new", 21)), setOf(source), emptyList(),
            setOf(source.name), mapOf(source to LocalDate(2026, 10, 20)), today)
        assertEquals(listOf("new"), delta.fresh.map { it.title })
        assertEquals(today, delta.latestDates[source])
    }

    /** 没写日期的公告：排在原来的位置，新出现时照样算新，但不能把水位推到今天、挡住别的新公告。 */
    @Test
    fun undatedArticleKeepsItsPlaceAndDoesNotMoveTheCutoff() {
        val undated = item("undated", 21).copy(dated = false)
        val page = listOf(item("a", 18), undated, item("b", 10)).settleUndated()
        assertEquals(listOf(18, 18, 10), page.map { it.date.day })
        assertEquals("日期不详", page[1].dateText)
        assertEquals(listOf(18, 18), listOf(undated, item("a", 18)).settleUndated().map { it.date.day })

        val first = noticeDelta(page, setOf(source), listOf("https://example.invalid/a", "https://example.invalid/b"),
            setOf(source.name), mapOf(source to LocalDate(2026, 10, 18)), today)
        assertEquals(listOf("undated"), first.fresh.map { it.title })
        assertEquals(LocalDate(2026, 10, 18), first.latestDates[source])
        val next = noticeDelta(listOf(item("c", 19)) + page, setOf(source), first.seen, first.baselined, first.latestDates, today)
        assertEquals(listOf("c"), next.fresh.map { it.title })
    }

    @Test
    fun sameDayNewLinksAreKeptAndRepeatedPollingIsQuiet() {
        val first = noticeDelta(listOf(item("new", 21)), setOf(source), emptyList(),
            setOf(source.name), mapOf(source to today), today)
        assertEquals(1, first.fresh.size)
        val again = noticeDelta(listOf(item("new", 21)), setOf(source), first.seen,
            first.baselined, first.latestDates, today)
        assertTrue(again.fresh.isEmpty())
    }

    @Test
    fun legacyLinkOnlyStateRecoversTheDateWatermarkAndSourcesAreIndependent() {
        val known = item("known", 20)
        val delta = noticeDelta(listOf(known, item("old", 1), item("new", 21)), setOf(source), listOf(known.link),
            setOf(source.name), emptyMap(), today)
        assertEquals(listOf("new"), delta.fresh.map { it.title })
        assertTrue(NotificationSource.GS.name !in delta.baselined)
    }

    @Test
    fun linksSeenAgainMoveToTheEndSoTruncationDropsTheStalestFirst() {
        val current = item("current", 21)
        val delta = noticeDelta(listOf(current), setOf(source), listOf(current.link, "https://example.invalid/stale"),
            setOf(source.name), mapOf(source to today), today)
        assertTrue(delta.fresh.isEmpty())
        assertEquals(listOf("https://example.invalid/stale", current.link), delta.seen)
    }
}
