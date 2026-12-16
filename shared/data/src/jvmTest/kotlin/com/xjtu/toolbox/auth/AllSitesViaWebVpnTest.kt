package com.xjtu.toolbox.auth

import com.xjtu.toolbox.webvpn.WebVpnUtil
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 实验开关「校外全部经 WebVPN」（[SessionManager.allSitesViaWebVpn]）：
 * 关着时钉死直连的站点永远绑直连 backend；开着时它们也跟随校内外模式，校外经网关、校内直连。
 */
class AllSitesViaWebVpnTest {

    // SessionManager and XJTULogin can initialize the process-wide client before site fixtures run.
    init { com.xjtu.toolbox.FakeCampusProxy.installFakeUpstreams() }

    private class Site(key: String, mustUseWebVpn: Boolean) : SiteSession(key, key, mustUseWebVpn) {
        override suspend fun runLogin(username: String, password: String, backendHint: SessionBackend?) = Unit
    }

    private fun managerWithSites(): Triple<SessionManager, Site, Site> {
        val mgr = SessionManager()
        mgr.reconfigureForAccount("_all_via_webvpn_test")
        val pinned = mgr.register(Site("pinned_direct", mustUseWebVpn = false))
        val follower = mgr.register(Site("follows_mode", mustUseWebVpn = true))
        return Triple(mgr, pinned, follower)
    }

    @Test
    fun `默认关：校外时钉死直连的站点仍走直连`() {
        val (mgr, pinned, follower) = managerWithSites()
        mgr.onNetworkChanged(AccessMode.WEBVPN)
        assertFalse(mgr.allSitesViaWebVpn)
        assertFalse(mgr.followsAccessMode(pinned))
        assertEquals(AccessMode.NORMAL, pinned.currentAccessMode)
        assertEquals(AccessMode.WEBVPN, follower.currentAccessMode)
    }

    @Test
    fun `打开后校外全部经网关，校内全部直连，关掉回到原样`() {
        val (mgr, pinned, follower) = managerWithSites()
        mgr.onNetworkChanged(AccessMode.WEBVPN)

        mgr.setAllSitesViaWebVpn(true)
        assertTrue(mgr.followsAccessMode(pinned))
        assertEquals("打开即重绑，不必等下一次判校内外", AccessMode.WEBVPN, pinned.currentAccessMode)
        assertEquals(AccessMode.WEBVPN, follower.currentAccessMode)

        mgr.onNetworkChanged(AccessMode.NORMAL)
        assertEquals(AccessMode.NORMAL, pinned.currentAccessMode)
        assertEquals(AccessMode.NORMAL, follower.currentAccessMode)

        mgr.onNetworkChanged(AccessMode.WEBVPN)
        assertEquals(AccessMode.WEBVPN, pinned.currentAccessMode)

        mgr.setAllSitesViaWebVpn(false)
        assertEquals(AccessMode.NORMAL, pinned.currentAccessMode)
        assertEquals("跟随模式的站点不受开关影响", AccessMode.WEBVPN, follower.currentAccessMode)
    }

    @Test
    fun `开关打开后才注册的站点同样绑到网关`() {
        val mgr = SessionManager()
        mgr.reconfigureForAccount("_all_via_webvpn_late")
        mgr.setAllSitesViaWebVpn(true)
        mgr.onNetworkChanged(AccessMode.WEBVPN)
        val late = mgr.register(Site("late_pinned", mustUseWebVpn = false))
        assertEquals(AccessMode.WEBVPN, late.currentAccessMode)
    }

    @Test
    fun `切账号重绑时沿用开关`() {
        val (mgr, pinned, _) = managerWithSites()
        mgr.setAllSitesViaWebVpn(true)
        mgr.onNetworkChanged(AccessMode.WEBVPN)
        mgr.reconfigureForAccount("_all_via_webvpn_other")
        assertEquals(AccessMode.WEBVPN, pinned.currentAccessMode)
    }

    @Test
    fun `originalHost 经网关时解出原站主机`() {
        val direct = "https://ss.xjtu.edu.cn/xsfw/sys/a/index.do".toHttpUrl()
        assertEquals("ss.xjtu.edu.cn", WebVpnUtil.originalHost(direct))
        val proxied = WebVpnUtil.getVpnUrl("https://ss.xjtu.edu.cn/xsfw/sys/a/index.do?x=1").toHttpUrl()
        assertEquals("webvpn.xjtu.edu.cn", proxied.host)
        assertEquals("ss.xjtu.edu.cn", WebVpnUtil.originalHost(proxied))
        // 网关自己的页面（登录页）不是代理地址：原样返回网关主机
        assertEquals("webvpn.xjtu.edu.cn", WebVpnUtil.originalHost("https://webvpn.xjtu.edu.cn/login".toHttpUrl()))
    }
}
