package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SiteLoginGateResult
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.main.SiteLoginHost
import com.xjtu.toolbox.settings.SettingsStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class MobileHomeTabTest {
    @BeforeTest
    fun setUp() {
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
    }

    @AfterTest
    fun tearDown() {
        AppLocale.overrideForTest(null)
    }
    private class Login(private val ready: Set<LoginType>) : SiteLoginHost {
        override val accountId = "A"
        override val hasCredentials = true
        override val sessionKey = Any()
        override val awaitingMfaInput = MutableStateFlow(false)
        override fun hasLogin(type: LoginType) = type in ready
        override fun siteLogin(type: LoginType) = CompletableDeferred(SiteLoginGateResult(null))
    }

    private fun status(
        hasNetwork: Boolean = true,
        mode: String = SettingsStore.NETWORK_AUTO,
        onCampus: Boolean? = true,
        viaWebVpn: Boolean = false,
        restoring: Boolean = false,
        ready: Set<LoginType> = emptySet(),
    ) = homeConnectionStatus(hasNetwork, mode, onCampus, viaWebVpn, restoring, Login(ready))

    @Test
    fun connectionLabelSaysHowNotOnlyWhere() {
        assertEquals("无网络连接" to HomeTone.ALERT, status(hasNetwork = false).let { it.label to it.tone })
        assertEquals("强制 WebVPN", status(mode = SettingsStore.NETWORK_VPN).label)
        assertEquals("强制直连", status(mode = SettingsStore.NETWORK_DIRECT, onCampus = false).label)
        assertEquals("校园网", status().label)
        assertEquals("全经 WebVPN", status(onCampus = false, viaWebVpn = true).label)
        assertEquals("非校园网", status(onCampus = false).label)
        assertEquals("检测中", status(onCampus = null).label)
    }

    @Test
    fun connectionDetailCountsReadySites() {
        val total = LoginType.entries.size
        assertEquals("未连接", status().detail)
        assertEquals("连接中…", status(restoring = true, ready = setOf(LoginType.JWXT)).detail)
        assertEquals("1/$total 就绪", status(ready = setOf(LoginType.JWXT)).detail)
        assertEquals(listOf(LoginType.JWXT.label), status(ready = setOf(LoginType.JWXT)).subsystems.filter { it.ready }.map { it.label })
    }

    @Test
    fun balanceWarnsByDaysLeftAndFallsBackToAmount() {
        fun card(balance: Float, rate: Float) = homeGlances(balance, rate, null).single()
        assertEquals(listOf("校园卡余额", "¥42.50", null), card(42.5f, 0f).let { listOf(it.label, it.value, it.caption) })
        assertEquals("余额不多了", card(30f, 0f).label)
        assertEquals(HomeTone.ALERT, card(60f, 30f).tone)
        assertEquals("撑不过 3 天", card(60f, 30f).caption)
        assertEquals("—", card(-1f, 0f).value)
    }

    @Test
    fun examAddsASecondCard() {
        val exam = homeGlances(50f, 0f, HomeStat("还有 3 天", "高等数学 · 14:00 主楼B201")).last()
        assertEquals(listOf("高等数学", "还有 3 天", "14:00 主楼B201"), listOf(exam.label, exam.value, exam.caption))
        assertEquals("下一场考试", homeGlances(50f, 0f, HomeStat("明天")).last().label)
    }
}
