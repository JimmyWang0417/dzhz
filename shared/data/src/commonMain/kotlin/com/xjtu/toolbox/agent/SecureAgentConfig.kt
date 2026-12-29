package com.xjtu.toolbox.agent

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.secureKeyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import kotlinx.serialization.json.Json

/** 将现有设置结构与凭据合并发布，不保留明文后备文件。 */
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
        // 绝不把序列化后的设置内容放进异常或界面诊断信息。
        val fields = try {
            Json.decodeFromString<Map<String, String>>(saved)
        } catch (_: IllegalArgumentException) {
            error(SharedDataStrings.current.agentConfigCorrupted)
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
        // 语音与本机 OCR 偏好使用独立账号存储，保留其余全部非默认字段。
        if (config.copy(voiceInputEnabled = true, offlineVoice = false, offlineOcr = false) == AgentConfig()) {
            open().remove(key)
            return@synchronizedBlock
        }
        val snapshot = Snapshot(mutableMapOf("owner" to key, "version" to "1"))
        snapshot.codec().save(config)
        val encoded = Json.encodeToString(snapshot.fields.toMap())
        val vault = open()
        vault.putStringDurably(key, encoded)
        check(vault.getString(key) == encoded) { SharedDataStrings.current.agentConfigSaveUnconfirmed }
    }

    /** 供 AgentConfigStore 使用的临时投影，仅读取其中的字符串与布尔字段。 */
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
