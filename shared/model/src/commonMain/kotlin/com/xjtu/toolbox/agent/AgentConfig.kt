package com.xjtu.toolbox.agent

import com.xjtu.toolbox.util.collapseWhitespace
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * 存下来的思考强度收敛到本地支持的档位。
 *
 * DeepSeek 的别名（`minimal`→low、`medium`/`xhigh`→high）也认：用户可能在别处见过这些
 * 写法，或者以后服务端改口径。认不出的一律回落到「自动」——下发一个服务端不认的值，
 * 整个请求会 400，表现是屁岱一句话都不说。
 */
fun normalizeReasoningEffort(raw: String?): String = when (raw?.trim()?.lowercase()) {
    "minimal", AgentConfig.REASONING_LOW -> AgentConfig.REASONING_LOW
    "medium", "xhigh", AgentConfig.REASONING_HIGH -> AgentConfig.REASONING_HIGH
    AgentConfig.REASONING_MAX -> AgentConfig.REASONING_MAX
    else -> AgentConfig.REASONING_AUTO
}

/** 存下来的搜索源收敛到 [AgentConfig.SEARCH_ENGINES]；百度、360 等已下线的自建源一律迁到 DeepSeek。 */
fun normalizeSearchEngine(raw: String?): String =
    if (raw?.trim()?.lowercase() == AgentConfig.SEARCH_OFF) AgentConfig.SEARCH_OFF else AgentConfig.SEARCH_DEEPSEEK

/** 一个远程 MCP 服务。令牌单独进安全存储，按 [id] 对应，改地址、改名都不会把令牌配给别的服务。 */
@Serializable
data class McpServer(
    val id: String,
    /** 用户起的名字；空着时用地址里的主机名。 */
    val name: String = "",
    val endpoint: String = "",
    @Transient val token: String = "",
    val enabled: Boolean = true,
) {
    val label: String get() = name.trim().ifEmpty {
        endpoint.trim().substringAfter("://").substringBefore('/').substringBefore('?').substringAfterLast('@').ifEmpty { "未命名" }
    }

    companion object {
        const val MAX = 5
    }
}

/** 屁岱的配置：服务商、密钥、模型、助手名、联网搜索、思考开关。 */
data class AgentConfig(
    val provider: String = PROVIDER_DEEPSEEK,
    val apiKey: String = "",
    val model: String = "",
    val baseUrl: String = "",
    val assistantName: String = DEFAULT_ASSISTANT_NAME,
    val searchEngine: String = SEARCH_DEEPSEEK,
    /** 服务商不是 DeepSeek 时，联网搜索、扫描件识别、语音识别单独用的 DeepSeek Key。 */
    val searchApiKey: String = "",
    val thinkingEnabled: Boolean = true,
    val reasoningEffort: String = REASONING_AUTO,
    val showReasoning: Boolean = true,
    /** 「这一端知道 key 配好了，但 key 不在我手上」这一格。 */
    val keyConfigured: Boolean = false,
    /** 同上，指 [searchApiKey]。 */
    val searchKeyConfigured: Boolean = false,
    val mcpEnabled: Boolean = false,
    val mcpServers: List<McpServer> = emptyList(),
    /**
     * 接口格式（#427）：[API_CHAT] = `/chat/completions`，[API_RESPONSES] = OpenAI 的 `/responses`。
     * 空串 = 按服务商默认，实际用哪个看 [effectiveApiFormat]。
     */
    val apiFormat: String = "",
    val persona: String = "",
    /** 按住说话 / 语音输入：要用 DeepSeek Key 做识别，单独一个开关，和联网搜索互不牵连。 */
    val voiceInputEnabled: Boolean = true,
    /** 是否优先使用离线语音识别。 */
    val offlineVoice: Boolean = false,
    /** 是否优先使用本机离线扫描件 OCR。 */
    val offlineOcr: Boolean = false,
    /** 消息开头带不带用户此刻的座位和今天的课（#1225）。 */
    val tellNow: Boolean = true,
) {
    /** 真正会连的 MCP 服务：总开关开着、自己也开着、填了地址。 */
    val activeMcpServers: List<McpServer>
        get() = if (mcpEnabled) mcpServers.filter { it.enabled && it.endpoint.isNotBlank() } else emptyList()

    val effectiveName: String get() = sanitizeAgentTitle(assistantName, DEFAULT_ASSISTANT_NAME)

    val effectiveBaseUrl: String
        get() = when {
            provider == PROVIDER_CUSTOM && baseUrl.isNotBlank() -> baseUrl.trimEnd('/')
            provider == PROVIDER_OPENAI -> "https://api.openai.com/v1"
            else -> DEEPSEEK_BASE_URL
        }

    /** 联网搜索、读网页用的 DeepSeek Key：聊天就走 DeepSeek 时复用它。空串 = 不给这两件工具。 */
    val webSearchKey: String
        get() = when {
            searchEngine == SEARCH_OFF -> ""
            provider == PROVIDER_DEEPSEEK -> apiKey
            else -> searchApiKey
        }.trim()

    /** 聊天之外的 DeepSeek 能力用的 Key：聊天走 DeepSeek 就复用，否则用单独填的那个。 */
    val deepSeekToolKey: String
        get() = (if (provider == PROVIDER_DEEPSEEK) apiKey else searchApiKey).trim()

    /** 语音识别用的 Key：只看 [voiceInputEnabled]，不受联网搜索开关影响。空串 = 不给语音入口。 */
    val voiceKey: String
        get() = if (voiceInputEnabled) deepSeekToolKey else ""

    /**
     * 实际走哪种接口：OpenAI 官方默认走 Responses（o1-pro、o3-pro、codex 系列只在这上面提供，
     * 也只有它返回推理摘要），可以手动切回 Chat；DeepSeek 默认走 Anthropic 兼容线（工具按需加载、
     * 缓存命中更稳），可以手动切回 Chat；
     * 自定义默认 Chat，可以手动切到 Responses。
     */
    val effectiveApiFormat: String
        get() = when (provider) {
            PROVIDER_OPENAI -> if (apiFormat == API_CHAT) API_CHAT else API_RESPONSES
            PROVIDER_CUSTOM -> if (apiFormat == API_RESPONSES) API_RESPONSES else API_CHAT
            else -> if (apiFormat == API_CHAT) API_CHAT else API_ANTHROPIC
        }

    val effectiveModel: String
        get() = model.ifBlank {
            when (provider) {
                // OpenAI 官方模型页（2026-11）推荐的日常主力是 GPT-6.2 Sol：推理模型、认图、
                // 适合跑工具调用的智能体。gpt-5-mini 那一代已经旧了。
                // 注意 Sol 不接受 reasoning effort = none：关掉思考时主对话不发 reasoning（服务端用默认档），
                // 标题生成发 none 撞 400 会走降级重试。
                PROVIDER_OPENAI -> DEFAULT_OPENAI_MODEL
                // `deepseek-v4-flash` 是旧名，模型已退役，请求被转到 V4.1-Flash 计费。
                // 直接用现名，免得日后旧名真的下线。
                else -> DEFAULT_DEEPSEEK_MODEL
            }
        }

    val isConfigured: Boolean get() = apiKey.isNotBlank() || keyConfigured

    companion object {
        const val DEFAULT_ASSISTANT_NAME = "小岱"
        /** 旧默认名：存着它的老用户等于没改过名，跟着换成新默认。 */
        const val LEGACY_ASSISTANT_NAME = "屁岱"
        const val PROVIDER_DEEPSEEK = "deepseek"
        const val PROVIDER_OPENAI = "openai"
        const val PROVIDER_CUSTOM = "custom"
        const val DEEPSEEK_BASE_URL = "https://api.deepseek.com"
        const val DEEPSEEK_KEYS_URL = "https://platform.deepseek.com/api_keys"
        /** DeepSeek 官方现名，当前由 DeepSeek-V4.1-Flash 提供服务（见 api-docs.deepseek.com 快速开始）。 */
        const val DEFAULT_DEEPSEEK_MODEL = "deepseek-flash"
        /** OpenAI 官方模型页的「日常主力」：GPT-6.2 Sol（#427）。 */
        const val DEFAULT_OPENAI_MODEL = "gpt-6.2-sol"
        /** 不下发 `reasoning_effort`，由服务端按模型默认档跑。不是 DeepSeek 的合法取值。 */
        const val REASONING_AUTO = "auto"
        const val REASONING_LOW = "low"
        const val REASONING_HIGH = "high"
        const val REASONING_MAX = "max"
        /** DeepSeek 官方 Search / Fetch API。 */
        const val SEARCH_DEEPSEEK = "deepseek"
        const val SEARCH_OFF = "off"
        val SEARCH_ENGINES = listOf(SEARCH_DEEPSEEK, SEARCH_OFF)

        val PROVIDERS = listOf(PROVIDER_DEEPSEEK, PROVIDER_OPENAI, PROVIDER_CUSTOM)

        /** Chat Completions（`/chat/completions`）。 */
        const val API_CHAT = "chat"
        /** OpenAI Responses API（`/responses`）。 */
        const val API_RESPONSES = "responses"
        /** DeepSeek 官方的 Anthropic 兼容线（`/anthropic/v1/messages`）：延迟加载工具、服务端搜索按 token 计费（#790）。 */
        const val API_ANTHROPIC = "anthropic"
        val API_FORMATS = listOf(API_CHAT, API_RESPONSES, API_ANTHROPIC)

        /** 设置页里这个服务商可选的接口格式。 */
        fun apiFormatsFor(provider: String): List<String> =
            if (provider == PROVIDER_DEEPSEEK) listOf(API_ANTHROPIC, API_CHAT) else listOf(API_CHAT, API_RESPONSES)

        fun apiFormatLabel(format: String) = when (format) {
            API_RESPONSES -> "Responses"
            API_ANTHROPIC -> "Anthropic 兼容"
            else -> "Chat Completions"
        }
        /**
         * DeepSeek 新版思考参数族是 `none / low / high / max`（`minimal`→low，
         * `medium`、`xhigh`→high）。这里少了 `low`，用户只能在「高」和「最大」之间选，
         * 想省钱省时间没有档位；`none` 不进列表，它等价于关掉思考开关。
         */
        val REASONING_EFFORTS = listOf(REASONING_AUTO, REASONING_LOW, REASONING_HIGH, REASONING_MAX)

        fun reasoningEffortLabel(effort: String) = when (effort) {
            REASONING_LOW -> "低"
            REASONING_HIGH -> "高"
            REASONING_MAX -> "最大"
            else -> "自动"
        }
        fun providerLabel(p: String) = when (p) {
            PROVIDER_DEEPSEEK -> "DeepSeek（推荐）"
            PROVIDER_OPENAI -> "OpenAI"
            PROVIDER_CUSTOM -> "自定义"
            else -> p
        }

        fun searchEngineLabel(engine: String) = when (engine) {
            SEARCH_OFF -> "关闭"
            else -> "DeepSeek"
        }
    }
}

/** 会话标题的硬上限（字）：模型被要求写 8 字以内，留两字余量。助手名字仍按默认的 12 字。 */
const val AGENT_TITLE_MAX_CHARS = 10

/** 折叠空白、空则回落 [fallback]；超过 [maxChars] 截断加省略号。 */
fun sanitizeAgentTitle(raw: String, fallback: String = AgentConfig.DEFAULT_ASSISTANT_NAME, maxChars: Int = 12): String {
    val normalized = raw.collapseWhitespace().ifBlank { fallback }
    return if (normalized.length <= maxChars) normalized else normalized.take(maxChars) + "…"
}
