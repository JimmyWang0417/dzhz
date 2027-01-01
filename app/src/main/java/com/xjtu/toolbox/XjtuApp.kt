package com.xjtu.toolbox

import android.app.Application
import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList
import com.xjtu.toolbox.l10n.AndroidLocaleBridge
import com.xjtu.toolbox.l10n.AppLanguage
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.account.restoreIfNeeded
import com.xjtu.toolbox.auth.CampusProbe
import com.xjtu.toolbox.auth.init
import com.xjtu.toolbox.error.CrashReporter
import com.xjtu.toolbox.notification.AppNotificationChannels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 应用入口。仅承担"启动即建"职责：
 *
 * - 8.0+ NotificationChannel 必须先于第一条通知注册，否则系统丢弃。
 *   在 [Application.onCreate] 建一次保证比任何业务 push 都早。
 * - 未捕获异常由 [CrashReporter] 落盘，下次启动匿名上报。
 *
 * 其余启动钩子（性能打点 / 渠道开关）保持空。
 */
class XjtuApp : Application(), coil3.SingletonImageLoader.Factory {
    /** 图片磁盘缓存封顶，免得社区看多了占掉一大块空间；带 SVG 解码（star-history、徽章都是 SVG）。 */
    override fun newImageLoader(context: coil3.PlatformContext): coil3.ImageLoader =
        coil3.ImageLoader.Builder(context)
            .components { add(coil3.svg.SvgDecoder.Factory()) }
            .diskCache {
                coil3.disk.DiskCache.Builder()
                    .directory(okio.Path.Companion.run { cacheDir.resolve("coil3_disk_cache").absolutePath.toPath() })
                    .maxSizeBytes(100L * 1024 * 1024)
                    .build()
            }
            .build()

    /** 应用级协程作用域：跟随进程存活，给页面销毁后仍要做完的收尾工作（如保存进度）用。 */
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * 已下线功能留在本机的数据。功能删了，数据留着既无用处也不该留（交晓智会话里是
     * 用户和学校 AI 的对话原文，旧考勤快照里是考勤记录），每次启动顺手清掉；
     * 都不存在时只是一次 listFiles 加两次 exists。
     */
    private fun removeRetiredFeatureData() {
        filesDir.listFiles { f -> f.isDirectory && f.name.startsWith("jiaoxiaozhi_sessions") }
            ?.forEach { dir -> runCatching { dir.deleteRecursively() } }
        // 旧版考勤快照（AttendanceCache，已随旧考勤系统移除），以及不分账号的课表变更快照 / 来源 / 调课理由
        // （现在按账号存，名字后加账号后缀）。后三个旧文件是所有账号共用的，分不清属于谁，直接丢弃：
        // 各账号下次加载课表时静默重建基线，不会误报「课表有变动」。
        listOf(
            "attendance_cache_undergraduate", "attendance_cache_postgraduate",
            "schedule_diff", "schedule_source", "schedule_changes",
        ).forEach { name ->
            if (java.io.File(java.io.File(applicationInfo.dataDir, "shared_prefs"), "$name.xml").exists()) {
                runCatching { deleteSharedPreferences(name) }
            }
        }
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // attachBaseContext 阶段系统还没发布 Application，冷启动导入和回退都可能提前打开 Room。
        val storageContext = object : android.content.ContextWrapper(base) {
            override fun getApplicationContext(): Context = base.applicationContext ?: this
        }
        com.xjtu.toolbox.data.installRecordStorage(storageContext, BuildConfig.EXPORT_LEGACY_RECORDS)
        com.xjtu.toolbox.dev.DemoOptions.restore(base)
        // 进程里最早的钩子，早于所有 ContentProvider（WorkManager 自动初始化后可能立刻
        // 跑 Worker）和 onCreate。换包后的旧格式缓存必须在任何代码读到它之前清掉，见方法注释。
        com.xjtu.toolbox.data.DataCache.clearIfPackageChanged(base) { cache ->
            if (com.xjtu.toolbox.notification.AutoDndScheduler.isEnabled(base)) {
                com.xjtu.toolbox.notification.DndUpgradeSchedule.capture(cache)
            } else null
        }
        // 首帧 AppLoginStateViewModel 要读账号表、协议版本；趁装 Provider 的空档在后台先解锁
        com.xjtu.toolbox.data.SecurePrefs.prewarm(
            base,
            com.xjtu.toolbox.account.AccountStore.FILE_NAME,
            com.xjtu.toolbox.data.CredentialStore.FILE_NAME,
        )
        // 统一存档的一次性导入：有档案才跑；坏档案写第一笔之前就失败，顺序必须在换包清理之后。
        com.xjtu.toolbox.archive.AppArchiveUx.maybeImportPendingArchive(storageContext)
    }

    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    override fun onCreate() {
        // 带焦点的内嵌 View（WebView 等）被移除时，Android 同步把焦点还给 Compose 根视图；
        // 这个开关下 Compose 会做一次越界焦点搜索，去子组合 Pager 里还没应用的页，
        // 抛 "pending composition has not been applied"（b/469958424，ui 1.12.1 仍未修）。
        // 官方给的规避是关掉它；必须在第一次组合之前设。出栈路径另见 androidNavigator。
        androidx.compose.ui.ComposeUiFlags.isBypassUnfocusableComposeViewEnabled = false
        super.onCreate()
        if (BuildConfig.DEBUG) com.xjtu.toolbox.debug.StateWriteTracer.install()
        com.xjtu.toolbox.platform.initAndroidPlatform(this)
        com.xjtu.toolbox.ui.connectUiStore()
        AndroidLocaleBridge.onLanguageChanged = { lang ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val lm = getSystemService(LocaleManager::class.java)
                val target = when (lang) {
                    AppLanguage.SYSTEM -> LocaleList.getEmptyLocaleList()
                    AppLanguage.ZH_CN -> LocaleList.forLanguageTags("zh-CN")
                    AppLanguage.EN -> LocaleList.forLanguageTags("en")
                }
                if (lm != null && lm.applicationLocales != target) {
                    lm.applicationLocales = target
                }
            }
        }
        AppLocale.reloadFromStore(syncPlatform = false)
        com.xjtu.toolbox.cache.SavedPagesHost.open = { com.xjtu.toolbox.data.DataCache(this, it) }
        com.xjtu.toolbox.profile.UsualCampus.profileCampus = { account -> account?.let { com.xjtu.toolbox.hello.HelloProfileStore.cached(this, it) }?.campusName }
        // 第一方匿名遥测：只建本机状态机，此时不会发送任何网络请求，需用户单独同意后才启用。
        com.xjtu.toolbox.telemetry.TelemetryRecorder.install(this, applicationScope)
        // 同一件事的 :data 版：会话内核要的密文存储（cookie / 站点快照）按名字从
        // `:data` 的平台缝取，Android 那份 actual 同样需要进程级 Context。
        com.xjtu.toolbox.platform.initDataPlatform(this)
        // 被拒的密码、待短信验证和登录退避要跨进程记住：后台任务每次都可能是新进程
        com.xjtu.toolbox.auth.CasGate.persistIn {
            com.xjtu.toolbox.platform.secureKeyValueStore(com.xjtu.toolbox.auth.CasGate.STORE_NAME)
        }
        // 反馈后端的凭据：`:data` 的 FeedbackApi 不读 BuildConfig（`:data` 是 JVM/Android
        // 共用的模块）⇒ 宿主在这里注入一次。必须在下面那发 CrashReporter 上传之前。
        com.xjtu.toolbox.feedback.AppFeedback.install(this)
        CrashReporter.install(this)
        // 自动勿扰会因为亮屏或别的勿扰开着而等待：进程活着时，熄屏或系统勿扰一变就接着判断，不用等复查闹钟
        androidx.core.content.ContextCompat.registerReceiver(
            this,
            object : android.content.BroadcastReceiver() {
                override fun onReceive(context: android.content.Context, intent: android.content.Intent) {
                    val dnd = com.xjtu.toolbox.notification.AutoDndScheduler
                    when (intent.action) {
                        android.content.Intent.ACTION_SCREEN_OFF -> dnd.onScreenOff(context)
                        android.app.NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED -> dnd.onFilterChanged(context)
                    }
                }
            },
            android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF).apply {
                addAction(android.app.NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
            },
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        // 桌面小组件那条缝：InboxStore 在 :core，写一次收纳就该重画一次小组件，
        // 而重画要 Context 与 AppWidgetManager（都在 :app）⇒ 用回调挂上去（见 InboxWidgetHook）。
        com.xjtu.toolbox.inbox.InboxWidgetHook.onTodosChanged = {
            runCatching { com.xjtu.toolbox.widget.TodoWidgetUpdater.requestUpdate(this) }
            // 智能卡片的钩子行与「快截止」那一档也读同一份待办：待办一变就得重画，
            // 否则桌面上会挂着一条已经交掉的作业
            runCatching { com.xjtu.toolbox.widget.SmartWidgetUpdater.requestUpdate(this) }
        }
        com.xjtu.toolbox.widget.followHiddenAmounts(this)
        // 自建待办的截止提醒：存储在 :shared:model（各端共用），排期要 WorkManager（只在 :app）⇒ 同样挂回调。
        com.xjtu.toolbox.inbox.SelfTodoHooks.onChanged = { account, before, after ->
            com.xjtu.toolbox.inbox.SelfTodoReminders.sync(this, account, before, after)
        }
        // 空闲教室「我坐这儿」：规则和存储在 :shared:model，排闹钟、发通知在这边
        com.xjtu.toolbox.emptyroom.StudySeatHooks.apply {
            canRemind = { com.xjtu.toolbox.notification.ReminderNotifier.canPost(this@XjtuApp) }
            onChanged = { com.xjtu.toolbox.notification.StudySeatReminders.requestSync(this@XjtuApp) }
        }
        // 场馆快开始、校车快发车：存储在 :shared:model，排闹钟、发通知在这边
        com.xjtu.toolbox.notification.TimedReminders.apply {
            supported = true
            onChanged = { com.xjtu.toolbox.notification.TimedReminderAlarms.requestSync(this@XjtuApp) }
        }
        // 每周重复的校车：避开的节假日从课表缓存里读；有没有重复的变了，就排上或撤掉每天的核对
        com.xjtu.toolbox.bus.BusTrips.apply {
            holidays = { account -> com.xjtu.toolbox.schedule.HolidayApi.peekCached(com.xjtu.toolbox.data.DataCache(this@XjtuApp, account)).keys }
            onRepeatingChanged = { com.xjtu.toolbox.notification.TimedReminderAlarms.requestSync(this@XjtuApp) }
        }
        // 小游戏全服榜的服务端地址（构建期可覆盖，见 app/build.gradle.kts；空串 = 不出现排行榜）
        com.xjtu.toolbox.game.board.LeaderboardApi.install(BuildConfig.LEADERBOARD_BASE_URL)
        CampusProbe.init(this)
        // 前后台只认整个进程：主界面和一镜到底的独立页之间切换不算进出 App（见 AppForeground）
        AppForeground.install(this, applicationScope)
        applicationScope.launch { CrashReporter.uploadPending(this@XjtuApp) }
        applicationScope.launch { removeRetiredFeatureData() }
        AppNotificationChannels.ensureChannels(this)
        // 同步清：进程被杀后剧本通知的延迟收尾已丢失（签到进度会卡住），要赶在接收器处理按钮之前
        com.xjtu.toolbox.notification.ReminderNotifier.clearDemoScript(this)
        applicationScope.launch {
            val app = this@XjtuApp
            val options = com.xjtu.toolbox.dev.DemoOptions
            options.publishIfCurrent(options.generation) {
                if (options.isActive()) com.xjtu.toolbox.notification.ReminderNotifier.clearForDemo(app)
            }
            // 换包或被强行停止后，小组件的内容和刷新闹钟都可能没了，每次启动补一次
            options.refreshWidgets(app, redrawOnly = true)
            if (!options.isActive()) com.xjtu.toolbox.widget.NoticeWidgetUpdater.requestUpdate(app)
        }
        // 后台调度要读账号（AccountStore → 加密存储首次打开要走 keystore），不占主线程。
        // 顺带预热了 SecurePrefs 的缓存，首帧里界面再取账号时直接命中。
        applicationScope.launch {
            com.xjtu.toolbox.notification.DynamicScheduleScheduler.requestForegroundRefresh(this@XjtuApp).join()
            com.xjtu.toolbox.account.AccountContext.restoreIfNeeded()
            com.xjtu.toolbox.notification.LibraryCountdownNotifier.syncFromStore(this@XjtuApp)
            com.xjtu.toolbox.notification.StudySeatReminders.sync(this@XjtuApp)
            com.xjtu.toolbox.notification.SwipeReminders.sync(this@XjtuApp)
            com.xjtu.toolbox.notification.TimedReminderAlarms.sync(this@XjtuApp)
            com.xjtu.toolbox.notification.NoticeWatchScheduler.apply(this@XjtuApp)
            com.xjtu.toolbox.notification.ScheduleWatchScheduler.apply(this@XjtuApp)
            com.xjtu.toolbox.notification.LmsDeadlineScheduler.apply(this@XjtuApp)
            com.xjtu.toolbox.notification.GradeWatchScheduler.apply(this@XjtuApp)
            com.xjtu.toolbox.notification.YearReportReminderScheduler.apply(this@XjtuApp)
            com.xjtu.toolbox.notification.CampusCardWatchScheduler.apply(this@XjtuApp)
            com.xjtu.toolbox.notification.CommunityWatchScheduler.apply(this@XjtuApp)
            com.xjtu.toolbox.agent.PidaiJobScheduler.apply(this@XjtuApp)
            com.xjtu.toolbox.archive.WebDavSyncScheduler.apply(this@XjtuApp)
        }
    }
}
