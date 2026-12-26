package com.xjtu.toolbox.venue

import com.xjtu.toolbox.cache.SavedPages
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VenueOrderCacheTest {
    private val order = OrderInfo("court", 1, "", 0.0, emptyList())

    @Test
    fun cancelledOrderIsRemovedFromRemindersBeforeFollowUpFetch() = runTest {
        val owner = "venue-cancel-test"
        val store = OrderStore()
        val pages = SavedPages(store)
        val anotherOrder = order.copy(orderId = "another-court")
        VenueOrderCache.save(pages, owner, listOf(order, anotherOrder))
        val syncedAt = VenueOrderCache.readForReminder(pages, owner)?.at
        val revision = VenueOrderCache.revision.value

        VenueOrderCache.cancel(pages, owner, order.orderId)

        val cancelled = VenueOrderCache.readForReminder(pages, owner)
        assertEquals(listOf(order.copy(status = 2), anotherOrder), cancelled?.value)
        assertEquals(syncedAt, cancelled?.at)
        val persisted = VenueOrderCache.read(SavedPages(store), awaitPageSettled = false)
        assertEquals(cancelled?.value, persisted?.value)
        assertEquals(syncedAt, persisted?.at)
        assertTrue(VenueOrderCache.revision.value > revision)

        // 取消前已发出的查询仍可能返回旧状态。
        VenueOrderCache.save(pages, owner, listOf(order))
        assertEquals(2, VenueOrderCache.readForReminder(pages, owner)?.value?.single()?.status)
    }

    @Test
    fun invalidationClearsOnlyTheDeletedAccountsMemoryAndCancellations() = runTest {
        val owner = "venue-delete-test"
        val store = OrderStore()
        val pages = SavedPages(store)
        val otherOwner = "venue-delete-other-test"
        val otherPages = SavedPages(OrderStore())
        VenueOrderCache.save(pages, owner, listOf(order))
        VenueOrderCache.cancel(pages, owner, order.orderId)
        VenueOrderCache.save(otherPages, otherOwner, listOf(order))

        store.dropJson("page_venue_orders")
        VenueOrderCache.invalidate(owner)

        assertNull(VenueOrderCache.readForReminder(pages, owner))
        assertEquals(listOf(order), VenueOrderCache.readForReminder(otherPages, otherOwner)?.value)
        VenueOrderCache.save(pages, owner, listOf(order))
        assertEquals(listOf(order), VenueOrderCache.readForReminder(pages, owner)?.value)
    }

    @Test
    fun readsLegacySavedPageWithItsOriginalTime() = runTest {
        val pages = SavedPages(OrderStore(), now = { 125_000L })
        pages.write("venue_orders", listOf(order))

        val saved = VenueOrderCache.read(pages, awaitPageSettled = false)

        assertEquals(listOf(order), saved?.value)
        assertEquals(125_000L, saved?.at)
    }

    @Test
    fun reminderUsesLatestAccountSnapshotWhenDiskWriteFails() = runTest {
        val owner = "venue-write-failure-test"
        val store = OrderStore()
        val pages = SavedPages(store)
        VenueOrderCache.save(pages, owner, listOf(order))
        store.failWrites = true

        VenueOrderCache.save(pages, owner, listOf(order.copy(status = 2)))

        assertEquals(1, VenueOrderCache.read(pages, awaitPageSettled = false)?.value?.single()?.status)
        assertEquals(2, VenueOrderCache.readForReminder(pages, owner)?.value?.single()?.status)
        val anotherAccount = SavedPages(OrderStore())
        assertNull(VenueOrderCache.readForReminder(anotherAccount, "another-venue-account"))
    }
}

private class OrderStore : ScheduleCacheStore {
    private val values = mutableMapOf<String, String>()
    var failWrites = false

    override fun readJson(key: String, ttlMs: Long) = values[key]
    override fun readJsonStale(key: String) = values[key]
    override fun ageMsOfJson(key: String): Long? = 0L.takeIf { key in values }
    override fun dropJson(key: String) {
        values.remove(key)
    }

    override fun writeJson(key: String, json: String) {
        check(!failWrites)
        values[key] = json
    }
}
