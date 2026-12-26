package com.xjtu.toolbox.agent

import com.xjtu.toolbox.platform.KeyValueStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SecureAgentConfigJvmTest {

    private class MemoryStore : KeyValueStore {
        val rows = linkedMapOf<String, String>()
        override fun getString(key: String): String? = rows[key]
        override fun putString(key: String, value: String?) {
            if (value == null) rows.remove(key) else rows[key] = value
        }
        override fun getBoolean(key: String, default: Boolean): Boolean = rows[key]?.toBooleanStrict() ?: default
        override fun putBoolean(key: String, value: Boolean) = putString(key, value.toString())
        override fun contains(key: String): Boolean = key in rows
        override fun remove(key: String) {
            rows.remove(key)
        }
        override fun clear() = rows.clear()
        override fun getInt(key: String, default: Int): Int = rows[key]?.toInt() ?: default
        override fun putInt(key: String, value: Int) = putString(key, value.toString())
        override fun getStringSet(key: String): Set<String>? = error("unused")
        override fun putStringSet(key: String, value: Set<String>) = error("unused")
    }

    @Test
    fun offlineOcrPersistsWhileOfflineVoiceAloneDoesNotAndSearchKeyRoundTrips() {
        val vault = MemoryStore()
        val store = SecureAgentConfig { vault }
        val defaults = AgentConfig()
        val sample = AgentConfig(provider = AgentConfig.PROVIDER_DEEPSEEK, apiKey = "sk-sample")

        store.save("owner", sample)
        for (profile in listOf(
            defaults.copy(provider = AgentConfig.PROVIDER_CUSTOM),
            defaults.copy(assistantName = "测试助手"),
            defaults.copy(thinkingEnabled = false),
            defaults.copy(searchEngine = AgentConfig.SEARCH_OFF),
            defaults.copy(offlineOcr = true),
        )) {
            store.save("owner", profile)
            assertEquals(profile, store.load("owner"))
        }

        store.save("owner", defaults.copy(offlineVoice = true))
        assertFalse(store.contains("owner"))

        store.save("owner", defaults.copy(offlineVoice = true, offlineOcr = true))
        assertTrue(store.contains("owner"))
        assertEquals(defaults.copy(offlineOcr = true), store.load("owner"))
        store.clear("owner")

        val searchCfg = AgentConfig(
            provider = AgentConfig.PROVIDER_OPENAI,
            apiKey = "openai-key",
            searchEngine = AgentConfig.SEARCH_DEEPSEEK,
            searchApiKey = "fixture-search-key",
        )
        store.save("owner-a", searchCfg)
        assertEquals(searchCfg, store.load("owner-a"))
        assertTrue(vault.rows.values.single().contains("fixture-search-key"))
        assertNull(store.load("owner-b"))

        val disabled = searchCfg.copy(searchEngine = AgentConfig.SEARCH_OFF, searchApiKey = "")
        store.save("owner-a", disabled)
        assertEquals(disabled, store.load("owner-a"))
    }
}
