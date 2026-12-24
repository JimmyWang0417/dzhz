package com.xjtu.toolbox.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Upload
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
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
import com.xjtu.toolbox.notification.ReminderKind
import com.xjtu.toolbox.notification.reminder
import com.xjtu.toolbox.community.CommunityActivityKind
import com.xjtu.toolbox.notification.ReminderStore
import com.xjtu.toolbox.notification.ScheduleWatchScheduler
import com.xjtu.toolbox.ui.components.ArrowPreference
import com.xjtu.toolbox.ui.components.SwitchPreference
import com.xjtu.toolbox.update.AppUpdateInfo
import com.xjtu.toolbox.update.AppUpdater
import com.xjtu.toolbox.update.AutoUpdateDialog
import com.xjtu.toolbox.update.PrBuild
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.xjtu.toolbox.archive.AppArchivePlanOutcome
import com.xjtu.toolbox.archive.ArchiveImportMode
import com.xjtu.toolbox.archive.ArchiveImportOutcome
import com.xjtu.toolbox.archive.ArchiveImportPrompt
import com.xjtu.toolbox.archive.ArchiveImportDialog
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
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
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
) : MobileSettingsHost {

    override val agentPage: (@Composable (onBack: () -> Unit) -> Unit)? get() = agentPageImpl

    /** 插件管理整页；只有 Android 端能加载 dex。 */
    override val pluginsPage: (@Composable (onBack: () -> Unit) -> Unit) = { onBack ->
        com.xjtu.toolbox.plugin.PluginManagement(
            route = com.xjtu.toolbox.nav.AppRoute.Plugins,
            onBack = onBack,
            navigate = { com.xjtu.toolbox.plugin.PluginLauncher.openDetail?.invoke(it.pluginId) },
        )
    }

    override val projectStoryPage: @Composable () -> Unit = {
        com.xjtu.toolbox.termreport.ProjectStoryBody(
            openUrl = openUri,
            installed = remember(context) { com.xjtu.toolbox.termreport.installDate(context) },
        ) { com.xjtu.toolbox.termreport.loadProjectStory() }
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
        mobileVersionText(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE, BuildConfig.IS_PREVIEW)

    override val hasChannelBanner = appChannel != null
    override val hasSystemPalette = true

    override val noticeSection: @Composable () -> Unit = { NoticeAndReminderSection(context, scope) }
    override val launcherShortcutPreference: @Composable () -> Unit = { com.xjtu.toolbox.shortcuts.LauncherShortcutPreference() }
    override val sharedViewKitProtocol get() = com.xjtu.toolbox.sharedview.KitOneTake.protocol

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
    val enabledReminders = remember {
        mutableStateMapOf<ReminderKind, Boolean>().apply {
            mobileBackgroundCheckKinds.forEach { kind -> put(kind, ReminderStore.isEnabled(kind)) }
            CommunityActivityKind.entries.forEach { put(it.reminder, ReminderStore.isEnabled(it.reminder)) }
        }
    }

    fun commitReminder(kind: ReminderKind, enabled: Boolean) {
        ReminderStore.setEnabled(kind, enabled)
        enabledReminders[kind] = enabled
        when (kind) {
            ReminderKind.LIBRARY -> {
                // 关掉就把已排的一次性任务撤了；开着时等图书馆页下次拿到预约状态再排。
                if (!enabled) LibraryReminderScheduler.sync(context, null)
            }
            ReminderKind.SCHEDULE -> ScheduleWatchScheduler.apply(context)
            ReminderKind.LMS, ReminderKind.LMS_MESSAGE -> LmsDeadlineScheduler.apply(context)
            ReminderKind.GRADE -> GradeWatchScheduler.apply(context)
            ReminderKind.CAMPUS_CARD -> CampusCardWatchScheduler.apply(context)
            ReminderKind.COMMUNITY_REPLY, ReminderKind.COMMUNITY_MENTION -> CommunityWatchScheduler.apply(context)
            // 自建待办没有开关（本地扫一遍零代价，设置页也不列它），枚举里存在只为复用去重游标
            ReminderKind.SELF_TODO -> {}
        }
    }

    MobileNotificationPreferences(
        state = NoticeWatchStore.state(),
        configured = { com.xjtu.toolbox.agent.AgentConfigStore().load().isConfigured },
        onApply = { enabled ->
            NoticeWatchScheduler.apply(context)
            if (enabled) scope.launch(Dispatchers.IO) {
                NoticeWatchSync.sync(context, notify = true, force = true)
            }
        },
        labelsUseIdentity = true,
        permissionLauncher = { result ->
            val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), result)
            val request: () -> Unit = {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
                    result(true)
                else launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            request
        },
        dynamicSchedule = { DynamicSchedulePreference() },
        calendar = { SystemCalendarPreference() },
        subscribed = { kind -> enabledReminders.getValue(kind.reminder) },
        subscribe = { kind, enabled -> commitReminder(kind.reminder, enabled) },
        backgroundChecks = { launcher ->
            MobileBackgroundCheckPreferences(
                checked = { kind -> enabledReminders.getValue(kind) },
                onCheckedChange = ::commitReminder,
                permissionLauncher = launcher,
                separateLmsChannels = true,
            ) {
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
        },
    )
}

@Composable
private fun DataPrivacySection(context: Context, scope: CoroutineScope) {
    var telemetryEnabled by remember { mutableStateOf(com.xjtu.toolbox.telemetry.TelemetryRecorder.isEnabled) }
    var crashReportEnabled by remember { mutableStateOf(com.xjtu.toolbox.error.CrashReporter.isEnabled(context)) }

    var pendingExportArchive by remember { mutableStateOf<Map<String, String>?>(null) }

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
                val dir = runCatching { AppArchiveUx.writeExportToUri(context, uri, archive) }.getOrNull()
                withContext(Dispatchers.Main) {
                    val message = if (dir == null) {
                        "导出失败"
                    } else {
                        "已导出 zip，同时落了一份目录副本（${dir.path}）"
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


    MobileDataPrivacySection(
        readExamPlace = { com.xjtu.toolbox.widget.ScheduleWidgetUpdater.showExamPlace(context) },
        writeExamPlace = { com.xjtu.toolbox.widget.ScheduleWidgetUpdater.setShowExamPlace(context, it) },
        cacheAndDiagnostics = {
            MobileCachePreference(
                visit = { clear -> withContext(Dispatchers.IO) { visitAppCache(context.cacheDir.absolutePath, clear) } },
                refresh = {
                    com.xjtu.toolbox.widget.ScheduleWidgetUpdater.requestUpdate(context)
                    com.xjtu.toolbox.notification.DynamicScheduleScheduler.requestRefresh(context)
                },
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
        },
        archive = {
            ArrowPreference(
                title = "导出数据存档",
                summary = "导出为 ZIP 压缩包（不含登录密码）",
                startAction = { SettingsIcon(Icons.Default.Upload, SettingsColors.Teal) },
                onClick = {
                    scope.launch {
                        val archive = withContext(Dispatchers.IO) { runCatching { AppArchiveUx.exportArchive(context) }.getOrNull() }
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
            ArchiveImportPreference(
                onClick = { importLauncher.launch(arrayOf("*/*")) },
            )
        },
    )

    val importFile = pendingImportFile
    if (importFile != null) {
        LaunchedEffect(importFile) {
            val outcome = withContext(Dispatchers.IO) {
                runCatching { AppArchiveUx.planImport(context, importFile, ArchiveImportMode.MERGE) }.getOrNull()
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
                        runCatching { AppArchiveUx.planImport(context, importFile, ArchiveImportMode.MIRROR) }.getOrNull()
                    } as? AppArchivePlanOutcome.Planned
                }
            },
            onImport = { mode ->
                val planned = if (mode == ArchiveImportMode.MIRROR) mirrorImportPlan else mergeImportPlan
                if (planned != null) {
                    importBusy = true
                    scope.launch {
                        val outcome = withContext(Dispatchers.IO) { runCatching { AppArchiveUx.finishImport(planned) }.getOrNull() }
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
        var checkingUpdate by remember { mutableStateOf(false) }
        ArrowPreference(
            title = "立即检查更新",
            summary = if (checkingUpdate) "正在检查…" else null,
            startAction = { SettingsIcon(Icons.Default.Refresh, SettingsColors.Teal) },
            onClick = {
                if (checkingUpdate) return@ArrowPreference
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

/** 设置页分组卡片的外壳（与共享屏的私有 `SettingsCard` 一致）。 */
@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    com.xjtu.toolbox.ui.components.CouiSettingsCard(content = content)
}
