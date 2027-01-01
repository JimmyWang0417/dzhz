package com.xjtu.toolbox.library

import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.inbox.refreshInboxBooking
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class MobileLibraryTest {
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
