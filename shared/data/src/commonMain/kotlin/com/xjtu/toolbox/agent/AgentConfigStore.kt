package com.xjtu.toolbox.agent

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.secureKeyValueStore
import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/** 屁岱配置的存取（模型 [AgentConfig] 与那几个 `normalize*` 判据在 `:core`）。 */
class AgentConfigStore(
    /** 非敏感那半的存储。 */
    private val plainStoreOf: (String) -> KeyValueStore = { keyValueStore(it) },
    /** 密钥那一半的存储。 */
    private val secureStoreOf: (String) -> KeyValueStore = { suffix ->
        secureKeyValueStore(STORE_SECURE + suffix, legacyFallbackName = STORE_LEGACY + suffix)
    },
    private val suffixOf: () -> String = AccountContext::safeSuffix,
) {

    // 打开普通配置时可能发生切号；每次操作只取一次后缀，避免混用其他账号的密钥。
    fun load(): AgentConfig {
        val suffix = suffixOf()
        val plain = plainStoreOf(STORE + suffix)
        val secure = secureStoreOf(suffix)
        return AgentConfig(
            provider = plain.getString("provider") ?: AgentConfig.PROVIDER_DEEPSEEK,
            apiKey = secure.getString("api_key") ?: "",
            persona = plain.getString("persona").orEmpty(),
            model = plain.getString("model") ?: "",
            baseUrl = plain.getString("base_url") ?: "",
            assistantName = loadAssistantName(plain),
            searchEngine = normalizeSearchEngine(plain.getString("search_engine")),
            searchApiKey = secure.getString("search_api_key").orEmpty(),
            thinkingEnabled = plain.getBoolean("thinking_enabled", true),
            reasoningEffort = normalizeReasoningEffort(plain.getString("reasoning_effort")),
            showReasoning = plain.getBoolean("show_reasoning", true),
            mcpEnabled = plain.getBoolean("mcp_enabled", false),
            mcpServers = loadMcpServers(plain, secure),
            apiFormat = plain.getString("api_format")?.takeIf { it in AgentConfig.API_FORMATS }.orEmpty(),
            voiceInputEnabled = plain.getBoolean("voice_input", true),
            offlineOcr = plain.getBoolean("offline_ocr", false),
            tellNow = plain.getBoolean("tell_now", true),
        )
    }

    fun save(config: AgentConfig) {
        val suffix = suffixOf()
        val p = plainStoreOf(STORE + suffix)
        val secure = secureStoreOf(suffix)
        p.putString("provider", config.provider)
        p.putString("model", config.model)
        p.putString("persona", config.persona)
        p.putString("base_url", config.baseUrl)
        // 工具次数上限、能力开关都已取消，清掉老配置里的残留键
        p.remove("max_tool_calls")
        p.remove("disabled_caps")
        p.putString("assistant_name", sanitizeAgentTitle(config.assistantName))
        // 这一份名字是新版写的：哪怕正好是「屁岱」，也是用户自己起的，读回来不再换成新默认名
        p.putBoolean(KEY_NAME_EXPLICIT, true)
        p.putString("search_engine", config.searchEngine)
        // 回复风格已取消（只剩亲切一种），清掉老配置里的残留键
        p.remove("response_style")
        p.putBoolean("thinking_enabled", config.thinkingEnabled)
        p.putString("reasoning_effort", config.reasoningEffort)
        p.putBoolean("show_reasoning", config.showReasoning)
        secure.putString("api_key", config.apiKey)
        secure.putString("search_api_key", config.searchApiKey)
        p.putBoolean("mcp_enabled", config.mcpEnabled)
        val servers = config.mcpServers.take(McpServer.MAX)
        val tokens = AppJson.encodeToString(tokensSerializer, servers.filter { it.token.isNotBlank() }.associate { it.id to it.token.trim() })
        // 令牌先落盘再写服务列表。安全存储写不进去时退回普通写入（本次运行仍可用），旧键留着，下次启动还能读到原来的令牌
        val tokensPersisted = runCatching { secure.putStringDurably("mcp_tokens", tokens) }
            .onFailure { secure.putString("mcp_tokens", tokens) }.isSuccess
        p.putString("mcp_servers", AppJson.encodeToString(serversSerializer, servers))
        if (tokensPersisted) {
            // 只能填一个服务时的旧键
            p.remove("mcp_endpoint")
            secure.remove("mcp_token")
        }
        p.putString("api_format", config.apiFormat)
        p.putBoolean("voice_input", config.voiceInputEnabled)
        p.putBoolean("offline_ocr", config.offlineOcr)
        p.putBoolean("tell_now", config.tellNow)
    }

    private fun loadMcpServers(plain: KeyValueStore, secure: KeyValueStore): List<McpServer> {
        val raw = plain.getString("mcp_servers")
        if (raw == null) {
            val endpoint = plain.getString("mcp_endpoint")?.takeIf { it.isNotBlank() } ?: return emptyList()
            return listOf(McpServer(id = LEGACY_SERVER_ID, endpoint = endpoint, token = secure.getString("mcp_token").orEmpty()))
        }
        val servers = runCatching { AppJson.decodeFromString(serversSerializer, raw) }.getOrDefault(emptyList())
        val saved = secure.getString("mcp_tokens")
            ?: return servers.map { it.copy(token = legacyToken(it, plain, secure)) }
        val tokens = runCatching { AppJson.decodeFromString(tokensSerializer, saved) }.getOrNull().orEmpty()
        return servers.map { it.copy(token = tokens[it.id].orEmpty()) }
    }

    /** 换成新格式时令牌没写进去：旧令牌只还给地址没变的那个服务。 */
    private fun legacyToken(server: McpServer, plain: KeyValueStore, secure: KeyValueStore): String =
        if (server.id == LEGACY_SERVER_ID && server.endpoint == plain.getString("mcp_endpoint")) secure.getString("mcp_token").orEmpty() else ""

    /**
     * 旧默认名「屁岱」只对**改默认名之前**写下的老配置迁到新默认名。
     * 以前每次读都把「屁岱」换掉，用户亲手把名字改成「屁岱」就永远存不上（读回来又是「小岱」）。
     */
    private fun loadAssistantName(p: KeyValueStore): String {
        val raw = p.getString("assistant_name")
        val legacyDefault = raw == AgentConfig.LEGACY_ASSISTANT_NAME && !p.getBoolean(KEY_NAME_EXPLICIT, false)
        return sanitizeAgentTitle(raw?.takeUnless { legacyDefault } ?: AgentConfig.DEFAULT_ASSISTANT_NAME)
    }

    companion object {
        private val serversSerializer = ListSerializer(McpServer.serializer())
        private val tokensSerializer = MapSerializer(String.serializer(), String.serializer())

        /** 只能填一个服务时的旧配置换成新格式后用的编号。 */
        private const val LEGACY_SERVER_ID = "1"

        /** 新版 [save] 写名字时一并写上：有它 ⇒ 名字是用户起的，不做旧默认名迁移。 */
        const val KEY_NAME_EXPLICIT = "assistant_name_explicit"

        /** 非敏感那半的存储名（Android 上是 `SharedPreferences` 文件名）。 */
        const val STORE = "agent_config"

        /** 密钥那一半的存储名（Android 上是加密 `SharedPreferences` 文件名）。 */
        const val STORE_SECURE = "agent_config_secure"

        /** 加密之前那一版用的**明文**文件名，只用于迁移。 */
        const val STORE_LEGACY = "agent_config_fallback"
    }
}
