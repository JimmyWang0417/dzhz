@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.xjtu.toolbox.harmony

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.agent.*
import com.xjtu.toolbox.core.net.toolboxEngine
import com.xjtu.toolbox.platform.FileStore
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlin.uuid.Uuid

/** One host per account lifetime, owned by the same navigation entry as its view model. */
internal class PhoneAgent(private val epoch: Long, override val accountId: String) : AgentHost {
    override val supportsOfflineSpeech = true
    private val speechSettings = speechPreferences(accountId)
    private val files = PhoneAgentFiles(accountId, ::isCurrentAccount)
    private val conversations = AgentFileSessions(files, newId = { Uuid.random().toString() },
        storedForm = { it.copy(llmHistory = "[]") })
    private val preferences = FileStore() // A null backing path is memory-only.
    private val shareStore by lazy {
        AgentShareStore(accountId, { FileStore() }) { action ->
            mobileAccounts.withIdentityLock { if (isCurrentAccount()) action() }
        }
    }
    private val memory = AgentMemory({ preferences }, null)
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
            searchEngine = AgentConfig.SEARCH_OFF,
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

    override val honored get() = if (isCurrentAccount()) setOf(AgentCapability.IMAGE_INPUT, AgentCapability.VOICE_INPUT, AgentCapability.OPEN_PAGE) else emptySet()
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

    override val acceptsSharedImages = false
    override fun sharedMaterials(): AgentShareStore = shareStore
    private val storageHint get() = when {
        vault == null -> "访客的模型配置仅在本次运行有效。"
        vaultReadFailed -> "安全库读取失败，旧配置未覆盖。请解锁后重新进入账号。"
        saveFailed -> "部分设置未保存，请检查存储或解锁后重试。"
        else -> "模型配置和密钥按账号保存在系统安全库。"
    }
    override val configHint get() = "请配置模型和 API Key，自定义地址需使用 HTTPS。$storageHint"
    override val gapNote get() = "对话和照片保存在本机。发送可见对话和所选图片。${storageHint}语音默认在本机离线识别。仅当你选择 DeepSeek 时，松手后才会上传该段录音。识别文字留在草稿里。${academicQueries?.disclosure ?: "未连接校园查询。"}"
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
            searchEngine = AgentConfig.SEARCH_OFF,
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
            val profileSaved = try {
                check(!vaultReadFailed)
                vault?.save(accountId, next)
                true
            } catch (_: Exception) {
                false
            }
            saveFailed = !speechSaved || !profileSaved
            if (saveFailed) showBriefMessage(storageHint)
            this.config = next
        }
    }
    override suspend fun fetchModels(config: AgentConfig) = visibleChatTransport.models(config)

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
