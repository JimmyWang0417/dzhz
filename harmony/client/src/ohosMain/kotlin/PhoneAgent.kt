package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.agent.*
import com.xjtu.toolbox.core.net.toolboxEngine
import com.xjtu.toolbox.platform.FileStore
import com.xjtu.toolbox.platform.synchronizedBlock
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.utils.io.readLineStrict
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import kotlin.time.Clock

/** One host per account lifetime, owned by the same navigation entry as its view model. */
internal class PhoneAgent(private val epoch: Long, override val accountId: String) : AgentHost {
    private val conversations = PhoneConversations()
    private val preferences = FileStore() // A null backing path is memory-only.
    private val shareStore = AgentShareStore(FileStore())
    private val memory = AgentMemory({ preferences }, null)
    private var config = AgentConfig(
        provider = AgentConfig.PROVIDER_OPENAI,
        apiFormat = AgentConfig.API_CHAT,
        searchEngine = AgentConfig.SEARCH_OFF,
        voiceInputEnabled = false,
    )
    private lateinit var session: AgentViewModel
    private val chat = PhoneChatTransport {
        check(isCurrentAccount() && ::session.isInitialized) { "账号已切换，请重新进入小岱" }
        session.messages.toList()
    }

    fun isCurrentAccount() = AccountContext.switchEpoch == epoch &&
        AccountContext.activeAccountId.orEmpty() == accountId

    fun createSession(): AgentViewModel = AgentViewModel(this).also { session = it }

    fun receiveSharedText(text: String): Boolean {
        if (!isCurrentAccount() || shareStore.add(text) == null) return false
        if (!isCurrentAccount()) return false
        AgentShareInbox.received()
        return true
    }

    override fun sharedMaterials(): AgentShareStore = shareStore
    override val configHint = "请配置支持 HTTPS 的 Chat Completions 地址、模型和 API Key。密钥仅在本次运行中有效。"
    override val gapNote = "对话与配置仅保存在内存。发送时仅向所选服务传递当前对话的文字，不附加校园账号、页面快照或校园数据。暂不支持工具、图片和语音。"
    override fun captureSession(): () -> Boolean = ::isCurrentAccount
    override fun sessions(): AgentSessionPersistence = conversations
    override fun memory() = memory
    override fun loadConfig() = config
    override fun saveConfig(config: AgentConfig) {
        this.config = config.copy(
            apiFormat = AgentConfig.API_CHAT, searchEngine = AgentConfig.SEARCH_OFF,
            searchApiKey = "", mcpEnabled = false, mcpToken = "", mcpEndpoint = "",
            voiceInputEnabled = false, keyConfigured = false, searchKeyConfigured = false,
        )
    }
    override fun transport(): AgentTransport = chat
    override suspend fun fetchModels(config: AgentConfig) = chat.models(config)
}

// The shared session layer schedules saves on a background dispatcher and lists on main.
private class PhoneConversations : AgentSessionPersistence {
    private val index = mutableMapOf<String, AgentSession>()
    private val messages = mutableMapOf<String, StoredConversation>()
    private var serial = 0L
    private fun now() = Clock.System.now().toEpochMilliseconds()

    override fun list() = synchronizedBlock(this) { index.values.sortedByDescending { it.updatedAt } }
    override fun create(title: String) = synchronizedBlock(this) {
        val stamp = now()
        AgentSession("phone-" + ++serial, sanitizeAgentTitle(title, AGENT_SESSION_DEFAULT_TITLE),
            stamp, stamp, empty = true).also { index[it.id] = it }
    }
    override fun load(id: String) = synchronizedBlock(this) { messages[id] }
    override fun isLocked(id: String) = synchronizedBlock(this) { index[id]?.locked == true }
    override fun delete(id: String) {
        synchronizedBlock(this) { messages.remove(id); index.remove(id) }
    }
    override fun rename(id: String, title: String, lock: Boolean, ai: Boolean) {
        synchronizedBlock(this) {
            val old = index[id] ?: return@synchronizedBlock
            if (ai && old.locked) return@synchronizedBlock
            index[id] = old.copy(title = sanitizeAgentTitle(title, old.title), locked = lock, aiTitled = ai)
        }
    }
    override fun save(id: String, convo: StoredConversation, title: String) {
        synchronizedBlock(this) {
            val old = index[id] ?: return@synchronizedBlock
            index[id] = old.copy(updatedAt = now(), empty = convo.messages.isEmpty(),
                title = if (old.locked) old.title else sanitizeAgentTitle(title, old.title))
            // The shared runner reconstructs the prompt. Do not retain hidden context.
            messages[id] = convo.copy(llmHistory = "[]")
        }
    }
}

private val chatClient by lazy {
    HttpClient(toolboxEngine()) {
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = 15_000
            socketTimeoutMillis = 60_000
            requestTimeoutMillis = 180_000
        }
    }
}

private fun AgentConfig.endpoint(suffix: String): String {
    if (provider == AgentConfig.PROVIDER_CUSTOM) require(baseUrl.isNotBlank()) { "请填写自定义服务地址" }
    val base = effectiveBaseUrl.trim().trimEnd('/').removeSuffix("/chat/completions")
    require(base.startsWith("https://") && base.none { it.isWhitespace() || it in "@?#\\" }) {
        "请填写 HTTPS 服务地址，不要附带密钥、参数或片段"
    }
    val parsed = Url(base)
    require(parsed.protocol == URLProtocol.HTTPS && parsed.host.isNotBlank()) { "服务地址无效" }
    require(apiKey.isNotBlank() && apiKey.none { it.isISOControl() }) { "请核对 API Key" }
    if (provider == AgentConfig.PROVIDER_CUSTOM) require(model.isNotBlank() || suffix == "models") { "请先填写模型名称" }
    return "$base/$suffix"
}

private fun HttpResponse.requireSuccess() {
    if (!status.isSuccess()) error(when (status.value) {
        401, 403 -> "服务拒绝访问，请核对 API Key 与模型权限"
        429 -> "请求过于频繁或服务额度不足"
        in 300..399 -> "服务返回重定向，请直接填写最终 HTTPS 地址"
        else -> "模型服务返回 HTTP ${status.value}，请检查地址和模型名称"
    })
}

private class PhoneChatTransport(private val visible: () -> List<ChatMessage>) : AgentTransport {
    suspend fun models(config: AgentConfig): List<String> {
        val endpoint = config.endpoint("models")
        return chatClient.prepareGet(endpoint) {
            bearerAuth(config.apiKey.trim())
        }.execute { response ->
            response.requireSuccess()
            val root = Json.parseToJsonElement(response.bodyAsText()).jsonObject
            root.getValue("data").jsonArray.mapNotNull {
                (it.jsonObject["id"] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
            }.distinct().sorted()
        }
    }

    override suspend fun stream(
        config: AgentConfig,
        reqBody: JsonObject,
        onDelta: suspend (String) -> Unit,
        onReasoningDelta: suspend (String) -> Unit,
    ): AgentStreamResult {
        val endpoint = config.endpoint("chat/completions")
        // The generic runner can append hidden page context, account tags and tool
        // schemas to reqBody. Construct a text-only request from visible bubbles.
        val history = withContext(Dispatchers.Main) {
            visible().filter { it.role in setOf("user", "assistant") && !it.isToolCall && it.content.isNotBlank() }
        }
        require(history.isNotEmpty() && history.last().role == "user") { "请重新输入问题" }
        val payload = buildJsonObject {
            put("model", config.effectiveModel)
            put("stream", true)
            put("messages", buildJsonArray {
                for (message in history) add(buildJsonObject {
                    put("role", message.role)
                    put("content", message.content)
                })
            })
        }
        return chatClient.preparePost(endpoint) {
            bearerAuth(config.apiKey.trim())
            contentType(ContentType.Application.Json)
            accept(ContentType.Text.EventStream)
            setBody(payload.toString())
        }.execute { response ->
            response.requireSuccess()
            val output = StringBuilder()
            var tokens: Long? = null
            var finish = ""
            var done = false
            val channel = response.bodyAsChannel()
            while (true) {
                val line = channel.readLineStrict(1_048_576L) ?: break
                if (!line.startsWith("data:")) continue
                val data = line.substringAfter(':').trim()
                if (data == "[DONE]") { done = true; break }
                if (data.isEmpty()) continue
                val event = Json.parseToJsonElement(data).jsonObject
                if (event["error"] != null) error("模型服务中断，请核对模型和接口设置")
                val usage = event["usage"] as? JsonObject
                tokens = (usage?.get("total_tokens") as? JsonPrimitive)?.longOrNull ?: tokens
                val choice = (event["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: continue
                val delta = choice["delta"] as? JsonObject
                val fragment = (delta?.get("content") as? JsonPrimitive)?.contentOrNull.orEmpty()
                finish = (choice["finish_reason"] as? JsonPrimitive)?.contentOrNull ?: finish
                if (fragment.isNotEmpty()) {
                    check(output.length + fragment.length <= 4_000_000) { "单次回复过长" }
                    output.append(fragment)
                    withContext(Dispatchers.Main) { onDelta(fragment) }
                }
            }
            check(output.isNotEmpty()) { "没有收到正文，请检查服务是否支持 Chat Completions 流式输出" }
            // This host only resends visible user turns. It never auto-submits an
            // invisible continuation prompt or executes server-suggested tools.
            val reason = if (done || finish.isNotEmpty()) "stop" else "aborted"
            AgentStreamResult(output.toString(), "", emptyList(), reason, tokens)
        }
    }
}
