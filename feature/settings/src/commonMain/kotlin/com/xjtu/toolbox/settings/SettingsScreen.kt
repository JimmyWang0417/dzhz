package com.xjtu.toolbox.settings

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.Dot
import io.github.dzhz.ui.lists.PreferenceItem
import com.xjtu.toolbox.ui.PrivateThings
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.rememberReportedScrollState
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.VisibilityOff
import io.github.dzhz.ui.page.PageLevelContent
import io.github.dzhz.ui.page.rememberPageLevel
import io.github.dzhz.ui.page.underPageLevel
import io.github.dzhz.ui.effect.PrivacyVeilPrefs
import androidx.compose.material.icons.filled.Style
import com.xjtu.toolbox.ui.skin.AppSkins
import io.github.dzhz.ui.background.pageBackgroundColor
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
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import io.github.dzhz.ui.glass.tabContentBottomPadding
import com.xjtu.toolbox.home.BottomBarTabs
import com.xjtu.toolbox.ui.components.HeroAppearance
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SwitchPreference
import com.xjtu.toolbox.ui.components.HeroAppearanceRevision
import com.xjtu.toolbox.ui.components.HomeHeroAppearanceDialog
import com.xjtu.toolbox.ui.components.JiaoxiaoxiAvatar
import androidx.compose.foundation.isSystemInDarkTheme
import io.github.dzhz.ui.theme.LocalIsDarkTheme
import io.github.dzhz.ui.theme.ThemeReveal
import io.github.dzhz.ui.input.copyOnLongPress
import com.xjtu.toolbox.platform.rememberCopyText
import com.xjtu.toolbox.platform.showFailure
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.HapticsSettingItem
import io.github.dzhz.ui.lists.SmallTitle
import io.github.dzhz.ui.overlay.AppDropdownPreference
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import com.xjtu.toolbox.l10n.AppLanguage
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.settings.l10n.SettingsStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.feedback.overScrollVertical
import com.xjtu.toolbox.ui.components.BuildNotice
import com.xjtu.toolbox.ui.components.LocalBuildNotices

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
    val showDarkMode = SettingsRow.DARK_MODE in host.honoredRows
    val showDynamicColor = SettingsRow.DYNAMIC_COLOR in host.honoredRows
    val showQuickActions = SettingsRow.QUICK_ACTIONS in host.honoredRows
    val showChannelBanner = SettingsRow.CHANNEL_BANNER in host.honoredRows
    val showNavStyle = SettingsRow.NAV_STYLE in host.honoredRows
    val showWideNavigation = SettingsRow.WIDE_NAVIGATION in host.honoredRows
    val showHomeHero = SettingsRow.HOME_HERO in host.honoredRows
    val showDefaultTab = SettingsRow.DEFAULT_TAB in host.honoredRows
    val showBottomTabs = SettingsRow.BOTTOM_TABS in host.honoredRows
    val showHaptics = SettingsRow.HAPTICS in host.honoredRows
    val showNetworkMode = SettingsRow.NETWORK_MODE in host.honoredRows && host.onNetworkModeChanged != null
    val scheduleOptions = if (SettingsRow.SCHEDULE_SOURCE in host.honoredRows) host.scheduleSourceOptions else emptyList()
    val showScheduleSource = scheduleOptions.isNotEmpty()
    val showScheduleAttendance = SettingsRow.SCHEDULE_ATTENDANCE in host.honoredRows
    val launcherShortcuts = host.launcherShortcutPreference
    val transitionPreference = host.transitionPreference

    var wideNavigationOnRight by remember { mutableStateOf(store.wideNavigationOnRight) }
    var reducedEffects by remember { mutableStateOf(store.reducedEffects) }
    var darkMode by remember { mutableStateOf(store.darkMode) }
    var browserFollowDark by remember { mutableStateOf(store.browserFollowDark) }
    var colorFromHomeWallpaper by remember { mutableStateOf(store.colorFromHomeWallpaper) }
    var dynamicColor by remember { mutableStateOf(store.dynamicColor) }
    var customColorEnabled by remember { mutableStateOf(store.customColorEnabled) }
    // 浅色 / 深色各存一份自选色，弹窗里分别设置
    var customLightHex by remember { mutableStateOf(store.customColorHex(dark = false)) }
    var customDarkHex by remember { mutableStateOf(store.customColorHex(dark = true)) }
    var showThemeColor by remember { mutableStateOf(false) }
    var showHomeHeroDialog by remember { mutableStateOf(false) }
    val accountType = host.accountType
    val barRules = host.bottomBarRules
    var bottomTabs by remember { mutableStateOf(BottomBarTabs.barIds(store.bottomBar, accountType, barRules)) }
    var defaultTab by remember { mutableStateOf(BottomBarTabs.defaultTab(store.defaultTab, bottomTabs)) }
    var showBottomBarDialog by remember { mutableStateOf(false) }
    var showSponsor by remember { mutableStateOf(host.sponsorSource != null && SponsorPrefs.takeOpen()) }
    var networkMode by remember { mutableStateOf(store.networkMode) }
    var allSitesViaWebVpn by remember { mutableStateOf(store.allSitesViaWebVpn) }
    var showQuickActionsOn by remember { mutableStateOf(store.showQuickActions) }
    var channelBannerOn by remember { mutableStateOf(store.showChannelBanner) }
    var attendanceBadge by remember { mutableStateOf(store.scheduleAttendanceBadge) }
    var openWeekView by remember { mutableStateOf(store.scheduleOpenWeekView) }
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
    host.sponsorSource?.let { SponsorSheet(showSponsor, it, host.onOpenUrl, onDismiss = { showSponsor = false }) }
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

    val strings = SettingsStrings.current
    val commonStrings = CommonStrings.current
    val versionText = host.versionText

    // ── 选项数据 ──
    val darkModeOptions = listOf(strings.darkModeSystem, strings.darkModeLight, strings.darkModeDark)
    val darkModeValues = listOf(
        SettingsStore.DARK_MODE_SYSTEM,
        SettingsStore.DARK_MODE_LIGHT,
        SettingsStore.DARK_MODE_DARK
    )
    // 启动页只能选底栏上有的格子
    val tabValues = bottomTabs
    val tabOptions = tabValues.map(BottomBarTabs::labelOf)
    val networkOptions = listOf(strings.networkAuto, strings.networkDirect, strings.networkVpn)
    val networkValues = listOf(
        SettingsStore.NETWORK_AUTO,
        SettingsStore.NETWORK_DIRECT,
        SettingsStore.NETWORK_VPN
    )

    // 外观一页分三段：主题（全局配色与质感）→ 首页 → 底栏
    val appearanceGroup: @Composable () -> Unit = {
        val themeRows = showDarkMode || showDynamicColor || showNavStyle || showWideNavigation || showChannelBanner || transitionPreference != null
        if (themeRows) SmallTitle(strings.sectionTheme)
        if (themeRows) SettingsCard {
            AppDropdownPreference(
                title = strings.themeSkinTitle,
                items = listOf(strings.optionDefault) + AppSkins.all.map { it.name },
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
                        showFailure(commonStrings.saveFailed)
                    }
                },
            )
            if (showDarkMode) {
                val darkNow = LocalIsDarkTheme.current
                val systemDark = isSystemInDarkTheme()
                AppDropdownPreference(
                    title = strings.darkModeTitle,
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
                if (SettingsRow.BROWSER_DARK in host.honoredRows && darkMode != SettingsStore.DARK_MODE_LIGHT) {
                    SwitchPreference(
                        title = strings.browserFollowDarkTitle,
                        summary = strings.browserFollowDarkSummary,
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
                    title = strings.colorSourceTitle,
                    items = sources.map { listOf(if (skinned) strings.colorSourceSkin else strings.colorSourceDefault, strings.colorSourceSystem, strings.colorSourceCustom, strings.colorSourceWallpaper)[it] },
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
                        title = strings.customThemeColorTitle,
                        summary = strings.customThemeColorSummary(customLightHex, customDarkHex),
                        startAction = {
                            // 两个色点：左浅右深，一眼看出两档各设了什么。
                            // 尺寸照 SettingsIcon 那套（32dp 内容 + 12dp 间隔），标题才和上下行对齐。
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                listOf(customLightHex, customDarkHex).forEach { hex ->
                                    Dot(com.xjtu.toolbox.schedule.CourseColors.parseHex(hex) ?: cPink, size = 14.dp)
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                        },
                        onClick = { showThemeColor = true },
                    )
                }
            }
            if (showNavStyle) {
                SwitchPreference(
                    title = strings.reducedEffectsTitle,
                    summary = strings.reducedEffectsSummary,
                    checked = reducedEffects,
                    startAction = { SettingsIcon(Icons.Default.AutoAwesome, cBlue) },
                    onCheckedChange = { v ->
                        reducedEffects = v
                        store.reducedEffects = v
                        host.onAppearanceChanged()
                    }
                )
            }
            if (showWideNavigation) {
                AppDropdownPreference(
                    title = strings.wideNavPositionTitle,
                    summary = strings.wideNavPositionSummary,
                    items = listOf(strings.wideNavLeft, strings.wideNavRight),
                    selectedIndex = if (wideNavigationOnRight) 1 else 0,
                    startAction = { SettingsIcon(Icons.Default.Layers, cBlue) },
                    onSelectedIndexChange = { idx ->
                        wideNavigationOnRight = idx == 1
                        store.wideNavigationOnRight = wideNavigationOnRight
                        host.onAppearanceChanged()
                    },
                )
            }
            transitionPreference?.invoke()
            if (showChannelBanner) {
                    SwitchPreference(
                        title = strings.channelBannerTitle,
                        summary = strings.channelBannerSummary,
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
        if (showHomeHero) HomeSettingsBody(onDismiss = {}, showTips = SettingsRow.HOME_TIPS in host.honoredRows)
        if (showHomeHero || showQuickActions) {
            SmallTitle(strings.sectionHomeContent)
            SettingsCard {
                if (showHomeHero) {
                    val dark = LocalIsDarkTheme.current
                    val heroAppearance = remember(HeroAppearanceRevision.current, dark) {
                        HeroAppearance.read(store, dark)
                    }
                    ArrowPreference(
                        title = strings.homeHeroTitle,
                        summary = heroAppearance.summary,
                        startAction = { SettingsIcon(Icons.Default.Wallpaper, cPink) },
                        onClick = { showHomeHeroDialog = true },
                    )
                }
                if (showQuickActions) {
                    SwitchPreference(
                        title = strings.quickActionsTitle,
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
            SmallTitle(strings.sectionBottomBar)
            SettingsCard {
                if (showBottomTabs) {
                    ArrowPreference(
                        title = strings.bottomBarPagesTitle,
                        summary = tabOptions.joinToString(" "),
                        startAction = { SettingsIcon(Icons.Default.Tab, cIndigo) },
                        onClick = { showBottomBarDialog = true },
                    )
                }
                if (showDefaultTab) {
                    AppDropdownPreference(
                        title = strings.defaultTabTitle,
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
        SmallTitle(strings.groupGeneral)
        SettingsCard {
            // 触感和下面两个隐藏的开关自带偏好存储，不经 SettingsStore
            if (showHaptics) HapticsSettingItem()
            if (host.supportsAgentToggle) {
                SwitchPreference(
                    title = strings.agentEnabledTitle,
                    summary = strings.agentEnabledSummary,
                    checked = store.agentEnabled,
                    startAction = { SettingsIcon(Icons.Default.SmartToy, cPurple) },
                    onCheckedChange = { store.agentEnabled = it },
                )
            }
            SwitchPreference(
                title = strings.hideIdentityTitle,
                summary = strings.hideIdentitySummary,
                checked = PrivacyVeilPrefs.hides(PrivateThings.Identity),
                startAction = { SettingsIcon(Icons.Default.VisibilityOff, cGreen) },
                onCheckedChange = { PrivacyVeilPrefs.setHides(PrivateThings.Identity, it) }
            )
            SwitchPreference(
                title = strings.hideAmountsTitle,
                summary = strings.hideAmountsSummary,
                checked = PrivacyVeilPrefs.hides(PrivateThings.Amounts),
                startAction = { SettingsIcon(Icons.Default.AccountBalanceWallet, cOrange) },
                onCheckedChange = { PrivacyVeilPrefs.setHides(PrivateThings.Amounts, it) }
            )
            if (showNetworkMode) {
                AppDropdownPreference(
                    title = strings.networkModeTitle,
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
                    title = strings.allSitesWebvpnTitle,
                    summary = strings.allSitesWebvpnSummary,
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
        SmallTitle(strings.sectionSchedule)
        SettingsCard {
            if (showScheduleSource) {
                AppDropdownPreference(
                    title = strings.scheduleSourceTitle,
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
                title = strings.openWeekViewTitle,
                summary = strings.openWeekViewSummary,
                checked = openWeekView,
                startAction = { SettingsIcon(Icons.Default.CalendarMonth, cBlue) },
                onCheckedChange = {
                    openWeekView = it
                    store.scheduleOpenWeekView = it
                }
            )
            if (showScheduleAttendance) {
                SwitchPreference(
                    title = strings.scheduleAttendanceTitle,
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
        SmallTitle(strings.groupAbout)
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
            PreferenceItem(
                modifier = Modifier.copyOnLongPress(versionText, copy, onTap = onVersionTap),
                title = strings.versionTitle,
                summary = versionText,
                icon = { SettingsIcon(Icons.Default.Info, cGreen) },
            )
            if (host.changelog.isNotEmpty()) {
                ArrowPreference(
                    title = strings.changelogTitle,
                    summary = null,
                    startAction = { SettingsIcon(Icons.Default.History, cTeal) },
                    onClick = { page = CHANGELOG_PAGE }
                )
            }
            ArrowPreference(
                title = strings.projectWebsiteTitle,
                summary = "dzhz.top",
                startAction = { SettingsIcon(Icons.Default.OpenInNew, cBlue) },
                onClick = { host.onOpenUrl("https://dzhz.top") }
            )
            ArrowPreference(
                title = strings.projectHomeTitle,
                summary = "GitHub · xjtu-dzhz/dzhz",
                startAction = { SettingsIcon(Icons.Default.OpenInNew, cBlue) },
                onClick = { host.onOpenUrl("https://github.com/xjtu-dzhz/dzhz") }
            )
            if (host.projectStoryPage != null) {
                ArrowPreference(
                    title = strings.storyTitle,
                    summary = strings.storySummary,
                    startAction = { SettingsIcon(Icons.Default.AutoStories, cOrange) },
                    onClick = { page = STORY_PAGE }
                )
            }
            ArrowPreference(
                title = strings.creditsTitle,
                summary = strings.creditsSummary,
                startAction = { SettingsIcon(Icons.Default.Star, cPurple) },
                onClick = { page = CREDITS_PAGE }
            )
            ArrowPreference(
                title = strings.weatherSourceTitle,
                summary = strings.weatherSourceSummary,
                startAction = { SettingsIcon(Icons.Default.OpenInNew, cBlue) },
                onClick = { host.onOpenUrl("https://open-meteo.com/") },
            )
            ArrowPreference(
                title = strings.eulaTitle,
                startAction = { SettingsIcon(Icons.Default.Description, cPurple) },
                onClick = { page = EULA_PAGE }
            )
        }
        host.updateSection?.invoke()
    }

    // 组的顺序与标题（窄屏首页、宽屏左栏都是这一列）。宿主没有那一组时整条不出现。
    val groups = buildList {
        if (showDarkMode || showDynamicColor || showNavStyle || showWideNavigation || showHomeHero || showQuickActions || showBottomTabs || showDefaultTab || showChannelBanner) {
            add(SettingsGroup(GROUP_APPEARANCE, strings.groupAppearance, Icons.Default.Palette, cPurple, appearanceGroup))
        }
        // 「默认打开周视图」三端都有日程页，「通用」这一组总要画
        add(SettingsGroup(GROUP_GENERAL, strings.groupGeneral, Icons.Default.Settings, cTeal, generalGroup))
        host.noticeSection?.let {
            add(SettingsGroup(GROUP_NOTICE, strings.groupNotice, Icons.Default.Notifications, cOrange, it))
        }
        host.agentPage?.takeIf { store.agentEnabled }?.let {
            add(SettingsGroup(GROUP_AGENT, strings.groupAgent, Icons.Default.SmartToy, cPurple, fullPage = true))
        }
        host.dataPrivacySection?.let {
            add(SettingsGroup(GROUP_DATA_PRIVACY, strings.groupDataPrivacy, Icons.Default.CloudSync, cTeal, it))
        }
        if (host.sponsorSource != null) {
            add(SettingsGroup(GROUP_SPONSOR, strings.groupSponsor, Icons.Default.Favorite, cOrange, fullPage = true, fullPageTarget = SPONSOR_SHEET))
        }
        add(SettingsGroup(GROUP_ABOUT, strings.groupAbout, Icons.Default.Info, cBlue, aboutGroup))
        // 开发者选项（#843）放列表**末尾**；选中态和二级页都按稳定键保存，动态增删分类不会错位。
        // 主开关关着（或异常退出保持旧值）时整条不出现
        if (host.developerPage != null && host.developerOptionsEnabled) {
            add(SettingsGroup(GROUP_DEVELOPER, strings.groupDeveloper, Icons.Default.Code, cTeal, fullPage = true, fullPageTarget = DEVELOPER_PAGE))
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
    io.github.dzhz.ui.adaptive.AdaptivePanes(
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
    // 退场滑出时 page 已经换掉，画的仍是刚才那页
    var shownAboutChild by remember { mutableIntStateOf(CREDITS_PAGE) }
    if (aboutChild) shownAboutChild = page
    var shownCustomChild by remember { mutableStateOf<(@Composable (onBack: () -> Unit) -> Unit)?>(null) }
    if (overlayHost.activeContent != null) shownCustomChild = overlayHost.activeContent
    // 退场滑出时 groupPageKey 已回 null，画的仍是刚才那页
    var shownGroupKey by remember { mutableStateOf<String?>(null) }
    if (groupPageKey != null) shownGroupKey = groupPageKey
    // 和压栈打开子页同一套转场：新页从右侧整屏滑入，被盖住的往左让开，返回跟手（见 PageLevel）
    val groupLevel = rememberPageLevel(groupPageKey != null)
    val aboutLevel = rememberPageLevel(aboutChild)
    val customLevel = rememberPageLevel(customChild)
    val agentLevel = rememberPageLevel(page == AGENT_PAGE)
    val pluginsLevel = rememberPageLevel(page == PLUGINS_PAGE)
    val developerLevel = rememberPageLevel(page == DEVELOPER_PAGE)
    val toHome = { page = NO_PAGE }
    Box(Modifier.fillMaxSize()) {
        SettingsHome(
            groups, onBack,
            twoPane = twoPane,
            onOpenAccounts = onOpenAccounts,
            onOpenGroup = { key -> openGroupKey = key; page = NO_PAGE },
            onOpenFullPage = { target ->
                if (target == SPONSOR_SHEET) showSponsor = true else { openGroupKey = null; page = target }
            },
            modifier = Modifier.underPageLevel(groupLevel, aboutLevel, customLevel, agentLevel, pluginsLevel, developerLevel),
        )
        PageLevelContent(groupLevel, onBack = { openGroupKey = null }) {
            Box(Modifier.fillMaxSize().underPageLevel(aboutLevel, customLevel)) {
                groups.firstOrNull { it.key == shownGroupKey && !it.fullPage }?.let { group ->
                    SettingsSubPage(title = group.title, onBack = { openGroupKey = null }) { group.body() }
                }
            }
        }
        // 窄屏是从「关于」二级页进来的，返回时退回「关于」
        val close = {
            openGroupKey = if (backToAbout) GROUP_ABOUT else null
            page = NO_PAGE
        }
        PageLevelContent(aboutLevel, onBack = close) {
            when (shownAboutChild) {
                CHANGELOG_PAGE -> SettingsSubPage(title = strings.changelogTitle, onBack = close) { ChangelogBody(host.changelog) }
                EULA_PAGE -> SettingsSubPage(title = strings.eulaTitle, onBack = close) {
                    BuildNotice(LocalBuildNotices.current.eula, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                    com.xjtu.toolbox.legal.Eula.Body(Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                }
                STORY_PAGE -> SettingsSubPage(title = strings.storyTitle, onBack = close) { host.projectStoryPage?.invoke() }
                else -> CreditsScreen(host = host, onBack = close)
            }
        }
        PageLevelContent(customLevel, onBack = { overlayHost.close() }) { shownCustomChild?.invoke { overlayHost.close() } }
        // 小岱设置整页：面板本身是 LazyColumn，塞不进二级页那层 verticalScroll，只能整页盖上来
        PageLevelContent(agentLevel, onBack = toHome) { host.agentPage?.invoke(toHome) }
        // 插件管理整页：只有能加载 dex 的端接了这个槽位
        PageLevelContent(pluginsLevel, onBack = toHome) { host.pluginsPage?.invoke(toHome) }
        // 开发者选项整页（#843）：Android 才有；页内退出语义（关主开关重置子开关）由页自己提交
        PageLevelContent(developerLevel, onBack = toHome) { host.developerPage?.invoke(toHome) }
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
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    PageScaffold(
        modifier = modifier,
        title = CommonStrings.current.settings,
        onBack = onBack,
        scrollBehavior = scrollBehavior,
        actions = {
            onOpenAccounts?.let { open ->
                GlassToolbarActionButton(onClick = open) {
                    Icon(Icons.Default.ManageAccounts, contentDescription = SettingsStrings.current.accountManagement)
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
            io.github.dzhz.ui.adaptive.TwoPane(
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
                                PreferenceItem(
                                    title = group.title,
                                    icon = { SettingsIcon(group.icon, group.color) },
                                    selected = !group.fullPage && selectedGroup?.key == group.key,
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
                            .verticalScroll(io.github.dzhz.ui.glass.rememberReportedScrollState(scrollBehavior)).tabContentBottomPadding()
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
                    .verticalScroll(io.github.dzhz.ui.glass.rememberReportedScrollState(scrollBehavior)).tabContentBottomPadding()
                    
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
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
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
                .verticalScroll(io.github.dzhz.ui.glass.rememberReportedScrollState(scrollBehavior))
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
/** 不是页，点了打开投喂面板。 */
private const val SPONSOR_SHEET = -9

private const val GROUP_APPEARANCE = "appearance"
private const val GROUP_GENERAL = "general"
private const val GROUP_NOTICE = "notice"
private const val GROUP_AGENT = "agent"
private const val GROUP_DATA_PRIVACY = "data_privacy"
private const val GROUP_SPONSOR = "sponsor"
private const val GROUP_ABOUT = "about"
private const val GROUP_DEVELOPER = "developer"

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
                        style = DzhzTheme.type.small,
                        color = DzhzTheme.colors.muted,
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
                }
            }
        }
    }
}

/** 致谢二级页：贡献者、许可证与上游项目。 */
@Composable
private fun CreditsScreen(host: SettingsHost, onBack: () -> Unit) {
    val strings = SettingsStrings.current
    SettingsSubPage(title = strings.creditsTitle, onBack = onBack) {
        // 交小西制作组的授权要求：版权归属与「非制作组出品」两句必须同时可见，
        // 文案不要删减，出处见 THIRD_PARTY_NOTICES.md「美术素材」。
        SmallTitle(strings.creditsMascotSection)
        SettingsCard {
            PreferenceItem(
                title = strings.creditsMascotName,
                summary = strings.creditsMascotCopyright,
                icon = {
                    JiaoxiaoxiAvatar(Modifier.size(32.dp))
                    Spacer(Modifier.width(12.dp))
                }
            )
            ArrowPreference(
                title = strings.creditsBilibiliTitle,
                summary = "space.bilibili.com/3494379805215567",
                startAction = { SettingsIcon(Icons.Default.OpenInNew, cBlue) },
                onClick = { host.onOpenUrl("https://space.bilibili.com/3494379805215567") }
            )
        }
        Text(
            text = strings.creditsMascotNotice,
            style = DzhzTheme.type.note,
            color = DzhzTheme.colors.muted,
            modifier = Modifier.padding(horizontal = 32.dp, vertical = 6.dp)
        )
        SmallTitle(strings.creditsContributorsSection)
        SettingsCard {
            ArrowPreference(
                title = strings.creditsContributorsTitle,
                summary = null,
                startAction = { SettingsIcon(Icons.Default.OpenInNew, cBlue) },
                onClick = { host.onOpenUrl("https://github.com/xjtu-dzhz/dzhz/graphs/contributors") }
            )
        }
        SmallTitle(strings.creditsLicenseSection)
        SettingsCard {
            ArrowPreference(
                title = strings.appName,
                summary = "GPL-3.0",
                startAction = { SettingsIcon(Icons.Default.Description, cPurple) },
                onClick = { host.onOpenUrl("https://github.com/xjtu-dzhz/dzhz/blob/main/LICENSE") }
            )
            ArrowPreference(
                title = strings.creditsThirdPartyTitle,
                summary = strings.creditsThirdPartySummary,
                startAction = { SettingsIcon(Icons.Default.Description, cPurple) },
                onClick = { host.onOpenUrl("https://github.com/xjtu-dzhz/dzhz/blob/main/THIRD_PARTY_NOTICES.md") }
            )
        }
        SmallTitle(strings.creditsAckSection)
        SettingsCard {
            ArrowPreference(
                title = "XJTUToolBox by yan-xiaoo",
                summary = strings.creditsOssCommunitySummary,
                startAction = { SettingsIcon(Icons.Default.Info, cLime) },
                onClick = { host.onOpenUrl("https://github.com/yan-xiaoo/XJTUToolBox") }
            )
        }
        // 小游戏并入或参考的上游项目。完整的改动说明与许可证全文见仓库根目录的
        // THIRD_PARTY_NOTICES.md，这里只放跳转，避免在设置页里塞进几千字许可证。
        SmallTitle(strings.creditsGamesUpstreamSection)
        SettingsCard {
            ArrowPreference(
                title = "suika-game by moonfloof",
                summary = strings.creditsSuikaSummary,
                startAction = { SettingsIcon(Icons.Default.Info, cLime) },
                onClick = { host.onOpenUrl("https://github.com/moonfloof/suika-game") }
            )
            ArrowPreference(
                title = "Matter.js by liabru",
                summary = strings.creditsMatterSummary,
                startAction = { SettingsIcon(Icons.Default.Info, cLime) },
                onClick = { host.onOpenUrl("https://github.com/liabru/matter-js") }
            )
            ArrowPreference(
                title = "chinese-chess-fish-android by zfdang",
                summary = strings.creditsChessSummary,
                startAction = { SettingsIcon(Icons.Default.Info, cLime) },
                onClick = { host.onOpenUrl("https://github.com/zfdang/chinese-chess-fish-android") }
            )
            ArrowPreference(
                title = "Etoile by JoyinJoester",
                summary = strings.creditsEtoileSummary,
                startAction = { SettingsIcon(Icons.Default.Info, cLime) },
                onClick = { host.onOpenUrl("https://github.com/JoyinJoester/Etoile") }
            )
            ArrowPreference(
                title = "blackstone by haslam22",
                summary = strings.creditsBlackstoneSummary,
                startAction = { SettingsIcon(Icons.Default.Info, cLime) },
                onClick = { host.onOpenUrl("https://github.com/haslam22/blackstone") }
            )
        }
    }
}
