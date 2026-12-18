package com.xjtu.toolbox.library

import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.inbox.refreshInboxBooking
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class MobileLibraryTest {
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
            val source = MobileLibrarySource(api, this, Dispatchers.Unconfined, cache) { current }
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
