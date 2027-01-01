package com.xjtu.toolbox.library

import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.viewModelScope
import com.xjtu.toolbox.demo.DemoLibrarySource
import com.xjtu.toolbox.error.SessionExpiredFailure
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Clock

class LibraryFavoriteNavigationJvmTest {
    private val demo = DemoLibrarySource(Clock.System)
    private val second = "xingqing2floor"
    private val third = "xingqing3floor"
    private val secondArea = "$second-东区"

    @Test
    fun `收藏状态遇到登录错误时通知页面并停止后续区域请求`() = checkAuthExpiry {
        SeatResult.AuthError("expired")
    }

    @Test
    fun `收藏状态遇到会话过期异常时通知页面并停止后续区域请求`() = checkAuthExpiry {
        throw object : RuntimeException(), SessionExpiredFailure {}
    }

    private fun checkAuthExpiry(failure: () -> SeatResult) {
        val queries = mutableListOf<String>()
        val source = object : LibrarySource by demo {
            override suspend fun seats(areaCode: String): SeatResult {
                if (areaCode !in setOf("west3B", "north4west")) return demo.seats(areaCode)
                queries += areaCode
                return failure()
            }
        }
        withViewModel(source) { vm ->
            vm.readFavoriteAvailability(listOf(FavoriteSeat("west3B|038"), FavoriteSeat("north4west|126"))) { _, _ ->
                error("会话过期不应回报座位状态")
            }
            assertEquals(LibraryEvent.AuthExpired, vm.events.first())
            assertEquals(listOf("west3B"), queries)
        }
    }

    @Test
    fun `已加载的当前区域查不到收藏时立即提示`() = withViewModel(demo) { vm ->
        prepareSecondFloor(vm)
        vm.pickSeat(secondArea, "A99")
        assertEquals(false, assertNotNull(vm.bookingResult).success)
        assertNull(vm.confirmedPick)
    }

    @Test
    fun `先发出的楼层请求不能覆盖后点的收藏`() {
        val requested = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val source = object : LibrarySource by demo {
            override suspend fun areas(floorCode: String): Map<String, String> {
                if (floorCode == third) withContext(NonCancellable) {
                    requested.complete(Unit)
                    release.await()
                }
                return demo.areas(floorCode)
            }
        }
        withViewModel(source) { vm ->
            prepareSecondFloor(vm)
            vm.loadFloor(third, remember = false)
            requested.await()
            try {
                vm.pickSeat(secondArea, "A02")
                release.complete(Unit)
                val pick = snapshotFlow { vm.confirmedPick }.first { it != null }
                assertEquals("A02", pick?.seatId)
                assertEquals(second, vm.selectedFloorCode)
                assertEquals(secondArea, vm.selectedAreaCode)
            } finally {
                release.complete(Unit)
            }
        }
    }

    private suspend fun prepareSecondFloor(vm: LibraryViewModel) {
        snapshotFlow { vm.myBookingKnown && !vm.isLoading }.first { it }
        vm.loadFloor(second, preferArea = secondArea, remember = false)
        snapshotFlow { !vm.isLoading && vm.selectedAreaCode == secondArea }.first { it }
        vm.bookingResult = null
    }

    private fun withViewModel(source: LibrarySource, block: suspend (LibraryViewModel) -> Unit) {
        runBlocking {
            withTimeout(10_000) {
                withContext(Dispatchers.Main) {
                    val vm = LibraryViewModel(source, demo = true)
                    try {
                        block(vm)
                    } finally {
                        vm.viewModelScope.cancel()
                    }
                }
            }
        }
    }
}
