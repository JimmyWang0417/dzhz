package com.xjtu.toolbox.auth

import com.xjtu.toolbox.webvpn.WebVpnUtil
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AcademicLandingJvmTest {
    init { com.xjtu.toolbox.FakeCampusProxy.installFakeUpstreams() }

    @Test fun okHttpRecognizesTheSameDirectAndWrappedCallbacks() {
        val portal = "https://ywtb.xjtu.edu.cn/?ticket=synthetic"
        for (wrapped in listOf(false, true)) {
            fun url(target: String) = (if (wrapped) WebVpnUtil.getVpnUrl(target) else target).toHttpUrl()
            assertEquals("synthetic", YwtbLogin.landingTicket(url(portal)))
            assertNull(YwtbLogin.landingTicket(url(portal.replace("ywtb.", "other."))))
            assertNull(YwtbLogin.landingTicket(url("$portal&ticket=another")))
            // 只在约定的回调路径上提取唯一凭证，直连和网关执行相同检查。
            val path = "path=https%3A%2F%2Fywtb.xjtu.edu.cn%2Fmain.html%23%2FIndex"
            assertEquals("a.b", YwtbLogin.landingTicket(url("https://ywtb.xjtu.edu.cn/?$path&ticket=a.b")))
            for (tail in listOf("?$path&ticket=a.b&vpn-1=", "?$path&ticket=a.b#/Index", "main.html?ticket=a.b", "other/page?ticket=a.b", "?ticket=a.b&ticket=a.b")) {
                assertNull(tail, YwtbLogin.landingTicket(url("https://ywtb.xjtu.edu.cn/$tail")))
            }
            for (tail in listOf("index?token=a.b==&state=1", "index?x=1&token=a.b==", "mobile?token=a.b==")) {
                assertEquals(tail, "a.b==", JwappLogin.landingToken(url("http://jwapp.xjtu.edu.cn/app/$tail")))
            }
            for (tail in listOf("index/?token=a.b==", "index?token=a.b==#/")) {
                assertNull(tail, JwappLogin.landingToken(url("http://jwapp.xjtu.edu.cn/app/$tail")))
            }
            // 域名不对、明文、没有凭证的不放过
            assertNull(YwtbLogin.landingTicket(url("http://ywtb.xjtu.edu.cn/?ticket=a.b")))
            assertNull(JwappLogin.landingToken(url("http://evil.example.com/app/index?token=a.b")))
            assertNull(JwappLogin.landingToken(url("http://jwapp.xjtu.edu.cn/app/index?code=x")))
            // 日志里只有参数名
            val shape = landingShape(url("$portal&state=secret"))
            assertTrue(shape, "ticket" in shape && "state" in shape)
            assertFalse(shape, "synthetic" in shape || "secret" in shape)
            assertTrue(JwxtLogin.atSite(url(XJTULogin.JWXT_URL)))
            assertFalse(JwxtLogin.atSite(url("https://other.xjtu.edu.cn/?next=${XJTULogin.JWXT_URL}")))
        }
    }
}
