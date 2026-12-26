@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.xjtu.toolbox.harmony

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.agent.*
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.core.net.toolboxEngine
import com.xjtu.toolbox.platform.FileStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.AppJson
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.uuid.Uuid

internal fun agentMemoryStore(accountId: String) = keyValueStore(
    AgentMemory.STORE + "_" + casSha256(accountId.encodeToByteArray()).toHexString(),
)

/** One host per account lifetime, owned by the same navigation entry as its view model. */
internal class PhoneAgent(private val epoch: Long, override val accountId: String) : AgentHost {
    override val io: CoroutineDispatcher = Dispatchers.IO
    override val supportsOfflineSpeech = true
    override val supportsOfflineOcr = true
    override val supportsPersona = true
    override var greetingName: String by mutableStateOf("")
    override val images: AgentImageLoader = PhoneAgentImages
    private val speechSettings = speechPreferences(accountId)
    private val ocrSettings = ocrPreferences(accountId)
    internal var onPidaiTasksChanged: (() -> Unit)? = null
    private val files = PhoneAgentFiles(accountId, ::isCurrentAccount)
    private val conversations = AgentFileSessions(files, newId = { Uuid.random().toString() },
        storedForm = { it.copy(llmHistory = "[]") })
    private val memoryStore = if (accountId.isBlank() || accountId == DEMO_ACCOUNT_ID) FileStore() else agentMemoryStore(accountId)
    private val shareStore by lazy {
        AgentShareStore(accountId, { FileStore() }) { action ->
            mobileAccounts.withIdentityLock { if (isCurrentAccount()) action() }
        }
    }
    private val memory = AgentMemory({ memoryStore }, null)
    private val vault = if (accountId.isBlank() || accountId == DEMO_ACCOUNT_ID) null else SecureAgentConfig()
    private var vaultReadFailed by mutableStateOf(false)
    private var saveFailed by mutableStateOf(false)
    private var config by mutableStateOf(restore())

    private fun restore(): AgentConfig {
        val saved = try {
            mobileAccounts.withIdentityLock {
                if (vault != null && mobileAccounts.ownsSession(epoch, accountId)) vault.load(accountId) else null
            }
        } catch (_: Exception) {
            vaultReadFailed = true
            null
        }
        return (saved ?: AgentConfig()).copy(
            voiceInputEnabled = speechSettings.getBoolean("enabled", saved?.voiceInputEnabled ?: true),
            offlineVoice = speechSettings.getBoolean("offline", true),
            offlineOcr = ocrSettings.getBoolean("offline", true),
        )
    }

    override var academicQueries: AcademicQueries? by mutableStateOf(null)
    override val visibleChatTransport by lazy { KtorAgentWire(chatClient, ::isCurrentAccount) }

    fun isCurrentAccount(): Boolean {
        val live = mobileAccounts.state.value
        return live.ready && !live.unavailable && (vault == null || mobileAccounts.ownsSession(epoch, accountId)) &&
            AccountContext.switchEpoch == epoch &&
            AccountContext.activeAccountId.orEmpty() == accountId
    }

    suspend fun pickImages(room: Int, onPicked: (List<String>) -> Unit) {
        if (room !in 1..AgentVision.MAX_IMAGES_PER_MESSAGE || !isCurrentAccount()) return
        val selected = pickSystemPhotos(room, AgentVision.MAX_IMAGE_EDGE, AgentVision.IMAGE_JPEG_QUALITY)
        if (selected.isNotEmpty() && isCurrentAccount()) files.savePhotos(selected, onPicked)
    }

    override val honored get() = if (!isCurrentAccount()) emptySet() else buildSet {
        add(AgentCapability.IMAGE_INPUT)
        add(AgentCapability.VOICE_INPUT)
        add(AgentCapability.OPEN_PAGE)
        add(AgentCapability.ALARM)
        academicQueries?.let { addAll(it.honoredCapabilities) }
    }

    override fun personaPrompt(): String = if (isCurrentAccount()) PidaiAppearanceHost.persona() else ""

    override fun generating(active: Boolean) {
        agentKeepAlive(active && isCurrentAccount())
    }

    override fun visibleExtraTools(config: AgentConfig, ownsTurn: () -> Boolean): List<AgentTools> = buildList {
        if (!isCurrentAccount() || !ownsTurn()) return@buildList
        val toolCurrent = { isCurrentAccount() && ownsTurn() }
        val wechat = KtorWechatSearch(current = toolCurrent)
        add(wechat)
        config.webSearchKey.takeIf { it.isNotEmpty() }?.let { key ->
            add(KtorDeepSeekWebTools(apiKey = key, localFetch = wechat::readArticle, current = toolCurrent))
        }
        add(HarmonyAlarmAgentTools(toolCurrent))
        if (accountId.isNotBlank() && accountId != DEMO_ACCOUNT_ID) {
            add(ScopedPidaiTaskAgentTools(accountId, isCurrent = toolCurrent, onChanged = {
                onPidaiTasksChanged?.invoke()
            }))
        }
    }

    override fun transport(): AgentTransport = object : AgentTransport {
        override suspend fun stream(
            config: AgentConfig,
            body: kotlinx.serialization.json.JsonObject,
            onDelta: (String) -> Unit,
            onReasoningDelta: (String) -> Unit,
        ): AgentTransportReply {
            if (!isCurrentAccount()) throw StaleSessionOperation()
            return visibleChatTransport.stream(config, body, onDelta, onReasoningDelta)
        }
    }

    override fun tools(config: AgentConfig): AgentTools {
        if (!isCurrentAccount()) return AgentTools.None
        val current = ::isCurrentAccount
        val list = mutableListOf<AgentTools>()
        academicQueries?.let { list += readOnlyAcademicTools(queries = it, current = current) }
        val wechat = KtorWechatSearch(current = current)
        list += wechat
        config.webSearchKey.takeIf { it.isNotEmpty() }?.let { key ->
            list += KtorDeepSeekWebTools(apiKey = key, localFetch = wechat::readArticle, current = current)
        }
        return CompositeAgentTools(list)
    }

    override fun interactiveTools(config: AgentConfig): AgentTools = CardActionTools(
        queries = { academicQueries },
        current = ::isCurrentAccount,
        publishPost = { args ->
            val session = com.xjtu.toolbox.community.SecureGithubSession.available()
            if (session == null) "error: 社区账号存储暂时不可用，请解锁后重试"
            else CommunityPostAgentTools.publish(session, args, isCurrent = ::isCurrentAccount)
        },
    )

    override suspend fun saveZyxfFile(fileId: Int): String? {
        if (!isCurrentAccount() || fileId <= 0) return null
        val bound = academicQueries ?: return null
        val args = buildJsonObject {
            put("source", "zyxf")
            put("file_id", fileId)
        }
        val reply = bound.executeOrNull("save_file", args)?.text ?: return null
        return if (isCurrentAccount() && reply.startsWith("ok:")) "已保存到所选位置" else null
    }

    override suspend fun readPlanImage(name: String): DecodedPlanImage? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            if (!isCurrentAccount()) return@withContext null
            val bytes = com.xjtu.toolbox.library.LibraryPlanCache(::appCacheDirectory, ::lastModifiedMillis)
                .get(name) { null } ?: return@withContext null
            val size = com.xjtu.toolbox.platform.decodeImageSize(bytes) ?: return@withContext null
            val bitmap = com.xjtu.toolbox.platform.decodeImage(bytes, size, 1600) ?: return@withContext null
            if (isCurrentAccount()) DecodedPlanImage(bitmap, size.width) else null
        }

    override fun imageFileExists(path: String) = files.imageExists(path)
    override fun readImageBytes(path: String) = files.imageBytes(path)
    override fun deleteImageFiles(paths: List<String>) = paths.forEach(files::removeImage)

    override fun imageDataUri(path: String): String? = files.imageDataUri(path)
    fun createSession(): AgentViewModel = AgentViewModel(this)

    fun receiveSharedText(text: String): Boolean =
        AgentShareInbox.receive({ shareStore }, text, current = ::isCurrentAccount) && isCurrentAccount()

    suspend fun receiveShared(text: String, images: List<ByteArray>): Boolean {
        if (images.isEmpty()) return receiveSharedText(text)
        if (!isCurrentAccount()) return false
        val saved = mutableListOf<String>()
        files.savePhotos(images) { saved.addAll(it) }
        val accepted = isCurrentAccount() &&
            AgentShareInbox.receive({ shareStore }, text, saved, current = ::isCurrentAccount)
        if (!accepted) saved.forEach(files::removeImage)
        return accepted && isCurrentAccount()
    }

    override val acceptsSharedImages = true
    override fun copySharedImages(paths: List<String>): List<String> =
        if (isCurrentAccount()) files.copyImages(paths) else emptyList()
    override fun sharedMaterials(): AgentShareStore = shareStore
    private val storageHint get() = when {
        vault == null -> "访客的模型配置和偏好仅在本次运行有效。"
        vaultReadFailed -> "安全库读取失败，旧配置未覆盖。请解锁后重新进入账号。"
        saveFailed -> "部分设置未保存，请检查存储或解锁后重试。"
        else -> "模型配置和密钥按账号保存在系统安全库，偏好按账号保存在本机。"
    }
    override val configHint get() = "请配置模型和 API Key，自定义地址需使用 HTTPS。$storageHint"
    override val gapNote get() = "对话和照片保存在本机。发送可见对话和所选图片；自动标题仅发送首条问题摘要，回复内联图片仅加载公网 HTTPS。${storageHint}" +
        "语音默认在本机离线识别，仅当你选择 DeepSeek 时才会上传该段录音，识别文字留在草稿里。" +
        "扫描件默认在本机离线识别，无需密钥；仅当你切换到 DeepSeek 云端识别时才会上传扫描页或老式 doc/ppt。" +
        "暂不支持插件工具。" +
        (academicQueries?.disclosure ?: "未连接校园查询。")
    override fun captureSession(): () -> Boolean = ::isCurrentAccount
    override fun sessions(): AgentSessionPersistence = if (isCurrentAccount()) conversations else AgentSessionPersistence.None
    override fun memory() = memory

    suspend fun noticeLabels(items: List<com.xjtu.toolbox.notification.Notification>, enabled: () -> Boolean): Map<String, String> {
        val selected = config
        fun allowed() = isCurrentAccount() && enabled() && selected.isConfigured && selected == config
        return com.xjtu.toolbox.notification.NoticeLabelRequest.labels(items, selected, ::allowed) { body ->
            if (!allowed()) "" else visibleChatTransport.stream(selected, body, {}, {}).content
        }
    }

    override fun loadConfig() = config
    override fun saveConfig(config: AgentConfig) {
        if (!isCurrentAccount()) return
        val next = config.copy(
            keyConfigured = false, searchKeyConfigured = false,
        )
        mobileAccounts.withIdentityLock {
            if (!isCurrentAccount()) return@withIdentityLock
            if (next == this.config && !saveFailed) return@withIdentityLock
            val speechSaved = try {
                if (saveFailed || this.config.voiceInputEnabled != next.voiceInputEnabled)
                    speechSettings.putBoolean("enabled", next.voiceInputEnabled)
                if (saveFailed || this.config.offlineVoice != next.offlineVoice)
                    speechSettings.putBoolean("offline", next.offlineVoice)
                true
            } catch (_: Exception) {
                false
            }
            val ocrSaved = try {
                if (saveFailed || this.config.offlineOcr != next.offlineOcr)
                    ocrSettings.putBoolean("offline", next.offlineOcr)
                true
            } catch (_: Exception) {
                false
            }
            val profileSaved = try {
                check(!vaultReadFailed)
                vault?.save(accountId, next)
                true
            } catch (_: Exception) {
                false
            }
            saveFailed = !speechSaved || !ocrSaved || !profileSaved
            if (saveFailed) showBriefMessage(storageHint)
            this.config = next
        }
    }
    override suspend fun fetchModels(config: AgentConfig) = visibleChatTransport.models(config)

    override suspend fun generateTitle(config: AgentConfig, userMsg: String, assistantMsg: String): String? {
        if (!isCurrentAccount()) return null
        return KtorAgentTitleGen.generate(config, userMsg, assistantMsg, current = ::isCurrentAccount)
    }

    override val supportsMcp get() = accountId.isNotBlank() && accountId != DEMO_ACCOUNT_ID && !vaultReadFailed
    private fun mcpConfigIsCurrent(expected: AgentConfig? = null): Boolean {
        if (!supportsMcp || !isCurrentAccount()) return false
        return try {
            val saved = mobileAccounts.withIdentityLock {
                if (!isCurrentAccount()) return@withIdentityLock null
                vault?.load(accountId)
            } ?: return false
            expected == null || (saved.mcpEnabled == expected.mcpEnabled &&
                saved.mcpEndpoint.trim() == expected.mcpEndpoint.trim() &&
                saved.mcpToken.trim() == expected.mcpToken.trim())
        } catch (_: Exception) {
            false
        }
    }
    override fun mcpTools(config: AgentConfig, confirm: suspend (String, String, String) -> Boolean): AgentTools =
        if (mcpConfigIsCurrent(config)) McpAgentTools(config, confirm, active = { mcpConfigIsCurrent(config) }) else AgentTools.None
    override suspend fun testMcp(config: AgentConfig): String =
        if (mcpConfigIsCurrent()) McpAgentTools(config, confirm = { _, _, _ -> false }, active = { mcpConfigIsCurrent() }).testConnection()
        else "当前账号的安全库不可用，MCP 已停止"
}

private class HarmonyAlarmAgentTools(private val current: () -> Boolean) : AgentTools {
    override val toolDefinitions: String = buildJsonObject {
        put("type", "function")
    }.let {
        """[{"type":"function","function":{"name":"set_alarm","description":"添加系统提醒闹钟（时间按北京时间 24 小时制）。","parameters":{"type":"object","properties":{"hour":{"type":"integer","description":"小时，0-23"},"minute":{"type":"integer","description":"分钟，0-59"},"message":{"type":"string","description":"闹钟备注"},"days":{"type":"string","description":"重复星期，MON,TUE,WED,THU,FRI,SAT,SUN 逗号分隔；缺省仅一次"}},"required":["hour","minute"]}}}]"""
    }

    override fun rateLimitKeyOf(toolName: String): String? = null

    override fun approvalFor(toolName: String, argsJson: String, context: ToolCallContext): ToolApproval? {
        if (toolName != "set_alarm" || !current()) return null
        val args = runCatching { AppJson.parseToJsonElement(argsJson.ifBlank { "{}" }).jsonObject }.getOrNull() ?: return null
        val h = args.argInt("hour")
        val m = args.argInt("minute")
        val msg = args.argStr("message")?.trim().orEmpty().ifBlank { "闹钟提醒" }
        val days = args.argStr("days")?.trim().orEmpty().ifBlank { "一次" }
        return ToolApproval("允许小岱设置系统闹钟？", "${h ?: "?"}:${m?.toString()?.padStart(2, '0') ?: "??"}（$days）：$msg", ToolApproval.Kind.PERSISTENT)
    }

    override suspend fun execute(name: String, argsJson: String): String {
        if (!current()) throw StaleSessionOperation()
        if (name != "set_alarm") return ToolReply.notFound("tool", name)
        val args = runCatching { AppJson.parseToJsonElement(argsJson.ifBlank { "{}" }).jsonObject }
            .getOrElse { return ToolReply.badFormat("args", "json_object") }
        return agentSetAlarm(
            hour = args.argInt("hour"),
            minute = args.argInt("minute"),
            message = args.argStr("message"),
            days = args.argStr("days"),
        )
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

private object PhoneAgentImages : AgentImageLoader {
    private const val MAX_BYTES = 8L * 1024 * 1024
    private const val TARGET_PX = 1080
    private const val MAX_CACHE_ENTRIES = 24
    private const val MAX_FAILED_ENTRIES = 128

    private val cache = MutableStateFlow<Map<String, androidx.compose.ui.graphics.ImageBitmap>>(emptyMap())
    private val failed = MutableStateFlow<Set<String>>(emptySet())
    private val client by lazy {
        HttpClient(toolboxEngine()) {
            expectSuccess = false
            followRedirects = false
            install(HttpTimeout) {
                connectTimeoutMillis = 8_000
                socketTimeoutMillis = 15_000
                requestTimeoutMillis = 20_000
            }
        }
    }

    override fun cached(url: String): androidx.compose.ui.graphics.ImageBitmap? = cache.value[url]

    override fun hasFailed(url: String): Boolean = url in failed.value

    override suspend fun load(url: String): androidx.compose.ui.graphics.ImageBitmap? {
        if (safeHttpsImageUrl(url) == null || url in failed.value) return null
        cache.value[url]?.let { return it }
        val bytes = withContext(Dispatchers.IO) {
            fetchSafeHttpsImageBytes(url, client, MAX_BYTES)
        }
        val bitmap = if (bytes == null) null else try {
            withContext(Dispatchers.Default) {
                val size = com.xjtu.toolbox.platform.decodeImageSize(bytes) ?: return@withContext null
                com.xjtu.toolbox.platform.decodeImage(bytes, size, TARGET_PX)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (bitmap != null) {
            cache.update { prev ->
                val base = if (prev.size >= MAX_CACHE_ENTRIES) {
                    prev.entries.drop(prev.size - MAX_CACHE_ENTRIES + 1).associate { it.key to it.value }
                } else prev
                base + (url to bitmap)
            }
        } else {
            failed.update { prev ->
                val base = if (prev.size >= MAX_FAILED_ENTRIES) {
                    prev.drop(prev.size - MAX_FAILED_ENTRIES + 1).toSet()
                } else prev
                base + url
            }
        }
        return bitmap
    }
}

internal suspend fun transcribeSpeech(apiKey: String, wav: ByteArray): Result<String> =
    chatClient.requestSpeechTranscript(apiKey, wav)

/** 卡片按钮的直接动作入口：模型调用仍经 ReviewedAcademicTools + ToolApproval / AgentRunner 拦截。 */
private class CardActionTools(
    private val queries: () -> AcademicQueries?,
    private val current: () -> Boolean,
    private val publishPost: suspend (String) -> String,
) : AgentTools {
    override val toolDefinitions: String = "[]"
    override fun rateLimitKeyOf(toolName: String): String? = agentToolSite(toolName)
    override suspend fun execute(name: String, argsJson: String): String {
        if (!current()) throw StaleSessionOperation()
        val bound = queries() ?: return ToolReply.notFound("tool", name)
        val args = runCatching { AppJson.parseToJsonElement(argsJson.ifBlank { "{}" }).jsonObject }
            .getOrElse { return ToolReply.badFormat("args", "json_object") }
        val reply = when (name) {
            AgentPostCard.TOOL -> {
                if (!bound.allowsPostProposal) ToolReply.notFound("tool", name)
                else publishPost(argsJson)
            }
            "add_todo" -> bound.executeTodoAdd(args) ?: ToolReply.notFound("tool", name)
            "add_schedule_event" -> bound.executeOrNull("add_schedule_event", args)?.text ?: ToolReply.notFound("tool", name)
            "save_file" -> bound.executeOrNull("save_file", args)?.text ?: ToolReply.notFound("tool", name)
            "activity" -> {
                if (args.argBool(USER_CONFIRMED_ARG) != true) ToolReply.failed("activity", "needs_user_approval")
                else bound.executeConfirmedActivity(args) ?: ToolReply.notFound("tool", name)
            }
            else -> ToolReply.notFound("tool", name)
        }
        if (!current()) throw StaleSessionOperation()
        return reply
    }
}
