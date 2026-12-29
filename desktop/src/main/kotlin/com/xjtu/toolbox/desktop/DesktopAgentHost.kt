package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.zyxf.download
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.desktop.l10n.DesktopStrings
import com.xjtu.toolbox.zyxf.download
import com.xjtu.toolbox.agent.AgentCapability
import com.xjtu.toolbox.agent.AgentConfig
import com.xjtu.toolbox.agent.AgentConfigStore
import com.xjtu.toolbox.agent.AgentHost
import com.xjtu.toolbox.agent.AgentMemory
import com.xjtu.toolbox.agent.AgentMfaRequest
import com.xjtu.toolbox.agent.AgentModelFetcher
import com.xjtu.toolbox.agent.AgentNowFacts
import com.xjtu.toolbox.agent.AgentSessionPersistence
import com.xjtu.toolbox.agent.AgentSessionStore
import com.xjtu.toolbox.agent.AgentTitleGen
import com.xjtu.toolbox.agent.AgentToolRegistry
import com.xjtu.toolbox.agent.AgentTools
import com.xjtu.toolbox.agent.AgentTransport
import com.xjtu.toolbox.agent.CompositeAgentTools
import com.xjtu.toolbox.agent.DeepSeekWebTools
import com.xjtu.toolbox.agent.SseAgentTransport
import com.xjtu.toolbox.platform.SecretProtector
import com.xjtu.toolbox.platform.protectedSecureKeyValueStore
import com.xjtu.toolbox.platform.secretProtectorForPlatform
import com.xjtu.toolbox.platform.secureKeyValueStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File

/** 桌面端的屁岱宿主面（见 [AgentHost] 与 [AgentCapability]）。 */
internal class DesktopAgentHost(
    private val auth: DesktopAuth,
    /** 密钥那一半的凭据保护器。 */
    private val protector: SecretProtector? = secretProtectorForPlatform(),
    private val demo: com.xjtu.toolbox.demo.DemoScheduleHost? = null,
    private val current: () -> Boolean = { true },
) : AgentHost {

    /** 桌面没有系统闹钟（`set_alarm`），其余档都接得上：挑图、改设置（见 [DESKTOP_SETTING_KEYS]）、写自建日程、存文件、活动报名、打开页面（只开桌面打得开的）、读当前页。 */
    override fun captureSession() = current

    override fun termWeek(): Int? = if (demo != null) null else runCatching {
        com.xjtu.toolbox.schedule.ScheduleCache.currentWeek(desktopAccountCache(AccountContext.activeAccountId))
    }.getOrNull()

    override val knowsNow get() = true

    /** 图书馆的预约桌面不落盘，只有课表和「我坐这儿」。 */
    override suspend fun nowFacts(now: kotlinx.datetime.LocalDateTime): String? {
        if (demo != null) return AgentNowFacts.ofDemo(now, demo)
        val account = AccountContext.activeAccountId
        val cache = desktopAccountCache(account)
        val agenda = com.xjtu.toolbox.schedule.TermAgenda.load(
            cache,
            com.xjtu.toolbox.schedule.KeyValueCustomCourseStore(secureKeyValueStore(DesktopScheduleHost.CUSTOM_COURSE_STORE)),
            account,
            com.xjtu.toolbox.schedule.HolidayApi.peekCached(cache),
            rememberCourseNames = false,
        )
        return AgentNowFacts.of(now, agenda, library = null, seat = com.xjtu.toolbox.emptyroom.StudySeatStore.current(account, now))
    }

    override val honored: Set<AgentCapability> = if (demo != null) setOf(AgentCapability.IMAGE_INPUT, AgentCapability.OPEN_PAGE) else setOf(
        AgentCapability.IMAGE_INPUT,
        AgentCapability.APP_SETTINGS,
        AgentCapability.SCHEDULE_EVENT_WRITE,
        AgentCapability.FILE_SAVE,
        AgentCapability.SS_ACTIVITY,
        AgentCapability.OPEN_PAGE,
        AgentCapability.PAGE_CONTEXT,
        AgentCapability.STUDY_SEAT,
    )

    /** 没有缺项：工具表与手机同一份（设闹钟除外），不另说明。 */
    override val gapNote: String? = null

    /** 设置改完要通知外壳重读（外观、底栏）。外壳在组合里挂上。 */
    var onSettingsChanged: () -> Unit = {}

    override val io: CoroutineDispatcher = Dispatchers.IO

    // ── 端装配 ────────────────────────────────────────────────────────────────

    override fun tools(config: AgentConfig): AgentTools = buildTools(config, interactive = false)

    /**
     * 聊天里的工具入口：与 Android 一样放行交互式登录（聊天是用户主动发起的），
     * 后台卡片继续走 [tools] 的静默档。不这么分，聊天里点「打开页面」会永远拿到 `not_in_chat`。
     */
    override fun interactiveTools(config: AgentConfig): AgentTools = buildTools(config, interactive = true)

    private fun buildTools(config: AgentConfig, interactive: Boolean): AgentTools =
        demo?.let { com.xjtu.toolbox.agent.demoAgentTools(it, memory(), DesktopDocBackend, this, interactive, pageOpenable = { r -> r.id in DESKTOP_OPENABLE_ROUTE_IDS }) { com.xjtu.toolbox.yellowpage.YellowPageApi(yellowPageClient) } } ?: CompositeAgentTools(
        primary = AgentToolRegistry(
            // 每次调用重建一份：env 与 `AgentMemory` 都按当前账号解析存储（切账号即切文件）。
            env = DesktopAgentToolEnv(auth),
            memory = agentMemory(),
            host = this,
            allowInteractiveLogin = interactive,
            ocrKey = config.webSearchKey,
        ),
        extras = listOfNotNull(
            com.xjtu.toolbox.agent.WeatherAgentTools(refresh = interactive),
            com.xjtu.toolbox.inbox.SelfTodoAgentTools,
            com.xjtu.toolbox.degree.DegreeAgentTools(
                com.xjtu.toolbox.degree.AppDegreeSource(auth.sessionManager) {
                    com.xjtu.toolbox.degree.degreeCurrentCourses(auth.sessionManager, desktopAccountCache(accountId))
                },
            ),
            com.xjtu.toolbox.campusmap.CampusMapAgentTools(),
            com.xjtu.toolbox.bus.BusAgentTools(com.xjtu.toolbox.bus.BusApi(yellowPageClient)),
            com.xjtu.toolbox.venue.venueAgentTools(auth.sessionManager, interactive),
            config.webSearchKey.takeIf { it.isNotEmpty() }?.let { DeepSeekWebTools(it) },
        ),
    )

    // ── app_setting：只认桌面真有的那几项 ─────────────────────────────────────

    override val appSettingKeys: List<String> = DESKTOP_SETTING_KEYS

    private val appSettings = DesktopAppSettings(
        store = desktopSettings,
        tabIds = { desktopTabs(desktopSettings.bottomBar, AccountContext.activeAccountType).ids },
        onChanged = { onSettingsChanged() },
        onNetworkModeChanged = { auth.detectAccessMode() },
    )

    override fun readAppSettings(): String = appSettings.read()

    override fun writeAppSetting(key: String, value: String): String = appSettings.write(key, value)

    override val supportsMcp get() = demo == null
    override fun mcpTools(config: AgentConfig, confirm: suspend (String, String, String) -> Boolean): AgentTools {
        val sessionCurrent = captureSession()
        val expectedAccount = accountId
        return com.xjtu.toolbox.agent.McpAgentTools(
            config,
            confirm,
            active = { demo == null && sessionCurrent() && accountId == expectedAccount },
        )
    }
    override suspend fun testMcp(config: AgentConfig): String {
        val sessionCurrent = captureSession()
        val expectedAccount = accountId
        return com.xjtu.toolbox.agent.McpAgentTools(
            config,
            confirm = { _, _, _ -> false },
            active = { demo == null && sessionCurrent() && accountId == expectedAccount },
        ).testConnection()
    }

    override fun transport(): AgentTransport = SseAgentTransport()

    // ── 登录态那几件 ──────────────────────────────────────────────────────────

    override val accountId: String get() = if (demo != null) com.xjtu.toolbox.account.DEMO_ACCOUNT_ID else AccountContext.activeAccountId.orEmpty()

    /** 打招呼用的名字：空串（只问候，不写名字）。 */
    override val greetingName: String = ""

    override fun personaPrompt(): String = if (demo == null) com.xjtu.toolbox.agent.PidaiAppearanceHost.persona() else ""

    /** 登录态指纹：与 `:app` 的 `isLoggedIn|activeUsername` 同义（这一端用户名就是激活账号）。 */
    override val loginKey: String get() = if (demo != null) accountId else "${auth.loggedIn}|${AccountContext.activeAccountId.orEmpty()}"

    /** 正在等用户回短信验证码的那次询问（桌面有同一条链：`DesktopMfaDialog` 就是它弹的窗）。 */
    override val mfaRequests: Flow<AgentMfaRequest?>?
        get() = if (demo != null) null else auth.sessionManager.activeMfaRequest
            .map { req -> req?.let { AgentMfaRequest(it.siteName) } }

    // ── 落盘与取数（`:data` 的那四个类，构造后按账号动态解析路径）────────────

    private fun suffix() = if (demo != null) com.xjtu.toolbox.agent.demoAgentSuffix else AccountContext.safeSuffix()
    override fun memory() = if (demo != null) com.xjtu.toolbox.agent.demoAgentMemory { secureKeyValueStore(it) } else agentMemory()

    private val sessionStore = AgentSessionStore(
        suffixOf = ::suffix,
        extraImageDirsOf = { listOf(DesktopAgentImages.dir(suffix())) },
    )

    /** 非敏感那半的存储：必须传 `secureKeyValueStore`（0600 的 `agent_config*<账号后缀>.properties`）。 */
    private val configStore = AgentConfigStore(
        suffixOf = ::suffix,
        plainStoreOf = { secureKeyValueStore(it) },
        secureStoreOf = { suffix ->
            protectedSecureKeyValueStore(
                AgentConfigStore.STORE_SECURE + suffix,
                AgentConfigStore.STORE_LEGACY + suffix,
                protector,
            )
        },
    )

    private fun agentMemory(): AgentMemory =
        AgentMemory(storeOf = { secureKeyValueStore(AgentMemory.STORE + AccountContext.safeSuffix()) })

    override fun sessions(): AgentSessionPersistence = sessionStore

    override fun loadConfig(): AgentConfig = configStore.load()

    override fun saveConfig(config: AgentConfig) = configStore.save(config)

    override suspend fun fetchModels(config: AgentConfig): List<String> = AgentModelFetcher.fetch(config)

    override suspend fun generateTitle(config: AgentConfig, userMsg: String, assistantMsg: String): String? =
        AgentTitleGen.generate(config, userMsg, assistantMsg)

    // ── 附件图（见 [AgentCapability.IMAGE_INPUT] 与 [DesktopAgentImages]）────────

    /** 这张附件图还在不在：拷进缓存根 `agent_images<suffix>` 的那一份还在地上。 */
    override fun imageFileExists(path: String): Boolean = File(path).isFile

    /** 读一张附件图的字节（气泡里那颗缩略图解码用）。 */
    override fun readImageBytes(path: String): ByteArray? = runCatching { File(path).readBytes() }.getOrNull()

    /** 带图消息要的 `data:image/…;base64,…`（形状见 `AgentVision.userContent`）。 */
    override fun imageDataUri(path: String): String? = DesktopAgentImages.dataUri(path)

    /** 会话被删 / 附件被撤回：把落盘的那几张也删掉（文件本来就不在时什么都不做）。 */
    override fun deleteImageFiles(paths: List<String>) {
        paths.forEach { runCatching { File(it).delete() } }
    }

    // ── 存文件（见 [AgentCapability.FILE_SAVE]）────────────────────────────────

    /**
     * 「存进下载」：学辅资料按 id 下载到 `~/Downloads`，用的就是浏览页那个保存器
     * （同名不覆盖、先写临时文件再改名）。与 Android 的 `saveZyxfFile` 同一句话术。
     */
    override suspend fun saveZyxfFile(fileId: Int): String? = withContext(Dispatchers.IO) {
        runCatching { com.xjtu.toolbox.zyxf.ZyxfApi.download(DesktopZyxfSaver(), fileId) }
            .getOrNull()
            ?.let { DesktopStrings.current.savedToDownloads }
    }
}
