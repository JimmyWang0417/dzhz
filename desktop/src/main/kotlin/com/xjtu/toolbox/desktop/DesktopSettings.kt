package com.xjtu.toolbox.desktop

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Upload
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.archive.ArchiveImportMode
import com.xjtu.toolbox.archive.ArchiveImportPrompt
import com.xjtu.toolbox.archive.ArchiveImportDialog
import com.xjtu.toolbox.archive.ArchiveIo
import com.xjtu.toolbox.desktop.archive.DesktopArchivePlanOutcome
import com.xjtu.toolbox.desktop.archive.DesktopArchiveHost
import com.xjtu.toolbox.desktop.archive.DesktopImportOutcome
import com.xjtu.toolbox.desktop.archive.PendingArchivePlan
import com.xjtu.toolbox.desktop.l10n.DesktopStrings
import java.io.File
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.home.BottomBarRules
import com.xjtu.toolbox.home.HomeIcons
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.notification.NoticeWatchState
import com.xjtu.toolbox.notification.ReminderKind
import com.xjtu.toolbox.notification.ReminderRules
import com.xjtu.toolbox.notification.ReminderState
import com.xjtu.toolbox.platform.secureKeyValueStore
import com.xjtu.toolbox.schedule.ScheduleSource
import com.xjtu.toolbox.settings.ChangelogEntry
import com.xjtu.toolbox.settings.bundledChangelog
import com.xjtu.toolbox.settings.DataPrivacySections
import com.xjtu.toolbox.settings.ScheduleSourceOption
import com.xjtu.toolbox.settings.LmsReminderFilterPreference
import com.xjtu.toolbox.settings.SettingsColors
import com.xjtu.toolbox.settings.SettingsIcon
import com.xjtu.toolbox.settings.SettingsHost
import com.xjtu.toolbox.settings.SettingsRow
import com.xjtu.toolbox.settings.SettingsStore
import io.github.dzhz.ui.lists.SwitchPreference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.system.exitProcess
import io.github.dzhz.ui.lists.SmallTitle
import io.github.dzhz.ui.lists.ArrowPreference

/** 桌面端的设置偏好存储（进程一份）。 */
internal val desktopSettings: SettingsStore by lazy {
    SettingsStore(secureKeyValueStore(SettingsStore.APP_SETTINGS_FILE))
}

/** 桌面端的设置页宿主（见 [SettingsHost] 与 [SettingsRow]）。 */
internal class DesktopSettingsHost(
    private val notifyAppearanceChanged: () -> Unit,
    /** 连接模式改完：按新模式重新判校内外（强制直连 / 强制 WebVPN 覆盖自动探测）。 */
    private val notifyNetworkModeChanged: () -> Unit = {},
    override val agentModelPage: (@Composable (String, () -> Unit) -> Unit)? = null,
    override val agentAppearanceSection: (@Composable () -> Unit)? = null,
    override val agentReminderSection: (@Composable () -> Unit)? = null,
    private val readFullName: () -> String = { "" },
) : SettingsHost {
    override val fullName: String get() = readFullName()

    /** 版本号显示。 */
    override val versionText: String = "v${DesktopBuildConfig.VERSION_NAME} (desktop)"

    /** 桌面端支持的设置项；主页设置与 app 共用 `HomeSettingsSheet`，落盘在 JVM 可用的 `HomeLayoutStore`。 */
    override val honoredRows: Set<SettingsRow> = setOf(
        SettingsRow.DARK_MODE,
        SettingsRow.DYNAMIC_COLOR,
        SettingsRow.HOME_HERO,
        SettingsRow.HOME_SETTINGS,
        SettingsRow.DEFAULT_TAB,
        SettingsRow.SCHEDULE_ATTENDANCE,
        SettingsRow.NAV_STYLE,
        SettingsRow.WIDE_NAVIGATION,
        SettingsRow.QUICK_ACTIONS,
        SettingsRow.BOTTOM_TABS,
        SettingsRow.NETWORK_MODE,
        SettingsRow.SCHEDULE_SOURCE,
        SettingsRow.HOME_TIPS,
        SettingsRow.CALL_NAME,
        SettingsRow.USUAL_CAMPUS,
    )

    /** 触感与内置浏览器深色这两类桌面没有载体，设置页里没有对应的行。 */
    override val gapNote: String get() = DesktopStrings.current.settingsGapNote

    /** 数据源是 `:app` 的 AppChangelog.kt，随包带上后按同一格式解析（见 `ChangelogSource`）。 */
    override val changelog: List<ChangelogEntry> = bundledChangelog()

    override val scheduleSourceOptions: List<ScheduleSourceOption> =
        ScheduleSource.entries.map { ScheduleSourceOption(it.key, it.label) }

    override val bottomBarRules: BottomBarRules = DESKTOP_BAR_RULES

    override val serviceIcon: (AppRoute) -> ImageVector = HomeIcons::of

    override val noticeSection: (@Composable () -> Unit)? = { DesktopNoticeSection() }

    override val dataPrivacySection: (@Composable () -> Unit)? = {
        DesktopDataPrivacySection(allowCredentials = true, onRestored = notifyAppearanceChanged)
    }

    override val updateSection: (@Composable () -> Unit)? = { DesktopUpdateSection() }

    override val onNetworkModeChanged: (() -> Unit)? = notifyNetworkModeChanged

    override fun onAppearanceChanged() = notifyAppearanceChanged()

    /** 打开外链：桌面用 `Main.kt` 里那个 `openInBrowser`（`java.awt.Desktop.browse`）。 */
    override val onOpenUrl: (String) -> Unit = { openInBrowser(it) }
    override val sponsorSource: String =
        "${DesktopBuildConfig.VERSION_NAME}_${System.getProperty("os.name").orEmpty().substringBefore(' ').lowercase()}"
}

/**
 * 「通知与提醒」组（桌面）：与 Android 同一个存储（`reminder_watch` / `notice_watch`），
 * 开关的默认值也一样（学校的几项默认关、新成绩默认开）。
 *
 * 这一端没有系统级的后台服务：应用关掉就不再检查，文案里说清楚，别让用户以为和手机一样。
 * 「图书馆签到/返座」仍只在手机上 —— 桌面没有那条排程，就不放一个按了也不会有反应的开关。
 */
@Composable
private fun DesktopNoticeSection() {
    val strings = DesktopStrings.current
    val notice = remember { NoticeWatchState() }
    val reminders = remember { ReminderState() }

    var noticeEnabled by remember { mutableStateOf(notice.enabled) }
    var schedule by remember { mutableStateOf(reminders.isEnabled(ReminderKind.SCHEDULE)) }
    var lms by remember { mutableStateOf(reminders.isEnabled(ReminderKind.LMS)) }
    var lmsMessage by remember { mutableStateOf(reminders.isEnabled(ReminderKind.LMS_MESSAGE)) }
    var grade by remember { mutableStateOf(reminders.isEnabled(ReminderKind.GRADE)) }
    var campusCard by remember { mutableStateOf(reminders.isEnabled(ReminderKind.CAMPUS_CARD)) }
    var reply by remember { mutableStateOf(reminders.isEnabled(ReminderKind.COMMUNITY_REPLY)) }
    var mention by remember { mutableStateOf(reminders.isEnabled(ReminderKind.COMMUNITY_MENTION)) }

    SmallTitle(strings.settingsNotificationsTitle)
    SettingsCard {
        SwitchPreference(
            title = strings.settingsNoticeTitle,
            summary = strings.settingsNoticeSummary(notice.sourceSummary()),
            checked = noticeEnabled,
            onCheckedChange = {
                notice.enabled = it
                noticeEnabled = it
            },
        )
        SwitchPreference(
            title = ReminderKind.SCHEDULE.title,
            summary = strings.settingsScheduleReminderSummary(ReminderRules.EXAM_AHEAD_DAYS),
            checked = schedule,
            onCheckedChange = {
                reminders.setEnabled(ReminderKind.SCHEDULE, it)
                schedule = it
            },
        )
        SwitchPreference(
            title = ReminderKind.LMS.title,
            summary = strings.settingsLmsReminderSummary(ReminderRules.LMS_AHEAD_HOURS),
            checked = lms,
            onCheckedChange = {
                reminders.setEnabled(ReminderKind.LMS, it)
                lms = it
            },
        )
        LmsReminderFilterPreference(read = { reminders.filterCompletedLms }, parentHasIcon = false) {
            reminders.filterCompletedLms = it
        }
        SwitchPreference(
            title = ReminderKind.LMS_MESSAGE.title,
            summary = strings.settingsLmsMessageSummary,
            checked = lmsMessage,
            onCheckedChange = {
                reminders.setEnabled(ReminderKind.LMS_MESSAGE, it)
                lmsMessage = it
            },
        )
        SwitchPreference(
            title = ReminderKind.GRADE.title,
            summary = strings.settingsGradeReminderSummary,
            checked = grade,
            onCheckedChange = {
                reminders.setEnabled(ReminderKind.GRADE, it)
                grade = it
            },
        )
        SwitchPreference(
            title = ReminderKind.CAMPUS_CARD.title,
            summary = strings.settingsCardReminderSummary,
            checked = campusCard,
            onCheckedChange = {
                reminders.setEnabled(ReminderKind.CAMPUS_CARD, it)
                campusCard = it
            },
        )
        SwitchPreference(
            title = ReminderKind.COMMUNITY_REPLY.title,
            summary = strings.settingsReplyReminderSummary,
            checked = reply,
            onCheckedChange = {
                reminders.setEnabled(ReminderKind.COMMUNITY_REPLY, it)
                reply = it
            },
        )
        SwitchPreference(
            title = ReminderKind.COMMUNITY_MENTION.title,
            summary = strings.settingsMentionReminderSummary,
            checked = mention,
            onCheckedChange = {
                reminders.setEnabled(ReminderKind.COMMUNITY_MENTION, it)
                mention = it
            },
        )
    }
    Text(
        strings.settingsReminderDesktopNote + macNotificationHint(strings),
        style = DzhzTheme.type.note,
        color = DzhzTheme.colors.muted,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/**
 * macOS 的通知由系统的「脚本编辑器」代发（见 `MacNotifier`）：它的通知被关掉时，系统照样收下、只是不显示，
 * 应用这边分辨不出来，所以在设置页把前提说清楚。
 */
private fun macNotificationHint(strings: com.xjtu.toolbox.desktop.l10n.DesktopStringsTable): String =
    if (System.getProperty("os.name").orEmpty().startsWith("Mac", ignoreCase = true)) {
        strings.settingsReminderMacHint
    } else {
        ""
    }

/** 「更新」组：macOS 安装包走 Sparkle，Windows 装好的版本下载校验后直接升级，其余打开发布页。 */
@Composable
private fun DesktopUpdateSection() {
    val strings = DesktopStrings.current
    if (SparkleBridge.isActive) {
        var autoCheck by remember { mutableStateOf(true) }
        // 读取完成前先禁用开关，且读取期间用户若已切换则不覆盖其选择
        var autoCheckLoaded by remember { mutableStateOf(false) }
        var autoCheckTouched by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            val current = withContext(Dispatchers.IO) { SparkleBridge.automaticallyChecksForUpdates() }
            if (!autoCheckTouched) autoCheck = current
            autoCheckLoaded = true
        }
        SmallTitle(strings.settingsUpdateTitle)
        SettingsCard {
            ArrowPreference(
                title = strings.settingsCheckUpdates,
                summary = strings.settingsCurrentVersion(DesktopBuildConfig.VERSION_NAME),
                onClick = { SparkleBridge.checkForUpdates() },
            )
            SwitchPreference(
                title = strings.settingsSparkleAutoCheck,
                summary = strings.settingsSparkleAutoCheckSummary,
                checked = autoCheck,
                enabled = autoCheckLoaded,
                onCheckedChange = {
                    autoCheckTouched = true
                    autoCheck = it
                    SparkleBridge.setAutomaticallyChecksForUpdates(it)
                },
            )
        }
        return
    }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<DesktopUpdate.CheckResult?>(null) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var downloadError by remember { mutableStateOf<String?>(null) }

    fun install(release: DesktopUpdate.DesktopRelease) {
        busy = true
        downloadError = null
        progress = 0f
        scope.launch {
            try {
                val installer = withContext(Dispatchers.IO) { DesktopUpdate.download(release) { progress = it } }
                DesktopUpdate.startInstaller(installer)
                exitProcess(0)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                downloadError = FriendlyError.of(e, strings.actionDownloadUpdate)
            } finally {
                busy = false
                progress = null
            }
        }
    }

    SmallTitle(strings.settingsUpdateTitle)
    SettingsCard {
        val release = (result as? DesktopUpdate.CheckResult.Available)?.release
        ArrowPreference(
            title = if (release != null) strings.settingsUpdateToVersion(release.version) else strings.settingsCheckUpdates,
            summary = when (val r = result) {
                null -> if (busy) strings.settingsCheckingUpdates else strings.settingsCurrentVersion(DesktopBuildConfig.VERSION_NAME)
                is DesktopUpdate.CheckResult.Available -> progress?.let { strings.settingsDownloadingPercent((it * 100).toInt()) }
                    ?: downloadError
                    ?: if (DesktopUpdate.canInstall(r.release)) strings.settingsUpdateAutoInstall else strings.settingsUpdateOpenReleasePage
                DesktopUpdate.CheckResult.UpToDate -> strings.settingsUpdateUpToDate(DesktopBuildConfig.VERSION_NAME)
                is DesktopUpdate.CheckResult.Failed -> r.reason
            },
            onClick = {
                when {
                    busy -> Unit
                    release != null && DesktopUpdate.canInstall(release) -> install(release)
                    release != null -> openInBrowser(release.releaseUrl)
                    else -> {
                        busy = true
                        result = null
                        scope.launch {
                            result = withContext(Dispatchers.IO) { DesktopUpdate.check() }
                            busy = false
                        }
                    }
                }
            },
        )
    }
}

/** 「数据与隐私」组（接上）：两行归档动作 + 一行结果文本；未登录态默认禁止写入凭据族 store。 */
@Composable
internal fun DesktopDataPrivacySection(
    allowCredentials: Boolean = false,
    onRestored: () -> Unit = {},
) {
    val strings = DesktopStrings.current
    val scope = rememberCoroutineScope()
    val remoteHost = remember(allowCredentials) {
        DesktopArchiveHost.createDesktopRemoteBackupHost(allowCredentials = allowCredentials)
    }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    // 导入两步：先算差异（端内零改动），弹窗说结果；确认后才落地。替换本机要另算一份镜像差异。
    var pendingMerge by remember { mutableStateOf<PendingArchivePlan?>(null) }
    var pendingMirror by remember { mutableStateOf<PendingArchivePlan?>(null) }
    var importNote by remember { mutableStateOf<String?>(null) }
    var importDialog by remember { mutableStateOf(false) }

    suspend fun planFor(mode: ArchiveImportMode): PendingArchivePlan? =
        withContext(Dispatchers.IO) {
            runCatching { DesktopArchiveHost.planPendingArchive(mode, allowCredentials = allowCredentials) }.getOrNull()
        }

    val startImport: () -> Unit = {
        if (!busy) {
            busy = true
            scope.launch {
                val planned = planFor(ArchiveImportMode.MERGE)
                busy = false
                when {
                    planned == null -> status = strings.archiveNonePendingInRoot
                    else -> {
                        pendingMerge = planned
                        pendingMirror = null
                        importNote = if (planned.plan is DesktopArchivePlanOutcome.Planned) null
                        else planOutcomeText(planned.path, planned.plan)
                        importDialog = true
                    }
                }
            }
        }
    }
    val closeImport: () -> Unit = {
        importDialog = false
        pendingMerge = null
        pendingMirror = null
        importNote = null
    }

    DataPrivacySections(
        localData = {
            ArrowPreference(
                title = strings.settingsExportArchiveTitle,
                summary = strings.settingsExportArchiveSummary,
                startAction = { SettingsIcon(Icons.Default.Upload, SettingsColors.Teal) },
                onClick = {
                    if (busy) return@ArrowPreference
                    busy = true
                    status = strings.settingsExporting
                    scope.launch {
                        status = withContext(Dispatchers.IO) {
                            runCatching { DesktopArchiveHost.exportToDataRoot() }.fold(
                                onSuccess = {
                                    val tooBig = ArchiveIo.tooBigToImport(it.entries, it.contentBytes)
                                    strings.exportedToPath(it.zip.absolutePath) + if (tooBig) ArchiveIo.TOO_BIG_NOTE else ""
                                },
                                onFailure = { strings.settingsExportFailed(it.message ?: it::class.simpleName.orEmpty()) },
                            )
                        }
                        busy = false
                    }
                },
            )
            ArrowPreference(
                title = strings.settingsImportArchiveTitle,
                summary = strings.settingsImportArchiveSummary,
                startAction = { SettingsIcon(Icons.Default.Download, SettingsColors.Blue) },
                onClick = startImport,
            )
            status?.let {
                Text(
                    it,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        },
        cloudBackup = {
            com.xjtu.toolbox.archive.remote.WebDavBackupPreference(remoteHost, scope, onRestored = onRestored)
        },
    )

    if (importDialog) {
        val merge = (pendingMerge?.plan as? DesktopArchivePlanOutcome.Planned)
        val mirror = (pendingMirror?.plan as? DesktopArchivePlanOutcome.Planned)
        ArchiveImportDialog(
            mergeDiff = merge?.plan?.diff,
            mirrorDiff = mirror?.plan?.diff,
            note = importNote,
            busy = busy,
            onNeedMirror = {
                if (pendingMirror == null) scope.launch { pendingMirror = planFor(ArchiveImportMode.MIRROR) }
            },
            onImport = { mode ->
                val shown = (if (mode == ArchiveImportMode.MIRROR) pendingMirror else pendingMerge) ?: return@ArchiveImportDialog
                val planned = shown.plan as? DesktopArchivePlanOutcome.Planned ?: return@ArchiveImportDialog
                busy = true
                scope.launch {
                    val outcome = withContext(Dispatchers.IO) {
                        runCatching { DesktopArchiveHost.confirmImport(planned) }
                    }
                    status = outcome.fold(
                        onSuccess = { importOutcomeText(shown.path, it) },
                        onFailure = { strings.archiveImportFailedNoChange(it.message ?: it::class.simpleName.orEmpty()) },
                    )
                    busy = false
                    closeImport()
                    if (outcome.getOrNull() is DesktopImportOutcome.Imported) {
                        onRestored()
                    }
                }
            },
            onCancel = closeImport,
        )
    }
}

/** 导入那一行的结果文本：没有档案、导入了、已经导过、档案不可用。 */
internal fun importStatusText(): String {
    val pending = DesktopArchiveHost.maybeImportPendingArchive()
        ?: return DesktopStrings.current.archiveNonePending
    return importOutcomeText(pending.path, pending.outcome)
}

/** 一次导入的文案（前缀与 [importStatusText] 一致）。 */
internal fun importOutcomeText(path: File, outcome: DesktopImportOutcome): String {
    val strings = DesktopStrings.current
    val prefix = strings.archivePrefix(path.name)
    return when (outcome) {
        is DesktopImportOutcome.Imported -> strings.archiveImportedLine(prefix, ArchiveImportPrompt.resultMessage(outcome.result))
        is DesktopImportOutcome.AlreadyImported -> strings.archiveAlreadyImportedLine(prefix)
        is DesktopImportOutcome.Failed -> strings.archiveFailedLine(prefix, outcome.reason)
    }
}

/** 只算了差异、还没落地时的文案（弹窗标题旁那一行 / 算不出来时的理由）。 */
internal fun planOutcomeText(path: File, plan: DesktopArchivePlanOutcome): String {
    val strings = DesktopStrings.current
    val prefix = strings.archivePrefix(path.name)
    return when (plan) {
        is DesktopArchivePlanOutcome.Planned -> strings.archiveImportedLine(prefix, plan.plan.summary)
        is DesktopArchivePlanOutcome.AlreadyImported -> strings.archiveAlreadyImportedLine(prefix)
        is DesktopArchivePlanOutcome.Failed -> strings.archiveFailedLine(prefix, plan.reason)
    }
}

/** 设置页分组卡片的外壳（与共享屏的私有 `SettingsCard` 一致）。 */
@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    SolidCard(modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(content = content)
    }
}

internal fun desktopAgentReminderSettings(): List<com.xjtu.toolbox.agent.AgentSetting.Edit> {
    val state = ReminderState()
    return com.xjtu.toolbox.agent.agentReminderSettings(
        listOf(
            ReminderKind.SCHEDULE, ReminderKind.LMS, ReminderKind.LMS_MESSAGE, ReminderKind.GRADE,
            ReminderKind.CAMPUS_CARD, ReminderKind.COMMUNITY_REPLY, ReminderKind.COMMUNITY_MENTION,
        ),
        state::isEnabled,
    ) { kind, enabled -> state.setEnabled(kind, enabled) }
}
