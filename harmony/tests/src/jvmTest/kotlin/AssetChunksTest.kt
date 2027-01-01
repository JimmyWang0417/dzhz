package com.xjtu.toolbox.platform

import kotlin.test.*

class AssetChunksTest {
    @Test
    fun legacyAndBoundaryValuesUseTheOriginalAlias() {
        val assets = FakeAssets()
        val store = AssetChunks(assets)
        assets.writeSecret(KEY, "legacy".encodeToByteArray())
        assertEquals("legacy", store.read(KEY))

        val exactlyOneAsset = "界".repeat(341)
        store.write(KEY, exactlyOneAsset)
        assertContentEquals(exactlyOneAsset.encodeToByteArray(), assets.readSecret(KEY))
        assertEquals(setOf(KEY), assets.entries.keys)

        val justOverOneAsset = exactlyOneAsset + "x"
        store.write(KEY, justOverOneAsset)
        assertEquals(justOverOneAsset, AssetChunks(assets).read(KEY))
        assertEquals(listOf(1023, 1), assets.entries.values.filter { it.group != null }.map { it.secret.size })
        store.write(KEY, "")
        assertEquals("", AssetChunks(assets).read(KEY))
        assertContentEquals(byteArrayOf(-1), assets.readSecret(KEY))
        assertEquals(setOf(KEY), assets.entries.keys)
    }

    @Test
    fun utf8IsDecodedOnlyAfterJoiningChunks() {
        val assets = FakeAssets()
        val store = AssetChunks(assets)
        val text = "x".repeat(1022) + "界🙂" + "y".repeat(1020)
        store.write(KEY, text)

        val first = assertNotNull(assets.readSecret("$SLOT_A:0"))
        assertFailsWith<CharacterCodingException> { first.decodeToString(throwOnInvalidSequence = true) }
        assertEquals(text, AssetChunks(assets).read(KEY))
    }

    @Test
    fun opaqueTwoAccountTablesSwitchSlotsAndCanShrink() {
        val assets = FakeAssets()
        AssetChunks(assets).write(KEY, TWO_ACCOUNTS)
        assertEquals(TWO_ACCOUNTS, AssetChunks(assets).read(KEY))
        val updated = TWO_ACCOUNTS.replace("fixture-b", "fixture-c")
        AssetChunks(assets).write(KEY, updated)
        assertEquals(updated, AssetChunks(assets).read(KEY))
        assertEquals(setOf(SLOT_B), assets.groups())

        AssetChunks(assets).write(KEY, "[]")
        assertEquals("[]", AssetChunks(assets).read(KEY))
        assertEquals(setOf(KEY), assets.entries.keys)
    }

    @Test
    fun interruptedStagingKeepsTheOldRootAndReclaimsTheSlotOnRetry() {
        val assets = FakeAssets()
        AssetChunks(assets).write(KEY, TWO_ACCOUNTS)
        assets.beforeWrite = { if (it == "$SLOT_B:3") throw Interrupted() }
        assertFailsWith<Interrupted> { AssetChunks(assets).write(KEY, TWO_ACCOUNTS.repeat(2)) }
        assertEquals(setOf(SLOT_A, SLOT_B), assets.groups())
        assertNotNull(assets.readSecret("$SLOT_B:2"))

        assets.beforeWrite = {}
        val restarted = AssetChunks(assets)
        assertEquals(TWO_ACCOUNTS, restarted.read(KEY))
        val replacement = "x".repeat(1100)
        restarted.write(KEY, replacement)
        assertEquals(replacement, restarted.read(KEY))
        assertEquals(setOf(KEY, "$SLOT_B:0", "$SLOT_B:1"), assets.entries.keys)
    }

    @Test
    fun interruptedFirstWriteIsNeverPublishedAndCanBeRemoved() {
        val assets = FakeAssets()
        val store = AssetChunks(assets)
        store.write("active_account", "fixture-a")
        assets.beforeWrite = { if (it == KEY) throw Interrupted() }
        assertFailsWith<Interrupted> { store.write(KEY, TWO_ACCOUNTS) }

        val restarted = AssetChunks(assets)
        assertNull(restarted.read(KEY))
        assertEquals(setOf(SLOT_A), assets.groups())
        restarted.remove(KEY)
        assertEquals(setOf("active_account"), assets.entries.keys)
        assets.beforeWrite = {}
        restarted.write(KEY, TWO_ACCOUNTS)
        restarted.remove(KEY)
        assertNull(AssetChunks(assets).read(KEY))
        assertEquals(setOf("active_account"), assets.entries.keys)
    }

    @Test
    fun failedValidationAndFailedPointerWriteKeepThePreviousValue() {
        val assets = FakeAssets()
        val store = AssetChunks(assets)
        store.write(KEY, "legacy")
        assets.afterWrite = { alias ->
            if (alias == "$SLOT_A:0") assets.entries.getValue(alias).secret[0] = 0
        }
        assertFailsWith<InvalidAssetData> { store.write(KEY, TWO_ACCOUNTS) }
        assertEquals("legacy", AssetChunks(assets).read(KEY))
        assertTrue(assets.groups().isEmpty())

        assets.afterWrite = {}
        assets.beforeWrite = { if (it == KEY) throw AccessFailure() }
        assertFailsWith<AccessFailure> { store.write(KEY, TWO_ACCOUNTS) }
        assertEquals("legacy", AssetChunks(assets).read(KEY))
        assets.beforeWrite = {}
        store.write(KEY, TWO_ACCOUNTS)
        assertEquals(TWO_ACCOUNTS, AssetChunks(assets).read(KEY))
    }

    @Test
    fun committedPointerSurvivesLostReplyAndCleanupFailure() {
        val assets = FakeAssets()
        val store = AssetChunks(assets)
        store.write(KEY, TWO_ACCOUNTS)
        val replacement = "y".repeat(1100)
        assets.afterWrite = { if (it == KEY) throw AccessFailure() }
        assets.beforeRemoveGroup = { if (it == SLOT_A) throw AccessFailure() }
        store.write(KEY, replacement)
        assertEquals(replacement, AssetChunks(assets).read(KEY))
        assertEquals(setOf(SLOT_A, SLOT_B), assets.groups())

        assets.afterWrite = {}
        assets.beforeRemoveGroup = {}
        AssetChunks(assets).write(KEY, TWO_ACCOUNTS)
        assertEquals(setOf(SLOT_A), assets.groups())
        assertEquals(TWO_ACCOUNTS, AssetChunks(assets).read(KEY))
    }

    @Test
    fun missingDamagedAndInaccessibleChunksAreFailures() {
        val assets = FakeAssets()
        val store = AssetChunks(assets)
        store.write(KEY, TWO_ACCOUNTS)
        assets.beforeRead = { if (it == KEY) throw AccessFailure() }
        assertFailsWith<AccessFailure> { store.read(KEY) }
        assets.beforeRead = { if (it == "$SLOT_A:0") throw AccessFailure() }
        assertFailsWith<AccessFailure> { store.read(KEY) }
        assets.beforeRead = {}
        val first = assets.entries.getValue("$SLOT_A:0")
        val saved = first.secret[0]
        first.secret[0] = 'x'.code.toByte()
        assertFailsWith<InvalidAssetData> { store.read(KEY) }
        first.secret[0] = saved
        assets.entries["$SLOT_A:0"] = first.copy(secret = first.secret.copyOf(first.secret.size - 1))
        assertFailsWith<InvalidAssetData> { store.read(KEY) }
        assets.entries.remove("$SLOT_A:0")
        assertFailsWith<InvalidAssetData> { store.read(KEY) }

        val root = assets.entries.getValue(KEY)
        root.secret[1] = 2
        assertFailsWith<InvalidAssetData> { AssetChunks(assets).read(KEY) }
        assets.entries[KEY] = root.copy(secret = root.secret.copyOf(1))
        assertFailsWith<InvalidAssetData> { AssetChunks(assets).read(KEY) }
        store.remove(KEY)
        assertNull(AssetChunks(assets).read(KEY))
        assertTrue(assets.entries.isEmpty())
    }

    private class FakeAssets : AssetChunks.Storage {
        data class Entry(val secret: ByteArray, val group: String?)
        val entries = linkedMapOf<String, Entry>()
        var beforeRead: (String) -> Unit = {}
        var beforeWrite: (String) -> Unit = {}
        var afterWrite: (String) -> Unit = {}
        var beforeRemoveGroup: (String) -> Unit = {}

        override fun readSecret(alias: String): ByteArray? {
            beforeRead(alias)
            return entries[alias]?.secret?.copyOf()
        }

        override fun writeSecret(alias: String, secret: ByteArray, group: String?) {
            beforeWrite(alias)
            assertTrue(secret.size in 1..1023)
            entries[alias] = Entry(secret.copyOf(), group)
            afterWrite(alias)
        }

        override fun removeSecret(alias: String) {
            entries.remove(alias)
        }

        override fun removeGroup(group: String) {
            beforeRemoveGroup(group)
            entries.values.removeAll { it.group == group }
        }

        fun groups(): Set<String> = entries.values.mapNotNull { it.group }.toSet()
    }

    private class AccessFailure : Exception()
    private class Interrupted : Error()

    private companion object {
        const val KEY = "accounts"
        const val SLOT_A = "chunks:accounts:0"
        const val SLOT_B = "chunks:accounts:1"
        val TWO_ACCOUNTS = """[{"id":"fixture-a","value":"${"甲".repeat(360)}"},{"id":"fixture-b","value":"${"乙".repeat(360)}"}]"""
    }
}
