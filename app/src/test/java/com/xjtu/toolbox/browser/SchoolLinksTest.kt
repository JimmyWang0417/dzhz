package com.xjtu.toolbox.browser

import android.content.Intent
import android.app.Application
import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 学校链接接管（#1056）的逻辑：域名白名单、输入解析、系统设置 Intent 链、授权状态归纳、错误页文案、cookie 注入范围。
 * 用 Robolectric 只为让 `Intent` / `Uri` / `Settings` 常量真跑起来（纯 JVM 单测里它们是未实现的桩）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35], application = Application::class)
class SchoolLinksTest {
    // ── 域名白名单 ──

    @Test fun schoolHostWhitelistAcceptsRootAndSubdomainsOnly() {
        listOf("xjtu.edu.cn", "jwxt.xjtu.edu.cn", "a.b.xjtu.edu.cn", "XJTU.EDU.CN", "Jwxt.Xjtu.Edu.Cn", "jwxt.xjtu.edu.cn.").forEach {
            assertTrue(it, isSchoolHost(it))
        }
        listOf(
            "", " ", null, "edu.cn", "xjtu.edu", "notxjtu.edu.cn", "evilxjtu.edu.cn",
            "xjtu.edu.cn.evil.com", "jwxt.xjtu.edu.cn.evil.com", "xjtu.edu.cn@evil.com",
            "jwxt.xjtu.edu.cn:8080", "202.117.17.144", "example.com",
        ).forEach { assertFalse(it.toString(), isSchoolHost(it)) }
    }

    @Test fun schoolLinkTargetAcceptsSchoolUrlsWithoutUserInfoAndRejectsOthers() {
        val url = "https://jwxt.xjtu.edu.cn/cjcx?xq=2025-2026-1&wd=成绩#top"
        val route = schoolLinkTarget(url)
        assertNotNull(route)
        // 整条原样交给 WebView，不解析路径、不改写 query / fragment
        assertEquals(url, route!!.url)
        assertTrue(route.external)
        assertNull(route.loginType)
        assertEquals("https://xjtu.edu.cn/", schoolLinkTarget("https://xjtu.edu.cn/")?.url)
        assertEquals("https://JWXT.xjtu.edu.cn/Path?A=B#C", schoolLinkTarget("https://JWXT.xjtu.edu.cn/Path?A=B#C")?.url)

        listOf(
            "https://user@jwxt.xjtu.edu.cn/", "https://user:pass@jwxt.xjtu.edu.cn/",
            "https://notxjtu.edu.cn/", "https://xjtu.edu.cn.evil.com/", "https://example.com/?next=https://jwxt.xjtu.edu.cn/",
            "javascript:alert(1)", "file:///etc/hosts", "xjtu://schedule", "data:text/html,hi", "", "   ",
        ).forEach { assertNull(it, schoolLinkTarget(it)) }
    }

    // ── http 学校链接也接，并升级成 https（#1056 真机反馈：选中不带协议的学校链接点「打开」，系统按 http:// 派发） ──

    @Test fun plainHttpSchoolLinksAreAcceptedAndUpgradedToHttps() {
        // 保留路径 / 查询串 / 锚点，只把 scheme 换成 https
        assertEquals(
            "https://jwxt.xjtu.edu.cn/cjcx?xqdm=2025-2026-1&wd=%E6%88%90%E7%BB%A9#top",
            schoolLinkTarget("http://jwxt.xjtu.edu.cn/cjcx?xqdm=2025-2026-1&wd=%E6%88%90%E7%BB%A9#top")?.url,
        )
        assertEquals("https://xjtu.edu.cn/", schoolLinkTarget("http://xjtu.edu.cn/")?.url)
        assertEquals("https://ywtb.xjtu.edu.cn/main.html", schoolLinkTarget("http://ywtb.xjtu.edu.cn/main.html")?.url)
        assertEquals("https://unknown-sub.xjtu.edu.cn/whatever/path", schoolLinkTarget("http://unknown-sub.xjtu.edu.cn/whatever/path")?.url)
        // external 入口不变
        assertTrue(schoolLinkTarget("http://jwxt.xjtu.edu.cn/")!!.external)
        // http 的登录中转页：先升级再还原成原始校务地址（https）
        val relay = "http://login.xjtu.edu.cn/cas/login?service=" + java.net.URLEncoder.encode("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do", "UTF-8")
        assertEquals("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do", schoolLinkTarget(relay)?.url)
        // 非学校域 / 带用户信息的 http 照样拒绝；其它 scheme 一律不接
        listOf("http://example.com/", "http://notxjtu.edu.cn/", "http://xjtu.edu.cn.evil.com/", "http://user@jwxt.xjtu.edu.cn/", "http://user:pass@jwxt.xjtu.edu.cn/", "ftp://jwxt.xjtu.edu.cn/", "javascript:alert(1)")
            .forEach { assertNull(it, schoolLinkTarget(it)) }
        // http 也要过授权闸门：原始域名被明确拒绝时不接
        val rootOnly = mapOf("xjtu.edu.cn" to 1, "*.xjtu.edu.cn" to 0)
        assertNull(schoolLinkTarget("http://jwxt.xjtu.edu.cn/") { h -> schoolLinkGate(h, true, rootOnly) })
        // 「学校链接」页输入框同样接受 http 并升级成 https
        assertEquals(SchoolLinkInput.Open("https://jwxt.xjtu.edu.cn/cjcx?xq=1"), parseSchoolLinkInput("http://jwxt.xjtu.edu.cn/cjcx?xq=1"))
        assertEquals(SchoolLinkInput.Open("https://jwxt.xjtu.edu.cn/"), parseSchoolLinkInput("  HTTP://JWXT.xjtu.edu.cn/  "))
        assertEquals(SchoolLinkInput.Open("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do"),
            parseSchoolLinkInput("http://login.xjtu.edu.cn/cas/login?service=" + java.net.URLEncoder.encode("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do", "UTF-8")))
    }

    // ── 登录中转页还原（#1056 真机反馈：微信里「在默认浏览器打开」交来的是登录页 URL） ──

    @Test fun loginRelayChainIsUnwrappedBackToOriginalCampusDestination() {
        // 实测的未登录跳转链：jwxt → org 开放平台 → login CAS（三层都是中转页）
        val cas = "https://login.xjtu.edu.cn/cas/login?service=https%3A%2F%2Flogin.xjtu.edu.cn%2Fcas%2Foauth2.0%2FcallbackAuthorize%3Fclient_id%3D1675%26redirect_uri%3Dhttps%253A%252F%252Forg.xjtu.edu.cn%252Fopenplatform%252Foauth%252Fauthorizesw%253Fredirect_uri%253Dhttps%253A%252F%252Fjwxt.xjtu.edu.cn%252Fjwapp%252Fsys%252Fhomeapp%252Findex.do%26response_type%3Dcode%26client_name%3DCasOAuthClient"
        assertEquals("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do", unwrapLoginRelay(cas))
        // right after the redirect the URL is a CAS login page; schoolLinkTarget rewrites it to the original destination
        // (external entry), so the in-app browser loads the real page with its refreshed cookies instead of a dead ticket URL
        val route = schoolLinkTarget(cas)!!
        assertEquals("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do", route.url)
        assertTrue(route.external)
        // 「学校链接」页粘贴同一条登录页 URL 也还原成原校务地址；普通校务地址原样保留
        assertEquals(SchoolLinkInput.Open("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do"), parseSchoolLinkInput(cas))
        assertEquals(SchoolLinkInput.Open("https://jwxt.xjtu.edu.cn/cjcx?xq=1"), parseSchoolLinkInput("https://jwxt.xjtu.edu.cn/cjcx?xq=1"))
        // 宿主页（login.xjtu.edu.cn）裸粘贴、没有可还原目标时不改写
        assertEquals(SchoolLinkInput.Open("https://login.xjtu.edu.cn/cas/login"), parseSchoolLinkInput("https://login.xjtu.edu.cn/cas/login"))

        // single-hop CAS login
        assertEquals("https://ywtb.xjtu.edu.cn/main.html",
            unwrapLoginRelay("https://login.xjtu.edu.cn/cas/login?service=https%3A%2F%2Fywtb.xjtu.edu.cn%2Fmain.html&submit=1"))
        // open-platform OAuth relay (authorizesw / authorize, redirect_uri and redirectUri spellings)
        assertEquals("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do",
            unwrapLoginRelay("https://org.xjtu.edu.cn/openplatform/oauth/authorizesw?redirect_uri=https%3A%2F%2Fjwxt.xjtu.edu.cn%2Fjwapp%2Fsys%2Fhomeapp%2Findex.do&code=abc&state=xyz"))
        assertEquals("https://ss.xjtu.edu.cn/",
            unwrapLoginRelay("https://org.xjtu.edu.cn/openplatform/oauth/authorize?appId=1659&redirectUri=https%3A%2F%2Fss.xjtu.edu.cn%2F"))
        // legacy cas.xjtu.edu.cn/login?TARGET=…
        assertEquals("https://gste.xjtu.edu.cn/login.do",
            unwrapLoginRelay("https://cas.xjtu.edu.cn/login?TARGET=https%3A%2F%2Fgste.xjtu.edu.cn%2Flogin.do"))
        // inner destination keeps its own query string and fragment untouched
        assertEquals("https://jwxt.xjtu.edu.cn/cjcx?xqdm=2025-2026-1&wd=%E6%88%90%E7%BB%A9#top",
            unwrapLoginRelay("https://login.xjtu.edu.cn/cas/login?service=" + java.net.URLEncoder.encode("https://jwxt.xjtu.edu.cn/cjcx?xqdm=2025-2026-1&wd=%E6%88%90%E7%BB%A9#top", "UTF-8")))
    }

    @Test fun ordinaryCampusUrlsAndUntrustedRelayTargetsAreNotRewritten() {
        // ordinary campus page: not a relay, leave alone (null from unwrap, schoolLinkTarget keeps original text)
        val plain = "https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do?code=SW-abc&state=xyz"
        assertNull(unwrapLoginRelay(plain))
        assertEquals(plain, schoolLinkTarget(plain)?.url)
        assertNull(unwrapLoginRelay("https://xjtu.edu.cn/"))
        assertNull(unwrapLoginRelay(""))
        assertNull(unwrapLoginRelay(null))
        // relay targets pointing outside the school whitelist, over http, or with userinfo must NOT be followed:
        // the original URL is opened as-is (no rewriting to an attacker-chosen destination)
        listOf(
            "https://login.xjtu.edu.cn/cas/login?service=" + java.net.URLEncoder.encode("https://evil.example/steal", "UTF-8"),
            "https://login.xjtu.edu.cn/cas/login?service=" + java.net.URLEncoder.encode("http://jwxt.xjtu.edu.cn/", "UTF-8"),
            "https://login.xjtu.edu.cn/cas/login?service=" + java.net.URLEncoder.encode("https://user@jwxt.xjtu.edu.cn/", "UTF-8"),
            "https://org.xjtu.edu.cn/openplatform/oauth/authorizesw?redirect_uri=" + java.net.URLEncoder.encode("https://jwxt.xjtu.edu.cn.evil.com/", "UTF-8"),
        ).forEach { relay ->
            assertNull(relay, unwrapLoginRelay(relay))
            assertEquals(relay, schoolLinkTarget(relay)?.url)
        }
        // self-referencing (service points back at a CAS login page) is not rewritten: loop protection leaves the URL alone
        val self = "https://login.xjtu.edu.cn/cas/login?service=" + java.net.URLEncoder.encode("https://login.xjtu.edu.cn/cas/login", "UTF-8")
        assertNull(unwrapLoginRelay(self))
        // a legitimate round trip with a real final destination still unwraps to that destination (not blocked just because an
        // intermediate layer is itself a relay): org -> login?service=org?redirect_uri=jwxt
        val org = "https://org.xjtu.edu.cn/openplatform/oauth/authorizesw?redirect_uri=https%3A%2F%2Fjwxt.xjtu.edu.cn%2Fcjcx"
        val roundTrip = "https://login.xjtu.edu.cn/cas/login?service=" + java.net.URLEncoder.encode(org, "UTF-8")
        assertEquals("https://jwxt.xjtu.edu.cn/cjcx", unwrapLoginRelay(roundTrip))
    }
    // ── 中转还原必须尊重目标域名的系统授权（#1056 审查：只批了通配子域、根域被明确拒绝时不能借还原换到根域） ──

    @Test fun relayRewriteIsNotAllowedToAnExplicitlyUnapprovedDestination() {
        val wildcardApproved = mapOf("xjtu.edu.cn" to 0, "*.xjtu.edu.cn" to 1)
        val gate: (String?) -> SchoolLinkGate = { host -> schoolLinkGate(host, true, wildcardApproved) }
        // 原始链接在已批准的子域上：接受
        val relay = "https://login.xjtu.edu.cn/cas/login?service=https%3A%2F%2Fjwxt.xjtu.edu.cn%2Fjwapp%2Fsys%2Fhomeapp%2Findex.do"
        assertEquals(SchoolLinkGate.APPROVED, gate("login.xjtu.edu.cn"))
        // 还原目标 jwxt.xjtu.edu.cn 仍是通配批准的 → 还原
        val sub = schoolLinkTarget(relay, gate)!!
        assertEquals("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do", sub.url)
        // 还原目标是根域 xjtu.edu.cn（明确未批准）→ 不还原，按原 URL 打开
        val toRoot = "https://login.xjtu.edu.cn/cas/login?service=" + java.net.URLEncoder.encode("https://xjtu.edu.cn/portal", "UTF-8")
        val kept = schoolLinkTarget(toRoot, gate)!!
        assertEquals(toRoot, kept.url)
        assertTrue(kept.external)
        // 没传闸门（默认，视为已批准）时照常还原
        assertEquals("https://xjtu.edu.cn/portal", schoolLinkTarget(toRoot)?.url)
        // 读不到状态（UNKNOWN）时也不拦
        val unknown: (String?) -> SchoolLinkGate = { SchoolLinkGate.UNKNOWN }
        assertEquals("https://xjtu.edu.cn/portal", schoolLinkTarget(toRoot, unknown)?.url)
        // 自定义闸门按主机判：目标域名被明确拒绝时同样不还原（不只是根域，任何目标主机都受同一闸门约束）
        val denyYwtb = { h: String? -> if (h == "ywtb.xjtu.edu.cn") SchoolLinkGate.NOT_APPROVED else SchoolLinkGate.APPROVED }
        val toDenied = "https://login.xjtu.edu.cn/cas/login?service=" + java.net.URLEncoder.encode("https://ywtb.xjtu.edu.cn/main.html", "UTF-8")
        assertEquals(toDenied, schoolLinkTarget(toDenied, denyYwtb)?.url)
        assertEquals("https://ywtb.xjtu.edu.cn/main.html", schoolLinkTarget(toDenied, { SchoolLinkGate.APPROVED })?.url)
    }

    @Test fun relayPathsMustMatchExactlyNotBySubstring() {
        // 真实中转端点（大小写不敏感、容忍末尾斜杠）照常还原
        assertEquals("https://jwxt.xjtu.edu.cn/x",
            unwrapLoginRelay("https://LOGIN.XJTU.EDU.CN/cas/login/?service=" + java.net.URLEncoder.encode("https://jwxt.xjtu.edu.cn/x", "UTF-8")))
        assertEquals("https://jwxt.xjtu.edu.cn/x",
            unwrapLoginRelay("https://org.xjtu.edu.cn/openplatform/oauth/authorizesw/?redirect_uri=" + java.net.URLEncoder.encode("https://jwxt.xjtu.edu.cn/x", "UTF-8")))
        // 只是路径里带着中转片段的普通校务页：不能当成中转页改写到别的地址
        val target = java.net.URLEncoder.encode("https://jwxt.xjtu.edu.cn/elsewhere", "UTF-8")
        listOf(
            "https://login.xjtu.edu.cn/cas/login/help?service=$target",
            "https://login.xjtu.edu.cn/cas/loginHistory?service=$target",
            "https://login.xjtu.edu.cn/cas/oauth2.0/authorize/extra?redirect_uri=$target",
            "https://login.xjtu.edu.cn/cas/oauth2.0/callbackAuthorizeNotes?redirect_uri=$target",
            "https://org.xjtu.edu.cn/openplatform/oauth/authorizeHelp?redirectUri=$target",
            "https://org.xjtu.edu.cn/openplatform/oauth/authorizesw-docs?redirect_uri=$target",
            "https://cas.xjtu.edu.cn/login/help?TARGET=$target",
            "https://cas.xjtu.edu.cn/loginhelp?TARGET=$target",
        ).forEach { url ->
            assertNull(url, unwrapLoginRelay(url))
            assertEquals(url, schoolLinkTarget(url)?.url)
        }
        // 其它主机上即使路径一模一样也不算（只认这三个学校认证主机）
        assertNull(unwrapLoginRelay("https://jwxt.xjtu.edu.cn/cas/login?service=$target"))
        assertNull(unwrapLoginRelay("https://example.com/openplatform/oauth/authorize?redirectUri=$target"))
    }

    // ── 旧页面失败回调的判定（#1056 审查：从 A 点向 B 失败时 view.url 可能仍是 A） ──

    @Test fun staleMainFrameFailureIsDecidedByStartedNavigations() {
        val a = "https://jwxt.xjtu.edu.cn/a"
        val b = "https://jwxt.xjtu.edu.cn/b"
        val c = "https://jwxt.xjtu.edu.cn/c"
        // 首载 B 失败：view.url 可能为空或 about:blank 或 B → 都要报错
        assertFalse(isStaleMainFrameFailure(b, "", listOf(b)))
        assertFalse(isStaleMainFrameFailure(b, "about:blank", listOf(b)))
        assertFalse(isStaleMainFrameFailure(b, b, listOf(b)))
        // 页面 A 已显示，点向 B 失败而 view.url 仍是 A：B 是最近开始加载的地址 → 不是过期回调，要出中文错误页
        assertFalse(isStaleMainFrameFailure(b, a, listOf(a, b)))
        // A 被 B 顶掉后，A 的失败回调晚到（failing = A，最近开始加载的是 B）→ 过期，忽略
        assertTrue(isStaleMainFrameFailure(a, b, listOf(a, b)))
        assertTrue(isStaleMainFrameFailure(a, a, listOf(a, b)))
        // 最近开始加载的地址 B 重定向到 C 后 C 失败：C 从未开始加载过 → 当前失败，要报错
        assertFalse(isStaleMainFrameFailure(c, b, listOf(a, b)))
        // 没有 onPageStarted 记录时退回老口径：当前地址已换成别的非空地址才忽略
        assertTrue(isStaleMainFrameFailure(a, b, emptyList()))
        assertFalse(isStaleMainFrameFailure(b, b, emptyList()))
        assertFalse(isStaleMainFrameFailure(b, "", emptyList()))
        assertFalse(isStaleMainFrameFailure(b, "about:blank", emptyList()))
        // 空失败地址不当作过期
        assertFalse(isStaleMainFrameFailure("", b, listOf(a, b)))
        // B 重定向回已开过的 A 后失败：真机 WebView 会先补发 onPageStarted(A)（见 AwContentsClientBridge.onReceivedError），
        // 那时 started 末尾就是 A，failing=A 是当前失败、要出中文错误页，不能被当成 A 的旧回调吞掉
        assertFalse(isStaleMainFrameFailure(a, a, listOf(a, b, a)))
        // A 被 B 顶掉后 A 的失败晚到：最近开始加载的是 B，A 在更早的位置 → 过期
        assertTrue(isStaleMainFrameFailure(a, b, listOf(a, b)))
        // 同一地址连续两次开始加载后又重定向到别的地址失败：失败地址没在 started 里出现过 → 当前失败
        assertFalse(isStaleMainFrameFailure("https://jwxt.xjtu.edu.cn/d", b, listOf(a, b)))
    }

    // ── 重试必须重试失败的那个地址，而不是 WebView 此刻报出来的旧页面（#1056 审查） ──

    @Test fun retryTargetsTheFailedUrlEvenWhenWebViewStillReportsThePreviousPage() {
        val a = "https://jwxt.xjtu.edu.cn/a"
        val b = "https://jwxt.xjtu.edu.cn/b"
        // 与 onRetry 里的判定同式：failed 非空且 current != failed → 明确 loadUrl(failed)；否则 reload()
        fun retriesExplicitly(failed: String?, current: String): Boolean = !failed.isNullOrEmpty() && current.trim() != failed
        // 从 A 点向 B 失败、WebView.url 仍是 A：必须明确 loadUrl(B)，不能 reload() 重载 A
        assertTrue(retriesExplicitly(b, a))
        // 首载失败、当前地址为空 / about:blank：明确 loadUrl(B)
        assertTrue(retriesExplicitly(b, ""))
        assertTrue(retriesExplicitly(b, "about:blank"))
        // 当前地址就是失败地址：走 reload()，保留原始请求 / POST 语义
        assertFalse(retriesExplicitly(b, b))
        assertFalse(retriesExplicitly(b, " $b "))
        // 没有记录到失败地址：退回 reload()
        assertFalse(retriesExplicitly(null, a))
        assertFalse(retriesExplicitly("", a))
    }

    // ── 原始主机必须用规范化后的形式查闸门（#1056 审查：`login。xjtu.edu.cn` 全角句点） ──

    @Test fun originalHostIsCanonicalizedBeforeTheGateCheck() {
        // 系统里只批了根域、没批通配：ASCII 写法与全角句点写法都该被拒
        val rootOnly = mapOf("xjtu.edu.cn" to 1, "*.xjtu.edu.cn" to 0)
        val gate: (String?) -> SchoolLinkGate = { h -> schoolLinkGate(h, true, rootOnly) }
        assertEquals(SchoolLinkGate.NOT_APPROVED, gate("login.xjtu.edu.cn"))
        val ascii = "https://login.xjtu.edu.cn/cas/login?service=" + java.net.URLEncoder.encode("https://xjtu.edu.cn/portal", "UTF-8")
        assertNull(schoolLinkTarget(ascii, gate))
        // 全角句点 U+3002：okhttp 规范化后就是 login.xjtu.edu.cn，同样拒绝（以前拿原始 Uri.host 查会得到 UNKNOWN 放行）
        val fullwidth = ascii.replaceFirst("login.xjtu.edu.cn", "login\u3002xjtu.edu.cn")
        assertNull(schoolLinkTarget(fullwidth, gate))
        // 普通（非中转）学校链接在原始域名被明确拒绝时也不接
        assertNull(schoolLinkTarget("https://login.xjtu.edu.cn/cas/login", gate))
        // 通配已批时，全角写法同样按规范化后的主机放行（不再返回 null）。注意：okhttp 对 U+3002 的 host 规范化与
        // toString 输出形态不一致，全角写法的中转还原可能原样透传；这条只断言「放行且 external」，还原正确性由上面的 ASCII 用例覆盖。
        val wildcard = mapOf("xjtu.edu.cn" to 0, "*.xjtu.edu.cn" to 1)
        val allow: (String?) -> SchoolLinkGate = { h -> schoolLinkGate(h, true, wildcard) }
        val opened = schoolLinkTarget(fullwidth, allow)
        assertNotNull(opened)
        assertTrue(opened!!.external)
        // 读不到系统状态时仍不拦
        assertNotNull(schoolLinkTarget(fullwidth) { SchoolLinkGate.UNKNOWN })
    }
    // ── 输入框解析 ──

    @Test fun pastedInputGetsHttpsAndKeepsPath() {
        assertEquals(SchoolLinkInput.Open("https://jwxt.xjtu.edu.cn/"), parseSchoolLinkInput("  jwxt.xjtu.edu.cn/  "))
        assertEquals(SchoolLinkInput.Open("https://ywtb.xjtu.edu.cn/a/b?x=1#f"), parseSchoolLinkInput("https://ywtb.xjtu.edu.cn/a/b?x=1#f"))
        assertEquals(SchoolLinkInput.Open("https://xjtu.edu.cn"), parseSchoolLinkInput("xjtu.edu.cn"))
    }

    @Test fun invalidInputExplainsWhyWithoutOpeningAnything() {
        val empty = parseSchoolLinkInput("   ")
        assertTrue(empty is SchoolLinkInput.Invalid && empty.message.contains("请先"))
        listOf(
            "https://example.com/", "example.com", "https://notxjtu.edu.cn/", "https://xjtu.edu.cn.evil.com/x",
            "https://github.com/xjtu-dzhz/dzhz",
        ).forEach { input ->
            val result = parseSchoolLinkInput(input)
            assertTrue(input, result is SchoolLinkInput.Invalid && result.message.contains("xjtu.edu.cn"))
        }
        // http 的学校链接已改为接受并升级成 https（见 plainHttpSchoolLinksAreAcceptedAndUpgradedToHttps）；
        // 非 http(s) 的 scheme 仍拒（toHttpUrlOrNull 直接不认，归到「不是有效网址」）
        val ftp = parseSchoolLinkInput("ftp://jwxt.xjtu.edu.cn/")
        assertTrue(ftp is SchoolLinkInput.Invalid && ftp.message.contains("有效"))
        listOf("javascript:alert(1)", "file:///sdcard/a.html", "jwxt.xjtu.edu.cn 教务处", "https://user@jwxt.xjtu.edu.cn/", "http://user@jwxt.xjtu.edu.cn/").forEach { input ->
            assertTrue(input, parseSchoolLinkInput(input) is SchoolLinkInput.Invalid)
        }
    }

    // ── 系统设置 Intent 链 ──

    @Test fun samsungSkipsTheCrashingActionAndGoesToDomainUrls() {
        listOf("samsung", "SAMSUNG", "Samsung", " samsung ").forEach { maker ->
            val chain = appLinksSettingsIntents("com.xjtu.toolbox.debug", maker)
            assertEquals("android.settings.MANAGE_DOMAIN_URLS", chain.first().action)
            assertTrue(chain.none { it.action == Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS })
            // 失败回退：域名管理 → 应用详情
            assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, chain.last().action)
            assertEquals("package:com.xjtu.toolbox.debug", chain.last().dataString)
            assertTrue(chain.all { it.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0 })
        }
    }

    @Test fun otherManufacturersOpenAppByDefaultFirstThenFallBack() {
        listOf("Xiaomi", "HUAWEI", "HONOR", "OPPO", "realme", "vivo", "iQOO", "Google", "", null).forEach { maker ->
            val chain = appLinksSettingsIntents("com.xjtu.toolbox.debug", maker)
            assertEquals(listOf(
                Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS,
                "android.settings.MANAGE_DOMAIN_URLS",
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            ), chain.map { it.action })
            val first = chain.first()
            assertEquals("package:com.xjtu.toolbox.debug", first.dataString)
            assertEquals("com.xjtu.toolbox.debug", first.data?.schemeSpecificPart)
            assertTrue(chain.all { it.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0 })
        }
    }

    // ── 授权状态归纳 ──

    private val declared = mapOf("xjtu.edu.cn" to 0, "*.xjtu.edu.cn" to 0)

    @Test fun allSelectedOrVerifiedMeansActive() {
        val selected = summarizeSchoolLinks(true, mapOf("xjtu.edu.cn" to 1, "*.xjtu.edu.cn" to 1))
        assertEquals(SchoolLinksStatus.ACTIVE, selected.status)
        assertEquals(2, selected.approvedHosts)
        val verified = summarizeSchoolLinks(true, mapOf("xjtu.edu.cn" to 2, "*.xjtu.edu.cn" to 2))
        assertEquals(SchoolLinksStatus.ACTIVE, verified.status)
    }

    @Test fun partialApprovalIsReportedAsPartial() {
        val partial = summarizeSchoolLinks(true, mapOf("xjtu.edu.cn" to 1, "*.xjtu.edu.cn" to 0))
        assertEquals(SchoolLinksStatus.PARTIAL, partial.status)
        assertEquals(1, partial.approvedHosts)
        assertEquals(2, partial.totalHosts)
        // 精简后的文案不再提「被其他应用占用 / 先关闭其他应用」
        assertFalse(schoolLinksCopy(partial).detail.contains("其他应用"))
    }

    @Test fun disabledOrAllNoneIsInactive() {
        val none = summarizeSchoolLinks(true, declared)
        assertEquals(SchoolLinksStatus.INACTIVE, none.status)
        val copy = schoolLinksCopy(none)
        // 状态卡只留一句状态，不再把「开关打不开」的排查写进 detail
        assertFalse(copy.detail.contains("开关打不开"))
        assertFalse(copy.detail.contains("其他应用"))
        assertTrue(copy.actionLabel.contains("去系统设置"))
        // 排查项移到折叠说明里，口径改为：其他应用选过域名不会让开关打不开，系统会自动改交
        assertTrue(SCHOOL_LINKS_TROUBLESHOOT_BODY.contains("不会让开关打不开"))
        assertFalse(SCHOOL_LINKS_TROUBLESHOOT_BODY.contains("关闭其他应用"))

        // 应用级总开关关了：即使域名记着选中也不算生效
        val off = summarizeSchoolLinks(false, mapOf("xjtu.edu.cn" to 1, "*.xjtu.edu.cn" to 1))
        assertEquals(SchoolLinksStatus.INACTIVE, off.status)

        // 只统计学校主机；别的主机即使获批也不影响结论
        val otherOnly = summarizeSchoolLinks(true, mapOf("evil.example" to 2))
        assertEquals(SchoolLinksStatus.INACTIVE, otherOnly.status)
        assertEquals(2, otherOnly.totalHosts)
    }

    @Test fun unreadableSystemStateIsUnknownNotCrash() {
        assertEquals(SchoolLinksStatus.UNKNOWN, summarizeSchoolLinks(null, declared).status)
        assertEquals(SchoolLinksStatus.UNKNOWN, summarizeSchoolLinks(true, null).status)
        val unknown = schoolLinksCopy(summarizeSchoolLinks(null, null))
        assertTrue(unknown.title.isNotBlank() && unknown.detail.isNotBlank() && unknown.actionLabel.isNotBlank())
        // 真去问系统：Robolectric / 缺实现的厂商下读不到状态也只能是 UNKNOWN，绝不能崩
        val summary = readSchoolLinksSummary(org.robolectric.RuntimeEnvironment.getApplication())
        assertEquals(SchoolLinksStatus.UNKNOWN, summary.status)
    }

    // ── 状态分母固定为清单声明的两条学校主机（#1056 审查：ROM 只回一条时不能误报「已设为默认打开」） ──

    @Test fun partialSystemReportNeverClaimsFullyActive() {
        // 系统只回了根域且已选中：1/2，只能报「已部分开启」，不能 1/1 冒充全部批准
        val onlyRoot = summarizeSchoolLinks(true, mapOf("xjtu.edu.cn" to 1))
        assertEquals(SchoolLinksStatus.PARTIAL, onlyRoot.status)
        assertEquals(1, onlyRoot.approvedHosts)
        assertEquals(2, onlyRoot.totalHosts)
        assertNotEquals("已设为默认打开", schoolLinksCopy(onlyRoot).title)
        // 只回了通配且已验证：同样 1/2
        val onlyWildcard = summarizeSchoolLinks(true, mapOf("*.xjtu.edu.cn" to 2))
        assertEquals(SchoolLinksStatus.PARTIAL, onlyWildcard.status)
        assertEquals(1, onlyWildcard.approvedHosts)
        assertEquals(2, onlyWildcard.totalHosts)
        // 只回了一条没批准的（NONE）：0/2，仍是未生效
        val oneNone = summarizeSchoolLinks(true, mapOf("xjtu.edu.cn" to 0))
        assertEquals(SchoolLinksStatus.INACTIVE, oneNone.status)
        assertEquals(0, oneNone.approvedHosts)
        // 系统键带大小写也能正确对上
        val mixedCase = summarizeSchoolLinks(true, mapOf("XJTU.EDU.CN" to 1, "*.XJTU.EDU.CN" to 1))
        assertEquals(SchoolLinksStatus.ACTIVE, mixedCase.status)
        // 多返回了别的主机也不影响分母：仍是两条学校主机
        val withExtra = summarizeSchoolLinks(true, mapOf("xjtu.edu.cn" to 1, "*.xjtu.edu.cn" to 1, "evil.example" to 2, "www.xjtu.edu.cn" to 1))
        assertEquals(SchoolLinksStatus.ACTIVE, withExtra.status)
        assertEquals(2, withExtra.approvedHosts)
        assertEquals(2, withExtra.totalHosts)
    }

    // ── 错误页文案 ──

    @Test fun onlyMainFrameFailuresBecomeErrorPageWithWebViewClientCodes() {
        // 子框架失败不影响整页
        assertNull(browserLoadErrorMessage(isMainFrame = false, errorCode = -2))
        assertNull(browserLoadErrorMessage(isMainFrame = false, errorCode = -8))
        // errorCode 是 WebViewClient.ERROR_*：-8 才是超时，-2 找不到服务器，-6 连不上
        assertTrue(browserLoadErrorMessage(true, -8)!!.contains("超时"))
        assertTrue(browserLoadErrorMessage(true, -2)!!.contains("找不到服务器"))
        assertTrue(browserLoadErrorMessage(true, -6)!!.contains("连不上服务器"))
        assertTrue(browserLoadErrorMessage(true, -9)!!.contains("重定向"))
        assertTrue(browserLoadErrorMessage(true, -11)!!.contains("HTTPS"))
        assertTrue(browserLoadErrorMessage(true, -15)!!.contains("频繁"))
        assertTrue(browserLoadErrorMessage(true, -16)!!.contains("拦截"))
        // -3（不支持的认证方式）/ -7（IO）/ -1（未知）也是页面被顶掉或 stopLoading 时会上报的码：
        // 旧页面由调用方按失败地址过滤；走到这里的真失败不能吞掉，给通用中文文案
        listOf(-1, -3, -4, -5, -7, -10, -12, -13, -14, -100, -105, -118, -200, -302, -310).forEach { code ->
            val message = browserLoadErrorMessage(isMainFrame = true, errorCode = code)
            assertNotNull("错误码 $code 应有文案", message)
            assertTrue("错误码 $code 的文案应是中文说明：$message", message!!.startsWith("网页打不开"))
        }
        assertTrue(browserLoadErrorMessage(true, -3)!!.startsWith("网页打不开"))
        assertEquals("网页打不开，请检查网络后重试。", browserLoadErrorMessage(true, -7))
    }

    // ── 地址规范化（#1056 审查：大写方案名不能被再拼一层 https://） ──

    @Test fun normalizeUrlLowercasesSchemeOnlyAndKeepsPathQueryFragment() {
        assertEquals("https://jwxt.xjtu.edu.cn/cjcx?xqdm=1&wd=%E6%88%90%E7%BB%A9#top",
            normalizeUrl("HTTPS://jwxt.xjtu.edu.cn/cjcx?xqdm=1&wd=%E6%88%90%E7%BB%A9#top"))
        assertEquals("http://202.117.17.144:8080/web/pay/show.html?id=1", normalizeUrl("Http://202.117.17.144:8080/web/pay/show.html?id=1"))
        // 已是小写、或没写方案的照旧
        assertEquals("https://ywtb.xjtu.edu.cn/a?b=1#c", normalizeUrl("https://ywtb.xjtu.edu.cn/a?b=1#c"))
        assertEquals("https://jwxt.xjtu.edu.cn/Path?A=B", normalizeUrl("jwxt.xjtu.edu.cn/Path?A=B"))
        assertEquals("https://xjtu.edu.cn", normalizeUrl("xjtu.edu.cn"))
        // 方案名之外的 http 字样不动
        assertEquals("https://example.com/?next=https://a", normalizeUrl("https://example.com/?next=https://a"))
    }

    // ── 「在外部浏览器打开」不再被自己的学校链接接管截胡（#1056 审查） ──

    @Test fun externalBrowserChooserSkipsOwnPackageWhenItIsTheDefaultSchoolLinkHandler() {
        val view = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://jwxt.xjtu.edu.cn/cjcx"))
        val own = "com.xjtu.toolbox"
        // 用户已把 Chrome 设为默认浏览器：原样交给它
        assertEquals(view, externalBrowserChooser(view, "com.android.chrome", own, listOf(own to "com.xjtu.toolbox.MainActivity", "com.android.chrome" to "com.android.chrome.ChromeTabbedActivity")))
        // 默认解析回自己（学校链接接管生效）：只剩 Chrome 一个外部候选 → 显式指定它，不弹选择器、不再回到自己
        val onlyChrome = externalBrowserChooser(view, own, own, listOf(own to "com.xjtu.toolbox.MainActivity", "com.android.chrome" to "com.android.chrome.ChromeTabbedActivity"))!!
        assertEquals("com.android.chrome", onlyChrome.component?.packageName)
        assertEquals("com.android.chrome.ChromeTabbedActivity", onlyChrome.component?.className)
        assertEquals(android.content.Intent.ACTION_VIEW, onlyChrome.action)
        assertEquals("https://jwxt.xjtu.edu.cn/cjcx", onlyChrome.dataString)
        // 多个外部浏览器且默认是自己：弹 chooser，并在 EXTRA_EXCLUDE_COMPONENTS 里排除本包组件（含别名）
        val many = externalBrowserChooser(view, own, own, listOf(
            own to "com.xjtu.toolbox.MainActivity",
            own to "com.xjtu.toolbox.agent.ReadWithPidai",
            "com.android.chrome" to "com.android.chrome.ChromeTabbedActivity",
            "org.mozilla.firefox" to "org.mozilla.firefox.App",
        ))!!
        assertEquals(android.content.Intent.ACTION_CHOOSER, many.action)
        @Suppress("DEPRECATION")
        val excluded = many.getParcelableArrayExtra(android.content.Intent.EXTRA_EXCLUDE_COMPONENTS)
            ?.map { it as android.content.ComponentName }.orEmpty()
        assertEquals(setOf("com.xjtu.toolbox.MainActivity", "com.xjtu.toolbox.agent.ReadWithPidai"), excluded.map { it.className }.toSet())
        assertTrue(excluded.all { it.packageName == own })
        // 没有默认浏览器、但除自己外有外部候选：同样走排除自己的路
        val noDefault = externalBrowserChooser(view, null, own, listOf(own to "com.xjtu.toolbox.MainActivity", "com.android.chrome" to "com.android.chrome.ChromeTabbedActivity"))!!
        assertEquals("com.android.chrome", noDefault.component?.packageName)
        // 只有自己能处理：返回 null，调用方提示「没有可用的浏览器」，绝不回弹自己
        assertNull(externalBrowserChooser(view, own, own, listOf(own to "com.xjtu.toolbox.MainActivity")))
        assertNull(externalBrowserChooser(view, null, own, emptyList()))
    }
    // ── cookie 注入范围（#1056 安全） ──

    @Test fun genericBrowserOnlyInjectsCookiesForSchoolHostsAndVenue() {
        val domains = listOf("jwxt.xjtu.edu.cn", "JWXT.XJTU.EDU.CN", "xjtu.edu.cn", "202.117.17.144", "evil.example", "xjtu.edu.cn.evil.com", "notxjtu.edu.cn", "example.com", "", "  ")
        assertEquals(
            listOf("jwxt.xjtu.edu.cn", "xjtu.edu.cn", "202.117.17.144"),
            browserCookieDomains(domains, restrictToSchool = true),
        )
        // 插件页 / 受控站点不过滤（它们有自己的站点清单与登录流程）
        assertEquals(
            listOf("jwxt.xjtu.edu.cn", "xjtu.edu.cn", "202.117.17.144", "evil.example", "xjtu.edu.cn.evil.com", "notxjtu.edu.cn", "example.com"),
            browserCookieDomains(domains, restrictToSchool = false),
        )
    }

    @Test fun venueFlowIsOnlyTheOauthEntryToVenueIpOrTheVenueIpItself() {
        val oauth = "https://org.xjtu.edu.cn/openplatform/oauth/authorize?appId=1659&redirectUri=http://202.117.17.144:8080/web/cas/oauth2url.html"
        val pay = "http://202.117.17.144:8080/web/pay/show.html?id=1"
        assertTrue(isVenueBrowserFlow("org.xjtu.edu.cn", "202.117.17.144"))
        assertTrue(isVenueBrowserFlow("202.117.17.144", null))
        // 学校页面跳到场馆 IP 但起点不是学校域名：不算场馆流程
        assertFalse(isVenueBrowserFlow("evil.example", "202.117.17.144"))
        // 学校页面跳到别的地址：不算
        assertFalse(isVenueBrowserFlow("org.xjtu.edu.cn", "example.com"))
        assertFalse(isVenueBrowserFlow("example.com", null))
        assertFalse(isVenueBrowserFlow(null, null))
        assertNotNull(schoolLinkTarget(oauth))
        assertNull(schoolLinkTarget(pay))
    }

    // ── 会话来源（#1056 审查：目录页不能丢 jwxt 后端，普通外链仍不得带会话） ──

    @Test fun campusSessionIsCarriedForSchoolVenueAndDirectoryButNeverForOtherLinks() {
        // 学校域名（含只有跳转目标在校内的情况）与场馆流程
        assertTrue(browserCarriesCampusSession("jwxt.xjtu.edu.cn", null, "https://jwxt.xjtu.edu.cn/cjcx"))
        assertTrue(browserCarriesCampusSession(null, "xjtu.edu.cn", "https://example.com/"))
        assertTrue(browserCarriesCampusSession("org.xjtu.edu.cn", "202.117.17.144", "https://org.xjtu.edu.cn/"))
        assertTrue(browserCarriesCampusSession("202.117.17.144", null, "http://202.117.17.144:8080/web/pay/show.html"))
        // 网站导航目录页（含 www）：保留 jwxt 会话来源，点开校内链接才能补新后注 cookie、按后端改写网关地址
        assertTrue(browserCarriesCampusSession("xjtu-links.com", null, "https://xjtu-links.com/"))
        assertTrue(browserCarriesCampusSession("www.xjtu-links.com", null, "https://www.xjtu-links.com/#/home"))
        // 普通外链、近似域名、大小写异常都不带会话
        listOf(
            Triple("example.com", null, "https://example.com/"),
            Triple("github.com", null, "https://github.com/xjtu-dzhz/dzhz"),
            Triple("xjtu-links.com.evil.com", null, "https://xjtu-links.com.evil.com/"),
            Triple("notxjtu.edu.cn", null, "https://notxjtu.edu.cn/"),
            Triple(null, "example.com", "https://example.com/?next=https://jwxt.xjtu.edu.cn/"),
        ).forEach { (h, d, u) -> assertFalse("$h / $d / $u", browserCarriesCampusSession(h, d, u)) }
        // 目录页带进来的会话仍只给学校白名单注 cookie：目录自己的域一个都拿不到
        assertEquals(
            listOf("jwxt.xjtu.edu.cn"),
            browserCookieDomains(listOf("xjtu-links.com", "www.xjtu-links.com", "jwxt.xjtu.edu.cn"), restrictToSchool = true),
        )
    }

    // ── 系统授权闸门（#1056 审查：导出的 MainActivity 被第三方显式拉起） ──

    @Test fun schoolLinkGateRequiresMasterSwitchOnAndTheMatchingHostApproved() {
        val both = mapOf("xjtu.edu.cn" to 1, "*.xjtu.edu.cn" to 1)
        // 总开关开着且对应域名选中 / 已验证：放行
        assertEquals(SchoolLinkGate.APPROVED, schoolLinkGate("jwxt.xjtu.edu.cn", true, both))
        assertEquals(SchoolLinkGate.APPROVED, schoolLinkGate("xjtu.edu.cn", true, both))
        assertEquals(SchoolLinkGate.APPROVED, schoolLinkGate("XJTU.EDU.CN.", true, both))
        assertEquals(SchoolLinkGate.APPROVED, schoolLinkGate("ywtb.xjtu.edu.cn", true, mapOf("xjtu.edu.cn" to 1, "*.xjtu.edu.cn" to 2)))
        // 总开关开着但一条都没选中（只开了总开关）：明确未批准
        assertEquals(SchoolLinkGate.NOT_APPROVED, schoolLinkGate("jwxt.xjtu.edu.cn", true, declared))
        // 只有一部分批准：根域看根域自己的状态，子域看通配的状态，互不借用
        val rootOnly = mapOf("xjtu.edu.cn" to 1, "*.xjtu.edu.cn" to 0)
        assertEquals(SchoolLinkGate.APPROVED, schoolLinkGate("xjtu.edu.cn", true, rootOnly))
        assertEquals(SchoolLinkGate.NOT_APPROVED, schoolLinkGate("jwxt.xjtu.edu.cn", true, rootOnly))
        val subOnly = mapOf("xjtu.edu.cn" to 0, "*.xjtu.edu.cn" to 1)
        assertEquals(SchoolLinkGate.NOT_APPROVED, schoolLinkGate("xjtu.edu.cn", true, subOnly))
        assertEquals(SchoolLinkGate.APPROVED, schoolLinkGate("jwxt.xjtu.edu.cn", true, subOnly))
        // 总开关关着：即使域名记着选中也不算批准
        assertEquals(SchoolLinkGate.NOT_APPROVED, schoolLinkGate("jwxt.xjtu.edu.cn", false, both))
        // 读不到状态、map 里没有该键、或主机根本不是学校域：无法核对，不拦
        assertEquals(SchoolLinkGate.UNKNOWN, schoolLinkGate("jwxt.xjtu.edu.cn", null, both))
        assertEquals(SchoolLinkGate.UNKNOWN, schoolLinkGate("jwxt.xjtu.edu.cn", true, null))
        assertEquals(SchoolLinkGate.UNKNOWN, schoolLinkGate("jwxt.xjtu.edu.cn", true, emptyMap()))
        assertEquals(SchoolLinkGate.UNKNOWN, schoolLinkGate("jwxt.xjtu.edu.cn", true, mapOf("xjtu.edu.cn" to 1)))
        assertEquals(SchoolLinkGate.UNKNOWN, schoolLinkGate(null, true, both))
        assertEquals(SchoolLinkGate.UNKNOWN, schoolLinkGate("example.com", true, both))
        // 真去问系统：Robolectric 里读不到状态，只能 UNKNOWN，绝不能崩
        assertEquals(SchoolLinkGate.UNKNOWN, readSchoolLinkGate(org.robolectric.RuntimeEnvironment.getApplication(), "jwxt.xjtu.edu.cn"))
    }
}
