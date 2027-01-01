package com.xjtu.toolbox.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.xjtu.toolbox.auth.CasGate
import com.xjtu.toolbox.desktop.archive.DesktopAutoSyncService
import com.xjtu.toolbox.desktop.l10n.DesktopStrings
import com.xjtu.toolbox.desktop.media.openWithSystemProgram
import com.xjtu.toolbox.desktop.notify.DesktopReminderService
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.secureKeyValueStore
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.xjtu.toolbox.desktop.archive.DesktopArchiveHost
import com.xjtu.toolbox.core.net.createToolboxClient
import com.xjtu.toolbox.network.CampusDirectProxySelector
import com.xjtu.toolbox.platform.InstanceLock
import com.xjtu.toolbox.platform.StoreWriteGate
import io.github.dzhz.ui.glass.live.DesktopGraphics
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import io.ktor.client.HttpClient
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.awt.Desktop
import java.net.URI
import java.util.concurrent.Executors
import kotlin.system.exitProcess
import org.jetbrains.skiko.GraphicsApi


/** 免登录接口用的共享 Ktor 客户端（现在只有黄页）。 */
internal val yellowPageClient: HttpClient by lazy { createToolboxClient() }
/** `./gradlew :desktop:run` —— 真窗口。参数见 [DesktopActivation.parse]：`--quit`、`xjtu://…`。 */
fun main(args: Array<String>) = runDesktop(args, ::launchDesktop)

internal fun runDesktop(args: Array<String>, launch: (AppRoute?, Boolean) -> Unit) {
    // 第二个进程（点通知、安装器 --quit、协议拉起）：交给正在运行的那个实例，自己不碰任何存储。
    val command = DesktopActivation.parse(args)
    if (command != null && DesktopActivation.submit(command)) exitProcess(0)
    if (command is ActivationCommand.Quit) exitProcess(0) // 没人在跑，也就没什么可退的
    com.xjtu.toolbox.ui.connectUiStore()
    val deepLink: AppRoute? = (command as? ActivationCommand.Open)?.route
    // 安装器写的开机自启命令带 `--background`：开机时最小化启动，不弹到用户脸上（#1014）
    val startInBackground = args.any { it.equals("--background", ignoreCase = true) }

    // 必须在首次创建 HttpClients / Ktor 客户端前安装：macOS OpenJDK 会自动读取系统代理（如 Clash），
    // 导致 *.xjtu.edu.cn 被送进代理而超时；校园网强制直连，外部域名（GitHub 更新、AI 接口）照常走系统代理。
    CampusDirectProxySelector.install()
    launch(deepLink, startInBackground)
}

private fun launchDesktop(deepLink: AppRoute?, startInBackground: Boolean) {
    // ── 单实例闸门（B-13）──
    //
    // 键值存储是「init 整份读进内存、每次改动整份回写」的，两个进程同开就是互相覆盖（桌面窗口 +
    // `:server` 的 serve，或者两个桌面窗口）。所以**在碰任何存储之前**先抢数据根目录的进程锁：
    // 抢不到就把写闸合上（`StoreWriteGate`），顶栏挂一条横幅说明这一端只读。
    // 抢锁必须在这里、而不是在某个屏里：下面 `DesktopArchiveHost.maybeImportPendingArchive()` 就要写盘了。
    val lock = InstanceLock.acquire("desktop")
    if (!lock.isOwner) StoreWriteGate.goReadOnly(lock.readOnlyReason.orEmpty())
    val readOnlyReason = lock.readOnlyReason
    // 换了版本先清旧缓存：要在读任何缓存、导入存档之前。只读实例写不了盘，留给写者清
    if (lock.isOwner) {
        com.xjtu.toolbox.cache.UpgradeCaches.sweepStores(DesktopBuildConfig.VERSION_NAME) { secureKeyValueStore(it) }
    }
    com.xjtu.toolbox.cache.SavedPagesHost.open = ::desktopAccountCache
    // 每周重复的校车要避开节假日。只读实例也显示日程，所以不放在提醒排程里
    com.xjtu.toolbox.bus.BusTrips.holidays = { account -> com.xjtu.toolbox.schedule.HolidayApi.peekCached(desktopAccountCache(account)).keys }
    // 被拒的密码、待短信验证和登录退避，重启后接着算
    CasGate.persistIn { secureKeyValueStore(CasGate.STORE_NAME) }

    // 会话管家 + 凭据存储 + 登录状态：必须活得比任何一屏长（登录、取数、提醒排程共用）。
    val auth = DesktopAuth()

    // 写者实例才接激活命令、才跑提醒：只读实例去写会话文件正是单实例锁要防的事。
    val quitRequested = mutableStateOf(false)
    var pendingRoute by mutableStateOf(deepLink)
    val autoSync: DesktopAutoSyncService? = if (lock.isOwner) {
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        DesktopActivation.serve(
            appScope,
            lock,
            onQuit = { quitRequested.value = true },
            onOpen = { pendingRoute = it },
        )
        DesktopReminderService(auth, appScope).start()
        DesktopAutoSyncService(appScope)
    } else {
        null
    }
    // macOS 的 `xjtu://` 不走命令行参数，而是 Apple Event 送进已在运行的那个进程（见 DesktopOpenUri）。
    // 写者直接跳；只读实例（`open -n` 之类多开出来的）把它转给写者，自己不碰存储。
    // 回调跑在 AppKit / AWT 线程上，而转交要轮询等写者签收（最多几秒），所以交给一条后台单线程按收到的顺序处理，不卡界面，
    // 也不会让先到的那条晚些回退、盖掉后到的页面；写者没签收（已退出、卡住）就在本实例里跳过去：只读实例看页面不写盘，链接不能静默丢掉。
    val forwarder by lazy {
        Executors.newSingleThreadExecutor { Thread(it, "open-uri-forward").apply { isDaemon = true } }
    }
    DesktopOpenUri.install(onOpen = { route ->
        if (lock.isOwner) {
            pendingRoute = route
        } else {
            forwarder.execute {
                if (!DesktopActivation.submit(ActivationCommand.Open(route))) pendingRoute = route
            }
        }
    })

    // 启动时只跑一次的事放在组合之外：写在 application {} 里每次重组都会再跑
    // 只读实例不导入：键值写入会被写闸静默丢掉，导入标记却照样记下，之后这份存档就再也不导了（#1014）
    // 档案里下载记录、教材书架按当前账号落盘：无已保存账号时延后到登录后再导，避免写进 <store>default。
    // 只认账号、不登录：登录留给界面，那时用的是导入后的网络设置；上次停在演示账号的也不会被登录成真账号
    val initialArchiveImport = if (lock.isOwner) {
        val account = runCatching { auth.savedAccountId() }
            .onFailure { com.xjtu.toolbox.platform.Log.w("Main", "导入前读不出账号", it) }.getOrNull() // l10n-ignore
        runPendingArchiveImportForAccount(account)
    } else {
        ArchiveImportAttempt(attempted = true)
    }
    // 启动导入完成后再开启自动同步，避免竞态访问存储或 AccountContext.activeAccountId；
    // 导入被推迟（还没登录）时同样要等延后导入跑完，由导入的所有者在完成时再 start。
    if (initialArchiveImport.attempted) autoSync?.start()
    // 仅实例所有者启动 Sparkle；startUpdater 失败时 isActive 保持 false，设置页自动回退通用更新检查
    if (lock.isOwner && SparkleBridge.start()) {
        // Sparkle 更新时由 AppKit 终止进程（不经过窗口 onCloseRequest），在 JVM 退出钩子里有界补刷一次同步。
        Runtime.getRuntime().addShutdownHook(Thread {
            kotlinx.coroutines.runBlocking { autoSync?.flushOnShutdown() }
        })
    }
    DesktopFeedback.install()
    // 小游戏全服榜：桌面没有 BuildConfig，直接用正式环境（公开地址，不是密钥）
    com.xjtu.toolbox.game.board.LeaderboardApi.install(com.xjtu.toolbox.game.board.LeaderboardApi.DEFAULT_BASE_URL)
    com.xjtu.toolbox.agent.rive.installPidaiRive()
    com.xjtu.toolbox.agent.PidaiAppearanceHost.load() // 首帧前读入，免得先闪默认形象
    val initialSize = initialWindowSize()

    application {
        val coroutineScope = rememberCoroutineScope()
        var archiveImportDone by remember { mutableStateOf(!lock.isOwner || initialArchiveImport.attempted) }
        var archiveError by remember { mutableStateOf(initialArchiveImport.error) }
        var deferredImportStarted by remember { mutableStateOf(false) }
        LaunchedEffect(auth.loggedIn) {
            if (lock.isOwner && !archiveImportDone && !deferredImportStarted && auth.loggedIn) {
                val account = com.xjtu.toolbox.account.AccountContext.activeAccountId
                    ?: runCatching { auth.savedAccountId() }
                        .onFailure { com.xjtu.toolbox.platform.Log.w("Main", "导入前读不出账号", it) } // l10n-ignore
                        .getOrNull()
                // 真正交给导入所有者（应用级作用域）之后才标记已启动；登录作用域在此之前被取消（登出）⇒ 仍是待办，下次登录重试
                // 先标记再启动：回调（可能把它复位为待办）先于这里的赋值执行时不会被覆盖；没真正启动则撤回
                deferredImportStarted = true
                val launched = launchDeferredArchiveImport(
                        coroutineScope, account,
                        accountLock = auth.accountSwitchLock,
                        accountStillKnown = { id -> auth.accountStore.get(id) != null },
                    ) { attempt ->
                        if (attempt.accountRemoved) {
                            // 账号已被移除：存档保持待办，下次登录别的账号再试，不开同步
                            deferredImportStarted = false
                            return@launchDeferredArchiveImport
                        }
                        if (attempt.attempted) archiveError = attempt.error
                        archiveImportDone = true
                        // start() 自带启动拉取，此时导入已完成，不会与导入竞态
                        autoSync?.start()
                    }
                if (launched == null) deferredImportStarted = false
            }
        }
        val shuttingDown = remember { mutableStateOf(false) }
        val shutdownAndExit: () -> Unit = {
            if (!shuttingDown.value) {
                shuttingDown.value = true
                if (autoSync == null) {
                    exitApplication()
                } else {
                    coroutineScope.launch {
                        autoSync.flushOnShutdown()
                        exitApplication()
                    }
                }
            }
        }
        // 安装器 / 托盘请这一端退出：先有界补刷脏同步，再把窗口关掉退出
        LaunchedEffect(quitRequested.value) { if (quitRequested.value) shutdownAndExit() }
        val owner = remember {
            object : ViewModelStoreOwner {
                override val viewModelStore = ViewModelStore()
            }
        }
        // 会话管家在 main 里建好（提醒排程也用它），组合里只是引用，不重新 new：
        // 重新 new 会换掉站点会话与登录状态，等于每重组一次就掉一次登录。
        // （见上面的 `val auth = DesktopAuth()`）
        val windowState = rememberWindowState(
            size = initialSize,
            position = WindowPosition(Alignment.Center),
            isMinimized = startInBackground && deepLink == null,
        )
        val strings = DesktopStrings.current
        Window(
            onCloseRequest = shutdownAndExit,
            // 只读那一档在窗口标题上也要看得出来（横幅可能被滚走，标题栏一直在）
            title = strings.appTitle + if (readOnlyReason == null) "" else strings.windowReadOnlySuffix,
            state = windowState,
        ) {
            LaunchedEffect(Unit) { window.minimumSize = Dimension(MIN_WINDOW_WIDTH, MIN_WINDOW_HEIGHT) }
            // 写在页面前面：第一帧就按实际的渲染后端决定开不开玻璃
            remember(window) { window.registerGraphics() }
            // 点通知 / 深链：除了切页面，还要把窗口还原、提到前台，否则最小化时看着像没反应（#1014）
            LaunchedEffect(pendingRoute) {
                if (pendingRoute != null) {
                    windowState.isMinimized = false
                    window.toFront()
                    window.requestFocus()
                }
            }
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                XJTUToolBoxTheme {
                    WindowsPasswordInput {
                        ToolboxDesktopApp(
                            auth,
                            readOnlyReason = readOnlyReason,
                            activationRoute = pendingRoute,
                            onActivationConsumed = { pendingRoute = null },
                        )
                    }
                }
            }
            LaunchedEffect(archiveError) {
                archiveError?.let { showBriefMessage(strings.archiveStartupImportFailed(it.message ?: it::class.simpleName.orEmpty())) }
            }
        }

    }
}

/** 登记这个窗口有没有显卡加速。驱动不行时 Skiko 会在运行中退回软件渲染，换了就重新登记。 */
private fun ComposeWindow.registerGraphics() {
    fun sync() {
        DesktopGraphics.accelerated = when (renderApi) {
            GraphicsApi.UNKNOWN, GraphicsApi.SOFTWARE_FAST, GraphicsApi.SOFTWARE_COMPAT -> false
            else -> true
        }
    }
    onRenderApiChanged(::sync)
    sync()
}

private const val MIN_WINDOW_WIDTH = 360
private const val MIN_WINDOW_HEIGHT = 520

/** 默认 520×900，但不超过屏幕可用区域（768p、高缩放的屏上 900 会把底栏挤出屏幕）。 */
private fun initialWindowSize(): DpSize {
    val usable = runCatching { GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }.getOrNull()
    val height = usable?.height?.minus(16)?.coerceIn(MIN_WINDOW_HEIGHT, 900) ?: 900
    return DpSize(520.dp, height.dp)
}

/** 用系统浏览器打开外链；AWT 打不开就换系统命令，再不行把链接放进剪贴板并说一句。 */
internal fun openInBrowser(url: String) {
    val opened = runCatching {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            Desktop.getDesktop().browse(URI(url))
            true
        } else {
            false
        }
    }.getOrDefault(false) || openWithSystemProgram(url)
    if (!opened) {
        runCatching {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(url), null)
        }
        showFailure(DesktopStrings.current.browserOpenFailedCopied)
    }
}

internal data class ArchiveImportAttempt(
    val attempted: Boolean,
    val imported: Boolean = false,
    val error: Throwable? = null,
    /** 延后导入等到锁时，捕获的账号已被移除：什么都没写、不标记，存档仍是待办。 */
    val accountRemoved: Boolean = false,
)

/**
 * 仅在已知账号非空时执行待导入存档合并；导入目标绑定调用时捕获的账号，
 * 不临时改写进程级 `AccountContext.activeAccountId`。
 */
internal fun runPendingArchiveImportForAccount(
    accountId: String?,
    // 区分「没有待导入存档」与「有存档在等账号」：前者无需等登录，照常开自动同步
    hasPendingArchive: () -> Boolean = {
        runCatching { DesktopArchiveHost.pendingArchives().isNotEmpty() }.getOrDefault(true)
    },
    importBlock: (String) -> com.xjtu.toolbox.desktop.archive.PendingArchive? = { account ->
        DesktopArchiveHost.maybeImportPendingArchive(account)
    },
): ArchiveImportAttempt {
    if (accountId.isNullOrBlank()) return ArchiveImportAttempt(attempted = !hasPendingArchive())
    // 导入目标绑定启动时捕获的账号，不去改进程级 AccountContext，期间登出 / 换号也不会串区。
    val result = runCatching { importBlock(accountId) }
    return ArchiveImportAttempt(
        attempted = true,
        imported = result.getOrNull()?.outcome is com.xjtu.toolbox.desktop.archive.DesktopImportOutcome.Imported,
        error = result.exceptionOrNull(),
    )
}

/**
 * 延后导入的所有者：在应用级 [scope]（不随登录态取消）里跑导入，**导入完成后**才回调 [onComplete]
 * （标记完成 / 开自动同步）。账号为空 ⇒ 不启动、返回 null，调用方保持待办状态下次登录重试。
 */
internal fun launchDeferredArchiveImport(
    scope: kotlinx.coroutines.CoroutineScope,
    accountId: String?,
    /** 与账号切换 / 删除共用的互斥锁：持锁期间核对账号仍在并落地，删除与导入不会交错。 */
    accountLock: kotlinx.coroutines.sync.Mutex? = null,
    accountStillKnown: (String) -> Boolean = { true },
    ioDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
    importBlock: (String) -> com.xjtu.toolbox.desktop.archive.PendingArchive? = { account ->
        DesktopArchiveHost.maybeImportPendingArchive(account)
    },
    onComplete: (ArchiveImportAttempt) -> Unit,
): kotlinx.coroutines.Job? {
    if (accountId.isNullOrBlank()) return null
    return scope.launch(ioDispatcher) {
        val attempt = if (accountLock == null) {
            runPendingArchiveImportForAccount(accountId, importBlock = importBlock)
        } else {
            accountLock.withLock {
                // 用户已删号（含清本地数据）⇒ 不再把存档恢复回该账号的分区，也不写已导入标记
                if (!accountStillKnown(accountId)) ArchiveImportAttempt(attempted = false, accountRemoved = true)
                else runPendingArchiveImportForAccount(accountId, importBlock = importBlock)
            }
        }
        onComplete(attempt)
    }
}
