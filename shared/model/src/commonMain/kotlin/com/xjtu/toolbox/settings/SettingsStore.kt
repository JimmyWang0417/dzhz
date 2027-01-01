package com.xjtu.toolbox.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.singletonState

/** 首页功能区设置落盘后的进程内信号：设置页与首页各读一份，改完靠它一起重读。 */
object HomeLayoutRevision {
    var current by singletonState { mutableIntStateOf(0) }
        private set

    fun bump() {
        current++
    }
}

/** 主页设置抽屉此刻是否开着：首页据此停掉背后的持续动画，抽屉拖动与滚动才不卡。 */
object HomeSettingsOverlay {
    var open by singletonState { mutableStateOf(false) }
}

/** 设置页那些偏好的读写。 */
class SettingsStore(private val store: KeyValueStore = keyValueStore(APP_SETTINGS_FILE)) {
    /** A device-wide opt-out. A revision lets other SettingsStore instances observe edits. */
    var agentEnabled: Boolean
        get() = agentEnabledRevision.let { store.getBoolean("agent_enabled", true) }
        set(value) {
            if (agentEnabled == value) return
            store.putBoolean("agent_enabled", value)
            agentEnabledRevision++
        }

    /** 首页关心的那几句说不说。 */
    var homeCare: Boolean
        get() = homeCareRevision.let { store.getBoolean("home_care", true) }
        set(value) {
            store.putBoolean("home_care", value)
            homeCareRevision++
        }

    /** A voice request can only complete while the opt-out preference is unchanged. */
    val agentAvailabilityRevision: Int get() = agentEnabledRevision

    var hasReadEmptyRoomCdnTip: Boolean
        get() = store.getBoolean(KEY_EMPTY_ROOM_CDN_TIP, false)
        set(value) = store.putBoolean(KEY_EMPTY_ROOM_CDN_TIP, value)

    /** 宽屏的竖向导航停在右边；默认左边。 */
    var wideNavigationOnRight: Boolean
        get() = store.getBoolean(KEY_WIDE_NAVIGATION_ON_RIGHT, false)
        set(value) = store.putBoolean(KEY_WIDE_NAVIGATION_ON_RIGHT, value)

    var darkMode: String
        get() = store.getString(KEY_DARK_MODE) ?: DARK_MODE_SYSTEM
        set(value) = store.putString(KEY_DARK_MODE, value)

    /** 界面语言：[APP_LANGUAGE_SYSTEM] 跟随系统、[APP_LANGUAGE_ZH_CN] 简体中文、[APP_LANGUAGE_EN] English。 */
    var appLanguage: String
        get() = store.getString(KEY_APP_LANGUAGE) ?: APP_LANGUAGE_SYSTEM
        set(value) = store.putString(KEY_APP_LANGUAGE, value)

    /**
     * 简化光效：保留玻璃，去掉浮层光晕、投影和背景流动动画。默认关闭。
     * 以前选过「经典」风格的多半是图省电，那个风格没有了，读到旧值就替人打开这一项；只接一次，之后自己关掉不再动。旧存档导入进来也走这里。
     */
    var reducedEffects: Boolean
        get() {
            if (store.getString(KEY_NAV_BAR_STYLE) == NAV_STYLE_CLASSIC) {
                store.putString(KEY_NAV_BAR_STYLE, NAV_STYLE_FLOATING)
                store.putBoolean(KEY_REDUCED_EFFECTS, true)
            }
            return store.getBoolean(KEY_REDUCED_EFFECTS, false)
        }
        set(value) = store.putBoolean(KEY_REDUCED_EFFECTS, value)

    /**
     * 一镜到底（实验性）：手机支持金标联盟 SharedViewKit 时，卡片点开走系统级的共享元素转场（页面在独立窗口里）。
     * **默认关**：各家 ROM 实现参差（荣耀不裁圆角、进页面先是一块色块），一律用 App 自己的放大转场——
     * 标题飞行、小岱球交接、弹层从元素长出都只有它做得到。不支持的手机上开关置灰，也不起作用。
     */
    var seamlessTransition: Boolean
        get() = store.getBoolean(KEY_SEAMLESS_TRANSITION, false)
        set(value) = store.putBoolean(KEY_SEAMLESS_TRANSITION, value)

    /** 内置浏览器的网页跟随深色模式变暗（单个网站可在浏览器菜单里另行开关）。默认开启。 */
    var browserFollowDark: Boolean
        get() = store.getBoolean("browser_follow_dark", true)
        set(value) = store.putBoolean("browser_follow_dark", value)

    /** 跟随系统壁纸 / 调色盘动态取色（Material You / Monet）。默认关闭。 */
    var dynamicColor: Boolean
        get() = store.getBoolean(KEY_DYNAMIC_COLOR, false)
        set(value) = store.putBoolean(KEY_DYNAMIC_COLOR, value)

    /** 自定义主题色（浅色模式那一档）；空串表示未选择。保持独立，切换取色来源时保留上次选择。 */
    var customColorHex: String
        get() = normalizeThemeColor(store.getString("custom_color_hex").orEmpty())
        set(value) = store.putString("custom_color_hex", normalizeThemeColor(value))

    var customColorEnabled: Boolean
        get() = store.getBoolean("custom_color_enabled", false)
        set(value) = store.putBoolean("custom_color_enabled", value)

    /**
     * 浅色 / 深色各存一份自选主题色。没单独选过的那一档回退到旧键 [customColorHex]：
     * 老版本只存了一个色，升级后两档都该还是那个色，而不是深色突然跑回默认配色。
     */
    fun customColorHex(dark: Boolean): String =
        normalizeThemeColor(store.getString(if (dark) "custom_color_hex_dark" else "custom_color_hex_light").orEmpty())
            .ifEmpty { customColorHex }

    fun setCustomColorHex(dark: Boolean, value: String) =
        store.putString(if (dark) "custom_color_hex_dark" else "custom_color_hex_light", normalizeThemeColor(value))

    /** 主题实际采用的自选色（按当前明暗取那一档）：未启用自定义时为空串。 */
    fun themeSeedHex(dark: Boolean): String = if (customColorEnabled) customColorHex(dark) else ""

    /**
     * 默认启动 tab。**这里不翻译**：存的是哪一端的 id 就原样读出来 —— `:app` 的底栏格可以是任意一级功能的
     * 路由 id（`notification`、`library` ……），不是只有那五个规范化值，翻译在这里做会把这些值吃掉。
     *
     * 翻译在各端读的时候做：`:app` = `BottomBarTabs.defaultTab`（先认原样、再认规范化值），
     * 桌面 = `desktopStartTarget`，浏览器 = `webStartTarget`（都对 `TAB_KEY_*` 做映射，认不出退日程）。
     */
    var defaultTab: String
        get() = store.getString(KEY_DEFAULT_TAB) ?: TAB_COURSES
        set(value) = store.putString(KEY_DEFAULT_TAB, value)

    /** 底栏中间那几格的路由 id，逗号分隔；null = 没改过。解析见 `BottomBarTabs`。 */
    var bottomBar: String?
        get() = store.getString(KEY_BOTTOM_BAR)
        set(value) = store.putString(KEY_BOTTOM_BAR, value)
    var networkMode: String
        get() = store.getString(KEY_NETWORK_MODE) ?: NETWORK_AUTO
        set(value) = store.putString(KEY_NETWORK_MODE, value)

    /**
     * 实验：校外时原本钉死直连的站点（教务、校园卡、学堂、一网通办……）也经 WebVPN，
     * 整个 App 只用网关那一份统一认证会话。默认关闭。见 `SessionManager.allSitesViaWebVpn`。
     */
    var allSitesViaWebVpn: Boolean
        get() = store.getBoolean(KEY_ALL_SITES_VIA_WEBVPN, false)
        set(value) = store.putBoolean(KEY_ALL_SITES_VIA_WEBVPN, value)

    var showQuickActions: Boolean
        get() = store.getBoolean(KEY_SHOW_QUICK_ACTIONS, true)
        set(value) = store.putBoolean(KEY_SHOW_QUICK_ACTIONS, value)

    /**
     * 首页「翻译协作」横幅的关闭记录，值为 `<appVersion>|<语言 tag>`。
     * 升级 App 或切换语言后与当前组合对不上，横幅自动重新出现。
     */
    fun isTranslationBannerDismissed(appVersion: String, language: ResolvedLanguage): Boolean =
        store.getString(KEY_TRANSLATION_BANNER_DISMISSED) == translationBannerToken(appVersion, language)

    fun dismissTranslationBanner(appVersion: String, language: ResolvedLanguage) =
        store.putString(KEY_TRANSLATION_BANNER_DISMISSED, translationBannerToken(appVersion, language))

    private fun translationBannerToken(appVersion: String, language: ResolvedLanguage): String =
        "$appVersion|${language.tag}"

    /** 预览包（beta/dev）底部的频道横幅；stable 版没有横幅，此项无效果。 */
    var showChannelBanner: Boolean
        get() = store.getBoolean(KEY_SHOW_CHANNEL_BANNER, true)
        set(value) = store.putBoolean(KEY_SHOW_CHANNEL_BANNER, value)

    /** 用户置顶的常用功能（路由 id，按显示顺序）；null = 没编辑过，按使用频率挑。 */
    var pinnedQuickRoutes: List<String>?
        get() = store.getString("pinned_quick_routes")?.split('\n')?.filter { it.isNotBlank() }
        set(value) = store.putString("pinned_quick_routes", value?.joinToString("\n"))

    /** 选中的主题；空串 = 没选，App 原来的样子。 */
    var skinId: String
        get() = store.getString("skin_id").orEmpty()
        set(value) = store.putString("skin_id", value.ifEmpty { null })

    /** 选主题前「主题取色」用的是哪一项（`custom`、`system`、`wallpaper`），不用主题时换回去；空串 = 默认配色。 */
    var colorsBeforeSkin: String
        get() = store.getString("colors_before_skin").orEmpty()
        set(value) = store.putString("colors_before_skin", value.ifEmpty { null })

    /** 首页头图用主题自带的那张；用户自己再挑头图就关掉。 */
    var skinHero: Boolean
        get() = store.getBoolean("skin_hero", false)
        set(value) = store.putBoolean("skin_hero", value)

    /** 首页头卡外观；auto 保留随时间、主题和日程变化的默认效果。 */
    var heroBackground: String
        get() = store.getString("hero_background")?.takeIf { it in HERO_BACKGROUNDS } ?: "liquid"
        set(value) = store.putString("hero_background", value.takeIf { it in HERO_BACKGROUNDS } ?: "liquid")

    var heroPalette: String
        get() = store.getString("hero_palette")?.takeIf { it in HERO_PALETTES } ?: "auto"
        set(value) = store.putString("hero_palette", value.takeIf { it in HERO_PALETTES } ?: "auto")

    /**
     * 头卡「纯色」底色。**空串 = 没挑过，跟随主题色**（见 `HeroAppearance.solidColorOn`）：
     * 2026-11 维护者要求纯色模式默认就用主题色，而不是写死一个蓝。
     *
     * 以前这里兜底 `#2F7CFF`，把「没挑过」和「挑了个和主题色无关的蓝」压成同一个值，
     * 所以现在把「没挑过」如实存成空串。
     */
    var heroColorHex: String
        get() = normalizeThemeColor(store.getString("hero_color_hex").orEmpty())
        set(value) = store.putString("hero_color_hex", normalizeThemeColor(value))

    /** 浅色 / 深色各存一份自选色；没单独选过的那一档回退到旧键。空串 = 跟随主题色。 */
    fun heroColorHex(dark: Boolean): String =
        normalizeThemeColor(store.getString(if (dark) "hero_color_hex_dark" else "hero_color_hex_light").orEmpty())
            .ifEmpty { heroColorHex }

    fun setHeroColorHex(dark: Boolean, value: String) =
        store.putString(if (dark) "hero_color_hex_dark" else "hero_color_hex_light", normalizeThemeColor(value))

    var heroMotion: String
        get() = store.getString("hero_motion")?.takeIf { it in HERO_MOTIONS } ?: "auto"
        set(value) = store.putString("hero_motion", value.takeIf { it in HERO_MOTIONS } ?: "auto")

    /** -1 每天自动换形状，其余值固定形状。 */
    var heroSeed: Int
        get() = store.getInt("hero_seed", -1).coerceIn(-1, 9999)
        set(value) = store.putInt("hero_seed", value.coerceIn(-1, 9999))

    /** 自定义背景：裁好的图片（WebP）的 Base64；空串 = 还没选图。 */
    var heroImageData: String
        get() = store.getString("hero_image_data").orEmpty()
        set(value) = store.putString("hero_image_data", value.ifEmpty { null })

    /** 自定义背景的模糊半径（dp），0 = 不模糊。 */
    var heroImageBlur: Int
        get() = store.getInt("hero_image_blur", HERO_IMAGE_BLUR_MIN)
            .coerceIn(HERO_IMAGE_BLUR_MIN, HERO_IMAGE_BLUR_MAX)
        set(value) = store.putInt("hero_image_blur", value.coerceIn(HERO_IMAGE_BLUR_MIN, HERO_IMAGE_BLUR_MAX))

    /** 自定义背景的亮度（百分比，20..100）；100 = 原图，越小越暗。 */
    var heroImageBrightness: Int
        get() = store.getInt("hero_image_brightness", HERO_IMAGE_BRIGHTNESS_MAX)
            .coerceIn(HERO_IMAGE_BRIGHTNESS_MIN, HERO_IMAGE_BRIGHTNESS_MAX)
        set(value) = store.putInt("hero_image_brightness", value.coerceIn(HERO_IMAGE_BRIGHTNESS_MIN, HERO_IMAGE_BRIGHTNESS_MAX))

    /**
     * 首页功能区用哪一套：`classic` = 经典分类卡（回落），`cards` = 卡片组（合并了原「小组件」那套
     * 能力的唯一现代实现）。
     *
     * 老存档里的 `widgets`（dev 上那套小组件）**没有独立选项了**：它已经并进卡片组，读到就当成
     * `cards`，升级后用户看到的是合并后的新实现；没设置过的也按 `cards` 走。
     */
    var homeLayout: String
        get() = when (store.getString("home_layout")) {
            HOME_LAYOUT_CLASSIC -> HOME_LAYOUT_CLASSIC
            else -> HOME_LAYOUT_CARDS
        }
        set(value) = store.putString("home_layout", value.takeIf { it in HOME_LAYOUTS } ?: HOME_LAYOUT_CARDS)


    var homeBackground: String
        get() = store.getString("home_background") ?: when {
            store.getString("home_widget_material") == WIDGET_MATERIAL_PAPER -> "solid"
            homeWallpaperImage.isNotEmpty() -> "image"
            else -> "solid"
        }
        set(value) = store.putString("home_background", value)

    /** 允许其他页面复用首页背景图。 */
    var shareHomeWallpaper: Boolean
        get() = store.getBoolean("share_home_wallpaper", false)
        set(value) = store.putBoolean("share_home_wallpaper", value)

    var colorFromHomeWallpaper: Boolean
        get() = store.getBoolean("color_from_home_wallpaper", false)
        set(value) = store.putBoolean("color_from_home_wallpaper", value)

    /** 首页自定义背景，WebP Base64。 */
    var homeWallpaperImage: String
        get() = store.getString("home_wallpaper_image").orEmpty()
        set(value) = store.putString("home_wallpaper_image", value.ifEmpty { null })

    /**
     * 首页背景图的模糊半径，取值范围同首页大卡的自定义背景。
     *
     * 糊到 [HOME_WALLPAPER_BLUR_HIDES_GLASS] 及以上时，卡片上的模糊与折射就看不出差别了，
     * 那时卡片退成薄色玻璃（见那个常量的说明）——这里只负责存值，判定在渲染与设置面板。
     *
     * 原来还有一条「亮度」（键 `home_wallpaper_brightness`）：那**功能整个删掉了**（2026-11），
     * 键不再读也不再写，壁纸按原图铺。自定义壁纸的明暗交给「背景不透明度」那条滑条调
     * （往下拨就把主题底色盖回去）——亮度与它调的是同一件事，两条一起拨只会互相抵消。
     */
    var homeWallpaperBlur: Int
        get() = store.getInt("home_wallpaper_blur", HERO_IMAGE_BLUR_MIN).coerceIn(HERO_IMAGE_BLUR_MIN, HERO_IMAGE_BLUR_MAX)
        set(value) = store.putInt("home_wallpaper_blur", value.coerceIn(HERO_IMAGE_BLUR_MIN, HERO_IMAGE_BLUR_MAX))

    /** 课表格子上叠考勤角标。 */
    var scheduleAttendanceBadge: Boolean
        get() = store.getBoolean(KEY_SCHEDULE_ATTENDANCE_BADGE, true)
        set(value) = store.putBoolean(KEY_SCHEDULE_ATTENDANCE_BADGE, value)

    /** 进日程页默认停在周视图（#610）；关着时默认是「今日」。 */
    var scheduleOpenWeekView: Boolean
        get() = store.getBoolean(KEY_SCHEDULE_OPEN_WEEK_VIEW, false)
        set(value) = store.putBoolean(KEY_SCHEDULE_OPEN_WEEK_VIEW, value)

    /** 桌面 / 网页是否同意过当前版本的用户协议（版本号与 `:app` 的 `CredentialStore.CURRENT_EULA_VERSION` 同步）。 */
    var eulaAccepted: Boolean
        get() = acceptedEulaVersion >= EULA_VERSION
        set(value) = store.putInt(KEY_EULA_VERSION, if (value) EULA_VERSION else 0)

    internal val hasAcceptedAnyEula: Boolean
        get() = acceptedEulaVersion > 0

    private val acceptedEulaVersion: Int
        get() = store.getInt(KEY_EULA_VERSION, 0)

    /** 当前学期课表从哪个系统拉，取值见 `ScheduleSource.key`。 */
    var scheduleSource: String
        get() {
            val value = store.getString(KEY_SCHEDULE_SOURCE) ?: return SCHEDULE_SOURCE_JWXT
            // 考勤源以前存成 "bkkq"：读到就改写成现在的值，不然这些用户会悄悄落回教务
            if (value == "bkkq") return SCHEDULE_SOURCE_ATTENDANCE.also { scheduleSource = it }
            return value
        }
        set(value) = store.putString(KEY_SCHEDULE_SOURCE, value)

    companion object {
        private var agentEnabledRevision by singletonState { mutableIntStateOf(0) }
        private var homeCareRevision by singletonState { mutableIntStateOf(0) }

        private val HERO_BACKGROUNDS = setOf("liquid", "solid", "forest", "pixel", "custom", "none")
        private val HERO_PALETTES = setOf("auto", "midnight", "orchid", "blossom", "lagoon", "honey", "custom")
        private val HERO_MOTIONS = setOf("auto", "gentle", "flowing", "lively", "still")
        fun normalizeThemeColor(value: String): String {
            val hex = value.trim().removePrefix("#")
            if (hex.length !in listOf(3, 6) || !hex.all { it in "0123456789abcdefABCDEF" }) return ""
            return "#" + (if (hex.length == 3) hex.map { "$it$it" }.joinToString("") else hex).uppercase()
        }
        /** 非敏感的应用设置（外观、协议、更新……），普通 SharedPreferences。 */
        const val APP_SETTINGS_FILE = "app_settings"
        private const val KEY_WIDE_NAVIGATION_ON_RIGHT = "wide_navigation_on_right"
        private const val KEY_EMPTY_ROOM_CDN_TIP = "empty_room_cdn_tip"
        const val HOME_LAYOUT_CLASSIC = "classic"
        const val HOME_LAYOUT_CARDS = "cards"

        /** 合法的首页布局取值（写盘校验用）；老存档里的 `widgets` 等其他值读出来都当 [HOME_LAYOUT_CARDS]。 */
        val HOME_LAYOUTS = setOf(HOME_LAYOUT_CLASSIC, HOME_LAYOUT_CARDS)
        const val WIDGET_MATERIAL_PAPER = "paper"

        const val HERO_IMAGE_BLUR_MIN = 0
        const val HERO_IMAGE_BLUR_MAX = 10

        /**
         * 背景图实际糊到这个半径（dp）及以上，卡片上的**模糊与折射就都看不出差别**了
         * （2026-11 维护者给的阈值）。「实际」含层级加的那部分：压栈打开的页至少已糊 7dp，
         * 卡片在那里一律不采样。判定见 `wallpaperGlassHasDetail`。
         *
         * 模糊是真高斯，半径翻倍等于细节对折再对折：到 5dp 时壁纸已经是一片色块，卡片再采它一遍
         * 糊出来的和「薄色底」几乎分不出，折射折的也是同一片色块——但这两层是全页最贵的
         * （每张卡一次离屏位移采样）。所以此时按「纯色 / 渐变背景」那套处理：
         * 不录卡片那层、不模糊、不折射，只留活力 / 高光 / 轮廓 / 投影。
         *
         * 注意这**不是**把用户的折射开关改成关：开关照原样显示、只是置灰（见主页设置），
         * 换回不糊的图片或把模糊调小就立刻恢复。
         */
        const val HOME_WALLPAPER_BLUR_HIDES_GLASS = 5
        const val HERO_IMAGE_BRIGHTNESS_MIN = 20
        const val HERO_IMAGE_BRIGHTNESS_MAX = 100

        private const val KEY_NAV_BAR_STYLE = "nav_bar_style"
        private const val KEY_REDUCED_EFFECTS = "reduced_effects"
        private const val KEY_SEAMLESS_TRANSITION = "seamless_transition"
        private const val KEY_DARK_MODE = "dark_mode"
        const val KEY_APP_LANGUAGE = "app_language"
        private const val KEY_DYNAMIC_COLOR = "dynamic_color"
        private const val KEY_DEFAULT_TAB = "default_tab"
        private const val KEY_BOTTOM_BAR = "bottom_bar_tabs"
        private const val KEY_NETWORK_MODE = "network_mode"
        private const val KEY_ALL_SITES_VIA_WEBVPN = "network_all_sites_via_webvpn"
        private const val KEY_SHOW_QUICK_ACTIONS = "show_quick_actions"
        private const val KEY_SHOW_CHANNEL_BANNER = "show_channel_banner"
        const val KEY_TRANSLATION_BANNER_DISMISSED = "translation_banner_dismissed"
        private const val KEY_SCHEDULE_ATTENDANCE_BADGE = "schedule_attendance_badge"
        private const val KEY_SCHEDULE_OPEN_WEEK_VIEW = "schedule_open_week_view"
        private const val KEY_EULA_VERSION = "eula_accepted_version"
        const val EULA_VERSION = 4
        private const val KEY_SCHEDULE_SOURCE = "schedule_source"

        const val SCHEDULE_SOURCE_JWXT = "jwxt"

        const val SCHEDULE_SOURCE_ATTENDANCE = "attendance"

        /** 智慧教室平台；和旧版存的值一致，以前选过它的用户升级后直接生效。 */
        const val SCHEDULE_SOURCE_JS = "js"
        const val NAV_STYLE_FLOATING = "floating"
        const val NAV_STYLE_CLASSIC = "classic"
        const val DARK_MODE_SYSTEM = "system"
        const val DARK_MODE_LIGHT = "light"
        const val DARK_MODE_DARK = "dark"
        const val APP_LANGUAGE_SYSTEM = "system"
        const val APP_LANGUAGE_ZH_CN = "zh-CN"
        const val APP_LANGUAGE_EN = "en"
        const val THEME_CARD = "card"
        const val THEME_ICON = "icon"
        const val TAB_HOME = "HOME"
        const val TAB_COURSES = "COURSES"
        const val TAB_PIDAI = "PIDAI"
        const val TAB_TOOLS = "TOOLS"
        const val TAB_PROFILE = "PROFILE"
        const val MAX_PINNED_QUICK_ROUTES = 8

        /** 规范化落点：与任何一端的 tab id 都无关，各端自己映射（见 [defaultTab]）。 */
        const val TAB_KEY_HOME = "home"
        const val TAB_KEY_SCHEDULE = "schedule"
        const val TAB_KEY_AGENT = "agent"
        const val TAB_KEY_SERVICES = "services"
        const val TAB_KEY_PROFILE = "profile"

        /** 规范值全集，顺序 = 设置页「默认启动 Tab」那五格。 */
        val DEFAULT_TAB_KEYS = listOf(
            TAB_KEY_HOME,
            TAB_KEY_SCHEDULE,
            TAB_KEY_AGENT,
            TAB_KEY_SERVICES,
            TAB_KEY_PROFILE,
        )

        /** 没设过 / 认不出来时落到哪：日程（与 `:app` 一直以来的默认一致：课表是最常用的那一屏）。 */
        const val TAB_KEY_DEFAULT = TAB_KEY_SCHEDULE

        /**
         * 任何写法 → 规范值。
         *
         * 认得出：规范值本身（大小写不敏感）、老写法 `HOME/COURSES/PIDAI/TOOLS/PROFILE`；
         * 认不出（手工改过的文件、将来删掉的那一格）：退 [TAB_KEY_DEFAULT]——不抛、也不把脏值留在设置里。
         */
        fun normalizeDefaultTab(raw: String?): String = when (raw?.trim()?.lowercase()) {
            TAB_KEY_HOME -> TAB_KEY_HOME
            TAB_KEY_SCHEDULE, "courses" -> TAB_KEY_SCHEDULE
            TAB_KEY_AGENT, "pidai" -> TAB_KEY_AGENT
            TAB_KEY_SERVICES, "tools" -> TAB_KEY_SERVICES
            TAB_KEY_PROFILE -> TAB_KEY_PROFILE
            else -> TAB_KEY_DEFAULT
        }

        const val NETWORK_AUTO = "auto"
        const val NETWORK_DIRECT = "direct"
        const val NETWORK_VPN = "vpn"
    }
}
