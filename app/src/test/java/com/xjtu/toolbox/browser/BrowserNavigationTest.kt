package com.xjtu.toolbox.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserNavigationTest {
    @Test fun locationRequiresTheSameAllowedOriginAsTheCurrentPage() {
        val origin = "https://tyxylp.xjtu.edu.cn"
        val allowed = listOf(origin)
        assertTrue(browserLocationOriginAllowed(origin, "$origin:443/run", allowed, false))
        assertFalse(browserLocationOriginAllowed("$origin:8443", "$origin:8443/run", allowed, false))
        val http = origin.replace("https://", "http://")
        assertFalse(browserLocationOriginAllowed(http, "$http/run", allowed, false))
        assertFalse(browserLocationOriginAllowed(origin, "$origin:8443/run", allowed, false))
        assertFalse(browserLocationOriginAllowed("$origin:8443", "$origin/run", allowed, false))
        assertFalse(browserLocationOriginAllowed(origin, null, allowed, false))
        assertFalse(browserLocationOriginAllowed(origin, "$origin/run", emptyList(), false))
    }

    @Test fun locationSubdomainOptionDoesNotAllowCrossOriginFrames() {
        val allowed = listOf("https://example.org")
        val subdomain = "https://run.example.org"
        assertTrue(browserLocationOriginAllowed(subdomain, "$subdomain/run", allowed, true))
        assertFalse(browserLocationOriginAllowed(subdomain, "$subdomain/run", allowed, false))
        assertFalse(browserLocationOriginAllowed(subdomain, "https://example.org/run", allowed, true))
    }

    @Test fun campusAndNativeSessionEntriesRequireConfirmedCleanup() {
        listOf(
            "https://tyxylp.xjtu.edu.cn/",
            "https://login.xjtu.edu.cn/cas/login",
            "https://webvpn.xjtu.edu.cn/login",
            "https://xjtu.edu.cn/",
            "jwxt.xjtu.edu.cn/",
        ).forEach { url ->
            assertTrue(url, browserRequiresConfirmedStorage(url))
            assertTrue(url, browserRequiresConfirmedStorage("", thenUrl = url))
        }
        assertTrue(browserRequiresConfirmedStorage("https://example.org/", hasAccountSession = true))
        assertTrue(browserRequiresConfirmedStorage("", hasAccountSession = true))
        assertFalse(browserRequiresConfirmedStorage("https://example.org/"))
        assertFalse(browserRequiresConfirmedStorage("https://xjtu.edu.cn.example.org/"))
        assertFalse(browserRequiresConfirmedStorage("https://notxjtu.edu.cn/"))
        assertFalse(browserRequiresConfirmedStorage("https://example.org/?next=https://login.xjtu.edu.cn/"))
    }

    @Test fun paymentWaitsForAllAuthenticationHops() {
        assertTrue(isAuthHop("https://org.xjtu.edu.cn/openplatform/oauth/authorize?appId=1659"))
        assertTrue(isAuthHop("https://login.xjtu.edu.cn/cas/login?service=venue"))
        assertTrue(isAuthHop("http://202.117.17.144:8080/web/login/pre.html"))
        assertTrue(isAuthHop("http://202.117.17.144:8080/web/cas/oauth2url.html?code=temporary"))
        assertFalse(isAuthHop("http://202.117.17.144:8080/web/index.html"))
        assertFalse(isAuthHop("http://202.117.17.144:8080/web/pay/show.html?id=order"))
    }

    /** 各校内服务的登录入口与回调：后退要跳过，免得重放一次性凭据。 */
    @Test fun campusServiceAuthHops() {
        listOf(
            "https://webvpn.xjtu.edu.cn/login",
            "https://dzpz.xjtu.edu.cn/wui/cas-entrance.jsp?path=%2Fspa%2Fworkflow",
            "https://egc.xjtu.edu.cn/page/cas/receiveCas.html?version=SAFT_VERSION",
            "https://ncard.xjtu.edu.cn/berserker-auth/cas/redirect/xjtu?targetName=6",
            "http://housing2021.xjtu.edu.cn/appsys/xjtuCASLogin/mobileLogin?code=abc",
            "http://jdwxpt.xjtu.edu.cn/htwxAPP/OAuthPage?type=LKCX",
            "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/public/index.php/index/login/xjtuLogin",
            "https://wxjf.xjtu.edu.cn/login-indentify?code=abc&state=login2",
            "https://lcdp.xjtu.edu.cn/apaas/plug/server/login/callback/231249554826615811?code=abc",
            "https://gyyd.xjtu.edu.cn/h5/index.html?code=abc&state=1234",
            "https://reservation.xjtu.edu.cn/h5/?ticket=ST-1-abc",
        ).forEach { assertTrue(it, isAuthHop(it)) }
        listOf(
            "https://workflow.xjtu.edu.cn/fe/taskCenter/one/application?app_id=278",
            "https://kq.xjtu.edu.cn/mobile",
            "https://lms-h5.xjtu.edu.cn/home",
            "https://health.xjtu.edu.cn/homePage/index1",
            "https://ssn.xjtu.edu.cn/cems/index/mobile/pay",
            "https://heemuseum.xjtu.edu.cn/info/1005/1432.htm",
            "https://reservation.xjtu.edu.cn/h5/pages/index/homeCenter?serviceId=1",
            "https://www.example.com/castle/blog?code=promo",
        ).forEach { assertFalse(it, isAuthHop(it)) }
    }

    @Test fun sportsActionLinksNeverForwardLaunchCredentials() {
        val url = "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/index.html?" +
            "uid=synthetic&school_id=1&token=synthetic-token&sign=synthetic-sign&term_id=42#/pages/run/index"
        assertEquals(
            "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/index.html?term_id=42#/pages/run/index",
            browserActionUrl(url),
        )
        val ordinary = "https://example.com/page?token=not-a-sports-launch"
        assertEquals(ordinary, browserActionUrl(ordinary))
    }
}
