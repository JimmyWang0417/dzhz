package com.xjtu.toolbox

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.preferredFrameRate
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.xjtu.toolbox.agent.AgentPendingPrompt
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.restoreIfNeeded
import com.xjtu.toolbox.agent.PidaiAppearanceHost
import com.xjtu.toolbox.agent.attachAgentImage
import com.xjtu.toolbox.auth.SessionKeepAlive
import com.xjtu.toolbox.data.AppearanceSettings
import com.xjtu.toolbox.main.AppRoot
import com.xjtu.toolbox.inbox.ofRoute
import com.xjtu.toolbox.main.BottomTab
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.DeepLinkRouter
import com.xjtu.toolbox.nav.appRouteOf
import com.xjtu.toolbox.ui.glass.coui.menu.ProvideCouiMenuBackdrop
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong(KEY_INSTALLED_AT, installedAt())
    }

    /** 这一版装上的时间：更新、重装都会变，同一版内恒定。 */
    private fun installedAt(): Long = runCatching { packageManager.getPackageInfo(packageName, 0).lastUpdateTime }.getOrDefault(0L)

    companion object {
        /** 存进界面状态的「保存时装的是哪一版」（[installedAt]）。 */
        private const val KEY_INSTALLED_AT = "installed_at"

        /** 通知、小组件、桌面快捷方式专用入口别名；manifest 中不导出，外部应用无法直接拉起。 */
        const val INTERNAL_LAUNCH_ALIAS = "com.xjtu.toolbox.InternalLaunch"

        /** 启动后要打开的页面，值是 [AppRoute.id]。仅通过 [INTERNAL_LAUNCH_ALIAS] 传入时生效。 */
        const val EXTRA_LAUNCH_ROUTE = "extra_launch_route"

        /** 启动后要切到的底栏 tab，值是 [BottomTab.name]。仅通过 [INTERNAL_LAUNCH_ALIAS] 传入时生效。 */
        const val EXTRA_LAUNCH_TAB = "extra_launch_tab"

        /** 构造仅限本应用内部（通知 / 小组件 / 快捷方式）使用的启动 Intent。 */
        fun internalLaunchIntent(context: Context, routeId: String? = null): Intent = Intent().apply {
            setClassName(context, INTERNAL_LAUNCH_ALIAS)
            if (routeId != null) putExtra(EXTRA_LAUNCH_ROUTE, routeId)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

        /** 仅信任经不导出内部别名进入且非历史记录重放的 Intent，拒绝第三方伪造内部启动 extra。 */
        internal fun isInternalLaunchIntent(intent: Intent?): Boolean =
            intent != null &&
                intent.data == null &&
                intent.component?.className == INTERNAL_LAUNCH_ALIAS &&
                (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0

        /** 仅 debug 包：命令行指定要装的插件包路径，直接走 inspect + commit，跳过设置页。 */
        const val EXTRA_PLUGIN_INSTALL = "extra_plugin_install"

        /** 仅 debug 包：启动后直接打开的插件 id / 页面 id。 */
        const val EXTRA_PLUGIN = "extra_plugin"
        const val EXTRA_PLUGIN_LIST = "extra_plugin_list"
        const val EXTRA_PLUGIN_PAGE = "extra_plugin_page"
    }

    /** 登录恢复完成（首帧已画出）后为 true，SplashScreen 据此消失。 */
    private var isAppReady = false
    private val launchRoute = mutableStateOf<AppRoute?>(null)
    private val launchTab = mutableStateOf<BottomTab?>(null)
    private var incomingImages: Job? = null

    /**
     * 手机锁竖屏，平板（最短边 ≥ 600dp，含折叠屏展开）随意转。
     * 只在手机 / 平板结论变化时才改方向，否则会把视频全屏的横屏掰回去。
     */
    private var lastIsTablet: Boolean? = null

    private fun applyOrientationPolicy(config: Configuration) {
        val isTablet = config.smallestScreenWidthDp >= 600
        if (isTablet == lastIsTablet) return
        lastIsTablet = isTablet
        val want = if (isTablet) {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        } else {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        if (requestedOrientation != want) requestedOrientation = want
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyOrientationPolicy(newConfig)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // 装了新版（含重装）后不还原上一版留下的界面状态：旧版的页面、列表位置对新版不一定成立，
        // 回到首页才是冷启动该有的样子。系统回收进程后的普通还原照旧
        val restored = savedInstanceState?.takeIf { it.getLong(KEY_INSTALLED_AT) == installedAt() }
        super.onCreate(restored)
        // 底栏小岱图标第一次采样前，先在后台把它的静态表算好（见 warmUpBotEngine）；越早开始越不和首帧抢
        lifecycleScope.launch(Dispatchers.Default) { runCatching { com.xjtu.toolbox.agent.bot.warmUpBotEngine() } }
        // 首页统计快照先读进内存：首页（可能在后台预组合）组合时就不同步读盘
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching { com.xjtu.toolbox.home.HomeStats.preloadSnapshot(applicationContext) }
            runCatching { com.xjtu.toolbox.hello.HelloProfileStore.preload(applicationContext) }
        }
        // 系统启动屏挡到首帧就绪：之前的帧不画，启动屏就一直留着
        val content = findViewById<android.view.View>(android.R.id.content)
        content.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean = isAppReady.also { if (it) content.viewTreeObserver.removeOnPreDrawListener(this) }
        })
        applyOrientationPolicy(resources.configuration)
        com.xjtu.toolbox.agent.AgentLocation.register(this)
        if (restored == null) consumeLaunchIntent(intent)
        // 导航条全透明，三键导航由系统自己保证对比度
        enableEdgeToEdge(
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        PidaiAppearanceHost.load(this) // 首帧前读入，免得底栏先闪默认形象

        val appearance = AppearanceSettings.get(this)
        setContent {
            val darkMode by appearance.darkMode.collectAsStateWithLifecycle()
            val dynamicColor by appearance.dynamicColor.collectAsStateWithLifecycle()
            val customColorHex by appearance.customColorHex.collectAsStateWithLifecycle()
            val customDarkColorHex by appearance.customDarkColorHex.collectAsStateWithLifecycle()
            XJTUToolBoxTheme(
                useHomeWallpaperSeed = true,
                darkModeOverride = darkMode,
                dynamicColor = dynamicColor,
                customColorHex = customColorHex,
                customDarkColorHex = customDarkColorHex,
            ) {
                // 全窗口采样源：COUI 菜单的毛玻璃 / 描边材质从这里取被盖住的窗口内容。
                // isolateContent = false 是 COUI demo 用的模式（空闲时不强制整窗离屏），内容异常时改单参数版本。
                //
                // 同窗口覆盖层宿主（OverlayHost）包在采样源外面：顶栏圆钮变成菜单这类「元素变成浮层」
                // 画在主窗口自己的根部、所有内容（含底栏）之上，和元素同一帧上屏（Popup 是另一个窗口，做不到）；
                // 它又不在采样源录制的那一层里，菜单采样时采不到自己。从触点 / 一行弹出的菜单也画在这里；
                // 只有在底部弹窗、对话框这类独立窗口里打开的菜单才退回 Popup（覆盖层在主窗口，盖不到那些窗口上）。
                com.xjtu.toolbox.main.SystemWallpaperWindow {
                    com.xjtu.toolbox.ui.overlay.OverlayHost {
                        ProvideCouiMenuBackdrop(isolateContent = false) { windowSource ->
                            Box(Modifier.fillMaxSize().preferredFrameRate(androidx.compose.ui.FrameRateCategory.High).then(windowSource)) {
                                AppRoot(
                                    initialRoute = launchRoute.value,
                                    onInitialRouteConsumed = { launchRoute.value = null },
                                    initialTab = launchTab.value,
                                    onInitialTabConsumed = { launchTab.value = null },
                                    onReady = {
                                        if (!isAppReady) reportFullyDrawn() // 进启动统计（ApplicationStartInfo 的 FULLY_DRAWN）
                                        isAppReady = true
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        SessionKeepAlive.start()
        lifecycleScope.launch(Dispatchers.IO) { com.xjtu.toolbox.termreport.recordAppLaunch() }
        lifecycleScope.launch(Dispatchers.IO) { com.xjtu.toolbox.shortcuts.LauncherShortcuts.sync(this@MainActivity) }
        // 后台预热金标联盟一镜到底的能力探测：首次点击公告卡不再付反射探测的钱。
        lifecycleScope.launch(Dispatchers.IO) { com.xjtu.toolbox.sharedview.KitOneTake.prewarm() }
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                com.xjtu.toolbox.plugin.PluginManager.get(applicationContext).refreshTimers()
            } catch (e: IllegalStateException) {
                android.util.Log.w("PluginTimer", "恢复插件排程失败", e)
            }
        }
    }

    override fun onStop() {
        super.onStop()
        SessionKeepAlive.stop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeLaunchIntent(intent)
    }

    /** 外部深链与阅读入口一律只填草稿；内部路由 extra 仅信任不导出的 [INTERNAL_LAUNCH_ALIAS]。 */
    private fun consumeLaunchIntent(intent: Intent?) {
        incomingImages?.cancel()
        val internalRoute = intent?.takeIf(::isInternalLaunchIntent)?.getStringExtra(EXTRA_LAUNCH_ROUTE)
        if (internalRoute == com.xjtu.toolbox.dev.DemoOptions.LAUNCH_ID) {
            com.xjtu.toolbox.dev.DemoOptions.openDeveloperPage = true
            launchRoute.value = if (com.xjtu.toolbox.dev.DemoOptions.isActive()) null else AppRoute.Settings
            launchTab.value = null
            return
        }
        if (com.xjtu.toolbox.dev.DemoOptions.isActive()) {
            val extras = intent?.takeIf(::isInternalLaunchIntent)
            launchRoute.value = intent?.let(DeepLinkRouter::resolve)?.route ?: internalRoute?.let(::appRouteOf)
            launchTab.value = extras?.getStringExtra(EXTRA_LAUNCH_TAB)
                ?.let { name -> BottomTab.entries.firstOrNull { it.name == name } }
            return
        }
        if (BuildConfig.DEBUG) consumePluginDebugIntent(intent)
        val deepLink = intent?.let(DeepLinkRouter::resolve)
        if (deepLink?.sharedMaterial == true) AccountContext.restoreIfNeeded()
        val extras = intent?.takeIf(::isInternalLaunchIntent)
        launchRoute.value = deepLink?.route ?: internalRoute?.let(::appRouteOf)
        // 从系统通知点进来：收纳里同一件事一并算看过，不然通知点了、收纳的红点还在
        launchRoute.value?.takeIf { extras?.hasExtra(EXTRA_LAUNCH_ROUTE) == true }?.let { route ->
            val ids = (route as? com.xjtu.toolbox.nav.AppRoute.Browser)?.url?.takeIf { it.isNotBlank() }
                ?.let { listOf("notice:$it") }.orEmpty()
            com.xjtu.toolbox.inbox.InboxStore.acknowledge(ids, com.xjtu.toolbox.inbox.InboxCategories.ofRoute(route))
        }
        extras?.getLongExtra(com.xjtu.toolbox.agent.AgentPushFocus.EXTRA_PUSH_AT, 0L)?.takeIf { it > 0 }
            ?.let(com.xjtu.toolbox.agent.AgentPushFocus::set)
        launchTab.value = extras?.getStringExtra(EXTRA_LAUNCH_TAB)
            ?.let { name -> BottomTab.entries.firstOrNull { it.name == name } }
        consumeAskPidaiFromNotice(intent)
        when {
            deepLink == null -> Unit
            deepLink.sharedMaterial -> importSharedMaterial(deepLink)
            deepLink.imageUris.isNotEmpty() -> importSharedImages(deepLink)
            else -> deepLink.prompt?.let { AgentPendingPrompt.set(it, draftOnly = !deepLink.autoSend) }
        }
    }

    /**
     * 只在 debug 包生效的插件调试入口：不用点设置页，命令行一步到位。
     *
     * ```
     * adb shell am start -n com.xjtu.toolbox.debug/com.xjtu.toolbox.MainActivity \
     *   --es extra_plugin_install /sdcard/Download/sample-debug.apk
     * adb shell am start -n com.xjtu.toolbox.debug/com.xjtu.toolbox.MainActivity \
     *   --es extra_plugin com.example.demo --es extra_plugin_page home
     * ```
     */
    private fun consumePluginDebugIntent(intent: Intent?) {
        val path = intent?.getStringExtra(EXTRA_PLUGIN_INSTALL)
        if (!path.isNullOrBlank()) {
            intent.removeExtra(EXTRA_PLUGIN_INSTALL)
            lifecycleScope.launch {
                runCatching {
                    val manager = com.xjtu.toolbox.plugin.PluginManager.get(applicationContext)
                    val pending = manager.inspect(Uri.fromFile(File(path)))
                    manager.commit(pending)
                    Log.i("NekoPluginDebug", "已安装 ${pending.manifest.id} ${pending.manifest.version}")
                }.onFailure { Log.e("NekoPluginDebug", "插件安装失败：$path", it) }
            }
        }
        intent?.getStringExtra(EXTRA_PLUGIN_LIST)?.let { mode ->
            intent.removeExtra(EXTRA_PLUGIN_LIST)
            com.xjtu.toolbox.plugin.PluginOverlay.openList(demo = mode == "demo")
        }
        val pluginId = intent?.getStringExtra(EXTRA_PLUGIN)
        if (!pluginId.isNullOrBlank()) {
            intent.removeExtra(EXTRA_PLUGIN)
            val page = intent.getStringExtra(EXTRA_PLUGIN_PAGE)?.takeIf { it.isNotBlank() } ?: "home"
            Log.i("NekoPluginDebug", "打开插件页 $pluginId/$page")
            com.xjtu.toolbox.plugin.PluginOverlay.open(pluginId, page)
        }
    }

    /**
     * 通知栏的「问小岱」。别名不导出，外部应用进不来，所以可以自动发送（外部深链都只填草稿）。
     * 读完就摘掉 extra；从最近任务重新打开时不再发一遍，免得重复花钱。
     */
    private fun consumeAskPidaiFromNotice(intent: Intent?) {
        if (intent?.component?.className != DeepLinkRouter.PIDAI_NOTICE_ALIAS) return
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val text = intent.getStringExtra(com.xjtu.toolbox.notification.NoticeNotifier.EXTRA_ASK_TEXT) ?: return
        val snapshot = intent.getStringExtra(com.xjtu.toolbox.notification.NoticeNotifier.EXTRA_ASK_SNAPSHOT)
        val inboxIds = intent.getStringArrayExtra(com.xjtu.toolbox.notification.NoticeNotifier.EXTRA_ASK_INBOX_IDS).orEmpty().toList()
        intent.removeExtra(com.xjtu.toolbox.notification.NoticeNotifier.EXTRA_ASK_TEXT)
        AccountContext.restoreIfNeeded()
        // 点按钮不会触发 autoCancel，要自己收
        androidx.core.app.NotificationManagerCompat.from(this).cancel(com.xjtu.toolbox.notification.NoticeNotifier.NOTIFICATION_ID)
        com.xjtu.toolbox.inbox.InboxStore.markRead(inboxIds)
        // 和页内「问小岱」一样：只填进输入框、通知内容挂成「附带」标签，由用户自己发
        AgentPendingPrompt.set(text, snapshot = snapshot, draftOnly = true, label = "通知")
        launchRoute.value = com.xjtu.toolbox.nav.AppRoute.Agent
    }

    private fun importSharedMaterial(target: DeepLinkRouter.DeepLinkTarget) {
        com.xjtu.toolbox.auth.ProcessLoginState.get(this)
        val account = AccountContext.activeAccountId
        val epoch = AccountContext.switchEpoch
        val generation = com.xjtu.toolbox.dev.DemoOptions.generation
        incomingImages = lifecycleScope.launch {
            var imported: com.xjtu.toolbox.agent.ImportedAgentShare? = null
            var delivered = false
            try {
                val material = com.xjtu.toolbox.agent.importAgentShare(this@MainActivity, target.prompt.orEmpty(), target.imageUris, target.mimeType)
                imported = material
                ensureActive()
                if (account != AccountContext.activeAccountId || epoch != AccountContext.switchEpoch ||
                    generation != com.xjtu.toolbox.dev.DemoOptions.generation || com.xjtu.toolbox.dev.DemoOptions.isActive()) return@launch
                if (material.text.isNotBlank() || material.images.isNotEmpty()) {
                    com.xjtu.toolbox.agent.receiveAgentShare(material.text, material.images)
                    delivered = true
                }
                val notice = when {
                    material.unsupported -> if (delivered) "已导入可读取内容，部分附件暂不支持" else "暂不支持此文件，请分享文字、链接或图片"
                    target.imageCount > target.imageUris.size -> "已接收前 ${target.imageUris.size} 张图片，每次最多 ${target.imageUris.size} 张"
                    else -> null
                }
                notice?.let { com.xjtu.toolbox.platform.showBriefMessage(it) }
            } finally {
                if (!delivered) imported?.images?.forEach { File(it).delete() }
            }
        }
    }

    private fun importSharedImages(target: DeepLinkRouter.DeepLinkTarget) {
        val account = AccountContext.activeAccountId
        val epoch = AccountContext.switchEpoch
        val generation = com.xjtu.toolbox.dev.DemoOptions.generation
        incomingImages = lifecycleScope.launch {
            val paths = mutableListOf<String>()
            var delivered = false
            try {
                withContext(Dispatchers.IO) {
                    target.imageUris.forEach { uri ->
                        ensureActive()
                        attachAgentImage(this@MainActivity, Uri.parse(uri))?.let(paths::add)
                    }
                }
                ensureActive()
                if (account != AccountContext.activeAccountId || epoch != AccountContext.switchEpoch ||
                    generation != com.xjtu.toolbox.dev.DemoOptions.generation || com.xjtu.toolbox.dev.DemoOptions.isActive()) return@launch
                if (paths.isEmpty()) {
                    com.xjtu.toolbox.platform.showBriefMessage("图片读取失败，请重新分享")
                } else {
                    AgentPendingPrompt.set(target.prompt.orEmpty(), images = paths, draftOnly = !target.autoSend)
                    delivered = true
                }
                if (delivered && target.imageCount > paths.size) com.xjtu.toolbox.platform.showBriefMessage(if (target.imageCount > 4) "已接收前 ${paths.size} 张图片，每次最多 4 张"
                    else "已接收 ${paths.size} 张图片，其余图片读取失败")
            } finally {
                if (!delivered) paths.forEach { File(it).delete() }
            }
        }
    }

    /**
     * 输入框里的文字刚被改短、排版还没跟上时按键，Compose 会抛 offset out of bounds，整个 App 闪退。
     * 这一次按键丢掉就行，下一帧排版更新后输入照常。
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean = try {
        super.dispatchKeyEvent(event)
    } catch (e: IllegalArgumentException) {
        if (e.message?.contains("is out of bounds") != true) throw e
        Log.w("MainActivity", "dropped key event on stale text layout", e)
        true
    }
}
