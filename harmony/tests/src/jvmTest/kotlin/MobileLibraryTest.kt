package com.xjtu.toolbox.library

import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.inbox.refreshInboxBooking
import com.xjtu.toolbox.notification.AutoQuietPolicy
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class MobileLibraryTest {
    @Test fun deskConfirmationAndBookingUseTheSameEpoch() {
        val minute = 60_000L
        val askedAt = 20_000L * 24 * 60 * minute // 08:00 in the campus time zone
        val observedAt = askedAt + 500L
        val seat = LibrarySeatFact("A1", "A", "已预约", emptyList(), observedAt)
        assertTrue(LibraryBookingOrder.accepts(askedAt, 0L, 0L, observedAt))
        fun until(at: Long, confirmed: Long) = AutoQuietPolicy.bulletinUntil(true, false, at, null, seat, confirmed)
        assertEquals(askedAt + 90 * minute, until(observedAt, askedAt))
        assertNull(until(observedAt, 12 * minute)) // Device uptime is not a confirmation.
        assertNull(until(askedAt + 90 * minute, askedAt))
    }

    @Test fun supersededVerificationReportsUnverifiedWithoutResubmittingOrCancelling() = runBlocking<Unit> {
        val base = LibraryPages.BASE_URL
        val empty = "<html><body><p>" + "占位".repeat(30) + "</p>您暂无座位预约</body></html>"
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        val order = KtorBookingHistoryOrder()
        val saved = mutableListOf<Long>()
        var writes = 0
        val service = LibraryService.observingBookings(
            exchange = { request ->
                if (request.mode == LibraryRequest.Mode.CHANGE) {
                    writes++
                    LibraryResponse(request.url, 302, "") { if (it == "Location") "$base/my/" else null }
                } else {
                    if (writes > 0 && entered.complete(Unit)) release.await()
                    LibraryResponse(request.url, 200, empty)
                }
            },
            begin = {
                val ticket = order.begin()
                val observer: (String, String, MyBookingInfo?) -> Unit = { _, _, _ ->
                    if (!order.accept(ticket)) throw LibraryBookingQuery.Superseded()
                    saved += ticket
                }
                observer
            },
        )
        val action = async { service.bookSeat("A01", "north2east") }
        try {
            kotlinx.coroutines.withTimeout(5_000) { entered.await() }
            assertNull(service.fetchMyBooking().getOrThrow())
        } finally {
            release.complete(Unit)
        }
        val result = action.await()
        assertTrue(result.success)
        assertFalse(result.verified)
        assertEquals(1, writes)
        assertEquals(listOf(2L), saved)
        assertNull(service.fetchMyBooking().getOrThrow())
        assertEquals(listOf(2L, 3L), saved)

        val cancelled = LibraryService({ LibraryResponse(it.url, 200, empty) }, { _, _, _ ->
            throw CancellationException("real cancellation")
        })
        assertFailsWith<CancellationException> { cancelled.fetchMyBooking() }
    }

    @Test fun earlierHomeReadCannotClearPendingLibraryRefresh() {
        val order = KtorBookingHistoryOrder()
        val before = order.lastAction
        order.acted()
        order.publishHome(before) { fail("stale tile") }
        assertTrue(order.needsHomeRefresh)
        var updated = false
        order.publishHome(order.lastAction) { updated = true }
        assertTrue(updated)
        assertFalse(order.needsHomeRefresh)
    }

    @Test fun capturesBookingObserverBeforeReadingAndDiscardsLateHistory() = runBlocking {
        val empty = "<html><body><p>" + "占位".repeat(30) + "</p>您暂无座位预约</body></html>"
        val firstRead = kotlinx.coroutines.CompletableDeferred<Unit>()
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        val order = KtorBookingHistoryOrder()
        val saved = mutableListOf<Long>()
        val service = LibraryService.observingBookings(
            exchange = {
                if (firstRead.complete(Unit)) release.await()
                LibraryResponse(LibraryPages.BASE_URL + "/my/", 200, empty)
            },
            begin = {
                val ticket = order.begin()
                val observer: (String, String, MyBookingInfo?) -> Unit = { _, _, _ ->
                    if (order.accept(ticket)) saved += ticket
                }
                observer
            },
        )
        val slow = async { service.fetchMyBooking().getOrThrow() }
        firstRead.await()
        try {
            assertNull(service.fetchMyBooking().getOrThrow())
        } finally {
            release.complete(Unit)
        }
        assertNull(slow.await())
        assertEquals(listOf(2L), saved)
        assertNull(service.silentReader().fetchMyBooking().getOrThrow())
        val third = order.begin()
        assertEquals(3L, third)
        order.acted()
        assertFalse(order.accept(third))
        assertFalse(order.isCurrent(2L))
        assertTrue(order.accept(order.begin()))
    }

    @Test fun plansShareCacheUntilSevenDaysAndDoNotCrossSessionAfterLogout() = runBlocking {
        val root = Files.createTempDirectory("plans").toFile()
        try {
            var now = 0L
            var current = true
            val paths = mutableListOf<String>()
            val picture = byteArrayOf(-1, -40, 1, 2, 3)
            val cache = LibraryPlanCache({ root.path }, { 0L }, { now })
            val api = LibraryService(exchange = {
                assertEquals(LibraryRequest.Mode.IMAGE, it.mode)
                paths += it.url.substringAfterLast('/')
                LibraryResponse(it.url, 200, "", picture)
            })
            val source = AppLibrarySource(api, cache, this) { current }
            assertContentEquals(picture, source.planBase("room"))
            assertContentEquals(picture, File(root, "library_plan/room.jpg").readBytes())
            now = 7L * 24 * 3600 * 1000 - 1
            assertContentEquals(picture, source.planBase("room"))
            assertEquals(listOf("room.jpg"), paths)
            now++
            assertContentEquals(picture, source.planBase("room"))
            assertEquals(4, source.planTiles("room").size)
            assertEquals(listOf("room.jpg","room.jpg","room-book.jpg","room-inside.jpg","room-leave.jpg","blanket.jpg"), paths)
            assertNull(source.planBase("../room"))
            current = false
            assertFailsWith<AccountSwitchedException> { source.planBase("room") }
            assertEquals(6, paths.size)
        } finally {
            root.deleteRecursively()
        }
        Unit
    }

    @Test fun failureAndCancellationNeverClearSeatTasks() = runBlocking {
        var published = 0
        refreshInboxBooking({ Result.failure(IllegalStateException("unknown page")) }) { published++ }
        assertFailsWith<CancellationException> {
            refreshInboxBooking({ Result.failure(CancellationException()) }) { published++ }
        }
        assertFailsWith<AccountSwitchedException> {
            refreshInboxBooking({ throw AccountSwitchedException("") }) { published++ }
        }
        assertEquals(0, published)
        refreshInboxBooking({ Result.success(null) }) { assertNull(it); published++ }
        assertEquals(1, published)
    }
}
