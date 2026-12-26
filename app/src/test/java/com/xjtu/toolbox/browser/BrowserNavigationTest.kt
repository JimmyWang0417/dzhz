package com.xjtu.toolbox.browser

import com.xjtu.toolbox.fitness.SportsRunWeb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserNavigationTest {
    @Test fun refusedPostKeepsTheOldLayoutUntilTheNextQuery() {
        val page = "https://jwxt.xjtu.edu.cn/results"
        val mode = BrowserDesktopMode(com.xjtu.toolbox.webvpn.WebVpnUtil)
        val reload = DesktopReloadState()
        assertNull(reload.onFormResubmission()) // 普通刷新
        for (previous in listOf(true, false)) {
            assertEquals(previous, mode.choice(page))
            assertTrue(mode.toggle(page))
            reload.begin(previous)
            assertNull(reload.queryHint)
            val requested = if (previous) "手机版" else "桌面版"
            assertTrue(reload.onFormResubmission().orEmpty().contains(requested))
            assertTrue(reload.pending)
            assertEquals(previous, reload.displayed(mode.choice(page)))
            assertNull(reload.displayed(null)) // 不覆盖认证页的菜单限制
            reload.onPageStarted()
            assertEquals(!previous, reload.displayed(mode.choice(page)))
            assertFalse(reload.pending)
            assertNull(reload.queryHint)
        }
    }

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

    @Test fun controlledRunNavigationRequiresTheActiveAccountAndExactHttpsOrigin() {
        var current = true
        val policy = BrowserSitePolicy(allowsNavigation = SportsRunWeb::allows, active = { current })
        val origin = SportsRunWeb.ORIGIN
        assertTrue(policy.permits("$origin:443/#/pages/run/index"))
        for (url in listOf("$origin:8443/", "http://${SportsRunWeb.HOST}/", "$origin.example.org/",
            "https://webvpn.xjtu.edu.cn/login", "intent://open", "https://user@${SportsRunWeb.HOST}/")) {
            assertFalse(url, policy.permits(url))
        }
        current = false
        assertFalse(policy.permits("$origin/"))
    }

    @Test fun sportsWebEntryCannotForwardItsFragmentCredentials() {
        val entry = SportsRunWeb.entry(mapOf(
            "uid" to "test", "token" to "test&secret", "school_id" to "school", "term_id" to "term",
            "student_num" to "student", "card_id" to "card", "user_type" to "2",
        ))
        assertEquals(entry.substringBefore('?'), browserActionUrl(entry))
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

    /** 「网站导航」入口（#1020）：只有 xjtu-links 自己的页面算，子域放行、近似域名一概不认。 */
    @Test fun xjtuLinksNavigationIsRecognized() {
        listOf(
            "https://xjtu-links.com/",
            "https://xjtu-links.com/#/campus",
            "http://xjtu-links.com/",
            "https://www.xjtu-links.com/",
            "xjtu-links.com",
        ).forEach { assertTrue(it, isXjtuLinksNavigation(it)) }
        listOf(
            "",
            "https://xjtu-links.com.example.org/",
            "https://not-xjtu-links.com/",
            "https://example.org/?next=https://xjtu-links.com/",
            "https://xjtu.edu.cn/",
        ).forEach { assertFalse(it, isXjtuLinksNavigation(it)) }
    }

    /** 补新统一认证只对校内地址做：外链、近似域名、校内 IP 都不碰。 */
    @Test fun campusWebTargetsAreXjtuHostsOnly() {
        listOf(
            "https://xjtu.edu.cn/",
            "https://ywtb.xjtu.edu.cn/dataService/H5/pc/index.html",
            "https://webvpn.xjtu.edu.cn/https/77726476706e69737468656265737421e7e056d234336155700b8ee29e/site/",
            "https://login.xjtu.edu.cn/cas/login?service=https%3A%2F%2Fywtb.xjtu.edu.cn%2F",
            "http://housing2021.xjtu.edu.cn/appsys/index.html",
        ).forEach { assertTrue(it, isCampusWebTarget(it)) }
        listOf(
            "",
            "https://xjtu.edu.cn.example.org/",
            "https://notxjtu.edu.cn/",
            "https://www.yuketang.cn/",
            "https://github.com/xjtu-dzhz/dzhz",
            "https://47.99.48.177/",
            "weixin://dl/business",
        ).forEach { assertFalse(it, isCampusWebTarget(it)) }
    }

    /** 只有「从网站导航点向校内站点」这一跳要先等统一认证补新；外链、站内后续跳转都不等。 */
    @Test fun campusClicksFromLinksPageWaitForWarmUp() {
        assertTrue(needsCampusWarmUp("https://xjtu-links.com/", "https://ywtb.xjtu.edu.cn/dataService/H5/pc/index.html"))
        assertTrue(needsCampusWarmUp("https://xjtu-links.com/", "https://webvpn.xjtu.edu.cn/https/77726476706e69737468656265737421/site/"))
        assertFalse(needsCampusWarmUp("https://xjtu-links.com/", "https://github.com/xjtu-dzhz/dzhz"))
        assertFalse(needsCampusWarmUp("https://ywtb.xjtu.edu.cn/", "https://ywtb.xjtu.edu.cn/x"))
        assertFalse(needsCampusWarmUp(null, "https://ywtb.xjtu.edu.cn/x"))
        assertFalse(needsCampusWarmUp("https://example.org/", "https://ywtb.xjtu.edu.cn/x"))
    }

    /** 校外走网关（#1015）时，导航页点开的校内直连地址要换成网关地址；外链、已经是网关地址都不动。 */
    @Test fun deferredEntryChoosesGatewayOnlyAfterWarmUp() {
        val direct = "https://rg.lib.xjtu.edu.cn/seat?id=3#floor"
        val gateway = campusLoadTarget(direct, viaGateway = true)
        assertTrue(gateway.startsWith("https://webvpn.xjtu.edu.cn/"))
        val fromGateway = browserEntryUrl(direct, viaGateway = true, deferred = true)
        assertEquals(direct, campusLoadTarget(fromGateway, viaGateway = false))
        val fromDirect = browserEntryUrl(direct, viaGateway = false, deferred = true)
        assertEquals(gateway, campusLoadTarget(fromDirect, viaGateway = true))
        assertEquals(gateway, browserEntryUrl(direct, viaGateway = true, deferred = false))
        assertEquals(gateway, browserEntryUrl(gateway, viaGateway = false, deferred = true))
    }

    @Test fun campusLoadTargetFollowsCurrentBackend() {
        val direct = "https://ywtb.xjtu.edu.cn/dataService/H5/pc/index.html"
        val proxied = campusLoadTarget(direct, viaGateway = true)
        assertTrue(proxied, proxied.startsWith("https://webvpn.xjtu.edu.cn/https/"))
        assertEquals(proxied, campusLoadTarget(proxied, viaGateway = true))
        assertEquals(direct, campusLoadTarget(direct, viaGateway = false))
        // 网关自己的页面不能再套一层代理
        val gatewayLogin = "https://webvpn.xjtu.edu.cn/login?cas_login=true"
        assertEquals(gatewayLogin, campusLoadTarget(gatewayLogin, viaGateway = true))
        val external = "https://github.com/xjtu-dzhz/dzhz"
        assertEquals(external, campusLoadTarget(external, viaGateway = true))
    }
}
