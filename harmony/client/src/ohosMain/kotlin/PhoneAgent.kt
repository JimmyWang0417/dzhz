@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.xjtu.toolbox.harmony

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.agent.*
import com.xjtu.toolbox.core.net.toolboxEngine
import com.xjtu.toolbox.platform.FileStore
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.utils.io.readLineStrict
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import kotlin.uuid.Uuid

/** One host per account lifetime, owned by the same navigation entry as its view model. */
internal class PhoneAgent(private val epoch: Long, override val accountId: String) : AgentHost {
    override val supportsOfflineSpeech = true
    private val speechSettings = speechPreferences(accountId)
    private val files = PhoneAgentFiles(accountId, ::isCurrentAccount)
    private val conversations = AgentFileSessions(files, newId = { Uuid.random().toString() },
        storedForm = { it.copy(llmHistory = "[]") })
    private val preferences = FileStore() // A null backing path is memory-only.
    private val shareStore = AgentShareStore(FileStore())
    private val memory = AgentMemory({ preferences }, null)
    private var config by mutableStateOf(AgentConfig(
        voiceInputEnabled = speechSettings.getBoolean("enabled", true),
        offlineVoice = speechSettings.getBoolean("offline", true),
        provider = AgentConfig.PROVIDER_OPENAI,
        apiFormat = AgentConfig.API_CHAT,
        searchEngine = AgentConfig.SEARCH_OFF,
    ))
    private lateinit var session: AgentViewModel
    private val chat = PhoneChatTransport(::isCurrentAccount, files::imageDataUri) {
        check(::session.isInitialized)
        session.messages.toList()
    }

    fun isCurrentAccount(): Boolean {
        val live = mobileAccounts.state.value
        return live.ready && !live.unavailable && AccountContext.switchEpoch == epoch &&
            AccountContext.activeAccountId.orEmpty() == accountId
    }

    suspend fun pickImages(room: Int, onPicked: (List<String>) -> Unit) {
        if (room !in 1..AgentVision.MAX_IMAGES_PER_MESSAGE || !isCurrentAccount()) return
        val selected = pickSystemPhotos(room, AgentVision.MAX_IMAGE_EDGE, AgentVision.IMAGE_JPEG_QUALITY)
        if (selected.isNotEmpty() && isCurrentAccount()) files.savePhotos(selected, onPicked)
    }

    override val honored get() = if (isCurrentAccount()) setOf(AgentCapability.IMAGE_INPUT, AgentCapability.VOICE_INPUT) else emptySet()
    override fun imageFileExists(path: String) = files.imageExists(path)
    override fun readImageBytes(path: String) = files.imageBytes(path)
    override fun deleteImageFiles(paths: List<String>) = paths.forEach(files::removeImage)

    fun createSession(): AgentViewModel = AgentViewModel(this).also { session = it }

    fun receiveSharedText(text: String): Boolean {
        if (!isCurrentAccount() || shareStore.add(text) == null) return false
        if (!isCurrentAccount()) return false
        AgentShareInbox.received()
        return true
    }

    override fun sharedMaterials(): AgentShareStore = shareStore
    override val configHint = "请配置支持 HTTPS 的 Chat Completions 地址、模型和 API Key。密钥仅在本次运行中有效。"
    override val gapNote = "对话和照片保存在本机。发送时只向所选服务传递对话中可见的文字和你选择的图片。模型配置只在本次运行有效，语音默认在本机离线识别。仅当你选择 DeepSeek 时，松手后才会上传该段录音。识别文字留在草稿里。工具尚未接入。"
    override fun captureSession(): () -> Boolean = ::isCurrentAccount
    override fun sessions(): AgentSessionPersistence = if (isCurrentAccount()) conversations else AgentSessionPersistence.None
    override fun memory() = memory

    suspend fun noticeLabels(items: List<com.xjtu.toolbox.notification.Notification>, enabled: () -> Boolean): Map<String, String> {
        val selected = config
        fun allowed() = isCurrentAccount() && enabled() && selected.isConfigured && selected == config
        return com.xjtu.toolbox.notification.NoticeLabelRequest.labels(items, selected.effectiveModel, ::allowed) { body ->
            if (!allowed()) "" else chat.streamBody(selected, body, onDelta = {}).content
        }
    }

    override fun loadConfig() = config
    override fun saveConfig(config: AgentConfig) {
        if (!isCurrentAccount()) return
        if (this.config.voiceInputEnabled != config.voiceInputEnabled)
            speechSettings.putBoolean("enabled", config.voiceInputEnabled)
        if (this.config.offlineVoice != config.offlineVoice)
            speechSettings.putBoolean("offline", config.offlineVoice)
        this.config = config.copy(
            apiFormat = AgentConfig.API_CHAT, searchEngine = AgentConfig.SEARCH_OFF,
            mcpEnabled = false, mcpToken = "", mcpEndpoint = "",
            keyConfigured = false, searchKeyConfigured = false,
        )
    }
    override fun transport(): AgentTransport = chat
    override suspend fun fetchModels(config: AgentConfig) = chat.models(config)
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

internal suspend fun transcribeSpeech(apiKey: String, wav: ByteArray): Result<String> =
    chatClient.requestSpeechTranscript(apiKey, wav)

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

private class PhoneChatTransport(
    private val current: () -> Boolean,
    private val resolveImage: (String) -> String?,
    private val visible: () -> List<ChatMessage>,
) : AgentTransport {
    private fun requireCurrent() {
        if (!current()) throw CancellationException("账号已切换")
    }

    suspend fun models(config: AgentConfig): List<String> {
        requireCurrent()
        val endpoint = config.endpoint("models")
        return chatClient.prepareGet(endpoint) {
            bearerAuth(config.apiKey.trim())
        }.execute { response ->
            response.requireSuccess()
            val root = Json.parseToJsonElement(response.bodyAsText()).jsonObject
            requireCurrent()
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
        requireCurrent()
        // Only visible chat bubbles qualify. The runner's request may contain hidden campus context.
        val history = withContext(Dispatchers.Main) {
            AgentVision.visibleChatHistory(visible(), AgentVision.supportsVision(config))
        }
        require((history.lastOrNull() as? JsonObject)?.get("role") == JsonPrimitive("user")) { "请重新输入问题" }
        val wire = withContext(Dispatchers.Default) {
            AgentVision.forWire(history) { path -> requireCurrent(); resolveImage(path) }
        }
        val payload = buildJsonObject {
            put("model", config.effectiveModel)
            put("stream", true)
            put("messages", JsonArray(wire))
        }
        requireCurrent()
        return streamBody(config, payload.toString(), onDelta)
    }

    // The caller supplies either visible chat bubbles or the restricted notification payload.
    suspend fun streamBody(config: AgentConfig, body: String, onDelta: suspend (String) -> Unit): AgentStreamResult {
        val endpoint = config.endpoint("chat/completions")
        requireCurrent()
        return chatClient.preparePost(endpoint) {
            bearerAuth(config.apiKey.trim())
            contentType(ContentType.Application.Json)
            accept(ContentType.Text.EventStream)
            setBody(body)
        }.execute { response ->
            response.requireSuccess()
            val output = StringBuilder()
            var tokens: Long? = null
            var finish = ""
            var done = false
            val channel = response.bodyAsChannel()
            while (true) {
                requireCurrent()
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
                    withContext(Dispatchers.Main) { requireCurrent(); onDelta(fragment) }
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
