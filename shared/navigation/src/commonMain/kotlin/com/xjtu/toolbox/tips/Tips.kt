package com.xjtu.toolbox.tips

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.navigation.l10n.NavigationStrings
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.singletonState
import kotlin.time.Clock

enum class TipKind {
    FEATURE,
    LOOKS_LIKE_BUG,
    MEME;

    val label: String
        get() = when (this) {
            FEATURE -> NavigationStrings.current.tipKindFeature
            LOOKS_LIKE_BUG -> NavigationStrings.current.tipKindLooksLikeBug
            MEME -> NavigationStrings.current.tipKindMeme
        }
}

/**
 * 一条小贴士。[route] 非空时带「去试试」；[newcomer] 的装机头两周优先出（#458 新手引导并在这里）。
 * [agentSettings]：讲的是小岱设置页里的项，「去试试」进小岱页后直接打开设置（见 [com.xjtu.toolbox.nav.AgentSettingsRequest]）。
 */
data class Tip(
    val id: String,
    val kind: TipKind,
    val title: String,
    val body: String,
    val route: AppRoute? = null,
    val newcomer: Boolean = false,
    val agentSettings: Boolean = false,
    /** 只讲手机上的东西（悬浮球、小组件、录屏、内置浏览器……）：桌面与网页不出这一条。 */
    val androidOnly: Boolean = false,
) {
    /** [openableRouteIds] 为 null = 不筛（手机）；否则丢掉手机专属的，以及「去试试」打不开的。 */
    fun shownOn(openableRouteIds: Set<String>?, agentEnabled: Boolean = true): Boolean {
        if (!agentEnabled && route == AppRoute.Agent) return false
        return openableRouteIds == null || (!androidOnly && (route == null || route.id in openableRouteIds))
    }
}

/** 内置的小贴士（#460）。只写代码里核实过的行为；改了功能记得回来改这里。 */
object Tips {
    val all: List<Tip>
        get() {
            val s = NavigationStrings.current
            return listOf(
                Tip("home-search-inbox", TipKind.FEATURE, s.tipHomeSearchInboxTitle, s.tipHomeSearchInboxBody, AppRoute.Inbox, newcomer = true),
                Tip("bottom-tabs", TipKind.FEATURE, s.tipBottomTabsTitle, s.tipBottomTabsBody, AppRoute.Settings, newcomer = true, androidOnly = true),
                Tip("pidai-orb", TipKind.FEATURE, s.tipPidaiOrbTitle, s.tipPidaiOrbBody, AppRoute.Agent, newcomer = true, androidOnly = true),
                Tip("hero-appearance", TipKind.FEATURE, s.tipHeroAppearanceTitle, s.tipHeroAppearanceBody, newcomer = true),
                Tip("pidai-share", TipKind.FEATURE, s.tipPidaiShareTitle, s.tipPidaiShareBody, newcomer = true, androidOnly = true),
                Tip("widgets", TipKind.FEATURE, s.tipWidgetsTitle, s.tipWidgetsBody, newcomer = true, androidOnly = true),
                Tip("schedule-by-pidai", TipKind.FEATURE, s.tipScheduleByPidaiTitle, s.tipScheduleByPidaiBody, AppRoute.Agent, newcomer = true),
                Tip("qr-scan", TipKind.FEATURE, s.tipQrScanTitle, s.tipQrScanBody, AppRoute.QrScan, newcomer = true),
                Tip("pidai-interject", TipKind.FEATURE, s.tipPidaiInterjectTitle, s.tipPidaiInterjectBody, AppRoute.Agent),
                Tip("pidai-settings", TipKind.FEATURE, s.tipPidaiSettingsTitle, s.tipPidaiSettingsBody, AppRoute.Agent),
                Tip("notice-picks", TipKind.FEATURE, s.tipNoticePicksTitle, s.tipNoticePicksBody, AppRoute.Notification),
                Tip("seat-favorite", TipKind.FEATURE, s.tipSeatFavoriteTitle, s.tipSeatFavoriteBody, AppRoute.Library),
                Tip("home-edit", TipKind.FEATURE, s.tipHomeEditTitle, s.tipHomeEditBody),
                Tip("home-group-title", TipKind.FEATURE, s.tipHomeGroupTitleTitle, s.tipHomeGroupTitleBody),
                Tip("pidai-proactive", TipKind.FEATURE, s.tipPidaiProactiveTitle, s.tipPidaiProactiveBody, AppRoute.Agent, agentSettings = true, androidOnly = true),
                Tip("system-calendar", TipKind.FEATURE, s.tipSystemCalendarTitle, s.tipSystemCalendarBody, AppRoute.Schedule, androidOnly = true),
                Tip("card-bill", TipKind.FEATURE, s.tipCardBillTitle, s.tipCardBillBody, AppRoute.CampusCard),
                Tip("venue-captcha", TipKind.FEATURE, s.tipVenueCaptchaTitle, s.tipVenueCaptchaBody, AppRoute.Venue),
                Tip("activity-checkin", TipKind.FEATURE, s.tipActivityCheckinTitle, s.tipActivityCheckinBody, AppRoute.SsActivity),
                Tip("term-report", TipKind.FEATURE, s.tipTermReportTitle, s.tipTermReportBody, AppRoute.TermReport),
                Tip("schedule-match", TipKind.FEATURE, s.tipScheduleMatchTitle, s.tipScheduleMatchBody, AppRoute.Match),
                Tip("submit-homework", TipKind.FEATURE, s.tipSubmitHomeworkTitle, s.tipSubmitHomeworkBody, AppRoute.Lms()),
                Tip("school-links", TipKind.FEATURE, s.tipSchoolLinksTitle, s.tipSchoolLinksBody, AppRoute.SchoolLinks, androidOnly = true),
                Tip("school-links-clipboard", TipKind.FEATURE, s.tipSchoolLinksClipboardTitle, s.tipSchoolLinksClipboardBody, AppRoute.SchoolLinks, androidOnly = true),
                Tip("data-archive", TipKind.FEATURE, s.tipDataArchiveTitle, s.tipDataArchiveBody, AppRoute.Settings),
                Tip("paycode-recording", TipKind.LOOKS_LIKE_BUG, s.tipPaycodeRecordingTitle, s.tipPaycodeRecordingBody, androidOnly = true),
                Tip("paycode-brightness", TipKind.LOOKS_LIKE_BUG, s.tipPaycodeBrightnessTitle, s.tipPaycodeBrightnessBody, androidOnly = true),
                Tip("network-mode", TipKind.LOOKS_LIKE_BUG, s.tipNetworkModeTitle, s.tipNetworkModeBody, AppRoute.Settings),
                Tip("offline-cache", TipKind.LOOKS_LIKE_BUG, s.tipOfflineCacheTitle, s.tipOfflineCacheBody),
                Tip("android-12-14", TipKind.LOOKS_LIKE_BUG, s.tipAndroid1214Title, s.tipAndroid1214Body, androidOnly = true),
                Tip("browser-dark", TipKind.LOOKS_LIKE_BUG, s.tipBrowserDarkTitle, s.tipBrowserDarkBody, AppRoute.Settings, androidOnly = true),
                Tip("pidai-quiet", TipKind.LOOKS_LIKE_BUG, s.tipPidaiQuietTitle, s.tipPidaiQuietBody, AppRoute.Agent, agentSettings = true, androidOnly = true),
                Tip("pidai-combo", TipKind.MEME, s.tipPidaiComboTitle, s.tipPidaiComboBody),
                Tip("pidai-cast", TipKind.MEME, s.tipPidaiCastTitle, s.tipPidaiCastBody, AppRoute.Agent, agentSettings = true),
                Tip("pidai-nickname", TipKind.MEME, s.tipPidaiNicknameTitle, s.tipPidaiNicknameBody),
            )
        }
}

/**
 * 首页小贴士的状态：开关、关掉过的、第一次见到的日子。每天换一条，装机头两周先出新手向的。
 * 改动会 bump [revision]，首页和设置里的开关据此刷新。
 */
object TipsStore {
    private val store by lazy { keyValueStore("tips") }

    var revision by singletonState { mutableIntStateOf(0) }
        private set

    var enabled: Boolean
        get() = store.getBoolean(K_ENABLED, true)
        set(value) {
            store.putBoolean(K_ENABLED, value)
            revision++
        }

    /** ✕：这条不再出现，今天也不再补一条。 */
    fun dismiss(tip: Tip, nowMs: Long = Clock.System.now().toEpochMilliseconds()) {
        store.putStringSet(K_DISMISSED, dismissed() + tip.id)
        store.putString(K_QUIET_DAY, dayOf(nowMs).toString())
        revision++
    }

    /** 今天该出的那条；关了开关、今天刚关过一条、或全看完了返回 null。 */
    fun today(
        nowMs: Long = Clock.System.now().toEpochMilliseconds(),
        openableRouteIds: Set<String>? = null,
        agentEnabled: Boolean = true,
    ): Tip? {
        if (!enabled) return null
        val day = dayOf(nowMs)
        if (store.getString(K_QUIET_DAY)?.toLongOrNull() == day) return null
        val firstDay = store.getString(K_FIRST_DAY)?.toLongOrNull()
            ?: day.also { store.putString(K_FIRST_DAY, it.toString()) }
        val left = Tips.all.filter { it.id !in dismissed() && it.shownOn(openableRouteIds, agentEnabled) }
        val pool = left.filter { it.newcomer }.takeIf { day - firstDay < NEWCOMER_DAYS && it.isNotEmpty() } ?: left
        return pool.getOrNull(((day - firstDay) % pool.size.coerceAtLeast(1)).toInt())
    }

    val dismissedCount: Int get() = dismissed().size

    /** 把关掉过的都放回来。 */
    fun restore() {
        store.remove(K_DISMISSED)
        store.remove(K_QUIET_DAY)
        revision++
    }

    private fun dismissed(): Set<String> = store.getStringSet(K_DISMISSED).orEmpty()

    /** 北京时间的第几天。 */
    private fun dayOf(ms: Long): Long = (ms + BEIJING_OFFSET_MS) / DAY_MS

    private const val K_ENABLED = "enabled"
    private const val K_DISMISSED = "dismissed"
    private const val K_QUIET_DAY = "quiet_day"
    private const val K_FIRST_DAY = "first_day"
    private const val NEWCOMER_DAYS = 14
    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val BEIJING_OFFSET_MS = 8L * 60 * 60 * 1000
}
