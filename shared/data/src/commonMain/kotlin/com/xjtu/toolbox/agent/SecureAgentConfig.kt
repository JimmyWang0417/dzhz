package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.secureKeyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import kotlinx.serialization.json.Json

/** Publishes the existing settings schema and credentials together, with no plain backing file. */
internal class SecureAgentConfig(
    private val open: () -> KeyValueStore = { secureKeyValueStore(STORE_NAME) },
) {
    companion object {
        const val STORE_NAME = "agent_settings"
        private val lock = Any()
        private val pattern = Regex("profile_[0-9a-f]{64}")
        fun isStorageKey(key: String) = pattern.matches(key)
        fun storageKey(accountId: String): String {
            require(accountId.isNotBlank())
            return "profile_" + casSha256(accountId.encodeToByteArray(throwOnInvalidSequence = true)).toHexString()
        }
    }

    fun contains(accountId: String) = synchronizedBlock(lock) { open().contains(storageKey(accountId)) }

    fun clear(accountId: String) = synchronizedBlock(lock) {
        open().remove(storageKey(accountId))
    }

    fun load(accountId: String): AgentConfig? = synchronizedBlock(lock) {
        val key = storageKey(accountId)
        val saved = open().getString(key) ?: return@synchronizedBlock null
        // Never include serialized settings in an exception or UI diagnostic.
        val fields = try {
            Json.decodeFromString<Map<String, String>>(saved)
        } catch (_: IllegalArgumentException) {
            error("模型配置损坏")
        }
        check(fields["owner"] == key && fields["version"] == "1")
        val snapshot = Snapshot(fields.toMutableMap())
        val config = snapshot.codec().load()
        check(config.provider in AgentConfig.PROVIDERS && fields["provider"] == config.provider)
        check("base_url" in fields && "api_key" in fields)
        config
    }

    fun save(accountId: String, config: AgentConfig) = synchronizedBlock(lock) {
        require(config.provider in AgentConfig.PROVIDERS)
        val key = storageKey(accountId)
        // Speech preferences have their own account store. Preserve all other non-default fields.
        if (config.copy(voiceInputEnabled = true, offlineVoice = false) == AgentConfig(searchEngine = AgentConfig.SEARCH_OFF)) {
            open().remove(key)
            return@synchronizedBlock
        }
        val snapshot = Snapshot(mutableMapOf("owner" to key, "version" to "1"))
        snapshot.codec().save(config)
        val encoded = Json.encodeToString(snapshot.fields.toMap())
        val vault = open()
        vault.putStringDurably(key, encoded)
        check(vault.getString(key) == encoded) { "模型配置保存未确认" }
    }

    /** Temporary projection for AgentConfigStore. Only its string and boolean fields are used. */
    private class Snapshot(val fields: MutableMap<String, String>) : KeyValueStore {
        fun codec() = AgentConfigStore({ this }, { this }, { "" })
        override fun getString(key: String) = fields[key]
        override fun putString(key: String, value: String?) {
            if (value == null) remove(key) else fields[key] = value
        }
        override fun getBoolean(key: String, default: Boolean) = fields[key]?.toBooleanStrict() ?: default
        override fun putBoolean(key: String, value: Boolean) = putString(key, value.toString())
        override fun contains(key: String) = fields.containsKey(key)
        override fun remove(key: String) { fields.remove(key) }
        override fun clear() = fields.clear()
        override fun getInt(key: String, default: Int) = fields[key]?.toInt() ?: default
        override fun putInt(key: String, value: Int) = putString(key, value.toString())
        override fun getStringSet(key: String) = fields[key]?.let { Json.decodeFromString<Set<String>>(it) }
        override fun putStringSet(key: String, value: Set<String>) = putString(key, Json.encodeToString(value))
    }
}
