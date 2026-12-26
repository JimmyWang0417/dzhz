package com.xjtu.toolbox.settings

import com.xjtu.toolbox.ui.components.BuildNotice
import com.xjtu.toolbox.ui.components.LocalBuildNotices
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.VisibilityOff
import com.xjtu.toolbox.ui.effect.PrivacyKind
import com.xjtu.toolbox.ui.effect.PrivacyVeilPrefs
import androidx.compose.material.icons.filled.Style
import com.xjtu.toolbox.ui.skin.AppSkins
import com.xjtu.toolbox.ui.components.coveredPage
import com.xjtu.toolbox.ui.components.pageBackgroundColor
import com.xjtu.toolbox.settings.SettingsColors.Blue as cBlue
import com.xjtu.toolbox.settings.SettingsColors.Green as cGreen
import com.xjtu.toolbox.settings.SettingsColors.Indigo as cIndigo
import com.xjtu.toolbox.settings.SettingsColors.Lime as cLime
import com.xjtu.toolbox.settings.SettingsColors.Orange as cOrange
import com.xjtu.toolbox.settings.SettingsColors.Pink as cPink
import com.xjtu.toolbox.settings.SettingsColors.Purple as cPurple
import com.xjtu.toolbox.settings.SettingsColors.Teal as cTeal
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.ManageAccounts
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tab
import androidx.compose.material.icons.filled.Wallpaper
import com.xjtu.toolbox.ui.glass.CouiToolbarActionButton
import com.xjtu.toolbox.ui.glass.tabContentBottomPadding
import com.xjtu.toolbox.home.BottomBarTabs
import com.xjtu.toolbox.ui.components.HeroAppearance
import com.xjtu.toolbox.ui.components.ArrowPreference
import com.xjtu.toolbox.ui.components.CouiSettingsCard
import com.xjtu.toolbox.ui.components.SwitchPreference
import com.xjtu.toolbox.ui.components.HeroAppearanceRevision
import com.xjtu.toolbox.ui.components.HomeHeroAppearanceDialog
import com.xjtu.toolbox.ui.components.JiaoxiaoxiAvatar
import androidx.compose.foundation.isSystemInDarkTheme
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import com.xjtu.toolbox.ui.theme.ThemeReveal
import com.xjtu.toolbox.platform.BackHandler
import com.xjtu.toolbox.platform.copyOnLongPress
import com.xjtu.toolbox.platform.rememberCopyText
import com.xjtu.toolbox.platform.showBriefMessage
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.nav.AppPageMotion
import com.xjtu.toolbox.ui.HapticsSettingItem
import com.xjtu.toolbox.ui.glass.*
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import com.xjtu.toolbox.ui.components.SmallTitle
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import com.xjtu.toolbox.ui.components.AppDropdownPreference
import com.xjtu.toolbox.ui.glass.rememberCouiTopAppBarScrollBehavior
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.xjtu.toolbox.l10n.AppLanguage
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.ui.l10n.CommonStrings
import com.xjtu.toolbox.ui.components.overScrollVertical

/**
 * 设置屏。窄屏首页只列组名，点进去是该组的二级页；宽屏左栏组名、右栏组内容。
 * 二级页（组、致谢）叠在首页上滑入，返回时首页滚动位置不丢。
 */
@Composable
fun SettingsScreen(
    store: SettingsStore,
    host: SettingsHost,
    openDeveloperPage: Boolean = false,
    onDeveloperPageOpened: () -> Unit = {},
    onOpenAccounts: (() -> Unit)? = null,
    onBack: () -> Unit,
) {
    val honoredRows = host.honoredRows
    val showDarkMode = SettingsRow.DARK_MODE in honoredRows
    val showDynamicColor = SettingsRow.DYNAMIC_COLOR in honoredRows
    val showQuickActions = SettingsRow.QUICK_ACTIONS in honoredRows
    val showChannelBanner = SettingsRow.CHANNEL_BANNER in honoredRows
    val showNavStyle = SettingsRow.NAV_STYLE in honoredRows
    val showHomeHero = SettingsRow.HOME_HERO in honoredRows
    val showDefaultTab = SettingsRow.DEFAULT_TAB in honoredRows
    val showBottomTabs = SettingsRow.BOTTOM_TABS in honoredRows
    val showHaptics = SettingsRow.HAPTICS in honoredRows
    val showNetworkMode = SettingsRow.NETWORK_MODE in honoredRows && host.onNetworkModeChanged != null
    val scheduleOptions = if (SettingsRow.SCHEDULE_SOURCE in honoredRows) host.scheduleSourceOptions else emptyList()
    val showScheduleSource = scheduleOptions.isNotEmpty()
    val showScheduleAttendance = SettingsRow.SCHEDULE_ATTENDANCE in honoredRows
    val launcherShortcuts = host.launcherShortcutPreference
    val sharedViewKitProtocol = host.sharedViewKitProtocol

    val appearanceRevision = host.appearanceRevision
    var navBarStyle by remember(appearanceRevision) { mutableStateOf(store.navBarStyle) }
    var reducedEffects by remember(appearanceRevision) { mutableStateOf(store.reducedEffects) }
    var darkMode by remember(appearanceRevision) { mutableStateOf(store.darkMode) }
    var browserFollowDark by remember(appearanceRevision) { mutableStateOf(store.browserFollowDark) }
    var colorFromHomeWallpaper by remember { mutableStateOf(store.colorFromHomeWallpaper) }
    var dynamicColor by remember(appearanceRevision) { mutableStateOf(store.dynamicColor) }
    var customColorEnabled by remember { mutableStateOf(store.customColorEnabled) }
    // 浅色 / 深色各存一份自选色，弹窗里分别设置
    var customLightHex by remember { mutableStateOf(store.customColorHex(dark = false)) }
    var customDarkHex by remember { mutableStateOf(store.customColorHex(dark = true)) }
    var showThemeColor by remember { mutableStateOf(false) }
    var showHomeHeroDialog by remember { mutableStateOf(false) }
    val accountType = host.accountType
    val barRules = host.bottomBarRules
    var bottomTabs by remember(appearanceRevision, accountType, barRules) { mutableStateOf(BottomBarTabs.barIds(store.bottomBar, accountType, barRules)) }
    var defaultTab by remember(appearanceRevision, accountType, barRules) { mutableStateOf(BottomBarTabs.defaultTab(store.defaultTab, bottomTabs)) }
    var showBottomBarDialog by remember { mutableStateOf(false) }
    var networkMode by remember { mutableStateOf(store.networkMode) }
    var allSitesViaWebVpn by remember { mutableStateOf(store.allSitesViaWebVpn) }
    var showQuickActionsOn by remember(appearanceRevision) { mutableStateOf(store.showQuickActions) }
    var channelBannerOn by remember(appearanceRevision) { mutableStateOf(store.showChannelBanner) }
    var attendanceBadge by remember(appearanceRevision) { mutableStateOf(store.scheduleAttendanceBadge) }
    var openWeekView by remember(appearanceRevision) { mutableStateOf(store.scheduleOpenWeekView) }
    var scheduleSource by remember { mutableStateOf(store.scheduleSource) }
    // 特殊整页或「关于」子页：NO_PAGE / ABOUT_CHILD_PAGES / AGENT_PAGE / PLUGINS_PAGE / DEVELOPER_PAGE；
    // 普通分组用 openGroupKey 按稳定键记录，动态增删分类时不会错位。
    var page by rememberSaveable { mutableIntStateOf(NO_PAGE) }
    var openGroupKey by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(openDeveloperPage, host.developerOptionsEnabled) {
        if (openDeveloperPage && host.developerOptionsEnabled && host.developerPage != null) {
            openGroupKey = null
            page = DEVELOPER_PAGE
            onDeveloperPageOpened()
        }
    }
    if (showThemeColor) {
        ThemeColorDialog(
            initialLightHex = customLightHex,
            initialDarkHex = customDarkHex,
            onDismiss = { showThemeColor = false },
            onConfirm = { light, dark ->
                customLightHex = light
                customDarkHex = dark
                customColorEnabled = true
                dynamicColor = false
                // 旧键（单色）跟着浅色走：万一被没升到这版的端读到，也还是用户挑过的那个色
                store.customColorHex = light
                store.setCustomColorHex(dark = false, value = light)
                store.setCustomColorHex(dark = true, value = dark)
                store.customColorEnabled = true
                colorFromHomeWallpaper = false
                store.colorFromHomeWallpaper = false
                HomeLayoutRevision.bump()
                store.dynamicColor = false
                host.onAppearanceChanged()
                showThemeColor = false
            },
        )
    }
    if (showHomeHeroDialog) {
        HomeHeroAppearanceDialog(store = store, onDismiss = { showHomeHeroDialog = false })
    }
    if (showBottomBarDialog) {
        BottomBarDialog(
            candidates = BottomBarTabs.candidates(accountType, barRules),
            initial = BottomBarTabs.middleOf(store.bottomBar, accountType, barRules),
            icon = host.serviceIcon,
            agentTab = barRules.agentTab,
            onDismiss = { showBottomBarDialog = false },
            onConfirm = { middle ->
                store.bottomBar = BottomBarTabs.encode(middle)
                bottomTabs = BottomBarTabs.barIds(store.bottomBar, accountType, barRules)
                defaultTab = BottomBarTabs.defaultTab(store.defaultTab, bottomTabs)
                showBottomBarDialog = false
                host.onAppearanceChanged()
            },
        )
    }

    val versionText = host.versionText

    // ── 选项数据 ──
    val darkModeOptions = listOf("跟随系统", "始终浅色", "始终深色")
    val darkModeValues = listOf(
        SettingsStore.DARK_MODE_SYSTEM,
        SettingsStore.DARK_MODE_LIGHT,
        SettingsStore.DARK_MODE_DARK
    )
    val navStyleOptions = listOf("玻璃", "经典（更流畅省电）")
    val navStyleValues = listOf(
        SettingsStore.NAV_STYLE_FLOATING,
        SettingsStore.NAV_STYLE_CLASSIC
    )
    // 启动页只能选底栏上有的格子
    val tabValues = bottomTabs
    val tabOptions = tabValues.map(BottomBarTabs::labelOf)
    val networkOptions = listOf("自动检测", "强制直连", "强制 WebVPN")
    val networkValues = listOf(
        SettingsStore.NETWORK_AUTO,
        SettingsStore.NETWORK_DIRECT,
        SettingsStore.NETWORK_VPN
    )

    // 外观一页分三段：主题（全局配色与质感）→ 首页 → 底栏
    val appearanceGroup: @Composable () -> Unit = {
        val themeRows = showDarkMode || showDynamicColor || showNavStyle || showChannelBanner || sharedViewKitProtocol != null
        if (themeRows) SmallTitle("主题")
        if (themeRows) SettingsCard {
            AppDropdownPreference(
                title = "主题",
                items = listOf("默认") + AppSkins.all.map { it.name },
                selectedIndex = AppSkins.all.indexOfFirst { it.id == AppSkins.current?.id } + 1,
                startAction = { SettingsIcon(Icons.Default.Style, cPurple) },
                onSelectedIndexChange = change@{ idx ->
                    val before = AppSkins.current
                    val skin = AppSkins.all.getOrNull(idx - 1)
                    // 点的就是正在用的那一项：什么都不动
                    if (skin?.id == before?.id) return@change
                    // 整套换上：之前自选的主题色先收起来，想换主色再从下面挑；不用主题了就换回原来的
                    if (before == null) store.colorsBeforeSkin = when {
                        customColorEnabled -> "custom"
                        colorFromHomeWallpaper -> "wallpaper"
                        dynamicColor -> "system"
                        else -> ""
                    }
                    val colors = if (skin == null) store.colorsBeforeSkin else ""
                    ThemeReveal.change {
                        AppSkins.select(skin)
                        customColorEnabled = colors == "custom"
                        colorFromHomeWallpaper = colors == "wallpaper"
                        dynamicColor = colors == "system" || colors == "wallpaper"
                        store.customColorEnabled = customColorEnabled
                        store.colorFromHomeWallpaper = colorFromHomeWallpaper
                        store.dynamicColor = dynamicColor
                        HomeLayoutRevision.bump()
                        host.onAppearanceChanged()
                    }
                },
            )
            val commonStrings = CommonStrings.current
            val languageValues = listOf(
                AppLanguage.SYSTEM,
                AppLanguage.ZH_CN,
                AppLanguage.EN,
            )
            val languageOptions = listOf(
                commonStrings.languageSystem,
                commonStrings.languageZhCn,
                commonStrings.languageEn,
            )
            AppDropdownPreference(
                title = commonStrings.language,
                items = languageOptions,
                selectedIndex = languageValues.indexOf(AppLocale.preference).coerceAtLeast(0),
                startAction = { SettingsIcon(Icons.Default.Language, cBlue) },
                onSelectedIndexChange = { idx ->
                    if (!AppLocale.setPreference(languageValues[idx])) {
                        showBriefMessage(commonStrings.saveFailed)
                    }
                },
            )
            if (showDarkMode) {
                val darkNow = LocalIsDarkTheme.current
                val systemDark = isSystemInDarkTheme()
                AppDropdownPreference(
                    title = "深色模式",
                    items = darkModeOptions,
                    selectedIndex = darkModeValues.indexOf(darkMode).coerceAtLeast(0),
                    startAction = { SettingsIcon(Icons.Default.DarkMode, cPurple) },
                    onSelectedIndexChange = { idx ->
                        val v = darkModeValues[idx]
                        // 例如系统正是浅色时从「浅色」改「跟随系统」：看不出变化，不演
                        val toDark = when (v) {
                            SettingsStore.DARK_MODE_LIGHT -> false
                            SettingsStore.DARK_MODE_DARK -> true
                            else -> systemDark
                        }
                        ThemeReveal.change(animate = toDark != darkNow) {
                            darkMode = v
                            store.darkMode = v
                            host.onAppearanceChanged()
                        }
                    }
                )
                if (SettingsRow.BROWSER_DARK in honoredRows && darkMode != SettingsStore.DARK_MODE_LIGHT) {
                    SwitchPreference(
                        title = "网页跟随深色模式",
                        summary = "内置网页跟随深色模式（可在网页菜单中单站关闭）",
                        checked = browserFollowDark,
                        startAction = { SettingsIcon(Icons.Default.Language, cPurple) },
                        onCheckedChange = { v ->
                            browserFollowDark = v
                            store.browserFollowDark = v
                        },
                    )
                }
            }
            if (showDynamicColor) {
                // 用着主题时只能换它的主色：整套配色是主题的，不从系统或背景图取
                val skinned = AppSkins.current != null
                val sources = if (skinned) listOf(0, 2) else listOf(0, 1, 2, 3)
                AppDropdownPreference(
                    title = "主题取色",
                    items = sources.map { listOf(if (skinned) "主题自带" else "默认配色", "跟随系统", "自定义颜色", "从首页背景取色")[it] },
                    selectedIndex = sources.indexOf(if (customColorEnabled) 2 else if (colorFromHomeWallpaper) 3 else if (dynamicColor) 1 else 0).coerceAtLeast(0),
                    startAction = { SettingsIcon(Icons.Default.Palette, cPink) },
                    onSelectedIndexChange = { at ->
                        val idx = sources[at]
                        if (idx == 2 && customLightHex.isEmpty() && customDarkHex.isEmpty()) {
                            showThemeColor = true
                        } else {
                            customColorEnabled = idx == 2
                            colorFromHomeWallpaper = idx == 3
                            store.colorFromHomeWallpaper = colorFromHomeWallpaper
                            HomeLayoutRevision.bump()
                            dynamicColor = idx == 1 || idx == 3
                            store.customColorEnabled = customColorEnabled
                            store.dynamicColor = dynamicColor
                            host.onAppearanceChanged()
                        }
                    },
                )
                if (customColorEnabled) {
                    ArrowPreference(
                        title = "自定义主题色",
                        summary = "浅色 $customLightHex · 深色 $customDarkHex",
                        startAction = {
                            // 两个色点：左浅右深，一眼看出两档各设了什么。
                            // 尺寸照 SettingsIcon 那套（32dp 内容 + 12dp 间隔），标题才和上下行对齐。
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                listOf(customLightHex, customDarkHex).forEach { hex ->
                                    Box(
                                        Modifier.size(14.dp)
                                            .background(
                                                com.xjtu.toolbox.schedule.CourseColors.parseHex(hex) ?: cPink,
                                                CircleShape,
                                            )
                                            .border(
                                                1.dp,
                                                MiuixTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                                                CircleShape,
                                            )
                                    )
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                        },
                        onClick = { showThemeColor = true },
                    )
                }
            }
            if (showNavStyle) {
                // 管所有玻璃（底栏、侧栏、气泡、顶栏），宽屏也显示
                AppDropdownPreference(
                    title = "界面质感",
                    items = navStyleOptions,
                    selectedIndex = navStyleValues.indexOf(navBarStyle).coerceAtLeast(0),
                    startAction = { SettingsIcon(Icons.Default.Layers, cBlue) },
                    onSelectedIndexChange = { idx ->
                        val v = navStyleValues[idx]
                        navBarStyle = v
                        store.navBarStyle = v
                        host.onAppearanceChanged()
                    }
                )
                if (navBarStyle == SettingsStore.NAV_STYLE_FLOATING) {
                    SwitchPreference(
                        title = "简化光效",
                        summary = "保留玻璃与模糊，去掉光晕、投影和背景流动",
                        checked = reducedEffects,
                        startAction = { SettingsIcon(Icons.Default.AutoAwesome, cBlue) },
                        onCheckedChange = { v ->
                            reducedEffects = v
                            store.reducedEffects = v
                            host.onAppearanceChanged()
                        }
                    )
                }
            }
            sharedViewKitProtocol?.let { SeamlessPreference(store, it) }
            if (showChannelBanner) {
                    SwitchPreference(
                        title = "频道 Badge",
                        summary = "预览版在首页显示版本角标",
                        checked = channelBannerOn,
                    startAction = { SettingsIcon(Icons.Default.Flag, cPink) },
                    onCheckedChange = { v ->
                        channelBannerOn = v
                        store.showChannelBanner = v
                        host.onAppearanceChanged()
                    }
                )
            }
        }
        if (showHomeHero) HomeSettingsBody(onDismiss = {}, showTips = SettingsRow.HOME_TIPS in honoredRows)
        if (showHomeHero || showQuickActions) {
            SmallTitle("首页内容")
            SettingsCard {
                if (showHomeHero) {
                    val dark = LocalIsDarkTheme.current
                    val heroAppearance = remember(HeroAppearanceRevision.current, dark) {
                        HeroAppearance.read(store, dark)
                    }
                    ArrowPreference(
                        title = "首页头图",
                        summary = heroAppearance.summary,
                        startAction = { SettingsIcon(Icons.Default.Wallpaper, cPink) },
                        onClick = { showHomeHeroDialog = true },
                    )
                }
                if (showQuickActions) {
                    SwitchPreference(
                        title = "常用功能",
                        checked = showQuickActionsOn,
                        startAction = { SettingsIcon(Icons.Default.Star, cTeal) },
                        onCheckedChange = { v ->
                            showQuickActionsOn = v
                            store.showQuickActions = v
                            host.onAppearanceChanged()
                        }
                    )
                }
            }
        }
        if (showBottomTabs || showDefaultTab) {
            SmallTitle("底栏")
            SettingsCard {
                if (showBottomTabs) {
                    ArrowPreference(
                        title = "底栏页面",
                        summary = tabOptions.joinToString(" "),
                        startAction = { SettingsIcon(Icons.Default.Tab, cIndigo) },
                        onClick = { showBottomBarDialog = true },
                    )
                }
                if (showDefaultTab) {
                    AppDropdownPreference(
                        title = "打开应用时进入",
                        items = tabOptions,
                        selectedIndex = tabValues.indexOf(defaultTab).coerceAtLeast(0),
                        startAction = { SettingsIcon(Icons.Default.Home, cTeal) },
                        onSelectedIndexChange = { idx ->
                            val v = tabValues[idx]
                            defaultTab = v
                            store.defaultTab = v
                        }
                    )
                }
            }
        }
    }

    // 通用一页：全局开关在前，只对某一个功能生效的按功能分小节
    val generalGroup: @Composable () -> Unit = {
        SmallTitle("通用")
        SettingsCard {
            // 触感和下面两个隐藏的开关自带偏好存储，不经 SettingsStore
            if (showHaptics) androidx.compose.runtime.key(appearanceRevision) { HapticsSettingItem() }
            SwitchPreference(
                title = "隐藏手机号和证件号",
                summary = "点按后显示",
                checked = PrivacyVeilPrefs.hides(PrivacyKind.IDENTITY),
                startAction = { SettingsIcon(Icons.Default.VisibilityOff, cGreen) },
                onCheckedChange = { PrivacyVeilPrefs.setHides(PrivacyKind.IDENTITY, it) }
            )
            SwitchPreference(
                title = "隐藏余额和成绩",
                summary = "校园卡页和成绩页，点按后显示",
                checked = PrivacyVeilPrefs.hides(PrivacyKind.AMOUNTS),
                startAction = { SettingsIcon(Icons.Default.AccountBalanceWallet, cOrange) },
                onCheckedChange = { PrivacyVeilPrefs.setHides(PrivacyKind.AMOUNTS, it) }
            )
            if (showNetworkMode) {
                AppDropdownPreference(
                    title = "连接模式",
                    items = networkOptions,
                    selectedIndex = networkValues.indexOf(networkMode).coerceAtLeast(0),
                    startAction = { SettingsIcon(Icons.Default.Wifi, cIndigo) },
                    onSelectedIndexChange = { idx ->
                        val v = networkValues[idx]
                        networkMode = v
                        store.networkMode = v
                        host.onNetworkModeChanged?.invoke()
                    }
                )
                SwitchPreference(
                    title = "校外全部经 WebVPN（实验）",
                    summary = "教务、校园卡、学堂等原本直连的服务在校外也经 WebVPN，只登一次网关；" +
                        "网关出问题时这些服务也会一起用不了",
                    checked = allSitesViaWebVpn,
                    startAction = { SettingsIcon(Icons.Default.Wifi, cIndigo) },
                    onCheckedChange = {
                        allSitesViaWebVpn = it
                        store.allSitesViaWebVpn = it
                        host.onNetworkModeChanged?.invoke()
                    }
                )
            }
            launcherShortcuts?.invoke()
        }
        SmallTitle("日程")
        SettingsCard {
            if (showScheduleSource) {
                AppDropdownPreference(
                    title = "当前学期课表来源",
                    items = scheduleOptions.map { it.label },
                    selectedIndex = scheduleOptions.indexOfFirst { it.key == scheduleSource }.coerceAtLeast(0),
                    startAction = { SettingsIcon(Icons.Default.CalendarMonth, cBlue) },
                    onSelectedIndexChange = { idx ->
                        val v = scheduleOptions[idx]
                        scheduleSource = v.key
                        store.scheduleSource = v.key
                    }
                )
            }
            SwitchPreference(
                title = "默认打开周视图",
                summary = "进日程时直接看本周课表，不停在「今日」",
                checked = openWeekView,
                startAction = { SettingsIcon(Icons.Default.CalendarMonth, cBlue) },
                onCheckedChange = {
                    openWeekView = it
                    store.scheduleOpenWeekView = it
                }
            )
            if (showScheduleAttendance) {
                SwitchPreference(
                    title = "课表显示考勤",
                    checked = attendanceBadge,
                    startAction = { SettingsIcon(Icons.AutoMirrored.Filled.FactCheck, cGreen) },
                    onCheckedChange = {
                        attendanceBadge = it
                        store.scheduleAttendanceBadge = it
                    }
                )
            }
        }
    }

    val aboutGroup: @Composable () -> Unit = {
        val copy = rememberCopyText()
        SmallTitle("关于")
        SettingsCard {
            // 五击版本号解锁开发者选项（#843），与系统进入开发者选项的节奏一致：
            // 2 秒内点满 5 次触发；没有开发者选项的端（host.onDevOptionsUnlocked == null）不计数
            var devTaps by remember { mutableIntStateOf(0) }
            var devFirstMark by remember { mutableStateOf<kotlin.time.TimeMark?>(null) }
            val unlock = host.onDevOptionsUnlocked
            val onVersionTap = unlock?.let { onUnlock ->
                {
                    val mark = kotlin.time.TimeSource.Monotonic.markNow()
                    val fresh = devFirstMark?.elapsedNow()?.inWholeMilliseconds?.let { it >= 2000 } ?: true
                    devTaps = if (fresh) 1 else devTaps + 1
                    if (fresh) devFirstMark = mark
                    if (devTaps >= 5) {
                        devTaps = 0
                        devFirstMark = null
                        onUnlock()
                    }
                }
            }
            BasicComponent(
                modifier = Modifier.copyOnLongPress(versionText, copy, onTap = onVersionTap),
                title = "版本号",
                summary = versionText,
                startAction = { SettingsIcon(Icons.Default.Info, cGreen) },
            )
            if (host.changelog.isNotEmpty()) {
                ArrowPreference(
                    title = "更新日志",
                    summary = null,
                    startAction = { SettingsIcon(Icons.Default.History, cTeal) },
                    onClick = { page = CHANGELOG_PAGE }
                )
            }
            ArrowPreference(
                title = "项目主页",
                summary = "GitHub · xjtu-dzhz/dzhz",
                startAction = { SettingsIcon(Icons.Default.OpenInNew, cBlue) },
                onClick = { host.onOpenUrl("https://github.com/xjtu-dzhz/dzhz") }
            )
            if (host.projectStoryPage != null) {
                ArrowPreference(
                    title = STORY_TITLE,
                    summary = "缘起、星标与同行的人",
                    startAction = { SettingsIcon(Icons.Default.AutoStories, cOrange) },
                    onClick = { page = STORY_PAGE }
                )
            }
            ArrowPreference(
                title = CREDITS_TITLE,
                summary = "图标形象、贡献者与许可证",
                startAction = { SettingsIcon(Icons.Default.Star, cPurple) },
                onClick = { page = CREDITS_PAGE }
            )
            ArrowPreference(
                title = "天气数据来源",
                summary = "Open-Meteo · CC BY 4.0 · 经格式转换",
                startAction = { SettingsIcon(Icons.Default.OpenInNew, cBlue) },
                onClick = { host.onOpenUrl("https://open-meteo.com/") },
            )
            ArrowPreference(
                title = "用户协议与隐私政策",
                startAction = { SettingsIcon(Icons.Default.Description, cPurple) },
                onClick = { page = EULA_PAGE }
            )
        }
        host.updateSection?.invoke()
    }

    // 组的顺序与标题（窄屏首页、宽屏左栏都是这一列）。宿主没有那一组时整条不出现。
    val groups = buildList {
        if (showDarkMode || showDynamicColor || showNavStyle || showHomeHero || showQuickActions || showBottomTabs || showDefaultTab || showChannelBanner) {
            add(SettingsGroup(GROUP_APPEARANCE, "外观", Icons.Default.Palette, cPurple, appearanceGroup))
        }
        // 「默认打开周视图」三端都有日程页，「通用」这一组总要画
        add(SettingsGroup(GROUP_GENERAL, "通用", Icons.Default.Settings, cTeal, generalGroup))
        host.noticeSection?.let {
            add(SettingsGroup(GROUP_NOTICE, "通知与提醒", Icons.Default.Notifications, cOrange, it))
        }
        host.agentPage?.let {
            add(SettingsGroup(GROUP_AGENT, "小岱", Icons.Default.SmartToy, cPurple, fullPage = true))
        }
        host.dataPrivacySection?.let {
            add(SettingsGroup(GROUP_DATA_PRIVACY, "数据与隐私", Icons.Default.CloudSync, cTeal, it))
        }
        add(SettingsGroup(GROUP_ABOUT, "关于", Icons.Default.Info, cBlue, aboutGroup))
        // 开发者选项（#843）放列表**末尾**；选中态和二级页都按稳定键保存，动态增删分类不会错位。
        // 主开关关着（或异常退出保持旧值）时整条不出现
        if (host.developerPage != null && host.developerOptionsEnabled) {
            add(SettingsGroup(GROUP_DEVELOPER, "开发者选项", Icons.Default.Code, cTeal, fullPage = true, fullPageTarget = DEVELOPER_PAGE))
        }
    }

    val overlayHost = remember { SettingsOverlayHost() }
    LaunchedEffect(host.dataPrivacySection == null) {
        if (host.dataPrivacySection == null) overlayHost.close()
    }

    // 「关于」里点进去的页（致谢、更新日志、用户协议）叠在「关于」上面：两层各滑各的，「关于」一直在底下,
    // 返回时滚动位置也还在。以前只有一层、直接换内容，那一层一直可见，AnimatedVisibility 不会触发（#356）
    // 返回目标按「关于」的稳定键定位：开发者选项追加或前序分类消失都不会错位（#843 CodeRabbit）
    // 分不分两栏按本页实际宽度定：导航占掉一截后右栏不够 360dp，就改回点分类进子页（#1040）
    CompositionLocalProvider(LocalSettingsOverlayHost provides overlayHost) {
    com.xjtu.toolbox.ui.adaptive.AdaptivePanes(
        paneWidth = SettingsGroupPaneWidth,
        minMainWidth = 360.dp,
        modifier = Modifier.fillMaxSize(),
    ) { twoPane ->
    val backToAbout = !twoPane
    val aboutChild = page in ABOUT_CHILD_PAGES
    val customChild = overlayHost.activeContent != null
    val openGroupPresent = openGroupKey != null && groups.any { it.key == openGroupKey && !it.fullPage }
    LaunchedEffect(openGroupKey, openGroupPresent) {
        if (openGroupKey != null && !openGroupPresent) openGroupKey = null
    }
    val activeGroup = openGroupKey
        ?.takeIf { page == NO_PAGE }
        ?.let { key -> groups.firstOrNull { it.key == key && !it.fullPage } }
    val groupPageKey = when {
        activeGroup != null -> activeGroup.key
        aboutChild && backToAbout -> GROUP_ABOUT
        else -> null
    }
    val hasOverlay = page != NO_PAGE || activeGroup != null || customChild
    // 退场滑出时 page 已经换掉，画的仍是刚才那页
    var shownAboutChild by remember { mutableIntStateOf(CREDITS_PAGE) }
    if (aboutChild) shownAboutChild = page
    var shownCustomChild by remember { mutableStateOf<(@Composable (onBack: () -> Unit) -> Unit)?>(null) }
    if (overlayHost.activeContent != null) shownCustomChild = overlayHost.activeContent
    // 退场滑出时 groupPageKey 已回 null，画的仍是刚才那页
    var shownGroupKey by remember { mutableStateOf<String?>(null) }
    if (groupPageKey != null) shownGroupKey = groupPageKey
    // 和压栈打开子页同一套转场（AppPageMotion）：新页从右侧整屏滑入，
    // 被盖住的设置页向左让出 1/4 屏并轻微压暗，与「我的 → 设置」一致。
    val cover by animateFloatAsState(
        targetValue = if (hasOverlay) 1f else 0f,
        animationSpec = tween(AppPageMotion.DurationMillis, easing = AppPageMotion.Easing),
        label = "subPageCover",
    )
    val childCover by animateFloatAsState(
        targetValue = if ((aboutChild || customChild) && backToAbout) 1f else 0f,
        animationSpec = tween(AppPageMotion.DurationMillis, easing = AppPageMotion.Easing),
        label = "creditsCover",
    )
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(Modifier.fillMaxSize()) {
        SettingsHome(
            groups, onBack,
            twoPane = twoPane,
            onOpenAccounts = onOpenAccounts,
            onOpenGroup = { key -> openGroupKey = key; page = NO_PAGE },
            onOpenFullPage = { target -> openGroupKey = null; page = target },
            modifier = Modifier.coveredPage(hasOverlay).graphicsLayer {
                translationX = (if (rtl) 1f else -1f) * cover * size.width * 0.25f
                alpha = 1f - cover
            },
        )
        AnimatedVisibility(
            visible = groupPageKey != null,
            enter = slideInHorizontally(
                tween(AppPageMotion.DurationMillis, easing = AppPageMotion.Easing),
            ) { if (rtl) -it else it },
            exit = slideOutHorizontally(
                tween(AppPageMotion.DurationMillis, easing = AppPageMotion.Easing),
            ) { if (rtl) -it else it },
        ) {
            BackHandler(enabled = activeGroup != null && page == NO_PAGE && !customChild) { openGroupKey = null }
            Box(
                Modifier.fillMaxSize().coveredPage(aboutChild || customChild).graphicsLayer {
                    translationX = (if (rtl) 1f else -1f) * childCover * size.width * 0.25f
                    alpha = 1f - childCover
                },
            ) {
                groups.firstOrNull { it.key == shownGroupKey && !it.fullPage }?.let { group ->
                    SettingsSubPage(title = group.title, onBack = { openGroupKey = null }) { group.body() }
                }
            }
        }
        AnimatedVisibility(
            visible = aboutChild,
            enter = slideInHorizontally(
                tween(AppPageMotion.DurationMillis, easing = AppPageMotion.Easing),
            ) { if (rtl) -it else it },
            exit = slideOutHorizontally(
                tween(AppPageMotion.DurationMillis, easing = AppPageMotion.Easing),
            ) { if (rtl) -it else it },
        ) {
            // 窄屏是从「关于」二级页进来的，返回时退回「关于」
            val close = {
                openGroupKey = if (backToAbout) GROUP_ABOUT else null
                page = NO_PAGE
            }
            BackHandler(enabled = aboutChild && !customChild) { close() }
            when (shownAboutChild) {
                CHANGELOG_PAGE -> SettingsSubPage(title = "更新日志", onBack = close) { ChangelogBody(host.changelog) }
                EULA_PAGE -> SettingsSubPage(title = "用户协议与隐私政策", onBack = close) {
                    BuildNotice(LocalBuildNotices.current.eula, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                    com.xjtu.toolbox.legal.Eula.Body(Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                }
                STORY_PAGE -> SettingsSubPage(title = STORY_TITLE, onBack = close) { host.projectStoryPage?.invoke() }
                else -> CreditsScreen(host = host, onBack = close)
            }
        }
        AnimatedVisibility(
            visible = customChild,
            enter = slideInHorizontally(
                tween(AppPageMotion.DurationMillis, easing = AppPageMotion.Easing),
            ) { if (rtl) -it else it },
            exit = slideOutHorizontally(
                tween(AppPageMotion.DurationMillis, easing = AppPageMotion.Easing),
            ) { if (rtl) -it else it },
        ) {
            BackHandler(enabled = customChild) { overlayHost.close() }
            shownCustomChild?.invoke { overlayHost.close() }
        }
        // 小岱设置整页：面板本身是 LazyColumn，塞不进二级页那层 verticalScroll，只能整页盖上来
        AnimatedVisibility(
            visible = page == AGENT_PAGE,
            enter = slideInHorizontally(
                tween(AppPageMotion.DurationMillis, easing = AppPageMotion.Easing),
            ) { if (rtl) -it else it },
            exit = slideOutHorizontally(
                tween(AppPageMotion.DurationMillis, easing = AppPageMotion.Easing),
            ) { if (rtl) -it else it },
        ) {
            BackHandler(enabled = page == AGENT_PAGE) { page = NO_PAGE }
            host.agentPage?.invoke({ page = NO_PAGE })
        }
        // 插件管理整页：只有能加载 dex 的端接了这个槽位
        AnimatedVisibility(
            visible = page == PLUGINS_PAGE,
            enter = slideInHorizontally(
                tween(AppPageMotion.DurationMillis, easing = AppPageMotion.Easing),
            ) { if (rtl) -it else it },
            exit = slideOutHorizontally(
                tween(AppPageMotion.DurationMillis, easing = AppPageMotion.Easing),
            ) { if (rtl) -it else it },
        ) {
            BackHandler(enabled = page == PLUGINS_PAGE) { page = NO_PAGE }
            host.pluginsPage?.invoke({ page = NO_PAGE })
        }
        // 开发者选项整页（#843）：Android 才有；页内退出语义（关主开关重置子开关）由页自己提交
        AnimatedVisibility(
            visible = page == DEVELOPER_PAGE,
            enter = slideInHorizontally(
                tween(AppPageMotion.DurationMillis, easing = AppPageMotion.Easing),
            ) { if (rtl) -it else it },
            exit = slideOutHorizontally(
                tween(AppPageMotion.DurationMillis, easing = AppPageMotion.Easing),
            ) { if (rtl) -it else it },
        ) {
            BackHandler(enabled = page == DEVELOPER_PAGE) { page = NO_PAGE }
            host.developerPage?.invoke({ page = NO_PAGE })
        }
    }
    }
    }
}

/** 设置页内可按需压入的全屏二级页宿主（如 WebDAV 云端备份）。 */
internal class SettingsOverlayHost {
    var activeKey by mutableStateOf<String?>(null)
        private set
    var activeContent by mutableStateOf<(@Composable (onBack: () -> Unit) -> Unit)?>(null)
        private set

    fun open(key: String, content: @Composable (onBack: () -> Unit) -> Unit) {
        activeKey = key
        activeContent = content
    }

    fun updateIfOpen(key: String, content: @Composable (onBack: () -> Unit) -> Unit) {
        if (activeKey == key) activeContent = content
    }

    fun close(key: String? = null) {
        if (key == null || activeKey == key) {
            activeKey = null
            activeContent = null
        }
    }
}

internal val LocalSettingsOverlayHost = staticCompositionLocalOf<SettingsOverlayHost?> { null }

/** 双栏时左边分类列表的宽度。 */
private val SettingsGroupPaneWidth = 240.dp

@Composable
private fun SettingsHome(
    groups: List<SettingsGroup>,
    onBack: () -> Unit,
    twoPane: Boolean,
    onOpenGroup: (String) -> Unit,
    onOpenFullPage: (Int) -> Unit,
    onOpenAccounts: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
    PageScaffold(
        modifier = modifier,
        title = "设置",
        onBack = onBack,
        scrollBehavior = scrollBehavior,
        actions = {
            onOpenAccounts?.let { open ->
                CouiToolbarActionButton(onClick = open) {
                    Icon(Icons.Default.ManageAccounts, contentDescription = "账号管理")
                }
            }
        },
    ) { page ->

        // 宽屏：左栏组名列表 + 右栏选中组。选中项按稳定键 rememberSaveable，跨旋转与分组增删不丢。
        val selectableGroups = groups.filterNot { it.fullPage }
        var selectedGroupKey by rememberSaveable { mutableStateOf<String?>(null) }
        val selectedGroup = selectableGroups.firstOrNull { it.key == selectedGroupKey }
            ?: selectableGroups.firstOrNull()
        val selectedKeyPresent = selectedGroupKey != null && selectableGroups.any { it.key == selectedGroupKey }
        LaunchedEffect(selectedGroupKey, selectedKeyPresent) {
            if (selectedGroupKey != null && !selectedKeyPresent) {
                selectedGroupKey = selectableGroups.firstOrNull()?.key
            }
        }
        if (twoPane) {
            com.xjtu.toolbox.ui.adaptive.TwoPane(
                twoPane = true,
                modifier = Modifier
                    .fillMaxSize()
                    .background(pageBackgroundColor)
                    
                    ,
                listWidth = SettingsGroupPaneWidth,
                list = {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .overScrollVertical()
                            .verticalScroll(rememberScrollState()).tabContentBottomPadding()
                    ) {
                        Spacer(Modifier.height(page.top + 8.dp))
                        SettingsCard {
                            groups.forEach { group ->
                                BasicComponent(
                                    title = group.title,
                                    startAction = { SettingsIcon(group.icon, group.color) },
                                    holdDownState = !group.fullPage && selectedGroup?.key == group.key,
                                    onClick = { if (group.fullPage) onOpenFullPage(group.fullPageTarget) else selectedGroupKey = group.key },
                                )
                            }
                        }
                        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
                    }
                },
                detail = {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .overScrollVertical()
                            .verticalScroll(com.xjtu.toolbox.ui.glass.rememberReportedScrollState(scrollBehavior)).tabContentBottomPadding()
                    ) {
                        Spacer(Modifier.height(page.top))
                        selectedGroup?.body?.invoke()
                        Spacer(Modifier.height(16.dp))
                        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
                    }
                },
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    // 采样源必须挂在滚动之前：挂在 verticalScroll 后面录下的是整条跟着滚的长内容，
                    // 不是屏幕上这块视口，顶栏按屏幕位置采样就对不上，只剩透明没有模糊
                    
                    .background(pageBackgroundColor)
                    .overScrollVertical()
                    .verticalScroll(com.xjtu.toolbox.ui.glass.rememberReportedScrollState(scrollBehavior)).tabContentBottomPadding()
                    
            ) {
                Spacer(Modifier.height(page.top + 8.dp))
                SettingsCard {
                    groups.forEach { group ->
                        ArrowPreference(
                            title = group.title,
                            startAction = { SettingsIcon(group.icon, group.color) },
                            onClick = { if (group.fullPage) onOpenFullPage(group.fullPageTarget) else onOpenGroup(group.key) },
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
            }
        }
    }
}

/** 二级页外壳：组页与致谢页共用的顶栏、玻璃与滚动。 */
@Composable
fun SettingsSubPage(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
    PageScaffold(
        title = title,
        onBack = onBack,
        scrollBehavior = scrollBehavior,
    ) { page ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(pageBackgroundColor)
                .overScrollVertical()
                .verticalScroll(com.xjtu.toolbox.ui.glass.rememberReportedScrollState(scrollBehavior))
        ) {
            Spacer(Modifier.height(page.top))
            content()
            Spacer(Modifier.height(16.dp))
            Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
        }
    }
}

private const val NO_PAGE = -1
private const val CREDITS_PAGE = -2
private const val CHANGELOG_PAGE = -3
private const val EULA_PAGE = -4
private const val AGENT_PAGE = -5
private const val STORY_PAGE = -6
private const val PLUGINS_PAGE = -7
/** 开发者选项整页（#843）：host.developerPage 接了才有。 */
private const val DEVELOPER_PAGE = -8

private const val GROUP_APPEARANCE = "appearance"
private const val GROUP_GENERAL = "general"
private const val GROUP_NOTICE = "notice"
private const val GROUP_AGENT = "agent"
private const val GROUP_DATA_PRIVACY = "data_privacy"
private const val GROUP_ABOUT = "about"
private const val GROUP_DEVELOPER = "developer"

private const val STORY_TITLE = "岱宗盒子的故事"

/** 从「关于」点进去、叠在它上面的那几页。 */
private val ABOUT_CHILD_PAGES = setOf(CREDITS_PAGE, CHANGELOG_PAGE, EULA_PAGE, STORY_PAGE)

/** 一组设置：组名列表拿 [title]/[icon]/[color]，组内容拿 [body]。
 *  [fullPage] 的组不在二级页里展开，点开是整页（内容自带顶栏，见 [SettingsHost.agentPage]）。 */
private class SettingsGroup(
    val key: String,
    val title: String,
    val icon: ImageVector,
    val color: Color,
    val body: @Composable () -> Unit = {},
    val fullPage: Boolean = false,
    /** [fullPage] 时点开哪一页；默认是小岱设置。 */
    val fullPageTarget: Int = AGENT_PAGE,
)

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    CouiSettingsCard(content = content)
}

/** 更新日志页的正文：每个版本一张卡，版本号作卡头。 */
@Composable
private fun ChangelogBody(entries: List<ChangelogEntry>) {
    entries.forEach { entry ->
        SmallTitle(entry.version)
        SettingsCard {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                entry.items.forEach { item ->
                    Text(
                        text = "· $item",
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
                }
            }
        }
    }
}

private const val CREDITS_TITLE = "致谢与开源许可"

/** 致谢二级页：贡献者、许可证与上游项目。 */
@Composable
private fun CreditsScreen(host: SettingsHost, onBack: () -> Unit) {
    SettingsSubPage(title = CREDITS_TITLE, onBack = onBack) {
        // 交小西制作组的授权要求：版权归属与「非制作组出品」两句必须同时可见，
        // 文案不要删减，出处见 THIRD_PARTY_NOTICES.md「美术素材」。
        SmallTitle("图标形象")
        SettingsCard {
            BasicComponent(
                title = "交小西",
                summary = "图标形象版权归交小西制作组所有",
                startAction = {
                    JiaoxiaoxiAvatar(Modifier.size(32.dp))
                    Spacer(Modifier.width(12.dp))
                }
            )
            ArrowPreference(
                title = "B 站主页",
                summary = "space.bilibili.com/3494379805215567",
                startAction = { SettingsIcon(Icons.Default.OpenInNew, cBlue) },
                onClick = { host.onOpenUrl("https://space.bilibili.com/3494379805215567") }
            )
        }
        Text(
            text = "已获得交小西制作组授权使用该形象。本应用为开源项目，不由交小西制作组出品。",
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(horizontal = 32.dp, vertical = 6.dp)
        )
        SmallTitle("贡献者")
        SettingsCard {
            ArrowPreference(
                title = "项目贡献者",
                summary = null,
                startAction = { SettingsIcon(Icons.Default.OpenInNew, cBlue) },
                onClick = { host.onOpenUrl("https://github.com/xjtu-dzhz/dzhz/graphs/contributors") }
            )
        }
        SmallTitle("许可证")
        SettingsCard {
            ArrowPreference(
                title = "岱宗盒子",
                summary = "GPL-3.0",
                startAction = { SettingsIcon(Icons.Default.Description, cPurple) },
                onClick = { host.onOpenUrl("https://github.com/xjtu-dzhz/dzhz/blob/main/LICENSE") }
            )
            ArrowPreference(
                title = "第三方声明",
                summary = "上游项目的改动说明与许可证全文",
                startAction = { SettingsIcon(Icons.Default.Description, cPurple) },
                onClick = { host.onOpenUrl("https://github.com/xjtu-dzhz/dzhz/blob/main/THIRD_PARTY_NOTICES.md") }
            )
        }
        SmallTitle("致谢")
        SettingsCard {
            ArrowPreference(
                title = "XJTUToolBox by yan-xiaoo",
                summary = "开源社区项目",
                startAction = { SettingsIcon(Icons.Default.Info, cLime) },
                onClick = { host.onOpenUrl("https://github.com/yan-xiaoo/XJTUToolBox") }
            )
        }
        // 小游戏并入或参考的上游项目。完整的改动说明与许可证全文见仓库根目录的
        // THIRD_PARTY_NOTICES.md，这里只放跳转，避免在设置页里塞进几千字许可证。
        SmallTitle("小游戏的上游项目")
        SettingsCard {
            ArrowPreference(
                title = "suika-game by moonfloof",
                summary = "「合成西交大」的玩法与实现基础 · Unlicense",
                startAction = { SettingsIcon(Icons.Default.Info, cLime) },
                onClick = { host.onOpenUrl("https://github.com/moonfloof/suika-game") }
            )
            ArrowPreference(
                title = "Matter.js by liabru",
                summary = "「合成西交大」的物理引擎 · MIT",
                startAction = { SettingsIcon(Icons.Default.Info, cLime) },
                onClick = { host.onOpenUrl("https://github.com/liabru/matter-js") }
            )
            ArrowPreference(
                title = "chinese-chess-fish-android by zfdang",
                summary = "象棋规则引擎 · MIT",
                startAction = { SettingsIcon(Icons.Default.Info, cLime) },
                onClick = { host.onOpenUrl("https://github.com/zfdang/chinese-chess-fish-android") }
            )
            ArrowPreference(
                title = "Etoile by JoyinJoester",
                summary = "社区讨论区与 GitHub 登录 · GPL-3.0",
                startAction = { SettingsIcon(Icons.Default.Info, cLime) },
                onClick = { host.onOpenUrl("https://github.com/JoyinJoester/Etoile") }
            )
            ArrowPreference(
                title = "blackstone by haslam22",
                summary = "五子棋 AI 的思路来源（未并入代码）· MIT",
                startAction = { SettingsIcon(Icons.Default.Info, cLime) },
                onClick = { host.onOpenUrl("https://github.com/haslam22/blackstone") }
            )
        }
    }
}
