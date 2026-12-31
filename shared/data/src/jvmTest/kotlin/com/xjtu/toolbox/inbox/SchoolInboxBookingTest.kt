package com.xjtu.toolbox.inbox

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Clock

class SchoolInboxBookingTest {
    private class Memory : SchoolInboxStorage {
        val todos = mutableMapOf<String, List<InboxItem>>()
        override fun schoolFetchedAt(account: String?) = 0L
        override fun schoolFailedAt(account: String?) = 0L
        override fun setSchoolFailedAt(at: Long, account: String?) = Unit
        override fun post(items: List<InboxItem>, account: String?) = Unit
        override fun setSchoolFetchedAt(at: Long, account: String?) = Unit
        override fun setTodos(category: String, items: List<InboxItem>, account: String?) { todos[category] = items }
        override fun todos(category: String, account: String?) = todos[category].orEmpty()
    }

    private val store = Memory()
    private val core = SchoolInboxCore(store, Clock.System)
    private val booked get() = store.todos[InboxCategories.BOOKING].orEmpty().map { it.source }

    private fun refresh(bookings: Int?, bus: Int?) = runBlocking {
        core.refresh({ endpoint ->
            val total = when (endpoint) {
                SchoolInboxEndpoint.BOOKINGS -> bookings
                SchoolInboxEndpoint.BUS -> bus
                else -> 0
            }
            if (total == null) SchoolInboxResponse(502, "") else SchoolInboxResponse(200, """{"data":{"total":$total,"list":[]}}""")
        }, "a")
    }

    @Test
    fun `一边查失败：它上次的预约留着，查成功的那边照样更新`() {
        refresh(bookings = 1, bus = 1)
        assertEquals(listOf("预约中心", "校车"), booked)
        refresh(bookings = 0, bus = null)
        assertEquals(listOf("校车"), booked)
        refresh(bookings = 1, bus = 0)
        assertEquals(listOf("预约中心"), booked)
        refresh(bookings = null, bus = null)
        assertEquals(listOf("预约中心"), booked)
    }
}
