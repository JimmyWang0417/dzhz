package com.xjtu.toolbox.web

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.agent.PidaiAppearancePanel
import com.xjtu.toolbox.shell.ShellPidaiReminderSection
import com.xjtu.toolbox.archive.ArchiveImportMode
import com.xjtu.toolbox.archive.remote.WebDavBackupPreference
import io.ktor.client.HttpClient
import com.xjtu.toolbox.settings.ChangelogEntry
import com.xjtu.toolbox.settings.DataPrivacySections
import com.xjtu.toolbox.settings.ScheduleSourceOption
import com.xjtu.toolbox.settings.SettingsColors
import com.xjtu.toolbox.settings.SettingsIcon
import com.xjtu.toolbox.settings.SettingsHost
import com.xjtu.toolbox.settings.SettingsRow
import io.github.dzhz.ui.lists.ArrowPreference
import com.xjtu.toolbox.web.l10n.WebStrings

/** Web 设置页宿主。 */
internal class WebSettingsHost(
    private val notifyAppearanceChanged: () -> Unit,
    private val archive: WebArchiveActions,
    /** serve 形态下日程有考勤角标（取数在 serve），那一行才有意义。 */
    private val serveMode: Boolean = false,
    private val apiClient: HttpClient? = null,
    private val demo: Boolean = false,
) : SettingsHost {

    override val versionText: String get() = WebStrings.current.archiveAppVersion

    /** Web 端支持的设置项。 */
    override val supportsAgentToggle: Boolean get() = serveMode
    private val agentAppearance: @Composable () -> Unit = { PidaiAppearancePanel(persona = false) }
    private val agentReminders: @Composable () -> Unit = { ShellPidaiReminderSection() }
    override val agentAppearanceSection = agentAppearance.takeIf { serveMode && !demo }
    override val agentReminderSection = agentReminders.takeIf { serveMode && !demo }

    override val honoredRows: Set<SettingsRow> = buildSet {
        add(SettingsRow.DARK_MODE)
        add(SettingsRow.DYNAMIC_COLOR)
        add(SettingsRow.HOME_HERO)
        add(SettingsRow.HOME_SETTINGS)
        add(SettingsRow.DEFAULT_TAB)
        add(SettingsRow.NAV_STYLE)
        add(SettingsRow.WIDE_NAVIGATION)
        if (serveMode) add(SettingsRow.SCHEDULE_ATTENDANCE)
    }

    /** 本端没有更新日志（`:app` 的 `AppChangelog` 在更新域里）⇒ 那一行不画。 */
    override val changelog: List<ChangelogEntry> = emptyList()

    /** 见类 KDoc：本端只有教务一个课表来源 ⇒ 空表 ⇒ 那一行不画。 */
    override val scheduleSourceOptions: List<ScheduleSourceOption> = emptyList()

    /** 「通知与提醒」整组：浏览器里没有系统通知排程这一档 ⇒ 整组不画。 */
    override val noticeSection: (@Composable () -> Unit)? = null

    /** 「数据与隐私」整组：两行归档动作（导出 / 导入数据存档）与 WebDAV 云端备份。 */
    override val dataPrivacySection: (@Composable () -> Unit)? = {
        WebDataPrivacySection(
            archive = archive,
            serveMode = serveMode,
            apiClient = apiClient,
            allowCredentials = true,
        )
    }

    /** 「更新」整组：本端的更新就是服务端换一份 dist（刷新一次页面） ⇒ 整组不画。 */
    override val updateSection: (@Composable () -> Unit)? = null

    /** Web 端暂不支持的设置说明。 */
    override val gapNote: String
        get() = WebStrings.current.settingsGapNote
    override val onNetworkModeChanged: (() -> Unit)? = null

    override fun onAppearanceChanged() = notifyAppearanceChanged()

    /** 打开外链：浏览器就是 `window.open(..., 'noopener')`（与 `Data.kt` 里那一份同一个实现）。 */
    override val onOpenUrl: (String) -> Unit = { openInNewTab(it) }
    override val sponsorSource: String = "web"
}

/** 「数据与隐私」组（接上）：两行归档动作 + WebDAV 云端备份 + 一行结果文本；未登录态默认禁止写入凭据族 store。 */
@Composable
internal fun WebDataPrivacySection(
    archive: WebArchiveActions,
    serveMode: Boolean = false,
    apiClient: HttpClient? = null,
    allowCredentials: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    val strings = WebStrings.current
    val remoteHost = remember(serveMode, apiClient, scope, allowCredentials) {
        if (serveMode && apiClient != null) {
            createServeRemoteBackupHost(apiClient, scope = scope, allowCredentials = allowCredentials)
        } else {
            WebArchiveHost.createWebRemoteBackupHost(allowCredentials = allowCredentials)
        }
    }
    var refreshError by remember(remoteHost) { mutableStateOf<String?>(null) }
    var failedRevision by remember(remoteHost) { mutableStateOf<Int?>(null) }
    LaunchedEffect(remoteHost) {
        if (remoteHost is ServeRemoteBackupHost) {
            refreshError = null
            failedRevision = null
            remoteHost.refreshConfig().onFailure { err ->
                refreshError = WebStrings.current.settingsSyncConfigLoadFailed(err.message?.takeIf { it.isNotBlank() } ?: WebStrings.current.settingsSyncCheckConnection)
                failedRevision = remoteHost.configRevision
            }
        }
    }
    val visibleRefreshError = if (remoteHost is ServeRemoteBackupHost && failedRevision == remoteHost.configRevision) {
        refreshError
    } else {
        null
    }
    DataPrivacySections(
        localData = {
            ArrowPreference(
                title = strings.settingsExportTitle,
                summary = strings.settingsExportSummary,
                startAction = { SettingsIcon(Icons.Default.Upload, SettingsColors.Teal) },
                onClick = { archive.export() },
            )
            ArrowPreference(
                title = strings.settingsImportTitle,
                summary = strings.settingsImportSummary,
                startAction = { SettingsIcon(Icons.Default.Download, SettingsColors.Blue) },
                onClick = {
                    archive.mode = ArchiveImportMode.MERGE
                    archive.choose(allowCredentials = allowCredentials)
                },
            )
            archive.status?.let {
                Text(
                    it,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        },
        cloudBackup = {
            WebDavBackupPreference(remoteHost, scope)
            visibleRefreshError?.let {
                Text(
                    it,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.danger,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        },
    )

    // 有待确认的导入 ⇒ 弹窗选档（默认档恒为 MERGE）；确认调 confirm()、取消调 cancel()。
    if (archive.pending) WebArchiveImportDialog(archive)
}
