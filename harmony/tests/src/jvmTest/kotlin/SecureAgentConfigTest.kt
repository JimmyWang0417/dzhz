package com.xjtu.toolbox.agent

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.SecureStoreUnavailable
import kotlin.test.*

class SecureAgentConfigTest {
    private class Vault : KeyValueStore {
        val rows = mutableMapOf<String, String>()
        var locked = false
        var writes = 0
        var failCommit = false
        override fun getString(key: String): String? {
            if (locked) throw SecureStoreUnavailable("query", 1)
            return rows[key]
        }
        override fun putStringDurably(key: String, value: String?) {
            if (locked || failCommit) throw SecureStoreUnavailable("write", 1)
            rows[key] = assertNotNull(value)
            writes++
        }
        override fun contains(key: String) = getString(key) != null
        override fun remove(key: String) {
            if (locked) throw SecureStoreUnavailable("remove", 1)
            rows.remove(key)
        }
        override fun clear() = fail("never clear a whole partition")
        override fun putString(key: String, value: String?) = fail("must use durable write")
        override fun getBoolean(key: String, default: Boolean) = fail()
        override fun putBoolean(key: String, value: Boolean) = fail()
        override fun getInt(key: String, default: Int) = fail()
        override fun putInt(key: String, value: Int) = fail()
        override fun getStringSet(key: String) = fail()
        override fun putStringSet(key: String, value: Set<String>) = fail()
    }

    private val vault = Vault()
    private fun store() = SecureAgentConfig { vault }
    private val a = AgentConfig(provider = AgentConfig.PROVIDER_CUSTOM, model = "example",
        apiKey = "fixture A", baseUrl = "https://a.invalid/v1", searchEngine = AgentConfig.SEARCH_OFF,
        voiceInputEnabled = false, persona = "文".repeat(500), apiFormat = AgentConfig.API_RESPONSES)
    private val b = a.copy(apiKey = "fixture B", baseUrl = "https://b.invalid/v1")

    @Test fun oneWritePerProfileAndDistinctLegacySuffixes() {
        store().save("a:b", a)
        store().save("a_b", b)
        assertEquals(2, vault.writes)
        assertEquals(2, vault.rows.size)
        assertEquals(a, store().load("a:b"))
        assertEquals(b, store().load("a_b"))
        store().clear("a:b")
        assertNull(store().load("a:b"))
        assertEquals(b, store().load("a_b"))
        assertFailsWith<IllegalArgumentException> { store().save("", a) }
    }

    @Test fun deletingAccountClearsOnlyItsSecureAgentProfile() {
        store().save("deleted-account", a)
        store().save("kept-account", b)

        store().clear("deleted-account")

        assertNull(store().load("deleted-account"))
        assertEquals(b, store().load("kept-account"))
    }

    @Test fun failedCommitCannotMixCredentialsAndAddresses() {
        store().save("account", a)
        vault.failCommit = true
        assertFailsWith<SecureStoreUnavailable> { store().save("account", b) }
        assertEquals(a, store().load("account"))
        vault.failCommit = false
        store().save("account", b)
        assertEquals(b, store().load("account"))
    }

    @Test fun lockedStoreIsNotAnEmptyProfile() {
        store().save("owner", a)
        vault.locked = true
        assertFailsWith<SecureStoreUnavailable> { store().load("owner") }
        assertFailsWith<SecureStoreUnavailable> { store().save("owner", b) }
        assertFailsWith<SecureStoreUnavailable> { store().clear("owner") }
        vault.locked = false
        assertEquals(a, store().load("owner"))
    }

    @Test fun corruptOrWrongOwnerIsRejectedWithoutEchoingData() {
        store().save("owner", a)
        val key = SecureAgentConfig.storageKey("other")
        vault.rows[key] = vault.rows.values.single()
        assertFailsWith<IllegalStateException> { store().load("other") }
        vault.rows[key] = "{broken:private-value"
        val ex = assertFailsWith<IllegalStateException> { store().load("other") }
        assertFalse(ex.message.orEmpty().contains("private-value"))
        assertNull(ex.cause)
    }

    @Test fun mcpEndpointAndTokenAreSavedOnlyInTheAccountVault() {
        val config = a.copy(mcpEnabled = true, mcpEndpoint = "https://tools.invalid/mcp", mcpToken = "fixture-mcp-token")
        store().save("owner", config)
        assertEquals(config, store().load("owner"))
        assertTrue(vault.rows.values.single().contains("fixture-mcp-token"))
        assertTrue(vault.rows.values.single().contains("https://tools.invalid/mcp"))
    }

    @Test fun mcpConfigurationDoesNotCrossAccountPartitions() {
        val config = a.copy(mcpEnabled = true, mcpEndpoint = "https://tools.invalid/mcp", mcpToken = "fixture-mcp-token")
        store().save("owner-a", config)
        assertNull(store().load("owner-b"))
        assertEquals(config, store().load("owner-a"))
    }

    @Test fun nonDefaultSettingsSurviveWithoutCredentialsUntilReset() {
        val defaults = AgentConfig()
        store().save("owner", a)
        for (profile in listOf(defaults.copy(provider = AgentConfig.PROVIDER_CUSTOM),
            defaults.copy(assistantName = "测试助手"), defaults.copy(thinkingEnabled = false),
            defaults.copy(searchEngine = AgentConfig.SEARCH_OFF))) {
            store().save("owner", profile)
            assertEquals(profile, store().load("owner"))
        }
        store().save("owner", defaults.copy(offlineVoice = true))
        assertFalse(store().contains("owner"))
        store().save("owner", a)
        store().save("owner", defaults.copy(offlineOcr = true))
        assertFalse(store().contains("owner"))
        store().save("owner", a)
        store().save("owner", defaults.copy(offlineVoice = true, offlineOcr = true))
        assertFalse(store().contains("owner"))
    }

    @Test fun searchEngineAndSearchApiKeyRoundTripInAccountVault() {
        val config = AgentConfig(
            provider = AgentConfig.PROVIDER_OPENAI,
            apiKey = "openai-key",
            searchEngine = AgentConfig.SEARCH_DEEPSEEK,
            searchApiKey = "fixture-search-key",
        )
        store().save("owner-a", config)
        assertEquals(config, store().load("owner-a"))
        assertTrue(vault.rows.values.single().contains("fixture-search-key"))
        assertNull(store().load("owner-b"))

        val disabled = config.copy(searchEngine = AgentConfig.SEARCH_OFF, searchApiKey = "")
        store().save("owner-a", disabled)
        assertEquals(disabled, store().load("owner-a"))
    }
}
