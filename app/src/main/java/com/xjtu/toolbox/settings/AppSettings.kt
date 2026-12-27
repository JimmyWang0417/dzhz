package com.xjtu.toolbox.settings

import com.xjtu.toolbox.util.formatByteSize
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Assignment
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.EventSeat
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.HowToReg
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.xjtu.toolbox.BuildConfig
import com.xjtu.toolbox.main.appChannel
import com.xjtu.toolbox.archive.AppArchiveUx
import com.xjtu.toolbox.data.CredentialStore
import com.xjtu.toolbox.notification.CampusCardWatchScheduler
import com.xjtu.toolbox.notification.CommunityWatchScheduler
import com.xjtu.toolbox.notification.GradeWatchScheduler
import com.xjtu.toolbox.notification.LibraryReminderScheduler
import com.xjtu.toolbox.notification.LmsDeadlineScheduler
import com.xjtu.toolbox.notification.NoticeWatchScheduler
import com.xjtu.toolbox.notification.NoticeWatchStore
import com.xjtu.toolbox.notification.NoticeWatchSync
import com.xjtu.toolbox.notification.NotificationSource
import com.xjtu.toolbox.notification.ReminderKind
import com.xjtu.toolbox.notification.ReminderStore
import com.xjtu.toolbox.notification.ScheduleWatchScheduler
import com.xjtu.toolbox.notification.SourceCategory
import com.xjtu.toolbox.platform.BackHandler
import com.xjtu.toolbox.schedule.ScheduleSource
import com.xjtu.toolbox.ui.components.AppFilterChip
import com.xjtu.toolbox.ui.components.ArrowPreference
import com.xjtu.toolbox.ui.components.SwitchPreference
import com.xjtu.toolbox.update.AppChangelog
import com.xjtu.toolbox.update.AppUpdateInfo
import com.xjtu.toolbox.update.AppUpdater
import com.xjtu.toolbox.update.AutoUpdateDialog
import com.xjtu.toolbox.update.PrBuild
import com.xjtu.toolbox.update.UpdateDownloads
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.xjtu.toolbox.archive.AppArchivePlanOutcome
import com.xjtu.toolbox.archive.ArchiveImportMode
import com.xjtu.toolbox.archive.ArchiveImportOutcome
import com.xjtu.toolbox.archive.ArchiveImportPrompt
import com.xjtu.toolbox.archive.ArchiveImportDialog
import com.xjtu.toolbox.archive.ArchiveIo
import java.io.File
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.RadioButton
import com.xjtu.toolbox.ui.components.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import com.xjtu.toolbox.ui.components.TextField
import com.xjtu.toolbox.ui.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Android 侧的设置页宿主。 */
@Composable
fun rememberAppSettingsHost(
    credentialStore: CredentialStore,
    onNetworkModeChanged: suspend () -> Unit,
    /** 「设置 → 小岱」那一整页；`AppSettings` 在 `:app`，小岱面板在 `:feature:agent`，从外面递进来。 */
    agentPage: (@Composable (onBack: () -> Unit) -> Unit)? = null,
): SettingsHost {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    return remember(credentialStore, context, scope, uriHandler, agentPage) {
        AppSettingsHost(context, credentialStore, scope, onNetworkModeChanged, agentPage) { uriHandler.openUri(it) }
    }
}

private class AppSettingsHost(
    private val context: Context,
    private val credentialStore: CredentialStore,
    private val scope: CoroutineScope,
    private val notifyNetworkModeChanged: suspend () -> Unit,
    private val agentPageImpl: (@Composable (onBack: () -> Unit) -> Unit)?,
    private val openUri: (String) -> Unit,
) : SettingsHost {

    override val agentPage: (@Composable (onBack: () -> Unit) -> Unit)? get() = agentPageImpl

    /** 插件管理整页；只有 Android 端能加载 dex。 */
    override val pluginsPage: (@Composable (onBack: () -> Unit) -> Unit) = { onBack ->
        com.xjtu.toolbox.plugin.PluginsPage(
            onBack = onBack,
            onOpenDetail = { id -> com.xjtu.toolbox.plugin.PluginLauncher.openDetail?.invoke(id) },
        )
    }

    override val projectStoryPage: @Composable () -> Unit = { 
        val storyContext = androidx.compose.ui.platform.LocalContext.current
        com.xjtu.toolbox.termreport.ProjectStoryBody(androidx.compose.runtime.remember(storyContext) { com.xjtu.toolbox.termreport.installDate(storyContext) }, openUri)
    }

    override val developerOptionsEnabled: Boolean get() = com.xjtu.toolbox.dev.DemoOptions.enabled

    override val developerPage: @Composable (() -> Unit) -> Unit = { onBack ->
        com.xjtu.toolbox.dev.DeveloperOptionsScreen(onBack)
    }

    override val onDevOptionsUnlocked: (() -> Unit)? = if (com.xjtu.toolbox.dev.DemoOptions.ALWAYS_ON) null else ({
        val message = if (com.xjtu.toolbox.dev.DemoOptions.unlock(context)) "开发者选项已打开" else "保存失败，请重试"
        com.xjtu.toolbox.platform.showBriefMessage(message)
    })

    override val versionText: String =
        "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})${if (BuildConfig.IS_PREVIEW) "（预览版）" else ""}"

    /** Android 每一项都有宿主面在读它（见 `SettingsRow` 的 KDoc），所以全列；stable 版没有频道横幅，那一行不列（#723）。 */
    override val honoredRows: Set<SettingsRow> =
        if (appChannel == null) SettingsRow.entries.toSet() - SettingsRow.CHANNEL_BANNER
        else SettingsRow.entries.toSet()

    override val changelog: List<ChangelogEntry> = AppChangelog.ENTRIES.map { (version, log) ->
        ChangelogSource.entry(version, log.items, log.issues)
    }

    override val scheduleSourceOptions: List<ScheduleSourceOption> =
        ScheduleSource.entries.map { ScheduleSourceOption(it.key, it.label) }

    override val noticeSection: @Composable () -> Unit = { NoticeAndReminderSection(context, scope) }
    override val launcherShortcutPreference: @Composable () -> Unit = { com.xjtu.toolbox.shortcuts.LauncherShortcutPreference() }
    override val transitionPreference: @Composable () -> Unit = { com.xjtu.toolbox.sharedview.SeamlessPreference() }

    override val dataPrivacySection: @Composable () -> Unit = { DataPrivacySection(context, scope) }

    override val updateSection: @Composable () -> Unit = {
        UpdateSection(context, scope, credentialStore)
    }

    override val onNetworkModeChanged: () -> Unit = {
        // 开关值同步落到会话管家：通知协程等互斥锁时设置页可能已退出被取消，不能让它决定新值生不生效
        com.xjtu.toolbox.auth.SessionManager.active?.setAllSitesViaWebVpn(credentialStore.allSitesViaWebVpn)
        scope.launch { notifyNetworkModeChanged() }
    }

    /** 打开外链。 */
    override val onOpenUrl: (String) -> Unit = { openUri(it) }

    override val serviceIcon: (com.xjtu.toolbox.nav.AppRoute) -> androidx.compose.ui.graphics.vector.ImageVector =
        com.xjtu.toolbox.home.HomeIcons::of
}

@Composable
private fun NoticeAndReminderSection(context: Context, scope: CoroutineScope) {
    var noticeWatchEnabled by remember { mutableStateOf(NoticeWatchStore.isEnabled()) }
    var noticeWatchSummary by remember { mutableStateOf(NoticeWatchStore.sourceSummary()) }
    var showNoticeSources by remember { mutableStateOf(false) }

    fun applyNoticeWatch(enabled: Boolean = noticeWatchEnabled) {
        NoticeWatchStore.setEnabled(enabled)
        noticeWatchEnabled = enabled
        NoticeWatchScheduler.apply(context)
        if (!enabled) return
        scope.launch(Dispatchers.IO) {
            NoticeWatchSync.sync(context, notify = true, force = true)
            withContext(Dispatchers.Main) {
                noticeWatchSummary = NoticeWatchStore.sourceSummary()
            }
        }
    }

    var reminderLibrary by remember { mutableStateOf(ReminderStore.isEnabled(ReminderKind.LIBRARY)) }
    var reminderSchedule by remember { mutableStateOf(ReminderStore.isEnabled(ReminderKind.SCHEDULE)) }
    var reminderLms by remember { mutableStateOf(ReminderStore.isEnabled(ReminderKind.LMS)) }
    var reminderLmsMessage by remember { mutableStateOf(ReminderStore.isEnabled(ReminderKind.LMS_MESSAGE)) }
    var reminderGrade by remember { mutableStateOf(ReminderStore.isEnabled(ReminderKind.GRADE)) }
    var reminderCampusCard by remember { mutableStateOf(ReminderStore.isEnabled(ReminderKind.CAMPUS_CARD)) }
    var reminderSwipe by remember { mutableStateOf(ReminderStore.isEnabled(ReminderKind.SWIPE)) }
    var reminderReply by remember { mutableStateOf(ReminderStore.isEnabled(ReminderKind.COMMUNITY_REPLY)) }
    var reminderMention by remember { mutableStateOf(ReminderStore.isEnabled(ReminderKind.COMMUNITY_MENTION)) }

    /** 打开某类提醒后待补的通知权限申请；授权回调里再落盘排程。 */
    var pendingReminder by remember { mutableStateOf<ReminderKind?>(null) }

    fun commitReminder(kind: ReminderKind, enabled: Boolean) {
        ReminderStore.setEnabled(kind, enabled)
        when (kind) {
            ReminderKind.LIBRARY -> {
                reminderLibrary = enabled
                // 关掉就把已排的一次性任务撤了；开着时等图书馆页下次拿到预约状态再排。
                if (!enabled) LibraryReminderScheduler.sync(context, null)
            }
            ReminderKind.SCHEDULE -> {
                reminderSchedule = enabled
                ScheduleWatchScheduler.apply(context)
            }
            ReminderKind.LMS, ReminderKind.LMS_MESSAGE -> {
                if (kind == ReminderKind.LMS) reminderLms = enabled else reminderLmsMessage = enabled
                LmsDeadlineScheduler.apply(context)
            }
            ReminderKind.GRADE -> {
                reminderGrade = enabled
                GradeWatchScheduler.apply(context)
            }
            ReminderKind.CAMPUS_CARD -> {
                reminderCampusCard = enabled
                CampusCardWatchScheduler.apply(context)
            }
            ReminderKind.SWIPE -> {
                reminderSwipe = enabled
                com.xjtu.toolbox.notification.SwipeReminders.requestSync(context)
            }
            ReminderKind.COMMUNITY_REPLY, ReminderKind.COMMUNITY_MENTION -> {
                if (kind == ReminderKind.COMMUNITY_REPLY) reminderReply = enabled else reminderMention = enabled
                CommunityWatchScheduler.apply(context)
            }
            // 自建待办没有开关（本地扫一遍零代价，设置页也不列它），枚举里存在只为复用去重游标
            ReminderKind.SELF_TODO -> {}
        }
    }

    val reminderPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val kind = pendingReminder ?: return@rememberLauncherForActivityResult
        pendingReminder = null
        commitReminder(kind, true)
        if (!granted) {
            com.xjtu.toolbox.platform.showBriefMessage("未授予通知权限，提醒发不出来")
        }
    }

    /** 开提醒前先问通知权限：这几项除了发通知没有别的表现形式，没权限等于开了个寂寞。 */
    fun applyReminder(kind: ReminderKind, enabled: Boolean) {
        if (!enabled) {
            commitReminder(kind, false)
            return
        }
        val needAsk = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needAsk) {
            pendingReminder = kind
            reminderPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            commitReminder(kind, true)
        }
    }

    val noticePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        applyNoticeWatch(enabled = true)
        if (!granted) {
            com.xjtu.toolbox.platform.showBriefMessage("未授予通知权限，不会弹出系统通知")
        }
    }

    SmallTitle("教务通知")
    SettingsCard {
        SwitchPreference(
            title = "新通知提醒",
            checked = noticeWatchEnabled,
            startAction = { SettingsIcon(Icons.Default.Notifications, SettingsColors.Orange) },
            onCheckedChange = { on ->
                if (on) {
                    val needAsk = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    if (needAsk) {
                        noticePermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        applyNoticeWatch(enabled = true)
                    }
                } else {
                    applyNoticeWatch(enabled = false)
                }
            }
        )
        ArrowPreference(
            title = "推送来源",
            summary = noticeWatchSummary,
            startAction = { SettingsIcon(Icons.Default.CloudSync, SettingsColors.Blue) },
            onClick = { showNoticeSources = true }
        )
    }
    DynamicSchedulePreference()
    SystemCalendarPreference()
    SmallTitle("后台提醒")
    SettingsCard {
        SwitchPreference(
            title = ReminderKind.LIBRARY.title,
            summary = "签到快超时、暂离未返座",
            checked = reminderLibrary,
            startAction = { SettingsIcon(Icons.Default.EventSeat, SettingsColors.Teal) },
            onCheckedChange = { on -> applyReminder(ReminderKind.LIBRARY, on) }
        )
        SwitchPreference(
            title = ReminderKind.SCHEDULE.title,
            summary = "调课、停课、考前 3 天",
            checked = reminderSchedule,
            startAction = { SettingsIcon(Icons.Default.CalendarMonth, SettingsColors.Blue) },
            onCheckedChange = { on -> applyReminder(ReminderKind.SCHEDULE, on) }
        )
        SwitchPreference(
            title = ReminderKind.SWIPE.title,
            summary = "下课前 10 分钟查一次，没查到刷卡记录就通知",
            checked = reminderSwipe,
            startAction = { SettingsIcon(Icons.Default.HowToReg, SettingsColors.Green) },
            onCheckedChange = { on -> applyReminder(ReminderKind.SWIPE, on) }
        )
        SwitchPreference(
            title = ReminderKind.LMS.title,
            summary = "作业截止前 48 小时未交",
            checked = reminderLms,
            startAction = { SettingsIcon(Icons.AutoMirrored.Filled.Assignment, SettingsColors.Indigo) },
            onCheckedChange = { on -> applyReminder(ReminderKind.LMS, on) }
        )
        LmsReminderFilterPreference(read = { ReminderStore.filterCompletedLms }) {
            ReminderStore.filterCompletedLms = it
        }
        SwitchPreference(
            title = ReminderKind.LMS_MESSAGE.title,
            summary = "作业退回、成绩、讨论回复、公告等；各类可在系统通知设置的「学堂消息」里单独关",
            checked = reminderLmsMessage,
            startAction = { SettingsIcon(Icons.Default.Notifications, SettingsColors.Indigo) },
            onCheckedChange = { on -> applyReminder(ReminderKind.LMS_MESSAGE, on) }
        )
        SwitchPreference(
            title = ReminderKind.GRADE.title,
            summary = "出分后推送课名，不显示分数",
            checked = reminderGrade,
            startAction = { SettingsIcon(Icons.Default.Star, SettingsColors.Purple) },
            onCheckedChange = { on -> applyReminder(ReminderKind.GRADE, on) }
        )
        SwitchPreference(
            title = ReminderKind.CAMPUS_CARD.title,
            summary = "预计可用不足 3 天（或低于 30 元）时提醒充值",
            checked = reminderCampusCard,
            startAction = { SettingsIcon(Icons.Default.CreditCard, SettingsColors.Orange) },
            onCheckedChange = { on -> applyReminder(ReminderKind.CAMPUS_CARD, on) }
        )
        ArrowPreference(
            title = "提醒不准时？",
            summary = "在系统设置里取消省电限制",
            startAction = { SettingsIcon(Icons.Default.BatteryAlert, SettingsColors.Orange) },
            onClick = {
                // 只跳系统的电池优化列表，不申请 REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
                // 直接弹窗：那个权限要在清单里声明，且上架审核会追问用途。
                val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                val opened = runCatching { context.startActivity(intent) }.isSuccess
                if (!opened) {
                    com.xjtu.toolbox.platform.showBriefMessage("这台设备没有电池优化设置页")
                }
            }
        )
    }

    // 社区提醒只进消息收纳、不弹系统通知，所以不经 applyReminder 问通知权限
    SmallTitle("社区")
    SettingsCard {
        SwitchPreference(
            title = ReminderKind.COMMUNITY_REPLY.title,
            summary = "自己发的帖子有新回复，需先登录 GitHub 账号",
            checked = reminderReply,
            startAction = { SettingsIcon(Icons.Default.Forum, SettingsColors.Purple) },
            onCheckedChange = { on -> commitReminder(ReminderKind.COMMUNITY_REPLY, on) }
        )
        SwitchPreference(
            title = ReminderKind.COMMUNITY_MENTION.title,
            summary = "任意帖子或评论里 @ 了我",
            checked = reminderMention,
            startAction = { SettingsIcon(Icons.Default.AlternateEmail, SettingsColors.Indigo) },
            onCheckedChange = { on -> commitReminder(ReminderKind.COMMUNITY_MENTION, on) }
        )
    }

    NoticeSourceSheet(
        show = showNoticeSources,
        onDismiss = {
            showNoticeSources = false
            noticeWatchSummary = NoticeWatchStore.sourceSummary()
            applyNoticeWatch()
        },
    )
}

/** 未登录态设置页复用的「数据与隐私」组，与登录态共用同一实现，默认禁止写入凭据族 store。 */
@Composable
internal fun AppDataPrivacySection(allowCredentials: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    DataPrivacySection(context, scope, allowCredentials = allowCredentials)
}

@Composable
private fun DataPrivacySection(
    context: Context,
    scope: CoroutineScope,
    allowCredentials: Boolean = true,
) {
    var cacheSizeText by remember { mutableStateOf("计算中…") }
    var showClearCacheDialog by remember { mutableStateOf(false) }
    var telemetryEnabled by remember { mutableStateOf(com.xjtu.toolbox.telemetry.TelemetryRecorder.isEnabled) }
    var crashReportEnabled by remember { mutableStateOf(com.xjtu.toolbox.error.CrashReporter.isEnabled(context)) }
    var widgetExamPlace by remember { mutableStateOf(com.xjtu.toolbox.widget.ScheduleWidgetUpdater.showExamPlace(context)) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            cacheSizeText = runCatching { clearableCacheBytes(context) }.map(::formatByteSize).getOrDefault("无法获取")
        }
    }

    var pendingExportArchive by remember { mutableStateOf<Map<String, ByteArray>?>(null) }
    val remoteHost = remember(context, allowCredentials) {
        AppArchiveUx.createAndroidRemoteBackupHost(context, allowCredentials = allowCredentials)
    }

    // 导入两步：选完文件先算合并的差异弹窗说结果；「用备份替换本机」要用户自己点进去才算镜像那一份
    var pendingImportFile by remember { mutableStateOf<File?>(null) }
    var mergeImportPlan by remember { mutableStateOf<AppArchivePlanOutcome.Planned?>(null) }
    var mirrorImportPlan by remember { mutableStateOf<AppArchivePlanOutcome.Planned?>(null) }
    var pendingImportNote by remember { mutableStateOf<String?>(null) }
    var importBusy by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(AppArchiveUx.ARCHIVE_MIME),
    ) { uri ->
        val archive = pendingExportArchive
        pendingExportArchive = null
        if (uri != null && archive != null) {
            scope.launch(Dispatchers.IO) {
                val dir = runCatching { AppArchiveUx.writeExportBytesToUri(context, uri, archive) }.getOrNull()
                withContext(Dispatchers.Main) {
                    val message = if (dir == null) {
                        "导出失败"
                    } else {
                        val tooBig = ArchiveIo.tooBigToImport(archive.size, archive.values.sumOf { it.size.toLong() })
                        "已导出 zip，同时落了一份目录副本（${dir.path}）" + if (tooBig) ArchiveIo.TOO_BIG_NOTE else ""
                    }
                    com.xjtu.toolbox.platform.showBriefMessage(message)
                }
            }
        }
    }

    // 选完 zip：复制进预览目录（不写任何数据，启动时也不会导入它），再算合并会发生什么
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val preview = withContext(Dispatchers.IO) {
                    runCatching { AppArchiveUx.copyImportToPreview(context, uri) }.getOrNull()
                }
                if (preview == null) {
                    com.xjtu.toolbox.platform.showBriefMessage("没能读取这份文件")
                } else {
                    mergeImportPlan = null
                    mirrorImportPlan = null
                    pendingImportNote = null
                    pendingImportFile = preview
                }
            }
        }
    }


    SmallTitle("数据与隐私")
    SettingsCard {
        ArrowPreference(
            title = "清除缓存",
            summary = cacheSizeText,
            startAction = { SettingsIcon(Icons.Default.Refresh, SettingsColors.BlueGray) },
            onClick = { showClearCacheDialog = true }
        )
        if (com.xjtu.toolbox.telemetry.TelemetryRecorder.isAvailable) {
            SwitchPreference(
                title = "匿名使用统计",
                summary = "允许时统计活跃与版本；关闭时仅上报随机标识和暂不开启状态，不计入活跃。不含学号、账号或使用内容",
                checked = telemetryEnabled,
                startAction = { SettingsIcon(Icons.Default.CloudSync, SettingsColors.Blue) },
                onCheckedChange = {
                    telemetryEnabled = it
                    com.xjtu.toolbox.telemetry.TelemetryRecorder.setEnabled(it)
                }
            )
        }
        SwitchPreference(
            title = "自动上报崩溃日志",
            summary = "匿名，已去除学号等个人信息",
            checked = crashReportEnabled,
            startAction = { SettingsIcon(Icons.Default.BugReport, SettingsColors.Pink) },
            onCheckedChange = {
                crashReportEnabled = it
                com.xjtu.toolbox.error.CrashReporter.setEnabled(context, it)
            }
        )
        SwitchPreference(
            title = "桌面小组件显示考场与座位号",
            summary = "关闭时小组件仅显示考试名称与时间",
            checked = widgetExamPlace,
            startAction = { SettingsIcon(Icons.Default.EventSeat, SettingsColors.Teal) },
            onCheckedChange = {
                widgetExamPlace = it
                com.xjtu.toolbox.widget.ScheduleWidgetUpdater.setShowExamPlace(context, it)
            }
        )
        ArrowPreference(
            title = "导出数据存档",
            summary = "导出为 ZIP 压缩包（不含登录密码）",
            startAction = { SettingsIcon(Icons.Default.Upload, SettingsColors.Teal) },
            onClick = {
                scope.launch {
                    val archive = withContext(Dispatchers.IO) { runCatching { AppArchiveUx.exportArchiveBinary(context) }.getOrNull() }
                    if (archive == null) {
                        com.xjtu.toolbox.platform.showBriefMessage("导出失败")
                    } else {
                        // 内存里先握一份完整档案：用户选完目录就把同一份数据写成 zip + 目录副本
                        pendingExportArchive = archive
                        exportLauncher.launch("xjtu-toolbox-archive.zip")
                    }
                }
            },
        )
        ArrowPreference(
            title = "导入数据存档",
            summary = "从 zip 档案导入（默认不覆盖本机数据）",
            startAction = { SettingsIcon(Icons.Default.Download, SettingsColors.Blue) },
            onClick = { importLauncher.launch(arrayOf("*/*")) },
        )
        com.xjtu.toolbox.archive.remote.WebDavBackupPreference(remoteHost, scope)
    }

    val importFile = pendingImportFile
    if (importFile != null) {
        LaunchedEffect(importFile, allowCredentials) {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    AppArchiveUx.planImport(context, importFile, ArchiveImportMode.MERGE, allowCredentials = allowCredentials)
                }.getOrNull()
            }
            when (outcome) {
                is AppArchivePlanOutcome.Planned -> mergeImportPlan = outcome
                is AppArchivePlanOutcome.AlreadyImported -> pendingImportNote = "这份备份已经导入过，不会再改动什么。"
                is AppArchivePlanOutcome.Failed -> pendingImportNote = "这份备份用不了：${outcome.reason}"
                null -> pendingImportNote = "读不出这份文件。"
            }
        }
        // 关掉弹窗（取消或导完）：预览副本删掉，什么都不留
        val closeImport: () -> Unit = {
            pendingImportFile = null
            mergeImportPlan = null
            mirrorImportPlan = null
            pendingImportNote = null
            scope.launch(Dispatchers.IO) { AppArchiveUx.discardPreview(context) }
        }
        ArchiveImportDialog(
            mergeDiff = mergeImportPlan?.plan?.diff,
            mirrorDiff = mirrorImportPlan?.plan?.diff,
            note = pendingImportNote,
            busy = importBusy,
            onNeedMirror = {
                if (mirrorImportPlan == null) scope.launch {
                    mirrorImportPlan = withContext(Dispatchers.IO) {
                        runCatching {
                            AppArchiveUx.planImport(context, importFile, ArchiveImportMode.MIRROR, allowCredentials = allowCredentials)
                        }.getOrNull()
                    } as? AppArchivePlanOutcome.Planned
                }
            },
            onImport = { mode ->
                val planned = if (mode == ArchiveImportMode.MIRROR) mirrorImportPlan else mergeImportPlan
                if (planned != null) {
                    importBusy = true
                    scope.launch {
                        val outcome = withContext(Dispatchers.IO) { runCatching { AppArchiveUx.finishImport(context, planned) }.getOrNull() }
                        importBusy = false
                        closeImport()
                        com.xjtu.toolbox.platform.showBriefMessage(
                            when (outcome) {
                                is ArchiveImportOutcome.Imported -> ArchiveImportPrompt.resultMessage(outcome.result)
                                is ArchiveImportOutcome.AlreadyImported -> "这份备份已经导入过，没有改动"
                                is ArchiveImportOutcome.Failed -> "导入没做成：${outcome.reason}"
                                null -> "导入没做成，本机数据没有改动"
                            },
                        )
                    }
                }
            },
            onCancel = closeImport,
        )
    }

    if (showClearCacheDialog) {
        OverlayDialog(
            show = showClearCacheDialog,
            title = "清除缓存",
            summary = "将清除约 $cacheSizeText 的课表、成绩等缓存，打开时重新加载；登录和下载文件不受影响。",
            onDismissRequest = { showClearCacheDialog = false }
        ) {
            Row(Modifier.fillMaxWidth()) {
                TextButton(
                    text = "取消",
                    onClick = { showClearCacheDialog = false },
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(20.dp))
                TextButton(
                    text = "确认清除",
                    onClick = {
                        showClearCacheDialog = false
                        scope.launch(Dispatchers.IO) {
                            val cleared = runCatching { clearableCacheFiles(context).forEach { it.deleteRecursively() } }.isSuccess
                            // 重新计算实际缓存大小，刷新 UI
                            val newSize = runCatching { clearableCacheBytes(context) }.map(::formatByteSize).getOrDefault("0 B")
                            com.xjtu.toolbox.widget.ScheduleWidgetUpdater.requestUpdate(context)
                            com.xjtu.toolbox.notification.DynamicScheduleScheduler.requestRefresh(context)
                            withContext(Dispatchers.Main) {
                                cacheSizeText = newSize
                                com.xjtu.toolbox.platform.showBriefMessage(if (cleared) "缓存已清除" else "清除失败")
                            }
                        }
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary()
                )
            }
        }
    }
}

@Composable
private fun UpdateSection(context: Context, scope: CoroutineScope, credentialStore: CredentialStore) {
    var updateChannel by remember { mutableStateOf(credentialStore.updateChannel) }
    var updateTrack by remember { mutableStateOf(credentialStore.updateTrack) }
    var pendingTrackConfirm by remember { mutableStateOf<com.xjtu.toolbox.update.UpdateTrack?>(null) }
    var pendingUpdate by remember { mutableStateOf<AppUpdateInfo?>(null) }
    // 开发版是独立应用（#926）：Dev 应用固定开发版、只走 GitHub；主应用在正式版 / 测试版之间选，另给「安装开发版」入口
    val isDevApp = BuildConfig.IS_DEV_APP
    val prBuild = PrBuild.current
    var confirmInstallDevApp by remember { mutableStateOf(false) }
    var devAppUpdate by remember { mutableStateOf<AppUpdateInfo?>(null) }
    var fetchingDevApp by remember { mutableStateOf(false) }

    val tracks = com.xjtu.toolbox.update.UpdateTrack.selectable(isDevApp)
    SmallTitle("更新")
    SettingsCard {
        if (prBuild != null) {
            ArrowPreference(
                title = "更新来源",
                summary = "当前是 ${PrBuild.label(prBuild.number, prBuild.sha)}，只接收 PR #${prBuild.number} 的新包；点按打开这个 PR",
                startAction = { SettingsIcon(Icons.Default.CloudSync, SettingsColors.Blue) },
                onClick = { PrBuild.open(context, com.xjtu.toolbox.prwatch.PullRequest.pageUrl(prBuild.number)) }
            )
        } else if (!isDevApp) {
            com.xjtu.toolbox.ui.components.AppDropdownPreference(
                title = "下载线路",
                items = AppUpdater.channelLabels,
                selectedIndex = AppUpdater.channelKeys.indexOf(updateChannel).coerceAtLeast(0),
                startAction = { SettingsIcon(Icons.Default.Star, SettingsColors.Green) },
                onSelectedIndexChange = { idx ->
                    val v = AppUpdater.channelKeys[idx]
                    updateChannel = v
                    credentialStore.updateChannel = v
                }
            )
            com.xjtu.toolbox.ui.components.AppDropdownPreference(
                title = "更新版本类型",
                summary = updateTrack.description,
                items = tracks.map { it.label },
                selectedIndex = tracks.indexOf(updateTrack).coerceAtLeast(0),
                startAction = { SettingsIcon(Icons.Default.CloudSync, SettingsColors.Blue) },
                onSelectedIndexChange = { idx ->
                    val target = tracks[idx]
                    if (target == updateTrack) return@AppDropdownPreference
                    // 往更激进的轨道切（stable → beta）先确认一次，切回更稳定轨道直接生效
                    if (target.ordinal > updateTrack.ordinal) {
                        pendingTrackConfirm = target
                    } else {
                        updateTrack = target
                        credentialStore.updateTrack = target
                    }
                }
            )
            // 每次回到前台都重新看一眼：从安装器装完 Dev 应用回来，入口就变成「打开」
            var devAppState by remember { mutableStateOf(AppUpdater.devAppState(context)) }
            androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
                devAppState = AppUpdater.devAppState(context)
                onPauseOrDispose { }
            }
            val official = devAppState == AppUpdater.DevAppState.OFFICIAL
            ArrowPreference(
                title = if (official) "打开开发版" else "安装开发版（独立应用）",
                summary = when {
                    fetchingDevApp -> "正在查找最新开发版…"
                    official -> "已安装「岱宗盒子 Dev」，与本应用数据和登录各自独立"
                    devAppState == AppUpdater.DevAppState.FOREIGN -> "本机有一个同包名但签名不同的包（可能是本地自建），不是官方开发版"
                    else -> "「岱宗盒子 Dev」与本应用并存，数据和登录各自独立"
                },
                startAction = { SettingsIcon(Icons.Default.Download, SettingsColors.Blue) },
                onClick = {
                    if (fetchingDevApp) return@ArrowPreference
                    when (AppUpdater.devAppState(context).also { devAppState = it }) {
                        AppUpdater.DevAppState.OFFICIAL -> if (!AppUpdater.openDevApp(context)) confirmInstallDevApp = true
                        // 签名不同的包挡着，装官方包会被系统拒绝；也不替它打开，免得把它当成官方开发版去登录
                        AppUpdater.DevAppState.FOREIGN -> com.xjtu.toolbox.platform.showBriefMessage(
                            "已装的 ${AppUpdater.DEV_APP_PACKAGE} 签名与本应用不同，不是官方开发版；先卸载它再安装",
                        )
                        AppUpdater.DevAppState.NOT_INSTALLED -> confirmInstallDevApp = true
                    }
                }
            )
        } else {
            ArrowPreference(
                title = "更新版本类型",
                summary = "开发版（独立应用）：只接收开发版更新，不能切到测试版或正式版；需要时请另装「岱宗盒子」",
                startAction = { SettingsIcon(Icons.Default.CloudSync, SettingsColors.Blue) },
                onClick = {
                    com.xjtu.toolbox.platform.showBriefMessage("Dev 应用固定接收开发版（GitHub），测试版和正式版请安装「岱宗盒子」")
                }
            )
        }
        var prefetch by remember { mutableStateOf(credentialStore.prefetchUpdateOnWifi) }
        SwitchPreference(
            title = "Wi-Fi 下提前下载更新包",
            summary = "发现新版本时先下载，安装前仍会询问",
            checked = prefetch,
            startAction = { SettingsIcon(Icons.Default.Wifi, SettingsColors.Green) },
            onCheckedChange = {
                prefetch = it
                credentialStore.prefetchUpdateOnWifi = it
            }
        )
        var checkingUpdate by remember { mutableStateOf(false) }
        // 提前下的不算：用户没点过下载，这里照常是「检查更新」
        val download = UpdateDownloads.state.collectAsState().value
            ?.takeUnless { it is UpdateDownloads.State.Running && it.quiet }
        ArrowPreference(
            title = "立即检查更新",
            summary = when {
                checkingUpdate -> "正在检查…"
                download is UpdateDownloads.State.Running -> "正在下载 ${download.info.version} · ${download.percent}%"
                download is UpdateDownloads.State.Ready -> "${download.info.version} 已下载，点按安装"
                download is UpdateDownloads.State.Failed -> "${download.info.version} 下载中断，点按继续"
                else -> null
            },
            startAction = { SettingsIcon(Icons.Default.Refresh, SettingsColors.Teal) },
            onClick = {
                if (checkingUpdate) return@ArrowPreference
                when (download) {
                    is UpdateDownloads.State.Running -> pendingUpdate = download.info
                    is UpdateDownloads.State.Ready, is UpdateDownloads.State.Failed -> UpdateDownloads.start(context, download.info)
                    null -> Unit
                }
                if (download != null) return@ArrowPreference
                checkingUpdate = true
                scope.launch {
                    val result = runCatching {
                        AppUpdater.check(
                            channel = updateChannel,
                            track = updateTrack,
                        )
                    }
                    checkingUpdate = false
                    result.fold(
                        onSuccess = { update ->
                            if (update != null) {
                                pendingUpdate = update
                            } else {
                                com.xjtu.toolbox.platform.showBriefMessage(
                                    if (prBuild != null) "PR #${prBuild.number} 没有更新的包可装"
                                    else "已是最新版本 v${BuildConfig.VERSION_NAME}"
                                )
                            }
                        },
                        onFailure = {
                            com.xjtu.toolbox.platform.showBriefMessage(com.xjtu.toolbox.error.FriendlyError.of(it, "检查更新"))
                        }
                    )
                }
            }
        )
    }

    if (confirmInstallDevApp) {
        OverlayDialog(
            show = true,
            title = "安装开发版（独立应用）",
            summary = "开发版是另一个应用「岱宗盒子 Dev」，装好后与本应用同时存在，数据和登录各自独立，需要单独登录。" +
                "它每次代码提交自动构建，采用调试编译（体积较大、界面可能略卡顿且较不稳定），仅托管在 GitHub Releases，" +
                "之后只接收开发版更新。不想用了直接卸载它即可，不影响本应用。",
            onDismissRequest = { confirmInstallDevApp = false }
        ) {
            Row(Modifier.fillMaxWidth()) {
                TextButton(
                    text = "取消",
                    onClick = { confirmInstallDevApp = false },
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(20.dp))
                TextButton(
                    text = "继续",
                    onClick = {
                        confirmInstallDevApp = false
                        fetchingDevApp = true
                        scope.launch {
                            val result = runCatching {
                                AppUpdater.fetchLatest(updateChannel, com.xjtu.toolbox.update.UpdateTrack.DEV)
                            }
                            fetchingDevApp = false
                            result.fold(
                                onSuccess = { devAppUpdate = it },
                                onFailure = {
                                    com.xjtu.toolbox.platform.showBriefMessage(com.xjtu.toolbox.error.FriendlyError.of(it, "获取开发版"))
                                }
                            )
                        }
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary()
                )
            }
        }
    }
    devAppUpdate?.let { update ->
        AutoUpdateDialog(
            update,
            onDismiss = { devAppUpdate = null },
            title = "安装「岱宗盒子 Dev」${update.version}",
            dismissText = "取消",
        )
    }

    pendingTrackConfirm?.let { target ->
        OverlayDialog(
            show = true,
            title = "切换到测试版 (Beta)",
            summary = "测试版每 2 天定时同步，包含最新功能但可能偶发小问题。随时可以切回正式版，下个正式版会自动覆盖。",
            onDismissRequest = { pendingTrackConfirm = null }
        ) {
            Row(Modifier.fillMaxWidth()) {
                TextButton(
                    text = "取消",
                    onClick = { pendingTrackConfirm = null },
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(20.dp))
                TextButton(
                    text = "切换",
                    onClick = {
                        pendingTrackConfirm = null
                        updateTrack = target
                        credentialStore.updateTrack = target
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary()
                )
            }
        }
    }
    pendingUpdate?.let { update ->
        AutoUpdateDialog(update, onDismiss = { pendingUpdate = null })
    }
}

/**
 * 推送来源：按分类勾选，每组可全选 / 清空；再加关键词过滤。
 * 写法与「更新日志」等弹窗一致：内容整列滚动，高度交给弹窗自己。
 * 选择和关键词都在关弹窗时一次写回，调用方的 [onDismiss] 随后按存储刷新摘要。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NoticeSourceSheet(
    show: Boolean,
    onDismiss: () -> Unit,
) {
    var selected by remember(show) { mutableStateOf(NoticeWatchStore.sources()) }
    var keywords by remember(show) { mutableStateOf(NoticeWatchStore.keywordsRaw()) }
    var aiTags by remember(show) { mutableStateOf(NoticeWatchStore.aiTagsEnabled()) }
    val agentConfigured = remember(show) { com.xjtu.toolbox.agent.AgentConfigStore().load().isConfigured }
    fun close() {
        NoticeWatchStore.setSources(selected)
        NoticeWatchStore.setKeywords(keywords)
        NoticeWatchStore.setAiTagsEnabled(aiTags)
        onDismiss()
    }
    BackHandler(enabled = show) { close() }
    OverlayBottomSheet(
        show = show,
        title = "推送来源",
        onDismissRequest = ::close,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
        ) {
            Text(
                (if (selected.isEmpty()) "还没选来源" else "已选 ${selected.size} 个") + " · 选得越多越费电",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            SourceCategory.entries.forEach { category ->
                val sources = NotificationSource.byCategory(category)
                val all = selected.containsAll(sources)
                Row(
                    Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        category.displayName,
                        style = MiuixTheme.textStyles.subtitle,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        if (all) "清空" else "全选",
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.primary,
                        modifier = Modifier.clickable { selected = if (all) selected - sources.toSet() else selected + sources },
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    sources.forEach { source ->
                        val checked = source in selected
                        AppFilterChip(
                            selected = checked,
                            onClick = { selected = if (checked) selected - source else selected + source },
                            label = source.displayName
                        )
                    }
                }
            }

            Text(
                "只推含关键词的",
                style = MiuixTheme.textStyles.subtitle,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 20.dp, bottom = 4.dp)
            )
            Text(
                "逗号分隔，留空则全推。",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            TextField(
                value = keywords,
                onValueChange = { keywords = it },
                label = "如：保研, 奖学金, 补考, 停电",
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            SwitchPreference(
                title = "小岱给推送加标签",
                summary = if (agentConfigured) "由 AI 标注通知重要性（会发送通知标题与身份信息给所选模型，消耗额度）"
                else "需先配置小岱模型",
                checked = aiTags && agentConfigured,
                onCheckedChange = { aiTags = it },
                enabled = agentConfigured,
                modifier = Modifier.padding(top = 12.dp),
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** 设置页分组卡片的外壳（与共享屏的私有 `SettingsCard` 一致）。 */
@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    com.xjtu.toolbox.ui.components.CouiSettingsCard(content = content)
}

/** 清缓存时保留 cacheDir 下的 updates/：已经下载好、等着安装的更新包。 */
private fun clearableCacheFiles(context: Context): List<java.io.File> =
    context.cacheDir.listFiles().orEmpty().filter { it.name != "updates" }

private fun clearableCacheBytes(context: Context): Long =
    clearableCacheFiles(context).sumOf { root -> root.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
