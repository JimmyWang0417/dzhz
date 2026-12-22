package com.xjtu.toolbox.agent

import com.xjtu.toolbox.account.AccountPreferences
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStoreRootOverride
import kotlin.test.*

class AgentShareStoreTest {
    @Test fun reloadKeepsMaterialsAndTouchMovesToFront() {
        val prefs = MemoryPrefs()
        val store = AgentShareStore(prefs, now = { 1000L })
        val first = store.add("开班会", listOf("private/image.jpg"))!!
        store.add("材料二")
        val reloaded = AgentShareStore(prefs, now = { 1000L })
        assertEquals(listOf("材料二", "开班会"), reloaded.all().map { it.text })
        reloaded.touch(first.id, "明天开班会")
        assertEquals(first.copy(text = "明天开班会", updatedAt = 1002), reloaded.all().first())
        assertTrue(prefs.getString("materials")!!.contains("\"updatedAt\""))
    }

    @Test fun expiryCapacityAndDeleteReleaseOnlyOwnedImages() {
        var now = 1000L
        val deleted = mutableListOf<String>()
        val store = AgentShareStore(MemoryPrefs(), deleteImages = { deleted += it }, now = { now })
        repeat(31) { store.add("材料$it", listOf("$it.jpg")) }
        assertEquals(30, store.all().size)
        assertEquals(listOf("0.jpg"), deleted)
        val latest = store.all().first()
        store.remove(latest.id)
        assertEquals(listOf("0.jpg", "30.jpg"), deleted)
        now += AgentShareStore.EXPIRY_MS + 100
        assertTrue(store.all().isEmpty())
        assertEquals(31, deleted.size)
    }

    @Test fun sensitiveKeywordsAndIdentifiersRequireReview() {
        assertTrue(sharePrivacyHints("验证码：123456").contains("密码或验证码"))
        assertTrue(sharePrivacyHints("联系电话 13812345678").contains("手机号"))
        assertTrue(sharePrivacyHints("明天 12:00 开班会").isEmpty())
    }

    @Test fun shareActionsRejectStaleOrExpiredPreviews() {
        var time = 1000L
        val store = AgentShareStore(MemoryPrefs(), now = { time })
        val first = store.add("原始内容")!!
        assertFalse(store.editVisible(first, "旧账号编辑") { false })
        assertFalse(store.editVisible(first, null) { false })
        assertEquals(first, store.all().single())
        assertTrue(store.editVisible(first, "新内容") { true })
        assertFalse(store.editVisible(first, null) { true })
        assertFalse(store.editVisible(first, "迟到发送") { true })
        val newer = store.all().single()
        assertEquals("新内容", newer.text)
        time = newer.updatedAt + AgentShareStore.EXPIRY_MS
        assertFalse(store.editVisible(newer, "已过期") { true })
        assertTrue(store.all().isEmpty())
    }

    @Test fun failedStorageUpdateKeepsOriginalImages() {
        var reject = false
        val deleted = mutableListOf<String>()
        val store = AgentShareStore(object : KeyValueStore by MemoryPrefs() {
            private val prefs = MemoryPrefs()
            override fun getString(key: String) = prefs.getString(key)
            override fun putStringDurably(key: String, value: String?) {
                check(!reject)
                prefs.putString(key, value)
            }
        }, deleteImages = { deleted += it })
        val first = store.add("原始内容", listOf("a.jpg"))!!
        reject = true
        assertFailsWith<IllegalStateException> { store.editVisible(first, null) { true } }
        assertTrue(deleted.isEmpty())
        assertEquals(first, store.all().single())
    }

    @Test fun earliestExpiryMovesWhenMaterialIsUsed() {
        var time = 1000L
        val store = AgentShareStore(MemoryPrefs(), now = { time })
        assertNull(AgentShareStore.nextExpiryDelay(store.all(), time))
        val first = store.add("first")!!
        time += 500
        store.add("second")
        assertEquals(AgentShareStore.EXPIRY_MS - 500, AgentShareStore.nextExpiryDelay(store.all(), time))
        time += 500
        store.touch(first.id, "edited")
        val delay = AgentShareStore.nextExpiryDelay(store.all(), time)!!
        assertEquals(AgentShareStore.EXPIRY_MS - 500, delay)
        time += delay
        assertEquals(listOf("edited"), store.all().map { it.text })
        assertEquals(500L, AgentShareStore.nextExpiryDelay(store.all(), time))
    }

    @Test fun invalidDataIsNotOverwrittenByNewMaterial() {
        val prefs = MemoryPrefs()
        prefs.putString("materials", "{")
        assertFails { AgentShareStore(prefs).add("new") }
        assertEquals("{", prefs.getString("materials"))
    }

    @Test fun guestAndDemoNeverOpenAccountFiles() {
        for (id in listOf(null, "", " ", com.xjtu.toolbox.account.DEMO_ACCOUNT_ID)) {
            assertNull(AgentShareStore.accountPreferences(id))
        }
    }

    @Test fun reopenAndDeleteOnlySelectedOwnersMaterials() {
        val root = kotlin.io.path.createTempDirectory("share-store").toFile()
        val previous = keyValueStoreRootOverride
        keyValueStoreRootOverride = root
        try {
            fun open(id: String) = AgentShareStore(checkNotNull(AgentShareStore.accountPreferences(id)))
            open("1001").add("message")
            val partition = root.resolve(AccountPreferences.stores("agent_shares", "1001").single() + ".properties")
            assertTrue(partition.exists())
            open("1002").add("other")
            assertEquals("message", open("1001").all().single().text)
            AccountPreferences.clearSavedData("1001", keep = setOf("prefs:agent_shares"))
            assertEquals("message", open("1001").all().single().text)
            AccountPreferences.clearSavedData("1001")
            assertFalse(partition.exists())
            assertTrue(open("1001").all().isEmpty())
            assertEquals("other", open("1002").all().single().text)
        } finally {
            keyValueStoreRootOverride = previous
            root.deleteRecursively()
        }
    }

    @Test fun revokedOwnerCannotReadPruneOrRecreateMaterials() {
        val prefs = MemoryPrefs()
        var active = true
        var now = 10L
        val store = AgentShareStore(prefs, now = { now }, withOwner = { action -> if (active) action() })
        val first = store.add("before switch")!!
        val before = prefs.getString("materials")
        active = false
        now += AgentShareStore.EXPIRY_MS
        assertTrue(store.all().isEmpty())
        assertEquals(before, prefs.getString("materials"))
        prefs.clear()
        assertNull(store.add("stale"))
        assertFalse(store.editVisible(first, "stale") { true })
        assertFalse(prefs.contains("materials"))
    }

    @Test fun guestStoreIsTemporaryAndLoginDoesNotReuseIt() {
        fun guest() = AgentShareStore("", { MemoryPrefs() }) { it() }
        val old = guest()
        assertTrue(old.sessionOnly)
        assertNotNull(old.add("guest"))
        assertTrue(guest().all().isEmpty())
    }

    @Test fun failedImportsKeepAttachmentOwnershipWithCallerAndDoNotOpenInbox() {
        val before = AgentShareInbox.generation
        val errors = mutableListOf<String>()
        val broken = object : KeyValueStore by MemoryPrefs() {
            override fun putStringDurably(key: String, value: String?) = error("disk full")
        }
        assertFalse(AgentShareInbox.receive({ AgentShareStore(broken) }, "", listOf("private/demo.jpg"),
            onError = { errors.add(it) }))
        assertEquals(listOf("分享材料保存失败，请重试"), errors)
        assertFalse(AgentShareInbox.receive({ error("stale") }, "demo", current = { false }))
        assertEquals(before, AgentShareInbox.generation)
    }

    @Test fun failedEvictionCleanupDoesNotReturnNewImageOwnershipToCaller() {
        val store = AgentShareStore(MemoryPrefs(), deleteImages = { error("cleanup failed") })
        repeat(AgentShareStore.MAX_ITEMS) { store.add("item $it", listOf("$it.jpg")) }
        val added = assertNotNull(store.add("", listOf("new.jpg")))
        assertEquals(added, store.all().first())
        assertEquals(listOf("new.jpg"), added.images)
    }

    @Test fun switchedAfterCommitDoesNotDeleteSavedAttachmentsOrOpenNewInbox() {
        var current = true
        val before = AgentShareInbox.generation
        val store = AgentShareStore(MemoryPrefs(), withOwner = { save -> save(); current = false })
        assertTrue(AgentShareInbox.receive({ store }, "", listOf("private/demo.jpg"), current = { current }))
        assertEquals(before, AgentShareInbox.generation)
        assertEquals(listOf("private/demo.jpg"), store.all().single().images)
    }

    private class MemoryPrefs : KeyValueStore {
        private val values = mutableMapOf<String, Any>()
        override fun getString(key: String) = values[key] as? String
        override fun putString(key: String, value: String?) { if (value == null) values.remove(key) else values[key] = value }
        override fun getBoolean(key: String, default: Boolean) = values[key] as? Boolean ?: default
        override fun putBoolean(key: String, value: Boolean) { values[key] = value }
        override fun getInt(key: String, default: Int) = values[key] as? Int ?: default
        override fun putInt(key: String, value: Int) { values[key] = value }
        @Suppress("UNCHECKED_CAST") override fun getStringSet(key: String) = values[key] as? Set<String>
        override fun putStringSet(key: String, value: Set<String>) { values[key] = value }
        override fun remove(key: String) { values.remove(key) }
        override fun contains(key: String) = key in values
        override fun clear() { values.clear() }
    }
}
