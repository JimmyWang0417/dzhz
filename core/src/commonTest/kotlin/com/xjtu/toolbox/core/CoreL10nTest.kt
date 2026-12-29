package com.xjtu.toolbox.core

import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SiteLoginGateResult
import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.demo.DEMO_UNAVAILABLE
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.home.homeConnectionStatus
import com.xjtu.toolbox.home.homeGlances
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.L10nTbdMarkers
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.main.BarTab
import com.xjtu.toolbox.main.BottomTab
import com.xjtu.toolbox.main.SiteLoginHost
import com.xjtu.toolbox.main.pidaiPageTitle
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.plugin.PluginManifest
import com.xjtu.toolbox.plugin.PluginRecord
import com.xjtu.toolbox.plugin.pluginServices
import com.xjtu.toolbox.settings.SettingsStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CoreL10nTest {
    @AfterTest
    fun tearDown() {
        AppLocale.overrideForTest(null)
    }

    private class FakeLoginHost : SiteLoginHost {
        override val accountId = "A"
        override val hasCredentials = true
        override val sessionKey = Any()
        override val awaitingMfaInput = MutableStateFlow(false)
        override fun hasLogin(type: LoginType) = type == LoginType.JWXT
        override fun siteLogin(type: LoginType) = CompletableDeferred(SiteLoginGateResult(null))
    }

    @Test
    fun switchesBetweenZhAndEnForShellLabelsAndMessages() {
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
        val zh = CoreStrings.current
        assertEquals("演示模式下该功能暂不可用", DEMO_UNAVAILABLE)
        assertEquals("首页", BottomTab.HOME.label)
        assertEquals("日程", BottomTab.COURSES.label)
        assertEquals("我的", BottomTab.PROFILE.label)
        assertEquals("消息", pidaiPageTitle(AppRoute.Inbox) { null })
        assertEquals("登录「教务系统」需要短信验证码", zh.mfaSummary("教务系统"))
        assertEquals("校园网", homeConnectionStatus(true, SettingsStore.NETWORK_AUTO, true, false, false, FakeLoginHost()).label)
        assertEquals("约够 5 天", homeGlances(100f, 20f, null).single().caption)

        AppLocale.overrideForTest(ResolvedLanguage.EN)
        val en = CoreStrings.current
        assertEquals("This feature is unavailable in demo mode", DEMO_UNAVAILABLE)
        assertEquals("Home", BottomTab.HOME.label)
        assertEquals("Schedule", BottomTab.COURSES.label)
        assertEquals("Me", BottomTab.PROFILE.label)
        assertTrue("Xiaodai" in BottomTab.PIDAI.label)
        assertTrue("Study Support" in BottomTab.TOOLS.label)
        assertTrue("Zhongying" in en.zyxfTitle)
        assertEquals("Inbox", pidaiPageTitle(AppRoute.Inbox) { null })
        assertEquals("SMS verification code required to sign in to JWXT", en.mfaSummary("JWXT"))
        assertEquals("Campus Wi-Fi", homeConnectionStatus(true, SettingsStore.NETWORK_AUTO, true, false, false, FakeLoginHost()).label)
        assertEquals("~5 days left", homeGlances(100f, 20f, HomeStat("Tomorrow")).first().caption)
    }

    @Test
    fun barTabLabelFollowsActiveLanguageWithoutRecreation() {
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
        val bar = BarTab.barOf(listOf(BottomTab.HOME.name, BottomTab.COURSES.name, BottomTab.PROFILE.name))
        assertEquals(listOf("首页", "日程", "我的"), bar.map { it.label })

        AppLocale.overrideForTest(ResolvedLanguage.EN)
        assertEquals(listOf("Home", "Schedule", "Me"), bar.map { it.label })
    }

    @Test
    fun pluginServicesAndFriendlyErrorFollowLanguage() {
        val record = PluginRecord(
            id = "demo.web",
            versionCode = 1,
            versionName = "1.0",
            manifest = PluginManifest(id = "demo.web", name = "Demo", versionCode = 1, type = "web"),
        )
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
        assertEquals("网页插件", pluginServices(listOf(record)).single().subtitle)

        AppLocale.overrideForTest(ResolvedLanguage.EN)
        assertEquals("Web Plugin", pluginServices(listOf(record)).single().subtitle)

        val err = FriendlyError.uiText(RuntimeException("boom")) { CoreStrings.of(it).mfaActionFetchPhone }
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
        assertTrue("获取验证手机号失败" in err.resolve())
        AppLocale.overrideForTest(ResolvedLanguage.EN)
        assertTrue("Failed to fetch verification phone number" in err.resolve())
    }

    @Test
    fun tbdEntriesAreTrackedPerLanguage() {
        assertEquals(0, CoreStrings.tbdCount(ResolvedLanguage.ZH_CN))
        val en = CoreStrings.of(ResolvedLanguage.EN)
        val marked = listOf(
            en.devAddDemoConfirmSummary,
            en.tabPidai,
            en.pluginsStatusEnabledTools,
            en.pluginsAccessToolsCount(2),
            en.pluginsUpdateAppFirst,
            en.pluginsEnableDefault,
            en.pluginAllowAgentTitle,
            en.pluginsNoPagesSub,
            en.pluginsAccessOnInstallSub,
            en.pluginsRestartBody("demo"),
        )
        marked.forEach { assertTrue(L10nTbdMarkers.containsTbdMarkers(it), it) }
        assertEquals(marked.size, CoreStrings.tbdCount(ResolvedLanguage.EN))
    }
}
