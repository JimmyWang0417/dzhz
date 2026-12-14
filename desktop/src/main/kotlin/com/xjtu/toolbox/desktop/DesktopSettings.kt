package com.xjtu.toolbox.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Upload
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.archive.ArchiveImportMode
import com.xjtu.toolbox.archive.ArchiveImportPrompt
import com.xjtu.toolbox.archive.ArchiveImportDialog
import com.xjtu.toolbox.archive.StoreArchive
import com.xjtu.toolbox.desktop.archive.ArchiveCheck
import com.xjtu.toolbox.desktop.archive.DesktopArchivePlanOutcome
import com.xjtu.toolbox.desktop.archive.DesktopArchiveHost
import com.xjtu.toolbox.desktop.archive.DesktopImportOutcome
import com.xjtu.toolbox.desktop.archive.PendingArchivePlan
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
import com.xjtu.toolbox.settings.ScheduleSourceOption
import com.xjtu.toolbox.settings.SettingsColors
import com.xjtu.toolbox.settings.SettingsIcon
import com.xjtu.toolbox.settings.SettingsHost
import com.xjtu.toolbox.settings.SettingsRow
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.ui.components.SwitchPreference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.system.exitProcess
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.RadioButton
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 桌面端的设置偏好存储（进程一份）。 */
internal val desktopSettings: SettingsStore by lazy {
    SettingsStore(secureKeyValueStore(SettingsStore.APP_SETTINGS_FILE))
}

/** 桌面端的设置页宿主（见 [SettingsHost] 与 [SettingsRow]）。 */
internal class DesktopSettingsHost(
    private val notifyAppearanceChanged: () -> Unit,
    /** 连接模式改完：按新模式重新判校内外（强制直连 / 强制 WebVPN 覆盖自动探测）。 */
    private val notifyNetworkModeChanged: () -> Unit = {},
    override val agentPage: (@Composable (() -> Unit) -> Unit)? = null,
) : SettingsHost {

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
        SettingsRow.QUICK_ACTIONS,
        SettingsRow.BOTTOM_TABS,
        SettingsRow.NETWORK_MODE,
        SettingsRow.SCHEDULE_SOURCE,
        SettingsRow.HOME_TIPS,
    )

    /** 触感与内置浏览器深色这两类桌面没有载体，设置页里没有对应的行。 */
    override val gapNote: String = "触感反馈和内置浏览器的设置请在手机上调整。"

    /** 数据源是 `:app` 的 AppChangelog.kt，随包带上后按同一格式解析（见 `ChangelogSource`）。 */
    override val changelog: List<ChangelogEntry> = bundledChangelog()

    override val scheduleSourceOptions: List<ScheduleSourceOption> =
        ScheduleSource.entries.map { ScheduleSourceOption(it.key, it.label) }

    override val bottomBarRules: BottomBarRules = DESKTOP_BAR_RULES

    override val serviceIcon: (AppRoute) -> ImageVector = HomeIcons::of

    override val noticeSection: (@Composable () -> Unit)? = { DesktopNoticeSection() }

    override val dataPrivacySection: (@Composable () -> Unit)? = { DesktopDataPrivacySection() }

    override val updateSection: (@Composable () -> Unit)? = { DesktopUpdateSection() }

    override val onNetworkModeChanged: (() -> Unit)? = notifyNetworkModeChanged

    override fun onAppearanceChanged() = notifyAppearanceChanged()

    /** 打开外链：桌面用 `Main.kt` 里那个 `openInBrowser`（`java.awt.Desktop.browse`）。 */
    override val onOpenUrl: (String) -> Unit = { openInBrowser(it) }
}

/** 「账号」组：账号管理 + 退出当前账号（退出前确认，因为会删掉这个账号存的密码与会话）。 */
@Composable
private fun DesktopAccountSection(onOpenAccounts: () -> Unit, onLogout: () -> Unit) {
    var confirming by remember { mutableStateOf(false) }
    SmallTitle("账号")
    SettingsCard {
        ArrowPreference(title = "账号管理", summary = "切换、添加或删除校园账号", onClick = onOpenAccounts)
        ArrowPreference(
            title = "退出当前账号",
            summary = "删除这个账号在本机保存的密码和登录状态",
            onClick = { confirming = true },
        )
    }
    if (confirming) {
        OverlayDialog(
            show = true,
            title = "退出当前账号？",
            summary = "本机保存的密码和登录状态会被删除；还有其他账号时会自动切换过去。",
            onDismissRequest = { confirming = false },
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(text = "取消", onClick = { confirming = false }, modifier = Modifier.weight(1f))
                TextButton(
                    text = "退出",
                    onClick = {
                        confirming = false
                        onLogout()
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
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

    SmallTitle("通知与提醒")
    SettingsCard {
        SwitchPreference(
            title = "教务通知",
            summary = "新公告推送：${notice.sourceSummary()}",
            checked = noticeEnabled,
            onCheckedChange = {
                notice.enabled = it
                noticeEnabled = it
            },
        )
        SwitchPreference(
            title = ReminderKind.SCHEDULE.title,
            summary = "调课、停课、换教室，考试前 ${ReminderRules.EXAM_AHEAD_DAYS} 天",
            checked = schedule,
            onCheckedChange = {
                reminders.setEnabled(ReminderKind.SCHEDULE, it)
                schedule = it
            },
        )
        SwitchPreference(
            title = ReminderKind.LMS.title,
            summary = "作业截止前 ${ReminderRules.LMS_AHEAD_HOURS} 小时",
            checked = lms,
            onCheckedChange = {
                reminders.setEnabled(ReminderKind.LMS, it)
                lms = it
            },
        )
        SwitchPreference(
            title = ReminderKind.LMS_MESSAGE.title,
            summary = "作业退回、成绩、讨论回复、公告等",
            checked = lmsMessage,
            onCheckedChange = {
                reminders.setEnabled(ReminderKind.LMS_MESSAGE, it)
                lmsMessage = it
            },
        )
        SwitchPreference(
            title = ReminderKind.GRADE.title,
            summary = "出新成绩时提醒一次",
            checked = grade,
            onCheckedChange = {
                reminders.setEnabled(ReminderKind.GRADE, it)
                grade = it
            },
        )
        SwitchPreference(
            title = ReminderKind.CAMPUS_CARD.title,
            summary = "预计可用不足 3 天（或低于 30 元）时提醒充值",
            checked = campusCard,
            onCheckedChange = {
                reminders.setEnabled(ReminderKind.CAMPUS_CARD, it)
                campusCard = it
            },
        )
        SwitchPreference(
            title = ReminderKind.COMMUNITY_REPLY.title,
            summary = "帖子里有人回复（只进消息收纳）",
            checked = reply,
            onCheckedChange = {
                reminders.setEnabled(ReminderKind.COMMUNITY_REPLY, it)
                reply = it
            },
        )
        SwitchPreference(
            title = ReminderKind.COMMUNITY_MENTION.title,
            summary = "帖子里有人 @ 你（只进消息收纳）",
            checked = mention,
            onCheckedChange = {
                reminders.setEnabled(ReminderKind.COMMUNITY_MENTION, it)
                mention = it
            },
        )
    }
    Text(
        "提醒只在岱宗盒子运行时检查（关掉应用就不会提醒）；图书馆签到/返座提醒仍只在手机上。",
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/** 「更新」组：装好的 Windows 版下载校验后直接升级，其余打开发布页。 */
@Composable
private fun DesktopUpdateSection() {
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
                downloadError = FriendlyError.of(e, "下载更新")
            } finally {
                busy = false
                progress = null
            }
        }
    }

    SmallTitle("更新")
    SettingsCard {
        val release = (result as? DesktopUpdate.CheckResult.Available)?.release
        ArrowPreference(
            title = if (release != null) "更新到 v${release.version}" else "检查更新",
            summary = when (val r = result) {
                null -> if (busy) "正在检查…" else "当前 v${DesktopBuildConfig.VERSION_NAME}"
                is DesktopUpdate.CheckResult.Available -> progress?.let { "正在下载 ${(it * 100).toInt()}%" }
                    ?: downloadError
                    ?: if (DesktopUpdate.canInstall(r.release)) "下载后自动安装并重新打开" else "在浏览器打开发布页下载安装包"
                DesktopUpdate.CheckResult.UpToDate -> "已是最新版本（v${DesktopBuildConfig.VERSION_NAME}）"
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

/** 「数据与隐私」组（接上）：两行归档动作 + 一行结果文本。 */
@Composable
private fun DesktopDataPrivacySection() {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    // 导入两步：先算差异（端内零改动），弹窗说结果；确认后才落地。替换本机要另算一份镜像差异。
    var pendingMerge by remember { mutableStateOf<PendingArchivePlan?>(null) }
    var pendingMirror by remember { mutableStateOf<PendingArchivePlan?>(null) }
    var importNote by remember { mutableStateOf<String?>(null) }
    var importDialog by remember { mutableStateOf(false) }

    suspend fun planFor(mode: ArchiveImportMode): PendingArchivePlan? =
        withContext(Dispatchers.IO) { runCatching { DesktopArchiveHost.planPendingArchive(mode) }.getOrNull() }

    val startImport: () -> Unit = {
        if (!busy) {
            busy = true
            scope.launch {
                val planned = planFor(ArchiveImportMode.MERGE)
                busy = false
                when {
                    planned == null -> status = "数据根下没有待导入的存档"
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

    SmallTitle("数据与隐私")
    SettingsCard {
        ArrowPreference(
            title = "导出数据存档",
            summary = "不含密码",
            startAction = { SettingsIcon(Icons.Default.Upload, SettingsColors.Teal) },
            onClick = {
                if (busy) return@ArrowPreference
                busy = true
                status = "导出中…"
                scope.launch {
                    status = withContext(Dispatchers.IO) {
                        runCatching { DesktopArchiveHost.exportToDataRoot() }.fold(
                            onSuccess = {
                                "已导出到 ${it.zip.absolutePath}"
                            },
                            onFailure = { "导出失败：${it.message ?: it::class.simpleName}" },
                        )
                    }
                    busy = false
                }
            },
        )
        ArrowPreference(
            title = "导入数据存档",
            summary = "与现有数据合并",
            startAction = { SettingsIcon(Icons.Default.Download, SettingsColors.Blue) },
            onClick = startImport,
        )
        status?.let {
            Text(
                it,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }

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
                    status = withContext(Dispatchers.IO) {
                        runCatching { DesktopArchiveHost.confirmImport(planned) }.fold(
                            onSuccess = { importOutcomeText(shown.path, it) },
                            onFailure = { "导入没做成，本机数据没有改动：${it.message ?: it::class.simpleName}" },
                        )
                    }
                    busy = false
                    closeImport()
                }
            },
            onCancel = closeImport,
        )
    }
}

/** 导入那一行的结果文本：没有档案、导入了、已经导过、档案不可用。 */
internal fun importStatusText(): String {
    val pending = DesktopArchiveHost.maybeImportPendingArchive()
        ?: return "没有待导入的存档"
    return importOutcomeText(pending.path, pending.outcome)
}

/** 一次导入的文案（前缀与 [importStatusText] 一致）。 */
internal fun importOutcomeText(path: File, outcome: DesktopImportOutcome): String {
    val prefix = "存档 ${path.name}"
    return when (outcome) {
        is DesktopImportOutcome.Imported -> "$prefix：" + ArchiveImportPrompt.resultMessage(outcome.result)
        is DesktopImportOutcome.AlreadyImported -> "$prefix 已经导入过，未作改动"
        is DesktopImportOutcome.Failed -> "$prefix 无法导入，数据未改动：${outcome.reason}"
    }
}

/** 只算了差异、还没落地时的文案（弹窗标题旁那一行 / 算不出来时的理由）。 */
internal fun planOutcomeText(path: File, plan: DesktopArchivePlanOutcome): String {
    val prefix = "存档 ${path.name}"
    return when (plan) {
        is DesktopArchivePlanOutcome.Planned -> "$prefix：${plan.plan.summary}"
        is DesktopArchivePlanOutcome.AlreadyImported -> "$prefix 已经导入过，未作改动"
        is DesktopArchivePlanOutcome.Failed -> "$prefix 无法导入，数据未改动：${plan.reason}"
    }
}

/** 设置页分组卡片的外壳（与共享屏的私有 `SettingsCard` 一致）。 */
@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        cornerRadius = 16.dp,
        colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceVariant),
    ) {
        Column(content = content)
    }
}
