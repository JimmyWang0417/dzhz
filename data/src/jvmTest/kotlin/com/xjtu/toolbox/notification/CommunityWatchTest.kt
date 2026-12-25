package com.xjtu.toolbox.notification

import com.xjtu.toolbox.community.CommunityActivity
import com.xjtu.toolbox.community.CommunityActivityKind
import com.xjtu.toolbox.community.CommunityActivityKind.*
import com.xjtu.toolbox.platform.KeyValueStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class CommunityWatchTest {
    private class MemoryStore : KeyValueStore {
        private val map = mutableMapOf<String, Any>()
        override fun getString(key: String): String? = map[key] as? String
        override fun putString(key: String, value: String?) {
            if (value == null) map.remove(key) else map[key] = value
        }
        override fun getBoolean(key: String, default: Boolean): Boolean = map[key] as? Boolean ?: default
        override fun putBoolean(key: String, value: Boolean) { map[key] = value }
        override fun getInt(key: String, default: Int): Int = map[key] as? Int ?: default
        override fun putInt(key: String, value: Int) { map[key] = value }
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String): Set<String>? = map[key] as? Set<String>
        override fun putStringSet(key: String, value: Set<String>) { map[key] = value.toSet() }
        override fun remove(key: String) { map.remove(key) }
        override fun clear() { map.clear() }
        override fun contains(key: String): Boolean = key in map
        override fun keys(): Set<String> = map.keys.toSet()
    }

    private val store = MemoryStore()
    private val delivered = mutableListOf<String>()
    private val watch = CommunityWatch(store) { batch, owner -> delivered += batch.map { "$owner/${it.id}" } }
    private fun event(id: String, kind: CommunityActivityKind = REPLY) =
        CommunityActivity(id, kind, "author", "title", "message", "", "2026-10-10T00:00:00Z", 1)

    private suspend fun poll(vararg items: CommunityActivity, owner: String = "a", login: String = "alice") =
        watch.collect(owner, login, { true }) { Result.success(items.toList()) }

    @Test fun defaultsAndAndroidKeys() = runBlocking {
        assertFalse(watch.task().enabled)
        watch.collect("a", "alice", { true }) { error("disabled") }
        val android = ReminderState(store)
        android.setEnabled(ReminderKind.COMMUNITY_REPLY, true)
        assertEquals(setOf(REPLY), watch.switches())
        assertEquals(14_400_000L, watch.task().intervalMs)
        watch.setEnabled(MENTION, true)
        assertTrue(android.isEnabled(ReminderKind.COMMUNITY_MENTION))
        watch.setEnabled(REPLY, false)
        assertTrue(watch.task().enabled)
        watch.setEnabled(MENTION, false)
        assertFalse(watch.task().enabled)
    }

    @Test fun separateBaselinesAndDeduplication() = runBlocking {
        watch.setEnabled(REPLY, true)
        poll(event("old"))
        watch.setEnabled(MENTION, true)
        poll(event("a"), event("old"), event("b", MENTION))
        poll(event("a"), event("c"), event("c", MENTION), event("b", MENTION))
        poll(event("c"), event("b", MENTION))
        assertEquals(listOf("a/community:a", "a/community:c"), delivered)
    }

    /** 从老版升上来：老版见过的不再报，没见过的照报；只接一次，换个账号仍从头建基线。 */
    @Test fun upgradeContinuesFromTheOldCursor() = runBlocking {
        val old = ReminderState(store)
        watch.setEnabled(REPLY, true)
        old.markSeen(ReminderKind.COMMUNITY_REPLY, listOf("old"))
        old.setBaselined(ReminderKind.COMMUNITY_REPLY)
        poll(event("old"), event("new"))
        poll(event("old"), event("new"))
        poll(event("x"), owner = "b")
        assertEquals(listOf("a/community:new"), delivered)
    }

    @Test fun accountAndViewerIsolation() = runBlocking {
        watch.setEnabled(REPLY, true)
        poll()
        poll(event("r"), owner = "b")
        poll(event("r"), login = "bob")
        poll(event("r"), login = "ALICE")
        assertEquals(listOf("a/community:r"), delivered)
    }

    @Test fun staleAndDisabledResponsesAreDropped() = runBlocking {
        watch.setEnabled(REPLY, true)
        poll()
        var active = true
        watch.collect("a", "alice", { active }) {
            active = false
            Result.success(listOf(event("r")))
        }
        watch.collect("a", "alice", { true }) {
            watch.setEnabled(REPLY, false)
            watch.setEnabled(REPLY, true)
            Result.success(listOf(event("r")))
        }
        poll(event("r"))
        assertTrue(delivered.isEmpty())
    }

    @Test fun changingOneSwitchWhileFetchingKeepsTheOtherStream() = runBlocking {
        watch.setEnabled(REPLY, true)
        watch.setEnabled(MENTION, true)
        poll()
        watch.collect("a", "alice", { true }) {
            watch.setEnabled(MENTION, false)
            watch.setEnabled(MENTION, true)
            Result.success(listOf(event("reply"), event("oldMention", MENTION)))
        }
        assertEquals(listOf("a/community:reply"), delivered)
        // 发生换代的开关要等下一次有效读取建基线，不能用在途结果推进游标。
        poll(event("reply"), event("baseline", MENTION))
        poll(event("reply"), event("newMention", MENTION))
        assertEquals(listOf("a/community:reply", "a/community:newMention"), delivered)
    }

    @Test fun retryAfterReadAndWriteFailure() = runBlocking {
        watch.setEnabled(REPLY, true)
        watch.collect("a", "alice", { true }) { Result.failure(Exception()) }
        poll(event("old"))
        val failing = CommunityWatch(store) { _, _ -> error("disk") }
        assertFailsWith<IllegalStateException> {
            failing.collect("a", "alice", { true }) { Result.success(listOf(event("r"))) }
        }
        assertFailsWith<CancellationException> {
            watch.collect("a", "alice", { true }) { Result.failure(CancellationException()) }
        }
        poll(event("r"))
        assertEquals(listOf("a/community:r"), delivered)
    }

    @Test fun longBaselineRemainsSilent() = runBlocking {
        watch.setEnabled(REPLY, true)
        val history = Array(201) { event("r$it") }
        poll(*history)
        poll(*history)
        assertTrue(delivered.isEmpty())
    }

    @Test fun guestAndDemoCannotRegisterOrPollEvenWhenSubscribed() = runBlocking {
        watch.setEnabled(REPLY, true)
        for (owner in listOf(null, "", "  ", com.xjtu.toolbox.account.DEMO_ACCOUNT_ID)) {
            assertNull(CommunityWatch.eligibleAccount(owner))
            assertFalse(watch.registration(owner, true)!!.enabled)
            if (owner != null) watch.collect(owner, "alice", { true }) { fail("unexpected GitHub request") }
        }
        assertEquals("student", CommunityWatch.eligibleAccount("student"))
    }

    @Test fun logoutCancelsAndLockPreservesRegistration() {
        watch.setEnabled(MENTION, true)
        assertNull(watch.registration("a", null))
        assertFalse(watch.registration(null, true)!!.enabled)
        assertFalse(watch.registration("a", false)!!.enabled)
        assertTrue(watch.registration("a", true)!!.enabled)
        watch.setEnabled(MENTION, false)
        assertFalse(watch.registration("a", null)!!.enabled)
    }

    @Test fun cacheRemovalRejectsInFlightPollAndKeepsOtherAccount() = runBlocking {
        watch.setEnabled(REPLY, true)
        poll()
        poll(owner = "ab")
        watch.collect("a", "alice", { true }) {
            watch.clearAccount("a")
            Result.success(listOf(event("late")))
        }
        poll(event("new"))
        poll(event("other"), owner = "ab")
        assertEquals(listOf("ab/community:other"), delivered)
    }
}
