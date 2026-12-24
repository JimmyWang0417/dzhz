package com.xjtu.toolbox.ios

import com.xjtu.toolbox.home.BottomBarRules
import com.xjtu.toolbox.home.HomeIcons
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.settings.ChangelogEntry
import com.xjtu.toolbox.settings.ScheduleSourceOption
import com.xjtu.toolbox.settings.SettingsHost
import com.xjtu.toolbox.settings.SettingsRow
import com.xjtu.toolbox.settings.SettingsStore

/** iOS 的设置偏好存储（进程一份）。 */
internal val iosSettings: SettingsStore by lazy {
    SettingsStore(keyValueStore(SettingsStore.APP_SETTINGS_FILE))
}

/** 版本号：骨架阶段先写死，之后从 NSBundle.mainBundle.infoDictionary 读 Info.plist 的 CFBundleShortVersionString。 */
internal const val IOS_VERSION_TEXT = "iOS 骨架版"

/**
 * iOS 设置页宿主：只声明这一端真会照着办的行。
 * 连接方式（直连 / WebVPN）与课表来源等直连学校做好再放出来；通知、数据存档、更新还没接。
 */
internal class IosSettingsHost(
    private val notifyAppearanceChanged: () -> Unit,
) : SettingsHost {

    override val versionText: String = IOS_VERSION_TEXT

    override val honoredRows: Set<SettingsRow> = setOf(
        SettingsRow.DARK_MODE,
        SettingsRow.DYNAMIC_COLOR,
        SettingsRow.NAV_STYLE,
        SettingsRow.QUICK_ACTIONS,
        SettingsRow.HOME_HERO,
        SettingsRow.HOME_SETTINGS,
        SettingsRow.HOME_TIPS,
        SettingsRow.DEFAULT_TAB,
        SettingsRow.BOTTOM_TABS,
    )

    override val gapNote: String =
        "iOS 版还不能登录学校账号，目前只有演示数据，其余设置之后补齐。"

    override val changelog: List<ChangelogEntry> = emptyList()

    override val scheduleSourceOptions: List<ScheduleSourceOption> = emptyList()

    override val bottomBarRules: BottomBarRules = IOS_BAR_RULES

    override val serviceIcon: (AppRoute) -> androidx.compose.ui.graphics.vector.ImageVector = HomeIcons::of

    override val noticeSection: (@androidx.compose.runtime.Composable () -> Unit)? = null
    override val dataPrivacySection: (@androidx.compose.runtime.Composable () -> Unit)? = null
    override val updateSection: (@androidx.compose.runtime.Composable () -> Unit)? = null

    override val onNetworkModeChanged: (() -> Unit)? = null

    override fun onAppearanceChanged() = notifyAppearanceChanged()

    override val onOpenUrl: (String) -> Unit = { openInSafari(it) }
}
