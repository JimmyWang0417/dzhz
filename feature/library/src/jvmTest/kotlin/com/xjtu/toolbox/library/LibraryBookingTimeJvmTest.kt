package com.xjtu.toolbox.library

import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.viewModelScope
import com.xjtu.toolbox.demo.DemoLibrarySource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock

/** 页面往外报的时刻：宿主靠它和操作时刻认出哪份预约是旧的。 */
class LibraryBookingTimeJvmTest {
    private val demo = DemoLibrarySource(Clock.System)
    private val booking = MyBookingInfo("A02", "东区", "使用中", mapOf("中途离开" to "leave"))
    private fun now() = Clock.System.now().toEpochMilliseconds()

    @Test
    fun bookingCarriesTheTimeItWasAskedFor() {
        val asked = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        val source = object : LibrarySource by demo {
            override suspend fun myBooking(): Result<MyBookingInfo?> {
                asked.complete(Unit)
                answer.await()
                return Result.success(booking)
            }
        }
        withViewModel(source) { vm, _ ->
            asked.await()
            delay(30)
            val answeredAt = now()
            answer.complete(Unit)
            snapshotFlow { vm.myBookingKnown }.first { it }
            assertTrue(vm.myBookingAt < answeredAt, "报成拿到结果的时刻，会把期间别处更晚的结果压下去")
        }
    }

    /** 刷新被记成操作的话，正在进行的其他查询会全部作废。 */
    @Test
    fun refreshingIsNotAnActionButLeavingIs() {
        val waiting = booking.copy(statusText = "已预约", actionUrls = mapOf("中途离开" to "leave"))
        val source = object : LibrarySource by demo {
            override suspend fun myBooking(): Result<MyBookingInfo?> = Result.success(waiting)
            override suspend fun action(actionUrl: String) = BookResult(true, "ok")
        }
        withViewModel(source) { vm, actedAt ->
            snapshotFlow { vm.myBookingKnown && !vm.isLoading }.first { it }
            val first = vm.myBookingAt
            delay(5)
            vm.refreshMyBooking()
            snapshotFlow { vm.myBookingAt }.first { it > first }
            assertEquals(emptyList(), actedAt)

            vm.executeAction("中途离开", "leave")
            snapshotFlow { vm.isBooking }.first { !it }
            val acted = actedAt.single()
            // 操作之后页面自己查到的那份不能被刚记下的操作时刻挡掉
            assertTrue(LibraryBookingOrder.accepts(vm.myBookingAt, acceptedAt = first, actedAt = acted, now = now()))
        }
    }

    private fun withViewModel(source: LibrarySource, block: suspend (LibraryViewModel, List<Long>) -> Unit) = runBlocking {
        withTimeout(10_000) {
            withContext(Dispatchers.Main) {
                val actedAt = mutableListOf<Long>()
                val vm = LibraryViewModel(source, demo = true, onActed = { actedAt += now() })
                try {
                    block(vm, actedAt)
                } finally {
                    vm.viewModelScope.cancel()
                }
            }
        }
    }
}
