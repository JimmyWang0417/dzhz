package com.xjtu.toolbox.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.xjtu.toolbox.desktop.media.openWithSystemProgram
import com.xjtu.toolbox.desktop.notify.DesktopReminderService
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.showBriefMessage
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
import com.xjtu.toolbox.ui.glass.coui.DesktopGraphics
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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

    // 会话管家 + 凭据存储 + 登录状态：必须活得比任何一屏长（登录、取数、提醒排程共用）。
    val auth = DesktopAuth()

    // 写者实例才接激活命令、才跑提醒：只读实例去写会话文件正是单实例锁要防的事。
    val quitRequested = mutableStateOf(false)
    var pendingRoute by mutableStateOf(deepLink)
    if (lock.isOwner) {
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        DesktopActivation.serve(
            appScope,
            lock,
            onQuit = { quitRequested.value = true },
            onOpen = { pendingRoute = it },
        )
        DesktopReminderService(auth, appScope).start()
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
    // 档案里下载记录、教材书架按当前账号落盘：导入期间先认上账号，不然会写进「没有账号」的那一份，登录后看不到。
    // 只认账号、不登录：登录留给界面，那时用的是导入后的网络设置；上次停在演示账号的也不会被登录成真账号
    val archiveError = if (lock.isOwner) {
        val account = runCatching { auth.savedAccountId() }
            .onFailure { com.xjtu.toolbox.platform.Log.w("Main", "导入前读不出账号", it) }.getOrNull()
        com.xjtu.toolbox.account.AccountContext.activeAccountId = account
        try {
            runCatching { DesktopArchiveHost.maybeImportPendingArchive() }.exceptionOrNull()
        } finally {
            com.xjtu.toolbox.account.AccountContext.activeAccountId = null
        }
    } else {
        null
    }
    DesktopFeedback.install()
    // 小游戏全服榜：桌面没有 BuildConfig，直接用正式环境（公开地址，不是密钥）
    com.xjtu.toolbox.game.board.LeaderboardApi.install(com.xjtu.toolbox.game.board.LeaderboardApi.DEFAULT_BASE_URL)
    com.xjtu.toolbox.agent.rive.installPidaiRive()
    com.xjtu.toolbox.agent.PidaiAppearanceHost.load() // 首帧前读入，免得先闪默认形象
    val initialSize = initialWindowSize()

    application {
        // 安装器 / 托盘请这一端退出：先把窗口关掉再退
        LaunchedEffect(quitRequested.value) { if (quitRequested.value) exitApplication() }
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
        Window(
            onCloseRequest = ::exitApplication,
            // 只读那一档在窗口标题上也要看得出来（横幅可能被滚走，标题栏一直在）
            title = "岱宗盒子" + if (readOnlyReason == null) "" else "（只读）",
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
                    ToolboxDesktopApp(
                        auth,
                        readOnlyReason = readOnlyReason,
                        activationRoute = pendingRoute,
                        onActivationConsumed = { pendingRoute = null },
                    )
                }
            }
            LaunchedEffect(archiveError) {
                archiveError?.let { showBriefMessage("待导入的数据存档没有导入成功：${it.message ?: it::class.simpleName}") }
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
        showBriefMessage("没能打开浏览器，链接已复制，请粘贴到浏览器打开")
    }
}
