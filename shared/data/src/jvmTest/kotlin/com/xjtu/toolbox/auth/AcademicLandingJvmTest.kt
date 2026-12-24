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
            assertTrue(JwxtLogin.atSite(url(XJTULogin.JWXT_URL)))
            assertFalse(JwxtLogin.atSite(url("https://other.xjtu.edu.cn/?next=${XJTULogin.JWXT_URL}")))
        }
    }
}
