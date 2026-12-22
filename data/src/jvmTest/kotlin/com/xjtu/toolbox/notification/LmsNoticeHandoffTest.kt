package com.xjtu.toolbox.notification

import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.KeyValueStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LmsNoticeHandoffTest {
    private class MemoryStore : KeyValueStore {
        private val values = mutableMapOf<String, String>()
        override fun getString(key: String) = values[key]
        override fun putString(key: String, value: String?) { if (value == null) values.remove(key) else values[key] = value }
        override fun getBoolean(key: String, default: Boolean) = default
        override fun putBoolean(key: String, value: Boolean) = Unit
        override fun getInt(key: String, default: Int) = default
        override fun putInt(key: String, value: Int) = Unit
        override fun getStringSet(key: String): Set<String>? = null
        override fun putStringSet(key: String, value: Set<String>) = Unit
        override fun remove(key: String) { values.remove(key) }
        override fun contains(key: String) = values.containsKey(key)
        override fun clear() = values.clear()
    }

    @Test fun targetIsOpaqueScopedAndConsumedOnce() {
        val storeA = MemoryStore()
        var now = 100L
        val ownerA = LmsNoticeHandoff(storeA, { now }, { "00000000-0000-0000-0000-000000000001" })
        val uri = ownerA.save(AppRoute.Lms(7, bulletinId = 42), listOf("lms:ntf:bulletin-1"), "account-a")
        assertEquals(LmsNoticeHandoff.URI + "00000000-0000-0000-0000-000000000001", uri)
        assertNull(LmsNoticeHandoff(MemoryStore(), { now }).consume(checkNotNull(LmsNoticeHandoff.tokenFromUri(uri))))
        val token = checkNotNull(LmsNoticeHandoff.tokenFromUri(uri))
        assertEquals(AppRoute.Lms(7, bulletinId = 42), ownerA.consume(token)?.route)
        assertNull(ownerA.consume(token))
    }

    @Test fun expiredOrMalformedReceiptsAreRejectedAndRemoved() {
        val store = MemoryStore()
        var now = 100L
        val handoff = LmsNoticeHandoff(store, { now }, { "00000000-0000-0000-0000-000000000002" })
        val token = checkNotNull(LmsNoticeHandoff.tokenFromUri(
            handoff.save(AppRoute.Lms(messages = true), listOf("lms:ntf:message-2"), "account-a"),
        ))
        now += 24L * 60 * 60 * 1000
        assertNull(handoff.consume(token))
        assertFalse(store.contains("notice_$token"))
        assertNull(LmsNoticeHandoff.tokenFromUri("xjtu://lms?handoff=$token&route=anything"))
    }

    @Test fun distinctTokensPreserveOldClicksWhileGroupNoticesAreReplaced() {
        val store = MemoryStore()
        var i = 1
        val handoff = LmsNoticeHandoff(store, { 100L }, {
            "00000000-0000-0000-0000-${i++.toString().padStart(12, '0')}"
        })
        val first = handoff.save(AppRoute.Lms(7, 42), listOf("lms:ntf:homework-1"), "account-a")
        val second = handoff.save(AppRoute.Lms(7, bulletinId = 9), listOf("lms:ntf:bulletin-2", "lms:ntf:bulletin-3"), "account-a")
        assertEquals(AppRoute.Lms(7, 42), handoff.consume(checkNotNull(LmsNoticeHandoff.tokenFromUri(first)))?.route)
        val target = handoff.consume(checkNotNull(LmsNoticeHandoff.tokenFromUri(second)))
        assertEquals(AppRoute.Lms(7, bulletinId = 9), target?.route)
        assertEquals(listOf("lms:ntf:bulletin-2", "lms:ntf:bulletin-3"), target?.inboxIds)
        assertTrue(i == 3)
    }
}
