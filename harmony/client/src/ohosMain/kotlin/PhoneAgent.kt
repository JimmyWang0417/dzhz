@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.xjtu.toolbox.harmony

import io.github.dzhz.ui.platform.decodeImage
import io.github.dzhz.ui.platform.decodeImageSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.account.studentInfo
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.agent.*
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.core.net.toolboxEngine
import com.xjtu.toolbox.platform.FileStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.withFreshSnapshot
import com.xjtu.toolbox.emptyroom.StudySeatStore
import com.xjtu.toolbox.library.LibrarySeatFact
import com.xjtu.toolbox.profile.StudentInfoCache
import com.xjtu.toolbox.profile.StudentInfoDoc
import com.xjtu.toolbox.schedule.ExamCountdown
import com.xjtu.toolbox.schedule.HolidayCalendar
import com.xjtu.toolbox.schedule.KeyValueScheduleCacheStore
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.widget.BalanceCardStore
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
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
    var greetingNameProvider: () -> String = { "" }
    override val greetingName: String get() = greetingNameProvider()
    override val images: AgentImageLoader = KtorAgentImageLoader(
        fetchBytes = { url, maxBytes ->
            if (safeHttpsImageUrl(url) == null) null
            else kotlinx.coroutines.withContext(io) { fetchSafeHttpsImageBytes(url, agentImageClient, maxBytes) }
        },
    )
    private val speechSettings = speechPreferences(accountId)
    private val ocrSettings = ocrPreferences(accountId)
    internal var onPidaiTasksChanged: (() -> Unit)? = null
    internal var termWeekProvider: (() -> Int?)? = null
    internal var loginKeyValue: String = ""
    internal var mfaSource: kotlinx.coroutines.flow.Flow<AgentMfaRequest?>? = null
    override fun termWeek(): Int? = if (!isCurrentAccount() || accountId == DEMO_ACCOUNT_ID) null else termWeekProvider?.invoke()
    override val knowsNow: Boolean get() = true
    override suspend fun nowFacts(now: LocalDateTime): String? = withContext(io) {
        if (!isCurrentAccount() || accountId.isBlank() || accountId == DEMO_ACCOUNT_ID) return@withContext null
        runCatching {
            val (agenda, _) = launcherAgenda(accountId)
            val library = runCatching {
                val prefs = smartPrefs(accountId)
                prefs.withFreshSnapshot { prefs.getString("seat") }
                    ?.let { Json.decodeFromString<LibrarySeatFact>(it) }
            }.getOrNull()
            val seat = runCatching { StudySeatStore.current(accountId, now) }.getOrNull()
            if (!isCurrentAccount()) null else AgentNowFacts.of(now, agenda, library, seat)
        }.getOrNull()
    }
    override fun welcomeFacts(now: LocalDateTime): WelcomeFacts {
        if (!isCurrentAccount() || accountId.isBlank() || accountId == DEMO_ACCOUNT_ID) return WelcomeFacts()
        return guardedWelcomeFacts(::isCurrentAccount) {
            val (agenda, cache) = launcherAgenda(accountId)
            val holidays = HolidayCalendar { null }.peekCached(cache)
            val exams = agenda?.let { ScheduleCache.readExams(cache, it.termCode) }.orEmpty()
            val card = BalanceCardStore(accountId).current(now.date)
            localWelcomeFacts(
                now = now,
                agenda = agenda,
                chatter = ChatterFactsLoader.of(
                    agenda = agenda,
                    exams = exams,
                    holidays = holidays,
                    today = now.date,
                ),
                exam = ExamCountdown.next(exams, now),
                balance = card.balance,
                todaySpend = card.todaySpend,
            )
        }
    }
    override val loginKey: String get() = if (accountId == DEMO_ACCOUNT_ID) accountId else loginKeyValue
    override val mfaRequests: kotlinx.coroutines.flow.Flow<AgentMfaRequest?>?
        get() = if (!isCurrentAccount() || accountId == DEMO_ACCOUNT_ID) null else mfaSource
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

    private fun ownIdentity(): OwnIdentity {
        if (!isCurrentAccount() || accountId.isBlank() || accountId == DEMO_ACCOUNT_ID) return OwnIdentity()
        val profile = mobileAccounts.profileFor(epoch, accountId)?.value
        val nickname = mobileAccounts.state.value.active?.takeIf { it.accountId == accountId }?.nickname
        return OwnIdentity.of(accountId, profile?.name?.ifBlank { null } ?: nickname.orEmpty(), profile?.sno)
    }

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
        if (accountId != DEMO_ACCOUNT_ID) add(WeatherAgentTools(refresh = true))
        config.webSearchKey.takeIf { it.isNotEmpty() }?.let { key ->
            add(KtorDeepSeekWebTools(apiKey = key, localFetch = wechat::readArticle, current = toolCurrent, own = ::ownIdentity))
        }
        add(alarmAgentTools(toolCurrent, ::agentSetAlarm))
        if (accountId.isNotBlank() && accountId != DEMO_ACCOUNT_ID) {
            add(ScopedPidaiTaskAgentTools(accountId, isCurrent = toolCurrent, onChanged = {
                onPidaiTasksChanged?.invoke()
            }))
        }
    }

    override fun transport(): AgentTransport = object : AgentTransport {
        override suspend fun stream(
            config: AgentConfig,
            reqBody: kotlinx.serialization.json.JsonObject,
            onDelta: suspend (String) -> Unit,
            onReasoningDelta: suspend (String) -> Unit,
        ): AgentStreamResult {
            if (!isCurrentAccount()) throw StaleSessionOperation()
            return visibleChatTransport.stream(config, reqBody, onDelta, onReasoningDelta)
        }
    }

    override fun tools(config: AgentConfig): AgentTools {
        if (!isCurrentAccount()) return AgentTools.None
        val current = ::isCurrentAccount
        val primary = academicQueries?.let { readOnlyAcademicTools(queries = it, current = current) }
        val wechat = KtorWechatSearch(current = current)
        val extras = buildList<AgentTools> {
            add(wechat)
            if (accountId != DEMO_ACCOUNT_ID) add(WeatherAgentTools(refresh = false))
            config.webSearchKey.takeIf { it.isNotEmpty() }?.let { key ->
                add(KtorDeepSeekWebTools(apiKey = key, localFetch = wechat::readArticle, current = current, own = ::ownIdentity))
            }
        }
        return if (primary != null) CompositeAgentTools(primary, extras)
        else CompositeAgentTools(extras.first(), extras.drop(1))
    }

    override fun studentInfoTools(config: AgentConfig, confirm: suspend (fields: List<String>) -> Boolean): AgentTools {
        if (!isCurrentAccount() || accountId.isBlank() || accountId == DEMO_ACCOUNT_ID) return AgentTools.None
        return SharedStudentInfoAgentTools(
            fetch = { fetchStudentInfoDoc() },
            confirm = { fields -> isCurrentAccount() && confirm(fields) },
        )
    }

    private suspend fun fetchStudentInfoDoc(): StudentInfoDoc? {
        if (!isCurrentAccount() || accountId.isBlank() || accountId == DEMO_ACCOUNT_ID) return null
        val live = try {
            mobileAccounts.studentInfo(epoch)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (!isCurrentAccount()) return null
        if (live != null) return live
        // Offline fallback exposes only cached public-level fields; personal/sensitive fields are never persisted.
        return withContext(io) {
            runCatching {
                StudentInfoCache.cachedPublic(KeyValueScheduleCacheStore(StudentInfoCache.publicStore(accountId)))
            }.getOrNull()
        }
    }

    override fun interactiveTools(config: AgentConfig): AgentTools = cardActionTools(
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
            val size = decodeImageSize(bytes) ?: return@withContext null
            val bitmap = decodeImage(bytes, size, 1600) ?: return@withContext null
            if (isCurrentAccount()) DecodedPlanImage(bitmap, size.width) else null
        }

    override fun imageFileExists(path: String) = files.imageExists(path)
    override fun readImageBytes(path: String) = files.imageBytes(path)
    override fun deleteImageFiles(paths: List<String>) = paths.forEach(files::removeImage)

    override fun imageDataUri(path: String): String? = files.imageDataUri(path)
    suspend fun saveSnapshot(bytes: ByteArray): String? {
        if (!isCurrentAccount() || bytes.isEmpty()) return null
        val saved = mutableListOf<String>()
        files.savePhotos(listOf(bytes)) { saved.addAll(it) }
        if (!isCurrentAccount()) {
            saved.forEach(files::removeImage)
            return null
        }
        return saved.firstOrNull()
    }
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
    override val gapNote: String? = null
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
                saved.mcpServers.map { Triple(it.label, it.endpoint.trim(), it.token.trim()) } ==
                expected.mcpServers.map { Triple(it.label, it.endpoint.trim(), it.token.trim()) })
        } catch (_: Exception) {
            false
        }
    }
    override fun mcpTools(config: AgentConfig, confirm: suspend (String, String, String) -> Boolean): AgentTools =
        if (mcpConfigIsCurrent(config)) McpAgentTools(config.mcpServers, confirm, active = { mcpConfigIsCurrent(config) }) else AgentTools.None
    override suspend fun testMcp(server: McpServer): String =
        if (mcpConfigIsCurrent()) McpAgentTools.test(server, active = ::mcpConfigIsCurrent)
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

private val agentImageClient by lazy {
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

internal suspend fun transcribeSpeech(apiKey: String, wav: ByteArray): Result<String> =
    chatClient.requestSpeechTranscript(apiKey, wav)
