package com.xjtu.toolbox.ios

import com.xjtu.toolbox.agent.AgentSettingsStandalone
import com.xjtu.toolbox.agent.PidaiAppearancePanel
import com.xjtu.toolbox.shell.ShellPidaiReminderSection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.vector.ImageVector
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.campus.IosAccounts
import com.xjtu.toolbox.demo.withDemoCapabilities
import com.xjtu.toolbox.demo.withDeveloperOptions
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.home.BottomBarRules
import com.xjtu.toolbox.home.HomeIcons
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.readBundledText
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.schedule.ScheduleSource
import com.xjtu.toolbox.settings.ChangelogEntry
import com.xjtu.toolbox.settings.ChangelogSource
import com.xjtu.toolbox.settings.ScheduleSourceOption
import com.xjtu.toolbox.settings.SettingsColors
import com.xjtu.toolbox.settings.SettingsHost
import com.xjtu.toolbox.settings.SettingsIcon
import com.xjtu.toolbox.settings.SettingsRow
import com.xjtu.toolbox.settings.SettingsScreen
import com.xjtu.toolbox.settings.mobileVersionText
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SmallTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.xjtu.toolbox.ios.l10n.IosStrings

internal const val IOS_RELEASES_URL = "https://github.com/xjtu-dzhz/dzhz/releases/latest"

/** 设置页。界面是公共的，这里只说清这一端有什么。 */
@Composable
internal fun IosSettingsPage(context: IosPageContext) {
    val workspace = context.workspace
    val changelog = produceState(emptyList<ChangelogEntry>()) { value = loadChangelog() }
    val host = remember(workspace) {
        IosSettingsHost(workspace, changelog)
            .withDeveloperOptions(workspace.options)
            .let { if (workspace.demo != null) it.withDemoCapabilities() else it }
    }
    SettingsScreen(store = iosSettings, host = host, onBack = context.back)
}

/** 随安装包带的更新日志；读不到就不显示那一行。 */
private suspend fun loadChangelog(): List<ChangelogEntry> = withContext(Dispatchers.IO) {
    try {
        ChangelogSource.parse(readBundledText("changelog.json"))
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        emptyList()
    }
}

private class IosSettingsHost(
    private val workspace: IosWorkspace,
    private val changelogState: State<List<ChangelogEntry>>,
) : SettingsHost {
    override val accountType: AccountType get() = workspace.accountType
    override val account: String get() = workspace.accountId
    override val fullName: String get() = workspace.fullName
    override val versionText: String = mobileVersionText(IOS_VERSION, IOS_BUILD, preview = false)

    /** iOS 真会照着办的行。预览版角标没有：安装包不分频道。 */
    override val honoredRows: Set<SettingsRow> = SettingsRow.entries.toSet() - SettingsRow.CHANNEL_BANNER

    override val changelog: List<ChangelogEntry> get() = changelogState.value
    override val scheduleSourceOptions: List<ScheduleSourceOption> =
        ScheduleSource.entries.map { ScheduleSourceOption(it.key, it.label) }
    override val bottomBarRules: BottomBarRules = IOS_BAR_RULES
    override val serviceIcon: (AppRoute) -> ImageVector = HomeIcons::of

    override val noticeSection: (@Composable () -> Unit)? = { IosNoticeSection(workspace) }
    override val dataPrivacySection: (@Composable () -> Unit)? = {
        IosDataPrivacySection(workspace, workspace.refreshAppearance)
    }
    override val agentModelPage: @Composable (String, () -> Unit) -> Unit = { title, back ->
        AgentSettingsStandalone(workspace.agent, title, back)
    }
    private val agentAppearance: @Composable () -> Unit = { PidaiAppearancePanel() }
    private val agentReminders: @Composable () -> Unit = { ShellPidaiReminderSection() }
    override val agentAppearanceSection = agentAppearance.takeIf { workspace.demo == null }
    override val agentReminderSection = agentReminders.takeIf { workspace.demo == null }

    /** iOS 不允许应用自己更新自己。 */
    override val updateSection: (@Composable () -> Unit)? = {
        SmallTitle(IosStrings.current.settingsSectionUpdate)
        SettingsCard {
            ArrowPreference(
                title = IosStrings.current.settingsOpenReleases,
                summary = IosStrings.current.settingsCurrentVersion(IOS_VERSION),
                startAction = { SettingsIcon(Icons.Default.OpenInNew, SettingsColors.Blue) },
                onClick = { openInSafari(IOS_RELEASES_URL) },
            )
        }
    }

    override val onNetworkModeChanged: (() -> Unit)? = { applyNetworkMode(workspace.accounts) }
    override fun onAppearanceChanged() = workspace.refreshAppearance()
    override val onOpenUrl: (String) -> Unit = { openInSafari(it) }
    override val sponsorSource: String = "${IOS_VERSION}_ios"
}

/** 换连接方式会把整个 [IosWorkspace] 换掉，放在它自己的作用域里会把自己取消在半路。 */
private val networkModeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

internal fun applyNetworkMode(accounts: IosAccounts) {
    networkModeScope.launch {
        try {
            accounts.applyNetworkMode()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            showFailure(FriendlyError.of(e, IosStrings.current.settingsSwitchConnection))
        }
    }
}
