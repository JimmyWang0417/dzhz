package com.xjtu.toolbox.ios

import com.xjtu.toolbox.profile.CallNames
import androidx.compose.ui.graphics.ImageBitmap
import com.xjtu.toolbox.agent.AgentAppSettings
import com.xjtu.toolbox.agent.AgentCapability
import com.xjtu.toolbox.agent.AgentConfig
import com.xjtu.toolbox.agent.AgentFileSessions
import com.xjtu.toolbox.agent.AgentHost
import com.xjtu.toolbox.agent.AgentImageLoader
import com.xjtu.toolbox.agent.AgentMemory
import com.xjtu.toolbox.agent.AgentNowFacts
import com.xjtu.toolbox.agent.AgentSessionPersistence
import com.xjtu.toolbox.agent.AgentTools
import com.xjtu.toolbox.agent.AgentTransport
import com.xjtu.toolbox.agent.CompositeAgentTools
import com.xjtu.toolbox.agent.DecodedPlanImage
import com.xjtu.toolbox.agent.McpAgentTools
import com.xjtu.toolbox.agent.McpServer
import com.xjtu.toolbox.agent.PidaiAppearanceHost
import com.xjtu.toolbox.agent.ToolReply
import com.xjtu.toolbox.agent.WelcomeFacts
import com.xjtu.toolbox.agent.cachedWelcomeFacts
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.bus.BusAgentTools
import com.xjtu.toolbox.campus.IosAgentCampus
import com.xjtu.toolbox.campus.IosAgentModel
import com.xjtu.toolbox.campus.IosAgentVault
import com.xjtu.toolbox.campus.IosAgentWebTools
import com.xjtu.toolbox.campus.IosCommunity
import com.xjtu.toolbox.campus.degreeProgress
import com.xjtu.toolbox.campus.iosAgentTitle
import com.xjtu.toolbox.campus.iosBus
import com.xjtu.toolbox.campus.iosLibraryPlan
import com.xjtu.toolbox.campusmap.CampusMapAgentTools
import com.xjtu.toolbox.degree.DegreeAgentTools
import com.xjtu.toolbox.demo.DemoBusSource
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.emptyroom.StudySeatStore
import com.xjtu.toolbox.platform.SecureStoreUnavailable
import io.github.dzhz.ui.platform.decodeImage
import io.github.dzhz.ui.platform.decodeImageSize
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.plugin.JsPluginAgentTools
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.TermAgenda
import com.xjtu.toolbox.venue.VenueAgentTools
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDateTime
import kotlin.concurrent.Volatile
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import com.xjtu.toolbox.ios.l10n.IosStrings

/** 小岱在 iOS 上的宿主：模型直连用户配置的服务商，校园数据用当前这份会话静默取。跟着账号重建。 */
internal class IosAgentHost(private val workspace: IosWorkspace) : AgentHost {
    override val accountId: String = workspace.accountId
    override val loginKey: String get() = accountId
    override val greetingName: String get() = CallNames.of(workspace.accountId, workspace.fullName)

    override val io: CoroutineDispatcher = Dispatchers.IO

    override fun captureSession(): () -> Boolean = workspace::isCurrent

    override val honored: Set<AgentCapability> =
        if (workspace.demo != null) IOS_DEMO_AGENT_CAPABILITIES else IOS_AGENT_CAPABILITIES

    override fun termWeek(): Int? =
        if (workspace.demo != null) null else runCatching { ScheduleCache.currentWeek(workspace.cache) }.getOrNull()

    override val knowsNow: Boolean get() = true

    override suspend fun nowFacts(now: LocalDateTime): String? {
        workspace.demo?.let { return AgentNowFacts.ofDemo(now, it) }
        val schedule = workspace.schedule
        val agenda = TermAgenda.load(
            workspace.cache, schedule.customCourses, accountId, schedule.holidays.peekCached(workspace.cache), rememberCourseNames = false,
        )
        return AgentNowFacts.of(now, agenda, IosLibraryStatus(accountId).fact, StudySeatStore.current(accountId, now))
    }

    override fun personaPrompt(): String = if (workspace.demo == null) PidaiAppearanceHost.persona() else ""

    // ── 偏好、配置、会话 ──

    private val memory = AgentMemory({ iosAccountStore(AgentMemory.STORE, accountId) }, null)
    override fun memory(): AgentMemory = memory

    private val vault = IosAgentVault(accountId)

    /** 读成功过的那一份；一直没读到时不能拿默认值去覆盖钥匙串里的。 */
    @Volatile
    private var config: AgentConfig? = null

    override fun loadConfig(): AgentConfig = config ?: try {
        (vault.load() ?: AgentConfig()).also { config = it }
    } catch (_: SecureStoreUnavailable) {
        AgentConfig()
    } catch (_: Exception) {
        // 内容损坏，只能重填；下次保存会盖掉坏的那份
        AgentConfig().also { config = it }
    }

    override fun saveConfig(config: AgentConfig) {
        if (this.config == null) loadConfig()
        if (this.config == null) {
            showFailure(IosStrings.current.commonKeychainUnavailableUnsaved)
            return
        }
        workspace.publishIfCurrent {
            try {
                vault.save(config.copy(keyConfigured = false, searchKeyConfigured = false))
                this.config = config
            } catch (_: Exception) {
                showBriefMessage(IosStrings.current.commonSettingsUnsavedUnlock)
            }
        }
    }

    private val files = IosAgentFiles(accountId, workspace::publishIfCurrent)

    @OptIn(ExperimentalUuidApi::class)
    private val conversations = AgentFileSessions(files, newId = { Uuid.random().toString() })
    override fun sessions(): AgentSessionPersistence = conversations

    // ── 模型 ──

    private val model = IosAgentModel(workspace::isCurrent)
    override fun transport(): AgentTransport = model
    override suspend fun fetchModels(config: AgentConfig): List<String> = model.models(config)
    override suspend fun generateTitle(config: AgentConfig, userMsg: String, assistantMsg: String): String? =
        iosAgentTitle(config, userMsg, assistantMsg)

    /** 生成期间向系统借一段后台时间，切出去几十秒内回答不会断。 */
    private var answering: CompletableDeferred<Unit>? = null

    override fun generating(active: Boolean) {
        answering?.complete(Unit)
        answering = null
        if (!active) return
        val done = CompletableDeferred<Unit>()
        answering = done
        workspace.scope.launch { withIosBackgroundTime(IosStrings.current.agentBgAnswer) { done.await() } }
    }

    // ── 工具 ──

    private val campus: IosAgentCampus? by lazy { workspace.session?.let(::IosAgentCampus) }

    override val appSettings = AgentAppSettings(
        iosSettings,
        workspace.accountType,
        appearanceChanged = workspace.refreshAppearance,
        networkChanged = { applyNetworkMode(workspace.accounts) },
        extras = iosAgentReminderSettings() + com.xjtu.toolbox.agent.agentLocalSettingsPages() +
            com.xjtu.toolbox.agent.AgentSetting.Page("notification_permission", com.xjtu.toolbox.agent.l10n.AgentStrings.current.settingNotificationPermission) {
                openIosSettings()
                true
            },
    )

    override fun tools(config: AgentConfig): AgentTools = buildTools(config, interactive = false)

    /** 聊天里才能打开页面；取数仍是静默的，要短信验证时由模型转告用户去对应页面登录。 */
    override fun interactiveTools(config: AgentConfig): AgentTools = buildTools(config, interactive = true)

    private fun buildTools(config: AgentConfig, interactive: Boolean): AgentTools {
        workspace.demo?.let { return demoTools(it, interactive) }
        val session = workspace.session ?: return AgentTools.None
        val source = campus ?: return AgentTools.None
        return CompositeAgentTools(
            primary = IosAgentTools(workspace, session, source, memory, appSettings, interactive),
            extras = listOfNotNull(
                com.xjtu.toolbox.agent.WeatherAgentTools(refresh = interactive),
                com.xjtu.toolbox.inbox.SelfTodoAgentTools,
                DegreeAgentTools(session.degreeProgress(workspace.cache, interactive = false), workspace::isCurrent),
                CampusMapAgentTools(),
                BusAgentTools(iosBus),
                venueTools(source),
                config.webSearchKey.takeIf { it.isNotEmpty() }?.let { key -> IosAgentWebTools(key) {
                        com.xjtu.toolbox.agent.OwnIdentity.of(workspace.accountId, workspace.fullName, session.cachedProfile()?.sno)
                    } },
                jsPluginTools(),
            ),
        )
    }

    private fun jsPluginTools(): AgentTools = JsPluginAgentTools(
        records = { ensureIosPluginHost(workspace).recordsSnapshot() },
        hostVersion = ensureIosPluginHost(workspace).hostVersion,
        supportedApi = 2,
        supportedCapabilities = { ensureIosPluginHost(workspace).supportedCapabilityIds() },
        runtime = { ensureIosPluginHost(workspace).jsRuntime },
        ensureLoaded = { record ->
            try {
                ensureIosPluginHost(workspace).ensureJsLoaded(record)
                true
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Throwable) {
                false
            }
        },
    )

    private fun demoTools(demo: DemoScheduleHost, interactive: Boolean): AgentTools = CompositeAgentTools(
        primary = IosDemoAgentTools(demo, memory, interactive),
        extras = listOf(BusAgentTools(DemoBusSource), DegreeAgentTools(demo.degree)),
    )

    private class VenueLoginProblem(val reply: String) : Exception(reply)

    private fun venueTools(source: IosAgentCampus) = VenueAgentTools(
        source = {
            source.loginProblem(LoginType.VENUE)?.let { throw VenueLoginProblem(it) }
            source.venues
        },
        loginFailure = { (it as? VenueLoginProblem)?.reply ?: ToolReply.notLoggedIn(LoginType.VENUE.label) },
        isLoginFailure = { it is VenueLoginProblem },
    )

    override val supportsMcp: Boolean get() = workspace.demo == null
    override fun mcpTools(config: AgentConfig, confirm: suspend (String, String, String) -> Boolean): AgentTools =
        McpAgentTools(config.activeMcpServers, confirm, active = workspace::isCurrent)
    override suspend fun testMcp(server: McpServer): String =
        McpAgentTools.test(server, active = workspace::isCurrent)

    // ── 首屏与图片 ──

    /** 只读本机缓存。调用方已经在 [io] 上，这里等一下不会卡界面。 */
    override fun welcomeFacts(now: LocalDateTime): WelcomeFacts {
        if (workspace.demo != null) return WelcomeFacts()
        val schedule = workspace.schedule
        return runBlocking {
            cachedWelcomeFacts(now, accountId, workspace.cache, schedule.customCourses, schedule.holidays, workspace::isCurrent)
        }
    }

    override val images: AgentImageLoader get() = IosAgentImages

    fun saveImages(photos: List<ByteArray>): List<String> = files.saveImages(photos)
    override fun imageFileExists(path: String): Boolean = files.imageExists(path)
    override fun readImageBytes(path: String): ByteArray? = files.imageBytes(path)
    override fun imageDataUri(path: String): String? = files.imageDataUri(path)
    override fun deleteImageFiles(paths: List<String>) = paths.forEach(files::removeImage)

    override suspend fun readPlanImage(name: String): DecodedPlanImage? = withContext(Dispatchers.Default) {
        val bytes = iosLibraryPlan(name) ?: return@withContext null
        val size = decodeImageSize(bytes) ?: return@withContext null
        decodeImage(bytes, size, PLAN_EDGE)?.let { DecodedPlanImage(it, size.width) }
    }

    override suspend fun saveZyxfFile(fileId: Int): String? {
        if (workspace.demo != null || fileId <= 0) return null
        return try {
            saveIosMaterial(workspace, fileId)
            IosStrings.current.commonSavedToDownloads
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
    }

    private companion object {
        const val PLAN_EDGE = 1600
    }
}

/** 回复里引用的网络图片。只取公开的 HTTPS 图，不带任何登录信息；留最近几张在内存里。 */
private object IosAgentImages : AgentImageLoader {
    private const val KEEP = 24
    private const val EDGE = 1080
    private val loaded = MutableStateFlow<Map<String, ImageBitmap>>(emptyMap())
    private val failed = MutableStateFlow<Set<String>>(emptySet())

    override fun cached(url: String): ImageBitmap? = loaded.value[url]
    override fun hasFailed(url: String): Boolean = url in failed.value

    override suspend fun load(url: String): ImageBitmap? {
        loaded.value[url]?.let { return it }
        if (hasFailed(url)) return null
        val image = try {
            withContext(Dispatchers.IO) {
                IosCommunity.image(url)?.let { bytes -> decodeImageSize(bytes)?.let { decodeImage(bytes, it, EDGE) } }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
        if (image == null) {
            failed.update { it + url }
        } else {
            loaded.update { old -> old.entries.toList().takeLast(KEEP - 1).associate { it.key to it.value } + (url to image) }
        }
        return image
    }
}
