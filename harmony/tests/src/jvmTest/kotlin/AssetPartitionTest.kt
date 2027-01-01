package com.xjtu.toolbox.platform

import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.agent.SecureAgentConfig
import com.xjtu.toolbox.community.SecureGithubSession
import kotlin.test.*

class AssetPartitionTest {
    private val profiles = AssetPartition(SecureAgentConfig.STORE_NAME, null)
    private val campus = AssetPartition(AccountStore.FILE_NAME, null)
    private val github = AssetPartition(SecureGithubSession.STORE_NAME, null)

    @Test fun agentProfilesUseDistinctStableLabelsWithoutRawIdentifiers() {
        val first = SecureAgentConfig.storageKey("fixture-user-a")
        val second = SecureAgentConfig.storageKey("fixture-user-b")
        val label = assertNotNull(profiles.ownerLabel(first))
        assertEquals(profiles.prefix + first, label)
        assertFalse(label.contains("fixture-user-a"))
        assertNotEquals(label, profiles.ownerLabel(second))
        assertEquals(label, AssetPartition(SecureAgentConfig.STORE_NAME, null).ownerLabel(first))
        assertEquals(3, setOf(profiles.prefix, campus.prefix, github.prefix).size)
        assertFalse(campus.allows(first))
        assertFalse(github.allows(first))
        assertNull(campus.ownerLabel("accounts"))
        assertNull(github.ownerLabel("token"))
    }

    @Test fun profileStoreRejectsFallbackAliasesAndChunkKeys() {
        val key = SecureAgentConfig.storageKey("fixture-user")
        for (invalid in listOf("", "token", "login", "accounts", "active_account", "fixture-user",
            "profile_fixture-user", key.dropLast(1), key + "0", key.uppercase(), "chunks:$key:0:0",
            profiles.prefix + key, key + "\u0000")) {
            assertFalse(profiles.allows(invalid))
            assertFailsWith<IllegalArgumentException> { profiles.ownerLabel(invalid) }
        }
        assertFailsWith<IllegalArgumentException> {
            AssetPartition(SecureAgentConfig.STORE_NAME, AccountStore.FILE_NAME)
        }
        assertFailsWith<IllegalArgumentException> {
            AssetPartition(SecureAgentConfig.STORE_NAME + key, null)
        }
    }

    @Test fun profileRemovalIncludesInterruptedChunksAndReportsFailure() {
        data class Item(val owner: String, val group: String?, val secret: ByteArray)
        val rows = mutableMapOf<String, Item>()
        var failPublish = false
        var locked = false
        fun profile(account: String): AssetEntries {
            val key = SecureAgentConfig.storageKey(account)
            return object : AssetEntries(profiles, key) {
                override fun readSecret(alias: String) = rows[alias]?.secret?.copyOf()
                override fun writeSecret(alias: String, secret: ByteArray, group: String?) {
                    if (failPublish && group == null) error("failed root write")
                    rows[alias] = Item(assertNotNull(ownerBytes).decodeToString(), group, secret.copyOf())
                }
                override fun removeOwner(label: ByteArray) {
                    if (locked) error("locked")
                    rows.values.removeAll { it.owner == label.decodeToString() }
                }
                override fun removeSecret(alias: String) = fail("must remove by profile label")
                override fun removeGroup(group: String) {
                    rows.values.removeAll { it.group == group }
                }
            }
        }

        val large = "示例".repeat(400)
        profile("fixture-a").write(large)
        profile("fixture-b").write("unchanged")
        failPublish = true
        assertFailsWith<IllegalStateException> { profile("fixture-a").write(large + "x") }
        assertEquals(large, profile("fixture-a").read())
        assertEquals(2, rows.values.mapNotNull { it.group }.distinct().size)
        locked = true
        assertFailsWith<IllegalStateException> { profile("fixture-a").remove() }
        assertEquals(large, profile("fixture-a").read())
        locked = false
        profile("fixture-a").remove()
        profile("fixture-a").remove()
        assertNull(profile("fixture-a").read())
        assertEquals(1, rows.size)
        assertEquals("unchanged", profile("fixture-b").read())
    }
}
