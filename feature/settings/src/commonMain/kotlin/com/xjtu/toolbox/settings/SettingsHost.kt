package com.xjtu.toolbox.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import com.xjtu.toolbox.home.BottomBarRules
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.settings.l10n.SettingsStrings

/** 设置页显示和长按复制共用同一个版本标识。预览标记由构建变体提供。 */
fun mobileVersionText(name: String, code: Int, preview: Boolean): String =
    "v$name ($code)" + if (preview) SettingsStrings.current.versionPreviewSuffix else ""

/** 设置页里那些只有某些端才真会照着办的行。 */
enum class SettingsRow {
    /** 深色模式（`:app` 的 `AppearanceSettings` / 桌面外壳都按它切主题）。 */
    DARK_MODE,

    /** 跟随系统取色（Monet）。 */
    DYNAMIC_COLOR,

    /** 首页「显示常用功能」。 */
    QUICK_ACTIONS,

    /** 预览包（beta/dev）底部的频道横幅开关（`:app` 的预览包才有横幅）。 */
    CHANNEL_BANNER,

    /** 界面风格（玻璃 / 经典）：`:app` 底栏与各处玻璃点。 */
    NAV_STYLE,

    /** 宽屏的竖向导航停在左边还是右边。 */
    WIDE_NAVIGATION,

    /** 首页头卡的背景与流动效果（首页和设置页共用 `:shared:designsystem` 的弹窗）。 */
    HOME_HERO,

    /** 「主页设置」二级页：背景壁纸、卡片材质、网格开关、恢复默认分组和布局。 */
    HOME_SETTINGS,

    /** 主页设置里的「首页小贴士」开关（首页真会画小贴士的端才列）。 */
    HOME_TIPS,

    /** 默认启动 Tab。 */
    DEFAULT_TAB,

    /** 底栏放哪几格（`:app` 的底栏）。 */
    BOTTOM_TABS,

    /** 触感反馈。 */
    HAPTICS,

    /** 连接模式（自动检测 / 强制直连 / 强制 WebVPN）。 */
    NETWORK_MODE,

    /** 当前学期课表来源。 */
    SCHEDULE_SOURCE,

    /** 课表显示考勤角标。 */
    SCHEDULE_ATTENDANCE,

    /** 内置浏览器的网页是否跟随深色模式（有内置浏览器的端才列）。 */
    BROWSER_DARK,
}

/** 一条更新日志。 */
data class ChangelogEntry(val version: String, val items: List<String>)

/** 「当前学期课表来源」的一个候选（`:app` 从 `ScheduleSource.entries` 映射过来）。 */
data class ScheduleSourceOption(val key: String, val label: String)

/** 设置页的宿主槽位 —— 「这一端有什么」，而不是「这一端是不是 Android」。 */
interface SettingsHost {

    val accountType: AccountType get() = com.xjtu.toolbox.account.AccountContext.activeAccountType

    /** 版本号那一行的文本（`:app` = `BuildConfig.VERSION_NAME (VERSION_CODE)`；桌面 = 桌面包的版本）。 */
    val versionText: String

    /** 这一端**真会照着办**的那些行（见 [SettingsRow]）。 */
    val honoredRows: Set<SettingsRow>

    /**
     * 屏底那一句「这一端缺了哪些设置」的汇总说明（`null` = 不画，也是默认值 ⇒ 不填的端行为不变）。
     *
     * 缺的行不逐条写：设置页里缺十行就等于十句“没有”，读起来像故障报告。这里只挤成一句，
     * 说清缺的是哪几类设置 / 为什么缺 / 要调去哪儿。文案要能对上 [honoredRows] 里没列的那些行。
     */
    val gapNote: String? get() = null

    /** 更新日志（空 = 本端没有更新日志，那一行不画）。 */
    val changelog: List<ChangelogEntry>

    /** 「当前学期课表来源」的候选（空 = 本端没有课表，那一行不画）。 */
    val scheduleSourceOptions: List<ScheduleSourceOption>

    /** 「通知与提醒」整组。`null` = 本端没有系统通知与后台排程。 */
    val noticeSection: (@Composable () -> Unit)?

    /** 独立的一级「数据与隐私」设置组（不再挂在「关于」内）。`null` = 省略该组。 */
    val dataPrivacySection: (@Composable () -> Unit)?

    /** 「更新」整组。`null` = 本端没有应用更新机制。 */
    val updateSection: (@Composable () -> Unit)?

    /** 换连接模式之后要通知的事（`:app` = `loginState.onNetworkChanged()`：按新模式重新挑 backend）。 */
    val onNetworkModeChanged: (() -> Unit)?

    /** 外观设置（深色模式 / 取色 / 界面风格）写完之后的回调。 */
    /** Re-read controls after an external preferences import. */
    val appearanceRevision: Int get() = 0
    fun onAppearanceChanged() {}

    /** 打开一个外链（关于与致谢那几行的项目主页 / 许可证）。 */
    val onOpenUrl: (String) -> Unit

    /** 投喂订单里附的来源，写「版本_系统」；null = 不显示投喂入口（演示账号）。 */
    val sponsorSource: String? get() = null

    /** 底栏的约束（哪些功能能放、小岱占不占一格）；默认不限。 */
    val bottomBarRules: BottomBarRules get() = BottomBarRules()

    /** 功能图标（底栏候选列表用，与首页宫格同一套）；null = 不画图标。 */
    val serviceIcon: ((AppRoute) -> ImageVector)? get() = null
    val launcherShortcutPreference: (@Composable () -> Unit)? get() = null

    /** 金标联盟共享元素协议版本。非手机页面不展示，手机未接入该协议时显示不可用原因。 */
    val sharedViewKitProtocol: Int? get() = null

    /** 「小岱」整页设置；没接小岱的端（桌面 / Web）为 null，整条不出现。 */
    val agentPage: (@Composable (onBack: () -> Unit) -> Unit)? get() = null

    /** 「插件」整页管理；只有能加载 dex 的端（Android）接，桌面 / Web 为 null，整条不出现。 */
    val pluginsPage: (@Composable (onBack: () -> Unit) -> Unit)? get() = null

    /**
     * 「开发者选项」整页（#843）；未提供宿主时，分类不出现、版本号五击不计数。
     * 分类本身只在 [developerOptionsEnabled] 时出现在设置列表里。
     */
    val developerPage: (@Composable (onBack: () -> Unit) -> Unit)? get() = null

    /** 开发者选项主开关的当前落盘值（可观察：解锁后分类立即出现）。 */
    val developerOptionsEnabled: Boolean get() = false

    /** 五击版本号解锁的回调；null = 本端没有开发者选项，版本号不计数。 */
    val onDevOptionsUnlocked: (() -> Unit)? get() = null

    /** 「关于 → 岱宗盒子的故事」的正文（外壳与顶栏由设置页给）；没有项目数据的端为 null，整条不出现。 */
    val projectStoryPage: (@Composable () -> Unit)? get() = null
}

/** Phone settings follow the shared defaults. Only platform-dependent rows need capabilities. */
interface MobileSettingsHost : SettingsHost {
    override val sharedViewKitProtocol: Int get() = 0
    override val scheduleSourceOptions: List<ScheduleSourceOption>
        get() = com.xjtu.toolbox.schedule.ScheduleSource.entries.map { ScheduleSourceOption(it.key, it.label) }
    override val changelog: List<ChangelogEntry> get() = ChangelogSource.entries
    val hasChannelBanner: Boolean
    val hasSystemPalette: Boolean

    override val honoredRows: Set<SettingsRow>
        get() = SettingsRow.entries.filterTo(mutableSetOf()) { row ->
            when (row) {
                SettingsRow.CHANNEL_BANNER -> hasChannelBanner
                SettingsRow.DYNAMIC_COLOR -> hasSystemPalette
                SettingsRow.NETWORK_MODE -> onNetworkModeChanged != null
                SettingsRow.SCHEDULE_SOURCE -> scheduleSourceOptions.isNotEmpty()
                else -> true
            }
        }
}
