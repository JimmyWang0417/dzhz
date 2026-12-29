package com.xjtu.toolbox.agent

import io.github.dzhz.ui.theme.ThemeReveal
import com.xjtu.toolbox.card.todayCardFloat
import com.xjtu.toolbox.zyxf.download
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.AlarmClock
import android.util.Base64
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.data.CredentialStore
import com.xjtu.toolbox.data.DataCache
import com.xjtu.toolbox.util.toJavaTime
import com.xjtu.toolbox.util.toKx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDateTime
import java.io.File
import java.util.UUID
import com.xjtu.toolbox.network.HttpClients
import com.xjtu.toolbox.app.l10n.AppStrings

/** Android 侧的屁岱宿主面：`:feature:agent` 的 [AgentHost] 收的那些「这一端有什么」在这边各自是谁。 */ // l10n-ignore
internal class AndroidAgentHost(
    private val context: Context,
    private val loginState: AppLoginState,
    private val demo: com.xjtu.toolbox.demo.DemoScheduleHost? = null,
) : AgentHost {

    override fun captureSession(): () -> Boolean = com.xjtu.toolbox.dev.DemoOptions.captureSession(demo)

    override fun termWeek(): Int? = if (demo != null) null else runCatching {
        com.xjtu.toolbox.schedule.ScheduleCache.currentWeek(
            com.xjtu.toolbox.data.DataCache(context),
        )
    }.getOrNull()

    override val knowsNow get() = true

    override suspend fun nowFacts(now: LocalDateTime): String? =
        if (demo != null) AgentNowFacts.ofDemo(now, demo)
        else AgentNowFacts.of(
            now,
            com.xjtu.toolbox.schedule.LocalAgenda.load(context, rememberCourseNames = false),
            com.xjtu.toolbox.library.LibrarySeatStore.load(context),
            com.xjtu.toolbox.emptyroom.StudySeatStore.current(now = now),
        )

    override val honored: Set<AgentCapability> = if (demo == null) AgentCapability.entries.toSet() else setOf(AgentCapability.IMAGE_INPUT, AgentCapability.OPEN_PAGE, AgentCapability.PAGE_CONTEXT)

    /** 阻塞 IO 走 `Dispatchers.IO`（`:core` 的默认值是 `Dispatchers.Default`）。 */ // l10n-ignore
    override val io: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO

    // ── 端装配 ────────────────────────────────────────────────────────────────

    override fun tools(config: AgentConfig): AgentTools = buildTools(config, interactiveLogin = false)
    override fun interactiveTools(config: AgentConfig): AgentTools = buildTools(config, interactiveLogin = true)

    private fun buildTools(config: AgentConfig, interactiveLogin: Boolean): AgentTools {
        if (demo != null) return demoAgentTools(demo, memory(), AndroidDocBackend(context), this, interactiveLogin) {
            com.xjtu.toolbox.yellowpage.appYellowPageApi(context, demo.student.studentId)
        }
        val wechat = WeChatSearchTools()
        return CompositeAgentTools(
            primary = AgentToolRegistry(
                // 每次重建：env 里的 DataCache 绑的是创建时的账号（见 AgentViewModel）。
                env = AndroidAgentToolEnv(context, loginState),
                host = this,
                allowInteractiveLogin = interactiveLogin,
                ocrKey = config.webSearchKey,
            ),
            // 各 feature 自带的工具（只实现 :shared:model 的 AgentTools），在入口这里并进来
            extras = listOfNotNull(
                WeatherAgentTools(refresh = interactiveLogin),
                com.xjtu.toolbox.inbox.SelfTodoAgentTools,
                com.xjtu.toolbox.campusmap.CampusMapAgentTools(locate = { AgentLocation.current(context) }),
                PidaiTaskAgentTools,
                CommunityPostAgentTools,
                com.xjtu.toolbox.bus.BusAgentTools(com.xjtu.toolbox.bus.appBusApi),
                loginState.sessionManager?.let { com.xjtu.toolbox.degree.DegreeAgentTools(com.xjtu.toolbox.degree.appDegreeSource(context, it)) },
                loginState.sessionManager?.let { com.xjtu.toolbox.venue.venueAgentTools(it, interactiveLogin) },
                config.webSearchKey.takeIf { it.isNotEmpty() }?.let { DeepSeekWebTools(it, localFetch = wechat::readArticle) },
                wechat,
                // 已启用且允许小岱调用的插件工具；定义来自 plugin.json，不加载 dex
                com.xjtu.toolbox.plugin.PluginAgentTools(
                    com.xjtu.toolbox.plugin.PluginManager.get(context),
                ),
            ),
        )
    }

    override val supportsMcp get() = demo == null
    override fun mcpTools(config: AgentConfig, confirm: suspend (String, String, String) -> Boolean): AgentTools =
        com.xjtu.toolbox.agent.McpAgentTools(config, confirm)
    override suspend fun testMcp(config: AgentConfig): String =
        com.xjtu.toolbox.dev.DemoOptions.normalOperation {
            com.xjtu.toolbox.agent.McpAgentTools(config, confirm = { _, _, _ -> false }).testConnection()
                .also { com.xjtu.toolbox.auth.checkSessionGuard() }
        }

    /** 「我的」学生资料工具：公开字段直接读，个人级每次确认，敏感级不返回（#721）。 */ // l10n-ignore
    override fun studentInfoTools(config: AgentConfig, confirm: suspend (fields: List<String>) -> Boolean): AgentTools =
        StudentInfoAgentTools(
            fetch = { if (demo != null) com.xjtu.toolbox.profile.StudentInfoSource.demo(demo.student) else com.xjtu.toolbox.profile.StudentInfoSource.fetch(loginState) },
            confirm = confirm,
        )

    override fun transport(): AgentTransport {
        val current = captureSession()
        val delegate = SseAgentTransport()
        suspend fun ensureCurrent() {
            com.xjtu.toolbox.auth.checkSessionGuard()
            if (!current()) throw com.xjtu.toolbox.auth.StaleSessionOperation()
        }
        return object : AgentTransport {
            override suspend fun stream(
                config: AgentConfig,
                reqBody: kotlinx.serialization.json.JsonObject,
                onDelta: suspend (String) -> Unit,
                onReasoningDelta: suspend (String) -> Unit,
            ): com.xjtu.toolbox.agent.AgentStreamResult {
                ensureCurrent()
                return delegate.stream(config, reqBody,
                    { ensureCurrent(); onDelta(it) }, { ensureCurrent(); onReasoningDelta(it) },
                ).also { ensureCurrent() }
            }
        }
    }

    // ── 登录态 ────────────────────────────────────────────────────────────────

    override val accountId: String get() = if (demo != null) com.xjtu.toolbox.account.DEMO_ACCOUNT_ID else loginState.accountId

    /** 打招呼用缓存昵称，退一站通姓名。 */ // l10n-ignore
    override val greetingName: String
        get() = demo?.student?.name ?: loginState.cachedNickname.orEmpty()
            .ifBlank { loginState.ywtbUserInfo?.userName.orEmpty() }

    override val loginKey: String get() = if (demo != null) accountId else "${loginState.isLoggedIn}|${loginState.activeUsername}"

    override val mfaRequests: Flow<AgentMfaRequest?>?
        get() = if (demo != null) null else loginState.sessionManager?.activeMfaRequest
            ?.map { req -> req?.let { AgentMfaRequest(it.siteName) } }

    // ── 工具表里那几档端能力 ──────────────────────────────────────────────────

    override fun setAlarm(hour: Int?, minute: Int?, message: String?, days: String?): String =
        when (val plan = agentAlarmPlan(hour, minute, days)) {
            is AgentAlarmPlan.Invalid -> plan.reply
            is AgentAlarmPlan.Ok -> try {
                val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    putExtra(AlarmClock.EXTRA_HOUR, plan.hour)
                    putExtra(AlarmClock.EXTRA_MINUTES, plan.minute)
                    putExtra(AlarmClock.EXTRA_MESSAGE, message?.takeIf { it.isNotBlank() } ?: AppStrings.current.agentReminderDefaultTitle)
                    if (plan.repeatOnIsoDays.isNotEmpty()) {
                        putExtra(AlarmClock.EXTRA_DAYS, ArrayList(plan.repeatOnIsoDays.map { calendarDayOf(it) }))
                    }
                    putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                ToolReply.handedOff("alarm", "time: ${"%02d:%02d".format(plan.hour, plan.minute)}" +
                    (message?.takeIf { it.isNotBlank() }?.let { "; label: $it" } ?: ""))
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                ToolReply.failed("set_alarm", e.message ?: "no_alarm_app")
            }
        }

    /** `java.util.Calendar` 的星期号：周日在第 1 位（与 [agentAlarmPlan] 的 ISO 号只差一个换算）。 */ // l10n-ignore
    private fun calendarDayOf(isoDay: Int): Int = when (isoDay) {
        1 -> java.util.Calendar.MONDAY
        2 -> java.util.Calendar.TUESDAY
        3 -> java.util.Calendar.WEDNESDAY
        4 -> java.util.Calendar.THURSDAY
        5 -> java.util.Calendar.FRIDAY
        6 -> java.util.Calendar.SATURDAY
        else -> java.util.Calendar.SUNDAY
    }

    /** `app_setting` 只认这几项：改名/新增都要两边一起动（工具表的 enum 与这里）。 */ // l10n-ignore
    private val writableSettingKeys = listOf(
        "dark_mode", "dynamic_color", "show_quick_actions",
        "default_tab", "network_mode",
        "update_channel", "update_track", "receive_preview_updates",
    )

    override fun readAppSettings(): String {
        val cs = CredentialStore(context)
        return buildString {
            append("当前应用设置：\n") // l10n-ignore
            append("• dark_mode（深色模式）：${cs.darkMode}　可选 system/light/dark\n") // l10n-ignore
            append("• dynamic_color（跟随系统取色）：${cs.dynamicColor}　可选 true/false\n") // l10n-ignore
            append("• show_quick_actions（首页常用功能）：${cs.showQuickActions}　可选 true/false\n") // l10n-ignore
            append("• default_tab（启动页）：${cs.defaultTab}　可选当前底栏上的格子 ${cs.bottomTabs.joinToString("/")}（底栏组成在 设置 → 外观 → 底栏 里改）\n") // l10n-ignore
            append("• network_mode（网络模式）：${cs.networkMode}　可选 auto/direct/vpn\n") // l10n-ignore
            // 账号类型按学校登记的身份自动识别（AccountTypeDetection），不是能改的设置
            append("• 账号类型（只读，按学校登记的身份自动识别）：${loginState.accountType.displayName}\n") // l10n-ignore
            append("• update_channel（下载线路）：${cs.updateChannel}（${com.xjtu.toolbox.update.AppUpdater.channelLabel(cs.updateChannel)}）　可选 ${com.xjtu.toolbox.update.AppUpdater.channelKeys.joinToString("/")}\n") // l10n-ignore
            if (com.xjtu.toolbox.BuildConfig.IS_DEV_APP) {
                append("• update_track（更新版本类型，只读）：dev（开发版，独立应用「岱宗盒子 Dev」固定接收开发版）") // l10n-ignore
            } else {
                append("• update_track（更新版本类型）：${cs.updateTrack.key}（${cs.updateTrack.label}）　可选 stable/beta（开发版是独立应用「岱宗盒子 Dev」，在 设置 → 更新 里安装）") // l10n-ignore
            }
        }
    }

    override fun writeAppSetting(key: String, value: String): String {
        val cs = CredentialStore(context)
        return when (key.trim()) {
            "dark_mode" -> {
                val v = value.trim().lowercase()
                if (v !in listOf("system", "light", "dark")) ToolReply.badValue("dark_mode", "system/light/dark")
                else {
                    // 没有手指的位置，从屏幕中间铺开；界面没在前台就直接改
                    ThemeReveal.change(fromTouch = false, animate = v != cs.darkMode) { cs.darkMode = v }
                    "已将深色模式设为 $v（已即时生效）。" // l10n-ignore
                }
            }
            "dynamic_color" -> {
                val b = agentParseBoolSetting(value) ?: return ToolReply.badValue("dynamic_color", "true/false")
                cs.dynamicColor = b
                "已${if (b) "开启" else "关闭"}跟随系统取色（已即时生效）。" // l10n-ignore
            }
            "show_quick_actions" -> {
                val b = agentParseBoolSetting(value) ?: return ToolReply.badValue("show_quick_actions", "true/false")
                cs.showQuickActions = b
                "已${if (b) "显示" else "隐藏"}首页常用功能（已即时生效）。" // l10n-ignore
            }
            "default_tab" -> {
                val v = value.trim().uppercase()
                if (v !in cs.bottomTabs) ToolReply.badValue("default_tab", cs.bottomTabs.joinToString("/"))
                else { cs.defaultTab = v; "已将启动页设为 $v（下次冷启动生效）。" } // l10n-ignore
            }
            "network_mode" -> {
                val v = when (value.trim().lowercase()) {
                    "auto", "自动", "自动检测" -> CredentialStore.NETWORK_AUTO // l10n-ignore
                    "direct", "直连", "强制直连" -> CredentialStore.NETWORK_DIRECT // l10n-ignore
                    "vpn", "webvpn", "强制 webvpn" -> CredentialStore.NETWORK_VPN // l10n-ignore
                    else -> return ToolReply.badValue("network_mode", "auto/direct/vpn")
                }
                cs.networkMode = v
                "已将网络模式设为 $v。" // l10n-ignore
            }
            "update_channel" -> {
                val raw = value.trim().lowercase()
                val accepted = com.xjtu.toolbox.update.AppUpdater.channelKeys + listOf("stable", "beta")
                if (raw !in accepted) {
                    ToolReply.badValue("update_channel", com.xjtu.toolbox.update.AppUpdater.channelKeys.joinToString("/"))
                } else {
                    val v = com.xjtu.toolbox.update.AppUpdater.normalizeChannel(raw)
                    cs.updateChannel = v
                    "已将更新通道设为 $v（${com.xjtu.toolbox.update.AppUpdater.channelLabel(v)}）。" // l10n-ignore
                }
            }
            "update_track" -> {
                val raw = value.trim().lowercase()
                if (com.xjtu.toolbox.BuildConfig.IS_DEV_APP) {
                    DEV_APP_TRACK_REPLY
                } else if (raw == "dev") {
                    "开发版已改为独立应用「岱宗盒子 Dev」，不能在本应用里切换；可以在 设置 → 更新 → 安装开发版 里安装，与本应用并存。" // l10n-ignore
                } else if (raw !in listOf("stable", "beta")) {
                    ToolReply.badValue("update_track", "stable/beta")
                } else {
                    val track = com.xjtu.toolbox.update.UpdateTrack.fromKey(raw)
                    cs.updateTrack = track
                    "已将更新版本类型设为 ${track.label}。" // l10n-ignore
                }
            }
            "receive_preview_updates" -> {
                if (com.xjtu.toolbox.BuildConfig.IS_DEV_APP) return DEV_APP_TRACK_REPLY
                val b = agentParseBoolSetting(value) ?: return ToolReply.badValue("receive_preview_updates", "true/false")
                cs.updateTrack = if (b) com.xjtu.toolbox.update.UpdateTrack.BETA else com.xjtu.toolbox.update.UpdateTrack.STABLE
                "已将更新版本类型设为 ${cs.updateTrack.label}。" // l10n-ignore
            }
            else -> ToolReply.badValue("key", writableSettingKeys.joinToString("/"))
        }
    }

    // ── 落盘与取数（`:data` 的那四个类，构造后按账号动态解析路径）────────────

    private fun suffix() = if (demo != null) demoAgentSuffix else AccountContext.safeSuffix()
    private val sessionStore = AgentSessionStore(suffixOf = ::suffix)
    private val configStore = AgentConfigStore(suffixOf = ::suffix)
    override fun memory() = if (demo != null) demoAgentMemory() else super.memory()

    override fun sessions(): AgentSessionPersistence = sessionStore

    override fun loadConfig(): AgentConfig = configStore.load()

    override fun saveConfig(config: AgentConfig) = configStore.save(config)

    override suspend fun fetchModels(config: AgentConfig): List<String> =
        com.xjtu.toolbox.auth.withSessionGuard(captureSession()) {
            AgentModelFetcher.fetch(config).also { com.xjtu.toolbox.auth.checkSessionGuard() }
        }

    override suspend fun generateTitle(config: AgentConfig, userMsg: String, assistantMsg: String): String? =
        com.xjtu.toolbox.auth.withSessionGuard(captureSession()) {
            AgentTitleGen.generate(config, userMsg, assistantMsg).also { com.xjtu.toolbox.auth.checkSessionGuard() }
        }

    override fun personaPrompt(): String = if (demo == null) PidaiAppearanceHost.persona() else ""

    // ── 首屏快照 ──────────────────────────────────────────────────────────────

    override fun welcomeFacts(now: LocalDateTime): WelcomeFacts =
        if (demo == null) AndroidWelcomeFactsLoader.load(context, now.toJavaTime()) else WelcomeFacts()

    // ── 图片：远程图引擎 + 附件那几件 ─────────────────────────────────────────

    override val images: AgentImageLoader = AndroidAgentImages

    override fun imageFileExists(path: String): Boolean = File(path).isFile

    override fun readImageBytes(path: String): ByteArray? =
        runCatching { File(path).readBytes() }.getOrNull()

    override fun imageDataUri(path: String): String? = runCatching {
        val f = File(path)
        if (!f.isFile) return null
        "data:image/jpeg;base64," + Base64.encodeToString(f.readBytes(), Base64.NO_WRAP)
    }.getOrNull()

    override fun deleteImageFiles(paths: List<String>) {
        paths.forEach { runCatching { File(it).delete() } }
    }

    override fun sharedMaterials(): AgentShareStore? = if (demo == null) androidAgentShareStore() else null

    override fun copySharedImages(paths: List<String>): List<String> = paths.mapNotNull { path ->
        runCatching { File(path).copyTo(File(agentImageDir(context), "${UUID.randomUUID()}.jpg")).absolutePath }.getOrNull()
    }

    override suspend fun readPlanImage(name: String): DecodedPlanImage? = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(File(context.cacheDir, "library_plan"), name.replace('/', '_'))
            if (!file.isFile) return@runCatching null
            val bytes = file.readBytes()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = if (bounds.outWidth > 1600) 2 else 1
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                ?.let { bmp -> DecodedPlanImage(bmp.asImageBitmap(), bounds.outWidth) }
        }.getOrNull()
    }

    override suspend fun saveZyxfFile(fileId: Int): String? = withContext(Dispatchers.IO) {
        runCatching { com.xjtu.toolbox.zyxf.ZyxfApi.download(com.xjtu.toolbox.zyxf.AndroidZyxfSaver(context), fileId) }.getOrNull()
            ?.let { AppStrings.current.agentSavedToDownloads }
    }

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val stopGeneration = Runnable { AgentGenerationService.stop(context.applicationContext) }

    override fun generating(active: Boolean) {
        mainHandler.removeCallbacks(stopGeneration)
        if (active) AgentGenerationService.start(context.applicationContext)
        // 晚一秒停：排队的下一条紧接着开始时不必先停再起（停了之后在后台起不来）
        else mainHandler.postDelayed(stopGeneration, 1_000)
    }
}

// ── 相册挑图（`:feature:agent` 的 AgentImagePicker 在这一端的实现）──────────────────────

private data class PendingAgentImages(
    val room: Int,
    val current: () -> Boolean,
    val directory: File,
    val onPicked: (List<String>) -> Unit,
)

/** 系统相册挑图：`:app` 用 `rememberLauncherForActivityResult` 实现 `:core` 的那格缝。 */ // l10n-ignore
@Composable
internal fun rememberAndroidAgentImagePicker(demo: com.xjtu.toolbox.demo.DemoScheduleHost? = null): AgentImagePicker {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // 待回填的（还能再带几张 → 回调），选完由系统回调里取走并清空。
    var pending by remember { mutableStateOf<PendingAgentImages?>(null) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(AgentVision.MAX_IMAGES_PER_MESSAGE)
    ) { uris ->
        val p = pending
        pending = null
        if (uris.isEmpty() || p == null) return@rememberLauncherForActivityResult
        if (!p.current()) return@rememberLauncherForActivityResult
        scope.launch {
            val added = mutableListOf<String>()
            var delivered = false
            try {
                withContext(Dispatchers.IO) {
                    for (uri in uris.take(p.room)) {
                        if (!p.current()) break
                        attachAgentImage(context, uri, p.directory, p.current)?.let { added.add(it) }
                    }
                }
                if (p.current()) {
                    p.onPicked(added)
                    delivered = true
                }
            } finally {
                if (!delivered) added.forEach { File(it).delete() }
            }
        }
    }
    return remember(launcher, context, demo) {
        AgentImagePicker { room, onPicked ->
            val current = com.xjtu.toolbox.dev.DemoOptions.captureSession(demo)
            if (!current()) return@AgentImagePicker
            pending = PendingAgentImages(room, current, agentImageDir(context, if (demo != null) demoAgentSuffix else AccountContext.safeSuffix()), onPicked)
            launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
    }
}

/** Dev 应用（#926）里改更新轨道的统一答复：它固定接收开发版。 */ // l10n-ignore
private const val DEV_APP_TRACK_REPLY =
    "这是开发版独立应用「岱宗盒子 Dev」，固定接收开发版更新，不能切换；测试版和正式版请安装「岱宗盒子」。" // l10n-ignore

/** 压缩后最长边。对齐服务端的重采样尺寸，再大不会提高识别效果，只会更慢。 */ // l10n-ignore
private const val AGENT_IMAGE_MAX_EDGE = 1300
private const val AGENT_TEXTBOOK_IMAGE_MAX_EDGE = 2000

private const val AGENT_IMAGE_JPEG_QUALITY = 88

private const val AGENT_IMAGE_DIR = "agent_images"

private const val AGENT_IMAGE_TAG = "AgentVision"

internal fun agentImageDir(context: Context, suffix: String = AccountContext.safeSuffix()): File =
    File(context.filesDir, "$AGENT_IMAGE_DIR$suffix")
        .apply { mkdirs() }

/** 把用户选中的图片压好存进私有目录，返回文件绝对路径；失败返回 null。 */ // l10n-ignore
internal fun attachAgentImage(
    context: Context,
    uri: Uri,
    directory: File = agentImageDir(context),
    isCurrent: () -> Boolean = { true },
): String? = runCatching {
    writeAgentImage(ImageDecoder.createSource(context.contentResolver, uri), directory, isCurrent)
}.onFailure { Log.w(AGENT_IMAGE_TAG, "attach failed: $uri", it) }.getOrNull()

/** 阅读器的页图直接解码，原图字节无需额外落盘。 */ // l10n-ignore
internal fun attachTextbookPageImage(
    context: Context,
    bytes: ByteArray,
    account: String?,
    isCurrent: () -> Boolean,
): String? = runCatching {
    if (isCurrent()) writeAgentImage(
        ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes)),
        agentImageDir(context, AccountContext.suffixFor(account)),
        isCurrent,
        maxEdge = AGENT_TEXTBOOK_IMAGE_MAX_EDGE,
    ) else null
}.onFailure { Log.w(AGENT_IMAGE_TAG, "attach textbook page failed", it) }.getOrNull()

private fun writeAgentImage(
    source: ImageDecoder.Source,
    directory: File,
    isCurrent: () -> Boolean,
    maxEdge: Int = AGENT_IMAGE_MAX_EDGE,
): String? {
    if (!isCurrent()) return null
    val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.isMutableRequired = false
        val longEdge = maxOf(info.size.width, info.size.height)
        if (longEdge > maxEdge) {
            val scale = maxEdge.toFloat() / longEdge
            decoder.setTargetSize(
                (info.size.width * scale).toInt().coerceAtLeast(1),
                (info.size.height * scale).toInt().coerceAtLeast(1),
            )
        }
    }
    try {
        if (!isCurrent()) return null
        val out = File(directory, "${UUID.randomUUID()}.jpg")
        var keep = false
        try {
            keep = out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, AGENT_IMAGE_JPEG_QUALITY, it) } &&
                isCurrent()
            return out.absolutePath.takeIf { keep }
        } finally {
            if (!keep) out.delete()
        }
    } finally {
        bitmap.recycle()
    }
}

// ── 回复里的远程图─────────────────────

/** 回复里的远程图。 */ // l10n-ignore
private object AndroidAgentImages : AgentImageLoader {
    private const val MAX_BYTES = 8L * 1024 * 1024
    private const val TARGET_PX = 1080

    private val cache = object : android.util.LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val failed = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val client by lazy {
        // 图片地址是模型给的：走和联网搜索同一套公网策略，不让它摸到内网
        AgentWeb.applyPublicNetworkPolicy(HttpClients.base.newBuilder())
            .connectTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }

    override fun cached(url: String): ImageBitmap? = cache.get(url)?.asImageBitmap()

    override fun hasFailed(url: String): Boolean = url in failed

    override suspend fun load(url: String): ImageBitmap? {
        if (!url.startsWith("https://") || url in failed) return null
        cache.get(url)?.let { return it.asImageBitmap() }
        return withContext(Dispatchers.IO) {
            runCatching {
                val bytes = client.newCall(okhttp3.Request.Builder().url(url).get().build()).execute().use { resp ->
                    val len = resp.body?.contentLength() ?: -1L
                    if (!resp.isSuccessful || len > MAX_BYTES) return@use null
                    resp.body?.bytes()?.takeIf { it.size <= MAX_BYTES }
                } ?: return@runCatching null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (bounds.outWidth / sample > TARGET_PX * 2) sample *= 2
                BitmapFactory.decodeByteArray(
                    bytes, 0, bytes.size,
                    BitmapFactory.Options().apply { inSampleSize = sample },
                )
            }.getOrNull()?.also { cache.put(url, it) }?.asImageBitmap() ?: null.also { failed.add(url) }
        }
    }
}

// ── 首屏那几张卡片的本地数据快照────────

/** 首屏要用的本地数据快照。 */ // l10n-ignore
private object AndroidWelcomeFactsLoader {

    fun load(ctx: Context, now: java.time.LocalDateTime = java.time.LocalDateTime.now(com.xjtu.toolbox.util.CampusZoneId)): WelcomeFacts = runCatching {
        val today = now.toLocalDate()
        val cache = DataCache(ctx)
        // 与桌面小组件同一口径：教务课 + 自建日程
        val agenda = com.xjtu.toolbox.schedule.LocalAgenda.load(ctx)
        fun on(date: java.time.LocalDate): List<com.xjtu.toolbox.schedule.CourseItem> =
            if (agenda?.start == null) emptyList()
            else agenda.coursesOn(date.toKx()).distinctBy { Triple(it.courseName, it.startSection, it.location) }
        // 按真实钟点比（自建日程有自己的分钟级时间，不能只看节次）
        val nowMinute = now.hour * 60 + now.minute
        val summer = com.xjtu.toolbox.schedule.XjtuTime.isSummerTime(today.monthValue)
        val todayCourses = on(today)
        val upcoming = todayCourses.filter { c -> c.clockMinutes(summer).first > nowMinute }
        val prefs = com.xjtu.toolbox.card.CampusCardCache.cardPrefs(ctx)
        WelcomeFacts(
            chatter = AndroidChatterFacts.load(ctx, today.toKx(), agenda),
            nextToday = upcoming.firstOrNull(),
            todayLeft = upcoming.size,
            tomorrow = on(today.plusDays(1)),
            exam = com.xjtu.toolbox.schedule.cachedNextExam(DataCache(ctx)),
            balance = prefs.getFloat("card_balance_cache", -1f),
            todaySpend = prefs.todayCardFloat("card_today_spend_cache"),
        )
    }.getOrDefault(WelcomeFacts())
}
