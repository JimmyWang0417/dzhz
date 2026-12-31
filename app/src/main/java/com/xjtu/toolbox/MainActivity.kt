package com.xjtu.toolbox

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Browser
import android.util.Log
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.xjtu.toolbox.agent.AgentPendingPrompt
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.restoreIfNeeded
import com.xjtu.toolbox.agent.installPidai
import com.xjtu.toolbox.agent.attachAgentImage
import com.xjtu.toolbox.main.AppRoot
import com.xjtu.toolbox.main.AppWindowActivity
import com.xjtu.toolbox.inbox.ofRoute
import com.xjtu.toolbox.main.BottomTab
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.DeepLinkRouter
import com.xjtu.toolbox.nav.appRouteOf
import com.xjtu.toolbox.widget.StackWidgetCard
import com.xjtu.toolbox.widget.StackWidgetUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import com.xjtu.toolbox.app.l10n.AppStrings

/** 主界面窗口。窗口级的规矩（锁竖屏、换版不还原、边到边、按键防闪退、内容外壳）在 [AppWindowActivity]。 */
class MainActivity : AppWindowActivity() {
    companion object {
        /** 通知、小组件、桌面快捷方式专用入口别名；manifest 中不导出，外部应用无法直接拉起。 */
        const val INTERNAL_LAUNCH_ALIAS = "com.xjtu.toolbox.InternalLaunch"

        /** 启动后要打开的页面，值是 [AppRoute.id]。仅通过 [INTERNAL_LAUNCH_ALIAS] 传入时生效。 */
        const val EXTRA_LAUNCH_ROUTE = "extra_launch_route"
        internal const val EXTRA_LMS_RECIPIENT = "extra_lms_recipient"

        /** 无收件人信息的旧公告通知不能代当前账号确认公告。空串表示拒绝，null 表示普通启动。 */
        internal fun lmsRecipient(intent: Intent?, route: AppRoute?): String? {
            if (route !is AppRoute.Lms || !isInternalLaunchIntent(intent)) return null
            val account = intent?.getStringExtra(EXTRA_LMS_RECIPIENT)
            // 待办组件也会用内部 Intent 打开课程和活动，这些入口没有收件人。
            return if (route.bulletinId != null || route.messages) account.orEmpty() else account
        }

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

        /** 首屏忙完大约要这么久。 */
        private const val WEBVIEW_WARM_UP_DELAY_MS = 5_000L

        /** 仅 debug 包：命令行指定要装的插件包路径，直接走 inspect + commit，跳过设置页。 */
        const val EXTRA_PLUGIN_INSTALL = "extra_plugin_install"

        /** 仅 debug 包：启动后直接打开的插件 id / 页面 id。 */
        const val EXTRA_PLUGIN = "extra_plugin"
        const val EXTRA_PLUGIN_LIST = "extra_plugin_list"
        const val EXTRA_PLUGIN_PAGE = "extra_plugin_page"

        /**
         * 消费回调交回它处理完的那条请求 [consumed] 后，应当保留的当前请求：
         * 只有它正是当前这条（对象身份 `===`）才清成 null；期间来的新请求（新对象）原样保留（审核 #1131 四轮 Major）。
         */
        internal fun launchRequestAfterConsumed(current: LaunchRequest?, consumed: Any?): LaunchRequest? =
            if (current === consumed) null else current
    }

    /**
     * 一次启动请求（深链 / 通知 / 小组件 / 默认打开）：路由、学堂收件人和它置下的剪贴板抑制凭据是同一次启动的，
     * 整条替换、整条消费。每次写入都换一个新对象；消费回调只认自己那条的**对象身份**（`===`），
     * 不能比路由相等（`AppRoute.Schedule` 这类 data object 两次启动相等）——旧启动迟到的消费 / 结清
     * 不能动到新启动（审核 #1131 四轮 Major）。
     */
    internal class LaunchRequest(
        val route: AppRoute?,
        val recipient: String? = null,
        /** 这次启动是校园链接「默认打开」时置下的抑制凭据；结清 / 撤销都交回它。 */
        val hold: com.xjtu.toolbox.browser.ClipboardSchoolLink.LaunchHold? = null,
    )

    /** 登录恢复完成（首帧已画出）后为 true，SplashScreen 据此消失。 */
    private var isAppReady = false
    /** 当前这一条启动请求；null = 没有待处理的启动。 */
    private val launchRequest = mutableStateOf<LaunchRequest?>(null)
    private val launchTab = mutableStateOf<BottomTab?>(null)
    private var incomingImages: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 底栏小岱图标第一次采样前，先在后台把它的静态表算好（见 warmUpBotEngine）；越早开始越不和首帧抢
        lifecycleScope.launch(Dispatchers.Default) { runCatching { com.xjtu.toolbox.agent.bot.warmUpBotEngine() } }
        // 首页统计快照先读进内存：首页（可能在后台预组合）组合时就不同步读盘
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching { com.xjtu.toolbox.home.HomeStats.preloadSnapshot(applicationContext) }
            runCatching { com.xjtu.toolbox.hello.HelloProfileStore.preload(applicationContext) }
        }
        // 网页内核的后台准备提前做，第一次打开内置浏览器少等一会儿；等首屏忙完再开始，内存小的手机不做
        if (getSystemService(android.app.ActivityManager::class.java)?.isLowRamDevice != true) {
            lifecycleScope.launch {
                kotlinx.coroutines.delay(WEBVIEW_WARM_UP_DELAY_MS)
                com.xjtu.toolbox.util.warmUpWebViewEngine(applicationContext)
            }
        }
        // 系统启动屏挡到首帧就绪：之前的帧不画，启动屏就一直留着
        val content = findViewById<android.view.View>(android.R.id.content)
        content.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean = isAppReady.also { if (it) content.viewTreeObserver.removeOnPreDrawListener(this) }
        })
        // 换了版本时 restoredState 是 null：和冷启动一样消费启动意图
        // 从最近任务回来时系统把上一次的 intent 原样再给一遍：外部链接、分享当时已经处理过，不重放
        val replayed = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (restoredState == null) consumeLaunchIntent(intent.takeUnless { replayed && !isInternalLaunchIntent(it) })
        installPidai(this) // 首帧前读入，免得底栏先闪默认形象

        setWindowContent {
            val request = launchRequest.value
            AppRoot(
                initialRoute = request?.route,
                initialLmsRecipient = request?.recipient,
                launchOwner = request,
                schoolLinkHold = request?.hold,
                onInitialRouteConsumed = { consumed ->
                    // 只消费自己那条：IO 上结清期间来的新启动（新对象）不能被旧启动的恢复清掉
                    launchRequest.value = launchRequestAfterConsumed(launchRequest.value, consumed)
                },
                initialTab = launchTab.value,
                onInitialTabConsumed = { launchTab.value = null },
                onReady = {
                    if (!isAppReady) reportFullyDrawn() // 进启动统计（ApplicationStartInfo 的 FULLY_DRAWN）
                    isAppReady = true
                },
            )
        }
    }

    override fun onDestroy() {
        // 实例销毁（含进程内重建）：还没落地的校园链接抑制带不走也结不清了，交还它（撤销抑制，让同一次复制照常提醒）；
        // 已经落地、只差前台扫描补结清的（hold.landed）留给监听器，不在这里撤销（审核 #1131 四轮）。
        launchRequest.value?.hold?.let { com.xjtu.toolbox.browser.ClipboardSchoolLink.abandonUnlandedLaunch(it) }
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                com.xjtu.toolbox.plugin.PluginManager.get(applicationContext).refreshTimers()
            } catch (e: IllegalStateException) {
                android.util.Log.w("PluginTimer", "恢复插件排程失败", e) // l10n-ignore
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeLaunchIntent(intent)
    }

    /** 外部深链与阅读入口一律只填草稿；内部路由 extra 仅信任不导出的 [INTERNAL_LAUNCH_ALIAS]。 */
    private fun consumeLaunchIntent(intent: Intent?) {
        if (handleExternalBrowserBounce(intent)) return
        com.xjtu.toolbox.main.ExternalBrowserReturnBar.clear()
        incomingImages?.cancel()
        // 上一个还没落地的启动（等登录恢复期间）被这次新启动替换：它若置过剪贴板抑制，先撤销，
        // 不把那次复制的提醒吞掉（审核 #1131 三轮：被后来的启动替换时不得留下持久的已提醒记录）。
        // 只撤销旧请求自己的凭据：新请求即便打开同一地址也各有各的抑制（审核 #1131 四轮）。
        launchRequest.value?.hold?.let { com.xjtu.toolbox.browser.ClipboardSchoolLink.cancelSuppressedLaunch(it) }
        launchRequest.value = null
        if (intent?.action == StackWidgetUpdater.OPEN_CARD) {
            // 集合行由启动器填充，只认这三种卡片，不读取其它内部启动参数。
            val stackCard = intent.takeIf(::isInternalLaunchIntent)?.getStringExtra(StackWidgetUpdater.EXTRA_CARD)
            launchRequest.value = LaunchRequest(route = StackWidgetCard.fromKey(stackCard)?.route)
            launchTab.value = null
            return
        }
        val internalRoute = intent?.takeIf(::isInternalLaunchIntent)?.getStringExtra(EXTRA_LAUNCH_ROUTE)
        if (internalRoute == com.xjtu.toolbox.dev.DemoOptions.LAUNCH_ID) {
            com.xjtu.toolbox.dev.DemoOptions.openDeveloperPage = true
            launchRequest.value = LaunchRequest(route = if (com.xjtu.toolbox.dev.DemoOptions.isActive()) null else AppRoute.Settings)
            launchTab.value = null
            return
        }
        val target = internalRoute?.let(::appRouteOf)
        val recipient = lmsRecipient(intent, target)
        if (com.xjtu.toolbox.dev.DemoOptions.isActive()) {
            val extras = intent?.takeIf(::isInternalLaunchIntent)
            launchRequest.value = LaunchRequest(
                route = intent?.let(::resolveLaunchIntent)?.route ?: target,
                recipient = recipient,
            )
            launchTab.value = extras?.getStringExtra(EXTRA_LAUNCH_TAB)
                ?.let { name -> BottomTab.entries.firstOrNull { it.name == name } }
            return
        }
        if (BuildConfig.DEBUG) consumePluginDebugIntent(intent)
        val agentEnabled = com.xjtu.toolbox.settings.SettingsStore().agentEnabled
        val deepLink = intent?.let(::resolveLaunchIntent)?.takeUnless { !agentEnabled && it.route == AppRoute.Agent }
        // 系统「默认打开」把校园链接派给本应用（ACTION_VIEW 的 http/https 学校链接 → 外部浏览器路由）：
        // 剪贴板里往往就是刚点的那条链接，这一趟不冒剪贴板提醒（气泡、底部消息条都不冒）。
        // 冷启动和盒子已在前台时被默认打开拉起（onNewIntent）都走这里，两处都算。
        // 交付到 Activity 的 Intent 里 component 已被系统填成解析结果（隐式派发也一样，见 AOSP
        // ActivityTaskSupervisor.resolveActivity），接收方无法可靠区分「系统默认打开」与「别的应用显式拉起」；
        // 所以抑制严格按地址收窄：只压住与这次打开的那条**同一个地址**的剪贴板复制（见
        // ClipboardSchoolLink.suppressNextAlert / isSuppressedTarget），不吞剪贴板里别的链接，
        // 也不收回别的链接的提醒。显式拉起即便过了域名闸门，能做的也只是「不为马上要打开的这一条重复提醒」。
        // 而且这里只置位、不记已提醒：要等 LaunchRouteEffect 确认浏览器页真的打开了才落盘记已提醒；
        // 导航失败或被后来的启动替换则撤销抑制，那次复制照常提醒（审核 #1131 三轮）。
        val schoolLinkLaunch = deepLink?.route.takeIf { it.isSchoolLinkLaunch() }
        val hold = (schoolLinkLaunch as? AppRoute.Browser)?.let { com.xjtu.toolbox.browser.ClipboardSchoolLink.suppressNextAlert(it.url) }
        if (deepLink?.sharedMaterial == true) AccountContext.restoreIfNeeded()
        val extras = intent?.takeIf(::isInternalLaunchIntent)
        val route = deepLink?.route ?: target
        launchRequest.value = LaunchRequest(route = route, recipient = recipient, hold = hold)
        // 从系统通知点进来：收纳里同一件事一并算看过，不然通知点了、收纳的红点还在
        // 学堂消息等登录恢复并核实收件人后再确认收纳。
        route?.takeIf { recipient == null && extras?.hasExtra(EXTRA_LAUNCH_ROUTE) == true }?.let { route ->
            val ids = (route as? com.xjtu.toolbox.nav.AppRoute.Browser)?.url?.takeIf { it.isNotBlank() }
                ?.let { listOf("notice:$it") }.orEmpty()
            com.xjtu.toolbox.inbox.InboxStore.acknowledge(ids, com.xjtu.toolbox.inbox.InboxCategories.ofRoute(route))
        }
        if (route == com.xjtu.toolbox.nav.AppRoute.Schedule && extras?.hasExtra(com.xjtu.toolbox.schedule.ScheduleChangeFocus.EXTRA) == true) {
            com.xjtu.toolbox.schedule.ScheduleChangeFocus.request(extras.getLongExtra(com.xjtu.toolbox.schedule.ScheduleChangeFocus.EXTRA, 0L).toInt())
        } else {
            com.xjtu.toolbox.schedule.ScheduleChangeFocus.clear()
        }
        extras?.getLongExtra(com.xjtu.toolbox.agent.AgentPushFocus.EXTRA_PUSH_AT, 0L)?.takeIf { it > 0 }
            ?.let(com.xjtu.toolbox.agent.AgentPushFocus::set)
        launchTab.value = extras?.getStringExtra(EXTRA_LAUNCH_TAB)
            ?.let { name -> BottomTab.entries.firstOrNull { it.name == name } }
        if (agentEnabled) consumeAskPidaiFromNotice(intent)
        when {
            deepLink == null -> Unit
            deepLink.sharedMaterial -> importSharedMaterial(deepLink)
            deepLink.imageUris.isNotEmpty() -> importSharedImages(deepLink)
            else -> deepLink.prompt?.let { AgentPendingPrompt.set(it, draftOnly = !deepLink.autoSend) }
        }
    }

    /** 命中外放租约且确由原外部浏览器弹回的学校链接：原样显式回跳原浏览器，熔断后改弹底部回跳条，避免消耗一次性 ticket。 */
    private fun handleExternalBrowserBounce(intent: Intent?): Boolean {
        if (intent == null || com.xjtu.toolbox.dev.DemoOptions.isActive()) {
            com.xjtu.toolbox.browser.ExternalBrowserHandoff.clear()
            return false
        }
        val launchedFromHistory = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        val isInternalOrAlias = isInternalLaunchIntent(intent) ||
            intent.component?.className in setOf(
                DeepLinkRouter.PIDAI_SHARE_ALIAS,
                DeepLinkRouter.PIDAI_LINK_ALIAS,
                DeepLinkRouter.PIDAI_NOTICE_ALIAS,
            )
        val decision = com.xjtu.toolbox.browser.ExternalBrowserHandoff.inspectIncoming(
            action = intent.action,
            rawUrl = intent.dataString,
            launchedFromHistory = launchedFromHistory,
            isInternalOrAlias = isInternalOrAlias,
            systemCallerPackage = resolveSystemCallerPackage(),
            appIdExtra = runCatching { intent.getStringExtra(Browser.EXTRA_APPLICATION_ID) }.getOrNull(),
            extraReferrer = com.xjtu.toolbox.browser.parseExtraReferrer(runCatching { readExtraReferrerUri(intent) }.getOrNull()),
        )
        return when (decision) {
            com.xjtu.toolbox.browser.ExternalBrowserBounce.PassThrough -> false
            is com.xjtu.toolbox.browser.ExternalBrowserBounce.AutoReturn -> {
                val returned = com.xjtu.toolbox.browser.launchExternalBrowser(
                    context = this,
                    url = decision.url,
                    component = decision.component,
                    recordLease = false,
                    newTask = true,
                )
                if (returned) {
                    com.xjtu.toolbox.main.ExternalBrowserReturnBar.clear()
                    true
                } else {
                    com.xjtu.toolbox.browser.ExternalBrowserHandoff.clear()
                    false
                }
            }
            is com.xjtu.toolbox.browser.ExternalBrowserBounce.CircuitBroken -> {
                com.xjtu.toolbox.main.ExternalBrowserReturnBar.show(
                    url = decision.url,
                    component = decision.component,
                    browserLabel = com.xjtu.toolbox.browser.externalBrowserLabel(this, decision.component),
                )
                true
            }
        }
    }

    /** 优先读取系统级调用方包名（API 35+ `currentCaller`），低版本暂换空 Intent 读取系统 `mReferrer`（避开伪造 extra）。 */
    private fun resolveSystemCallerPackage(): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            runCatching { currentCaller.getPackage() }.getOrNull()?.takeIf { it.isNotBlank() }?.let { return it }
        }
        val previous = intent
        return try {
            setIntent(Intent())
            referrer?.takeIf { it.scheme.equals("android-app", ignoreCase = true) }?.authority?.takeIf { it.isNotBlank() }
        } finally {
            setIntent(previous)
        }
    }

    private fun readExtraReferrerUri(intent: Intent): Uri? =
        IntentCompat.getParcelableExtra(intent, Intent.EXTRA_REFERRER, Uri::class.java)
            ?: intent.getStringExtra(Intent.EXTRA_REFERRER_NAME)?.takeIf { it.isNotBlank() }?.let(Uri::parse)

    /**
     * 外部 Intent 的统一解析口：学校链接接管要再核对一次系统授权（#1056 审查）。
     *
     * `MainActivity` 是 exported，别的应用可以显式拉起它并带一个学校网址；系统「默认打开」则只把链接交给
     * 用户批准过的应用。所以 http / https 学校链接额外问一次系统（[com.xjtu.toolbox.browser.readSchoolLinkGate]）：
     * 明确未批准（总开关关着，或该域名的状态是未选中）就不接，读不到状态时放行。
     * 只在解析启动意图时同步读一次，不在组合期反复问系统。
     */
    private fun resolveLaunchIntent(intent: Intent): DeepLinkRouter.DeepLinkTarget? {
        val data = intent.data
        // http 也要问：选中文字里不带协议的学校链接，系统菜单「打开」按 http:// 派发（#1056 真机反馈）
        val isWebLink = data != null && (data.scheme.equals("https", ignoreCase = true) || data.scheme.equals("http", ignoreCase = true))
        // 只有 ACTION_VIEW 的 http/https 链接才去问系统授权；其余（xjtu://、分享、选中文字）照旧交给路由器判定。
        // 授权状态只读一次（快照），原始链接与登录中转还原后的目标域名共用这一份（#1056 审查）。
        if (!isWebLink || intent.action != Intent.ACTION_VIEW) return DeepLinkRouter.resolve(intent) { com.xjtu.toolbox.browser.SchoolLinkGate.UNKNOWN }
        return DeepLinkRouter.resolve(intent, com.xjtu.toolbox.browser.readSchoolLinkGateResolver(applicationContext))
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
                    Log.i("NekoPluginDebug", "已安装 ${pending.manifest.id} ${pending.manifest.version}") // l10n-ignore
                }.onFailure { Log.e("NekoPluginDebug", "插件安装失败：$path", it) } // l10n-ignore
            }
        }
        intent?.getStringExtra(EXTRA_PLUGIN_LIST)?.let { mode ->
            intent.removeExtra(EXTRA_PLUGIN_LIST)
            // 启动意图到的是主界面：这时上面可能还盖着正要被清掉的独立窗口，它仍算「前台」，所以写明窗口
            com.xjtu.toolbox.plugin.PluginOverlay.openList(demo = mode == "demo", window = com.xjtu.toolbox.main.AppWindow.MAIN)
        }
        val pluginId = intent?.getStringExtra(EXTRA_PLUGIN)
        if (!pluginId.isNullOrBlank()) {
            intent.removeExtra(EXTRA_PLUGIN)
            val page = intent.getStringExtra(EXTRA_PLUGIN_PAGE)?.takeIf { it.isNotBlank() } ?: "home"
            Log.i("NekoPluginDebug", "打开插件页 $pluginId/$page") // l10n-ignore
            com.xjtu.toolbox.plugin.PluginOverlay.open(pluginId, page, com.xjtu.toolbox.main.AppWindow.MAIN)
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
        AgentPendingPrompt.set(text, snapshot = snapshot, draftOnly = true, label = AppStrings.current.mainShareLabelNotice)
        // 点通知里的「问小岱」是这次启动的一部分：同一条 Intent 可能已置过路由 / 抑制，换成同一条请求里的问小岱
        launchRequest.value?.hold?.let { com.xjtu.toolbox.browser.ClipboardSchoolLink.cancelSuppressedLaunch(it) }
        launchRequest.value = LaunchRequest(route = com.xjtu.toolbox.nav.AppRoute.Agent)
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
                    material.notice != null -> material.notice
                    material.unsupported -> if (delivered) AppStrings.current.mainSharePartialUnsupported else AppStrings.current.mainShareUnsupported
                    target.imageCount > target.imageUris.size -> AppStrings.current.mainShareImageLimitDynamic(target.imageUris.size)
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
                    com.xjtu.toolbox.platform.showFailure(AppStrings.current.mainShareImageReadFailed)
                } else {
                    AgentPendingPrompt.set(target.prompt.orEmpty(), images = paths, draftOnly = !target.autoSend)
                    delivered = true
                }
                if (delivered && target.imageCount > paths.size) com.xjtu.toolbox.platform.showBriefMessage(if (target.imageCount > 4) AppStrings.current.mainShareImageLimit4(paths.size)
                    else AppStrings.current.mainShareImagePartialFailed(paths.size))
            } finally {
                if (!delivered) paths.forEach { File(it).delete() }
            }
        }
    }
}

/**
 * 这次解析出来的路由是不是「系统默认打开交来的校园链接」：外部入口的内置浏览器（`external = true`），
 * 且地址是学校域名（http 已升级成 https）。应用内自己打开的内置浏览器页 `external = false`，不算。
 *
 * 独立成顶层函数是为了能单测（[com.xjtu.toolbox.MainActivity] 本身在 Robolectric 里启动代价高）；
 * 生产只有 `consumeLaunchIntent` 一处调用。
 */
internal fun AppRoute?.isSchoolLinkLaunch(): Boolean =
    this is AppRoute.Browser && external && com.xjtu.toolbox.browser.isSchoolHost(url.toHttpUrlOrNull()?.host)
