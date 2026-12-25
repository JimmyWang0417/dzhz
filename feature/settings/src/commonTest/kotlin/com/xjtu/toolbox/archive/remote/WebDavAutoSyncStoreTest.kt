package com.xjtu.toolbox.archive.remote

import com.xjtu.toolbox.archive.sync.SyncOptions
import com.xjtu.toolbox.archive.sync.SyncOutcome
import com.xjtu.toolbox.platform.KeyValueStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WebDavAutoSyncStoreTest {

    private class MemoryStore : KeyValueStore {
        val data = mutableMapOf<String, String>()
        override fun getString(key: String): String? = data[key]
        override fun putString(key: String, value: String?) {
            if (value == null) data.remove(key) else data[key] = value
        }
        override fun putStringDurably(key: String, value: String?) = putString(key, value)
        override fun getBoolean(key: String, default: Boolean): Boolean = data[key]?.toBooleanStrictOrNull() ?: default
        override fun putBoolean(key: String, value: Boolean) = putString(key, value.toString())
        override fun getInt(key: String, default: Int): Int = data[key]?.toIntOrNull() ?: default
        override fun putInt(key: String, value: Int) = putString(key, value.toString())
        override fun getStringSet(key: String): Set<String>? =
            data[key]?.split('\u0000')?.filter { it.isNotEmpty() }?.toSet()
        override fun putStringSet(key: String, value: Set<String>) = putString(key, value.joinToString("\u0000"))
        override fun remove(key: String) {
            data.remove(key)
        }
        override fun contains(key: String): Boolean = key in data
        override fun keys(): Set<String> = data.keys.toSet()
        override fun clear() {
            data.clear()
        }
    }

    @Test
    fun `destinationKey trims segments and gates testedDest`() {
        val config = MemoryStore()
        val creds = MemoryStore()
        val store = WebDavSyncStore(config, creds)

        assertFalse(store.isCurrentDestinationTested())
        assertEquals(
            "https://dav.example.com\ndir\nalice",
            WebDavSyncStore.destinationKey("  https://dav.example.com ", " dir  ", " alice "),
        )

        store.saveConfig("https://dav.example.com", "dir", "alice", "pass-1")
        assertFalse(store.isCurrentDestinationTested())

        store.markConnectionTested(store.toWebDavConfig())
        assertTrue(store.isCurrentDestinationTested())
        assertEquals(
            WebDavSyncStore.destinationKey("https://dav.example.com", "dir", "alice"),
            store.loadAutoSyncState().testedDest,
        )
    }

    @Test
    fun `destination change disables auto sync and resets runtime state`() {
        val config = MemoryStore()
        val creds = MemoryStore()
        val store = WebDavSyncStore(config, creds)

        store.saveConfig("https://a.example.com", "dir-a", "alice", "pass-1")
        store.markConnectionTested(store.toWebDavConfig())
        store.saveAutoSyncOptions(
            SyncOptions(
                enabled = true,
                intervalMinutes = 30,
                wifiOnly = false,
                syncSessions = false,
                syncMedia = true,
                syncProfile = false,
            ),
        )
        store.recordAutoSyncOutcome(SyncOutcome.Synced(rev = 9L, uploaded = true, appliedKeys = 3, deletedKeys = 0, appliedFiles = 1, summary = "ok"), nowMs = 1000L)
        store.recordAutoSyncOutcome(SyncOutcome.NeedsConfirmation(reason = "删除过多", deletedKeysCount = 20), nowMs = 2000L)
        store.recordAutoSyncOutcome(SyncOutcome.PausedAuthError("401", 401), nowMs = 3000L)

        store.saveConfig("https://b.example.com", "dir-a", "alice", "pass-1")
        val after = store.loadAutoSyncState()
        assertFalse(after.options.enabled)
        assertEquals(30, after.options.intervalMinutes)
        assertFalse(after.options.wifiOnly)
        assertFalse(after.options.syncSessions)
        assertTrue(after.options.syncMedia)
        assertFalse(after.options.syncProfile)
        assertEquals("", after.testedDest)
        assertFalse(store.isCurrentDestinationTested())
        assertEquals(0L, after.lastRev)
        assertEquals(0L, after.lastAtMs)
        assertEquals("", after.lastStatus)
        assertEquals("", after.pendingConfirmReason)
        assertFalse(after.pausedAuth)
        assertEquals(0, after.consecutiveFailures)
        assertEquals(0L, after.nextRetryAtMs)
    }

    @Test
    fun `password only change clears auth pause and backoff without clearing testedDest`() {
        val config = MemoryStore()
        val creds = MemoryStore()
        val store = WebDavSyncStore(config, creds)

        store.saveConfig("https://a.example.com", "dir-a", "alice", "old-pass")
        store.markConnectionTested(store.toWebDavConfig())
        store.saveAutoSyncOptions(SyncOptions(enabled = true))
        store.recordAutoSyncOutcome(SyncOutcome.Synced(rev = 4L, uploaded = true, appliedKeys = 1, deletedKeys = 0, appliedFiles = 0, summary = "ok"), nowMs = 1000L)
        store.recordAutoSyncOutcome(SyncOutcome.Failed("timeout"), nowMs = 2000L)
        store.recordAutoSyncOutcome(SyncOutcome.PausedAuthError("鉴权失败", 401), nowMs = 3000L)

        store.saveConfig("https://a.example.com", "dir-a", "alice", "new-pass")
        val after = store.loadAutoSyncState()
        assertTrue(store.isCurrentDestinationTested())
        assertTrue(after.options.enabled)
        assertEquals(4L, after.lastRev)
        assertFalse(after.pausedAuth)
        assertEquals(0, after.consecutiveFailures)
        assertEquals(0L, after.nextRetryAtMs)
    }

    @Test
    fun `backoff progresses 1m 5m 15m 1h capped at 1h and resets on success`() {
        val config = MemoryStore()
        val creds = MemoryStore()
        val store = WebDavSyncStore(config, creds)

        assertEquals(0L, autoSyncBackoffMs(0))
        assertEquals(60_000L, autoSyncBackoffMs(1))
        assertEquals(300_000L, autoSyncBackoffMs(2))
        assertEquals(900_000L, autoSyncBackoffMs(3))
        assertEquals(3_600_000L, autoSyncBackoffMs(4))
        assertEquals(3_600_000L, autoSyncBackoffMs(10))

        val base = 10_000L
        store.recordAutoSyncOutcome(SyncOutcome.Failed("e1"), nowMs = base)
        assertEquals(1, store.loadAutoSyncState().consecutiveFailures)
        assertEquals(base + 60_000L, store.loadAutoSyncState().nextRetryAtMs)

        store.recordAutoSyncOutcome(SyncOutcome.Failed("e2"), nowMs = base)
        assertEquals(2, store.loadAutoSyncState().consecutiveFailures)
        assertEquals(base + 300_000L, store.loadAutoSyncState().nextRetryAtMs)

        store.recordAutoSyncOutcome(SyncOutcome.Failed("e3"), nowMs = base)
        assertEquals(3, store.loadAutoSyncState().consecutiveFailures)
        assertEquals(base + 900_000L, store.loadAutoSyncState().nextRetryAtMs)

        store.recordAutoSyncOutcome(SyncOutcome.Failed("e4"), nowMs = base)
        assertEquals(4, store.loadAutoSyncState().consecutiveFailures)
        assertEquals(base + 3_600_000L, store.loadAutoSyncState().nextRetryAtMs)

        store.recordAutoSyncOutcome(SyncOutcome.Failed("e5", retryAfterMs = 9_999_999L), nowMs = base)
        assertEquals(5, store.loadAutoSyncState().consecutiveFailures)
        assertEquals(base + 3_600_000L, store.loadAutoSyncState().nextRetryAtMs)

        store.recordAutoSyncOutcome(SyncOutcome.UpToDate(rev = 7L), nowMs = base + 100L)
        val reset = store.loadAutoSyncState()
        assertEquals(0, reset.consecutiveFailures)
        assertEquals(0L, reset.nextRetryAtMs)
        assertEquals(7L, reset.lastRev)
    }

    @Test
    fun `auth errors 401 and 403 pause auto sync until cleared or retested`() {
        val config = MemoryStore()
        val creds = MemoryStore()
        val store = WebDavSyncStore(config, creds)

        store.saveConfig("https://dav.example.com", "dir", "alice", "pass")
        store.recordAutoSyncOutcome(SyncOutcome.PausedAuthError("HTTP 401", 401), nowMs = 5000L)
        assertTrue(store.loadAutoSyncState().pausedAuth)
        assertEquals(5000L, store.loadAutoSyncState().lastAtMs)
        assertEquals("HTTP 401", store.loadAutoSyncState().lastStatus)
        assertEquals(0L, store.loadAutoSyncState().nextRetryAtMs)

        store.clearAutoSyncPause()
        assertFalse(store.loadAutoSyncState().pausedAuth)

        store.recordAutoSyncOutcome(SyncOutcome.PausedAuthError("HTTP 403", 403), nowMs = 6000L)
        assertTrue(store.loadAutoSyncState().pausedAuth)

        store.markConnectionTested(store.toWebDavConfig())
        assertFalse(store.loadAutoSyncState().pausedAuth)
        assertTrue(store.isCurrentDestinationTested())
    }

    @Test
    fun `clear removes all auto sync keys and keeps unrelated keys`() {
        val config = MemoryStore()
        val creds = MemoryStore()
        config.putString("unrelated", "keep")
        val store = WebDavSyncStore(config, creds)

        store.saveConfig("https://dav.example.com", "dir", "alice", "pass")
        store.markConnectionTested(store.toWebDavConfig())
        store.saveAutoSyncOptions(SyncOptions(enabled = true, intervalMinutes = 30))
        store.recordAutoSyncOutcome(SyncOutcome.NeedsConfirmation("确认删除", 10), nowMs = 1000L)
        store.recordAutoSyncOutcome(SyncOutcome.PausedAuthError("401", 401), nowMs = 2000L)

        store.clear()

        assertEquals(setOf("unrelated"), config.keys())
        assertEquals(AutoSyncState(), store.loadAutoSyncState())
        assertFalse(store.isCurrentDestinationTested())
    }

    @Test
    fun `shouldForceSyncForDraft invalidates force when draft destination differs`() {
        val confirmed = WebDavSyncRecord(
            serverUrl = "https://a.example.com/dav/",
            remoteDir = "",
            username = "alice",
            password = "secret",
        )
        assertTrue(
            shouldForceSyncForDraft(
                requestedForce = true,
                confirmedRecord = confirmed,
                hasPendingConfirm = true,
                draftServerUrl = "https://a.example.com/dav",
                draftRemoteDir = "/",
                draftUsername = " alice ",
            ),
        )
        assertFalse(
            shouldForceSyncForDraft(
                requestedForce = true,
                confirmedRecord = confirmed,
                hasPendingConfirm = true,
                draftServerUrl = "https://b.example.com/dav",
                draftRemoteDir = "/",
                draftUsername = "alice",
            ),
        )
        assertFalse(
            shouldForceSyncForDraft(
                requestedForce = true,
                confirmedRecord = confirmed,
                hasPendingConfirm = true,
                draftServerUrl = "https://a.example.com/dav",
                draftRemoteDir = "",
                draftUsername = "alice",
            ),
        )
        assertFalse(
            shouldForceSyncForDraft(
                requestedForce = true,
                confirmedRecord = confirmed,
                hasPendingConfirm = true,
                draftServerUrl = "https://a.example.com/dav",
                draftRemoteDir = "/",
                draftUsername = "bob",
            ),
        )
        assertFalse(
            shouldForceSyncForDraft(
                requestedForce = true,
                confirmedRecord = confirmed,
                hasPendingConfirm = false,
                draftServerUrl = "https://a.example.com/dav",
                draftRemoteDir = "/",
                draftUsername = "alice",
            ),
        )
        assertFalse(
            shouldForceSyncForDraft(
                requestedForce = false,
                confirmedRecord = confirmed,
                hasPendingConfirm = true,
                draftServerUrl = "https://a.example.com/dav",
                draftRemoteDir = "/",
                draftUsername = "alice",
            ),
        )
        assertFalse(
            shouldForceSyncForDraft(
                requestedForce = true,
                confirmedRecord = confirmed,
                hasPendingConfirm = true,
                draftServerUrl = "not-a-url",
                draftRemoteDir = "/",
                draftUsername = "alice",
            ),
        )
    }
}
