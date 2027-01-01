package com.xjtu.toolbox.auth

import com.xjtu.toolbox.attendance.AttendanceLogin
import com.xjtu.toolbox.attendance.AttendanceRead
import com.xjtu.toolbox.iclassface.IclassfaceLogin
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.*
import io.ktor.http.content.OutgoingContent
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.test.*

class AttendanceOriginsTest {
    private val vpn = CampusWebVpnCodec { key, bytes, decrypt ->
        Cipher.getInstance("AES/CFB/NoPadding").apply {
            init(if (decrypt) Cipher.DECRYPT_MODE else Cipher.ENCRYPT_MODE,
                SecretKeySpec(key, "AES"), IvParameterSpec(key))
        }.doFinal(bytes)
    }
    private val policy = AttendanceOrigins(vpn)
    private val portal = AttendanceLogin.BASE_URL
    private val undergraduate = "https://${AttendanceLogin.UNDERGRAD_HOST}/sa"
    private val graduate = "https://${AttendanceLogin.GRADUATE_HOST}/sa"
    private val login = "https://login.xjtu.edu.cn/cas/login"

    @Test fun loginAndBusinessMethodsStayWithinTheirOwnSites() {
        fun checkTarget(address: String, post: Boolean) {
            val original = Url(address)
            val wire = assertNotNull(policy.wire(original))
            assertEquals(WebVpnUrl.INSTITUTION, wire.host)
            assertEquals(original, policy.logical(wire))
            assertEquals(wire, policy.wire(wire))
            assertEquals(post, policy.canPost(original))
        }
        checkTarget(login, true)
        checkTarget("https://login.xjtu.edu.cn/cas/jwt/publicKey", false)
        checkTarget("https://login.xjtu.edu.cn/attest/api/guard/securephone/valid", true)
        checkTarget(AttendanceLogin.LOGIN_URL, false)
        checkTarget("$portal/auth/portal/semester", false)
        checkTarget("$portal/auth/portal/context", false)
        checkTarget("$portal/auth/cas/exchange", true)
        checkTarget("$graduate/auth/cas/handoff/graduate-student-pc", false)
        for (base in listOf(undergraduate, graduate)) {
            checkTarget("$base/auth/cas/login/student-pc?loginRequestId=test&ticket=fixture", false)
            checkTarget("$base/auth/cas/exchange", true)
            for (read in AttendanceRead.fixed) checkTarget(base + read.path, read.paged)
        }
        val course = assertNotNull(AttendanceRead.courseLocation("123"))
        checkTarget(undergraduate + course.path, false)
        assertNull(policy.wire(Url(graduate + course.path)))
        assertFalse(policy.canPost(Url(graduate + course.path)))
        checkTarget(IclassfaceLogin.LOGIN_URL, true)
        checkTarget("https://org.xjtu.edu.cn/openplatform/oauth/authorizesw?code=fixture", false)
        checkTarget(IclassfaceLogin.BASE_URL + "/oauth/callback/xjtu_new?code=fixture", false)
        checkTarget(IclassfaceLogin.FACE_DETECT_URL, false)
        checkTarget(IclassfaceLogin.CHECKIN_URL, true)
    }

    @Test fun sharedTerminalSelectionAndGraduateHandoffUseTheSamePaths() {
        val cases = listOf(
            Triple("student", "pc", "student-pc"),
            Triple("STUDENT", "H5", "student-h5"),
            Triple("teacher", "pc", "teacher-pc"),
            Triple("TEACHER", "h5", "teacher-h5"),
        )
        assertEquals("student-pc", AttendanceLogin.terminalFor(null, null).target)
        assertEquals("student-pc", AttendanceLogin.terminalFor("unknown", "other").target)
        assertEquals("$portal/auth/cas/login/pc", AttendanceLogin.entryUrlFor(null))
        assertEquals("$undergraduate/auth/cas/login/student-pc",
            AttendanceLogin.entryUrlFor(XJTULogin.AccountType.UNDERGRADUATE))
        assertEquals("$graduate/auth/cas/login/student-pc",
            AttendanceLogin.entryUrlFor(XJTULogin.AccountType.POSTGRADUATE))

        for ((role, channel, expected) in cases) {
            val terminal = AttendanceLogin.terminalFor(role, channel)
            assertEquals("$graduate/auth/cas/login/$expected", terminal.entry(AttendanceLogin.GRADUATE_HOST))
            val handoff = "/sa/auth/cas/handoff/graduate-$expected"
            val student = expected.startsWith("student-")
            assertEquals(student, AttendanceLogin.isSafeHandoffPath(handoff))
            assertFalse(AttendanceLogin.isSafeHandoffPath("$handoff?extra=1"))
            for (base in listOf(portal, undergraduate, graduate)) {
                val origin = base.removeSuffix("/sa")
                for (target in listOf("$base/auth/cas/login/$expected", "$origin/$expected")) {
                    val url = Url(target)
                    assertEquals(url, policy.logical(assertNotNull(policy.wire(url))))
                    assertFalse(policy.canPost(url))
                }
                assertEquals(student, policy.wire(Url(origin + handoff)) != null)
                assertEquals(student, policy.logical(Url(vpn.toVpnUrl(origin + handoff))) != null)
                assertFalse(policy.canPost(Url(origin + handoff)))
            }
        }
    }

    @Test fun portalAndBusinessSitesShareOnlyTheExchangeRequestAndLoginFlow() {
        for (base in listOf(portal, undergraduate, graduate)) {
            val exchange = AttendanceLogin.exchangeRequest(base, "id", "ticket")
            assertEquals("$base/auth/cas/exchange", exchange.url)
            assertEquals(mapOf("Accept" to "application/json", "X-System" to "WEB"), exchange.headers)
            assertEquals("""{"loginRequestId":"id","ticket":"ticket"}""", exchange.json)
            assertTrue(policy.canPost(Url(exchange.url)))
            for (path in listOf("auth/cas/login/pc", "auth/portal/context", "auth/portal/semester")) {
                val url = Url("$base/$path")
                assertEquals(base == portal, policy.wire(url) != null)
                assertEquals(base == portal, policy.logical(Url(vpn.toVpnUrl(url.toString()))) != null)
                assertFalse(policy.canPost(url))
            }
            for (path in listOf("auth/cas/login/teacher-unknown", "auth/cas/handoff/graduate-student-pc/extra",
                "auth/cas/login/student-pc/extra", "auth/portal/semester/extra")) {
                val url = Url("$base/$path")
                assertNull(policy.wire(url))
                assertNull(policy.logical(Url(vpn.toVpnUrl(url.toString()))))
            }
        }
        for (read in AttendanceRead.fixed + assertNotNull(AttendanceRead.courseLocation("123"))) {
            assertNull(policy.wire(Url(portal + read.path)))
            assertFalse(policy.canPost(Url(portal + read.path)))
        }
    }

    @Test fun directAndWrappedDestinationsRejectUnrelatedPathsPortsAndHosts() {
        for (bad in listOf(
            login.replace("https:", "http:"), login.replace("/cas/", ":8443/cas/"),
            "https://login.xjtu.edu.cn/cas/other", "https://outside.example/sa/student/profile", "https://202.117.22.36/sa/",
            "https://org.xjtu.edu.cn/openplatform/other", "$portal/auth/cas/exchange/extra",
            "$graduate/auth/cas/handoff/unknown", "$graduate/student/other",
            "$graduate/student/%2fprofile", "$undergraduate/auth/portal/context",
            IclassfaceLogin.BASE_URL + "/checkin/write",
        )) {
            assertNull(policy.wire(Url(bad)))
            assertNull(policy.wire(Url(vpn.toVpnUrl(bad))))
            assertFalse(policy.canPost(Url(bad)))
        }
        assertNull(policy.wire(Url("https://user@kq.xjtu.edu.cn/sa/")))
        assertNull(policy.header(HttpHeaders.Cookie, "untrusted"))
        assertNull(policy.header(HttpHeaders.Authorization, "untrusted"))
        assertNull(policy.header(HttpHeaders.Referrer, "https://outside.example/"))
    }

    @Test fun checkinPreservesDateFormAndConvertsItsReferer() = runTest {
        val endpoint = IclassfaceLogin.CHECKIN_URL
        val client = CasClient.create(isolatedOrigins = policy, engine = MockEngine { request ->
            assertEquals(vpn.toVpnUrl(endpoint), request.url.toString())
            assertEquals(request.url.toString(), request.headers[HttpHeaders.Referrer])
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("date=2026-06-04", assertIs<OutgoingContent.ByteArrayContent>(request.body).bytes().decodeToString())
            respond("ok")
        })
        try {
            val result = client.exchange(CasRequest(endpoint, mapOf("Referer" to endpoint),
                form = listOf("date" to "2026-06-04")), followRedirects = false)
            assertEquals(Url(endpoint), result.casUrl)
        } finally { client.close() }
    }

    @Test fun sharedGatewayDoesNotForwardTokenOrBodyAcrossLogicalHosts() = runTest {
        val target = vpn.toVpnUrl("$graduate/auth/cas/exchange")
        var calls = 0
        val client = CasClient.create(isolatedOrigins = policy, engine = MockEngine { request ->
            calls++
            if (request.url.toString() == target) {
                assertEquals(HttpMethod.Get, request.method)
                assertNull(request.headers[AttendanceLogin.TOKEN_HEADER])
                respond("ok")
            } else {
                assertEquals("fixture", request.headers[AttendanceLogin.TOKEN_HEADER])
                val status = if (request.method == HttpMethod.Post) HttpStatusCode.TemporaryRedirect else HttpStatusCode.Found
                respond("", status, headersOf(HttpHeaders.Location, target))
            }
        })
        try {
            val headers = mapOf(AttendanceLogin.TOKEN_HEADER to "fixture")
            client.exchange(CasRequest("$undergraduate/student/profile", headers))
            assertEquals(2, calls)
            assertFailsWith<IOException> {
                client.exchange(CasRequest(undergraduate + AttendanceRead.RECORDS.path, headers, json = "{}"))
            }
            assertEquals(3, calls)
        } finally { client.close() }
    }

    @Test fun unwrappedRootPathsStayOnTheLogicalSiteAndDropPreviousQueries() = runTest {
        val callback = IclassfaceLogin.BASE_URL + "/oauth/callback/xjtu_new?code=fixture"
        val calls = mutableListOf<String>()
        val client = CasClient.create(isolatedOrigins = policy, engine = MockEngine { request ->
            val logical = assertNotNull(vpn.fromVpnUrl(request.url.toString()))
            calls += logical
            if (logical == callback) {
                respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "/face/detect"))
            } else respond("ok")
        })
        try {
            assertEquals(Url(IclassfaceLogin.FACE_DETECT_URL), client.exchange(CasRequest(callback)).casUrl)
            assertEquals(listOf(callback, IclassfaceLogin.FACE_DETECT_URL), calls)
        } finally { client.close() }
    }

    @Test fun singleHopHandoffExposesOnlyTheApprovedLogicalLocation() = runTest {
        val source = "$portal/auth/cas/handoff/graduate-student-pc"
        val landing = "$graduate/auth/cas/login/student-pc?loginRequestId=id&ticket=fixture"
        val wrapped = vpn.toVpnUrl(landing)
        val redirects = listOf(wrapped, wrapped.removePrefix("https://" + WebVpnUrl.INSTITUTION), landing)
        var count = 0
        val client = CasClient.create(isolatedOrigins = policy, engine = MockEngine { request ->
            assertEquals(vpn.toVpnUrl(source), request.url.toString())
            respond("", HttpStatusCode.Found, Headers.build {
                append(HttpHeaders.Location, redirects[count++])
                append("X-Fixture", "retained")
            })
        })
        try {
            repeat(redirects.size) {
                val result = client.exchange(CasRequest(source), followRedirects = false)
                assertEquals(landing, result.casHeader(HttpHeaders.Location))
                assertEquals("retained", result.casHeader("X-Fixture"))
                assertFalse(policy.requiresLogin(result))
            }
            assertEquals(redirects.size, count)
        } finally { client.close() }
    }

    @Test fun loginRedirectsAreRecognizedWithoutFollowingOrReplayingTheRequest() = runTest {
        val redirects = listOf(login, "/cas/login?service=test", vpn.toVpnUrl(login), "/login", WebVpnUrl.LOGIN_URL)
        var calls = 0
        val client = CasClient.create(isolatedOrigins = policy, engine = MockEngine { request ->
            assertEquals(vpn.toVpnUrl(IclassfaceLogin.CHECKIN_URL), request.url.toString())
            respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, redirects[calls++]))
        })
        try {
            repeat(redirects.size) {
                val request = CasRequest(IclassfaceLogin.CHECKIN_URL, form = listOf("date" to "2026-06-04"))
                assertTrue(policy.requiresLogin(client.exchange(request, followRedirects = false)))
            }
            assertEquals(redirects.size, calls)
        } finally { client.close() }
    }

    @Test fun unsafeAndAmbiguousManualRedirectsFailClosed() {
        val source = Url(AttendanceLogin.LOGIN_URL)
        val wire = assertNotNull(policy.wire(source))
        for (location in listOf("//outside.example/sa/", "/sa/other", "http://kq.xjtu.edu.cn/sa/",
            vpn.toVpnUrl("https://outside.example/sa/"), "/sa/%2f", "#fragment")) {
            assertFailsWith<CasOriginRejected> {
                policy.redirectHeaders(source, wire, headersOf(HttpHeaders.Location, location))
            }
        }
        assertFailsWith<CasOriginRejected> {
            policy.redirectHeaders(source, wire, Headers.build {
                append(HttpHeaders.Location, login)
                append(HttpHeaders.Location, AttendanceLogin.LOGIN_URL)
            })
        }
    }
}
