package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.settings.SettingsStore
import kotlin.test.*

class MobileHomeStatusTest {
    @Test fun noAccountOrDemoNeverReadsSiteSessions() {
        for ((loggedIn, demo) in listOf(false to false, false to true, true to true)) {
            assertNull(mobileHomeStatus(loggedIn, true, SettingsStore.NETWORK_AUTO, true, false, demo = demo) {
                fail("private sessions must not be consulted")
            })
        }
    }

    @Test fun connectionLabelPrioritizesOfflineAndExplicitModesOverDetection() {
        fun label(
            network: Boolean? = true,
            mode: String = SettingsStore.NETWORK_AUTO,
            campus: Boolean? = null,
            all: Boolean = false,
        ): Pair<String, HomeTone> {
            val line = assertNotNull(mobileHomeStatus(true, network, mode, campus, all) { false })
            assertEquals("未连接", line.detail)
            return line.label to line.tone
        }
        assertEquals("无网络连接" to HomeTone.ALERT, label(false, SettingsStore.NETWORK_VPN, true))
        assertEquals("强制 WebVPN" to HomeTone.ACCENT, label(mode = SettingsStore.NETWORK_VPN, campus = true))
        assertEquals("强制直连" to HomeTone.NORMAL, label(mode = SettingsStore.NETWORK_DIRECT, campus = false, all = true))
        assertEquals("校园网" to HomeTone.NORMAL, label(campus = true, all = true))
        assertEquals("全经 WebVPN" to HomeTone.ACCENT, label(campus = false, all = true))
        assertEquals("非校园网" to HomeTone.ACCENT, label(campus = false))
        assertEquals("检测中" to HomeTone.MUTED, label(network = null))
    }

    @Test fun restoringAndAccountChangesKeepSummaryAndClickableRowsConsistent() {
        val reads = mutableListOf<LoginType>()
        fun status(connected: LoginType?, restoring: Boolean = false) = assertNotNull(
            mobileHomeStatus(true, true, SettingsStore.NETWORK_AUTO, false, false, restoring) {
                reads += it
                it == connected
            },
        )
        val first = status(LoginType.JWXT)
        assertEquals(LoginType.entries.toList(), reads.toList())
        assertEquals("1/${LoginType.entries.size} 就绪", first.detail)
        assertEquals(LoginType.entries.map { it.label }, first.subsystems.map { it.label })
        assertEquals(LoginType.JWXT.label, first.subsystems.single { it.ready }.label)
        assertEquals("连接中…", status(LoginType.JWXT, restoring = true).detail)
        assertEquals(LoginType.YWTB.label, status(LoginType.YWTB).subsystems.single { it.ready }.label)
        assertTrue(status(null).subsystems.none { it.ready })
    }
}
