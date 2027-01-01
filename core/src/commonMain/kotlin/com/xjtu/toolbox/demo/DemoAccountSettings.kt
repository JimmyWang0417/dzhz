package com.xjtu.toolbox.demo

import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SwitchPreference
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalUriHandler
import com.xjtu.toolbox.account.AccountsController
import com.xjtu.toolbox.account.DemoAccountsController
import com.xjtu.toolbox.community.ConfirmDialog
import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.platform.BackHandler
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.settings.*
import com.xjtu.toolbox.ui.components.*

interface DemoAccountSettings {
    val enabled: Boolean
    val added: Boolean
    val demo: Boolean
    fun unlock(): Boolean
    fun disable(): Boolean
    fun add(): Boolean
    fun select(): Boolean
    fun leave(): Boolean
    fun remove(): Boolean
}

class LocalDemoAccountSettings(private val store: KeyValueStore = keyValueStore("demo_account")) : DemoAccountSettings {
    private var selection by mutableStateOf(store.getString("selection"))
    override var enabled by mutableStateOf(store.getString("developer_options") == "true")
        private set
    override val added get() = selection != null
    override val demo get() = selection == "active"
    override fun unlock() = setEnabled(true)
    override fun disable() = setEnabled(false)
    override fun add() = added || setSelection("saved")
    override fun select() = added && setSelection("active")
    override fun leave() = !demo || setSelection("saved")
    override fun remove() = added && setSelection(null)

    private fun setEnabled(value: Boolean) = runCatching {
        store.putStringDurably("developer_options", value.toString())
        enabled = value
    }.isSuccess

    private fun setSelection(value: String?) = runCatching {
        store.putStringDurably("selection", value)
        selection = value
    }.isSuccess
}

fun DemoAccountSettings.accounts(real: AccountsController?) =
    DemoAccountsController(real, { added }, { demo }, ::select, ::leave, ::remove)

fun SettingsHost.withDeveloperOptions(
    options: DemoAccountSettings,
    forced: Boolean? = null,
    /** 端上自己的整页；不给就用公共的 [DeveloperOptions]。 */
    page: (@Composable (onBack: () -> Unit) -> Unit)? = null,
): SettingsHost =
    object : SettingsHost by this {
        override val developerOptionsEnabled get() = forced ?: options.enabled
        override val developerPage: (@Composable (() -> Unit) -> Unit)? = if (forced != false) {
            page ?: { back -> DeveloperOptions(options, forced == true, back) }
        } else null
        override val onDevOptionsUnlocked: (() -> Unit)? = if (forced == null) {
            { if (options.unlock()) showBriefMessage(CoreStrings.current.devOptionsUnlocked) else showFailure(CommonStrings.current.saveFailed) }
        } else null
    }

@Composable
fun rememberGuestSettingsHost(
    version: String,
    onAppearanceChanged: () -> Unit = {},
    dataPrivacySection: (@Composable () -> Unit)? = null,
): SettingsHost {
    val uri = LocalUriHandler.current
    val notify by rememberUpdatedState(onAppearanceChanged)
    return remember(version, uri, dataPrivacySection) {
        object : SettingsHost {
            override val versionText = version
            override val honoredRows = setOf(SettingsRow.DARK_MODE, SettingsRow.DYNAMIC_COLOR, SettingsRow.NAV_STYLE)
            override val changelog = emptyList<ChangelogEntry>()
            override val scheduleSourceOptions = emptyList<ScheduleSourceOption>()
            override val noticeSection = null
            override val dataPrivacySection = dataPrivacySection
            override val updateSection = null
            override val onNetworkModeChanged = null
            override val onOpenUrl: (String) -> Unit = { uri.openUri(it) }
            override fun onAppearanceChanged() = notify()
        }
    }
}

@Composable
fun DeveloperOptions(
    options: DemoAccountSettings,
    forced: Boolean,
    onBack: () -> Unit,
    /** 端上自己的开发者工具（如安卓的通知剧本），排在演示账号之后。 */
    extra: (@Composable () -> Unit)? = null,
) {
    val strings = CoreStrings.current
    val common = CommonStrings.current
    var master by remember { mutableStateOf(forced || options.enabled) }
    var confirming by remember { mutableStateOf(false) }
    fun close() {
        if (master || options.disable()) onBack() else showFailure(CommonStrings.current.saveFailed)
    }
    BackHandler { if (confirming) confirming = false else close() }
    SettingsSubPage(title = strings.devOptionsTitle, onBack = ::close) {
        if (!forced) SettingsCard {
            SwitchPreference(title = strings.devOptionsTitle, checked = master, onCheckedChange = { master = it })
        }
        if (master) SettingsCard {
            ArrowPreference(
                title = strings.devAddDemoAccount,
                summary = strings.devDemoAddedRemoveHint.takeIf { options.added },
                enabled = !options.added,
                onClick = { confirming = true },
            )
        }
        if (master) extra?.invoke()
        if (confirming) ConfirmDialog(
            title = strings.devAddDemoConfirmTitle,
            summary = strings.devAddDemoConfirmSummary,
            confirm = strings.devAddAction,
            onDismiss = { confirming = false },
            onConfirm = {
                if (options.add()) {
                    confirming = false
                    showBriefMessage(CoreStrings.current.devDemoAddedToast)
                } else showFailure(common.saveFailed)
            },
        )
    }
}

fun SettingsHost.withDemoCapabilities(): SettingsHost = object : SettingsHost by this {
    override val account = com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
    override val fullName = com.xjtu.toolbox.demo.DemoScheduleSource.NAME
    override val accountType = com.xjtu.toolbox.auth.AccountType.UNDERGRADUATE
    override val honoredRows = this@withDemoCapabilities.honoredRows + SettingsRow.SCHEDULE_ATTENDANCE - setOf(
        SettingsRow.NETWORK_MODE, SettingsRow.SCHEDULE_SOURCE,
    )
    override val scheduleSourceOptions = emptyList<ScheduleSourceOption>()
    override val noticeSection = null
    override val dataPrivacySection = null
    override val onNetworkModeChanged = null
}
