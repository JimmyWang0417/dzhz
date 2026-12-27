package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.attendance.AttendanceLogin
import com.xjtu.toolbox.attendance.AttendanceRead
import com.xjtu.toolbox.iclassface.IclassfaceLogin
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.client.engine.mock.*
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.*
import io.ktor.http.content.OutgoingContent
import java.security.KeyPairGenerator
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class AttendanceNetworkModeTest {
    private val vpn = CampusWebVpnCodec { key, bytes, decrypt ->
        Cipher.getInstance("AES/CFB/NoPadding").apply {
            init(if (decrypt) Cipher.DECRYPT_MODE else Cipher.ENCRYPT_MODE,
                SecretKeySpec(key, "AES"), IvParameterSpec(key))
        }.doFinal(bytes)
    }
    private val base = "https://${AttendanceLogin.UNDERGRAD_HOST}/sa"
    private val checkin = CasRequest(IclassfaceLogin.CHECKIN_URL,
        mapOf("Referer" to IclassfaceLogin.CHECKIN_URL), form = listOf("date" to "2026-06-04"))

    private inner class Fixture(
        mode: String = SettingsStore.NETWORK_VPN,
        var viaVpn: Boolean = true,
        var verdict: String? = null,
    ) {
        var offline = false
        var probeTimeout = false
        var probes = 0
        var gateways = 0
        var tokens = 0
        var attendanceReads = 0
        var faceLogins = 0
        var faceReads = 0
        var semesterReads = 0
        var portalExchanges = 0
        var expireReads = 0
        var requests = 0

        val session = CampusSession(
            Account("fixture", "synthetic", rsaPublicKey = publicKey, rsaKeyTime = System.currentTimeMillis()),
            MfaCoordinator(),
            CasClient.create(engine = MockEngine { request ->
                if (request.url == Url(CampusNetworkCheck.URL)) {
                    probes++
                    if (probeTimeout) throw java.net.SocketTimeoutException("synthetic timeout")
                    assertNull(request.headers[AttendanceLogin.TOKEN_HEADER])
                    respond(checkNotNull(verdict))
                } else {
                    assertFalse(viaVpn, "unexpected direct request")
                    serve(this, request, request.url)
                }
            }),
            gatewayCodec = vpn,
            gatewayFactory = { policy ->
                assertTrue(viaVpn, "direct mode should not open the gateway")
                CasClient.create(isolatedOrigins = policy, engine = MockEngine { request ->
                    assertTrue(request.url.isHttps)
                    assertEquals(WebVpnUrl.INSTITUTION, request.url.host)
                    serve(this, request, assertNotNull(policy.logical(request.url)))
                })
            },
            networkMode = { mode },
        )

        private fun serve(scope: MockRequestHandleScope, request: HttpRequestData, url: Url): HttpResponseData = with(scope) {
            requests++
            fun redirect(to: String) = respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, to))
            fun body() = assertIs<OutgoingContent.ByteArrayContent>(request.body).bytes().decodeToString()
            if (url.host != AttendanceLogin.UNDERGRAD_HOST) assertNull(request.headers[AttendanceLogin.TOKEN_HEADER])
            when (url.toString().substringBefore('?')) {
                WebVpnUrl.LOGIN_URL.substringBefore('?') -> {
                    assertEquals(Url(WebVpnUrl.LOGIN_URL), url)
                    gateways++
                    respond("gateway ready")
                }
                "https://login.xjtu.edu.cn/cas/jwt/publicKey" -> respond(publicKey)
                "$base/auth/cas/login/student-pc", AttendanceLogin.LOGIN_URL -> {
                    if (url.parameters["ticket"] == null) redirect("${request.url}?loginRequestId=id&ticket=test")
                    else respond("synthetic landing")
                }
                "$base/auth/cas/exchange" -> {
                    assertEquals(HttpMethod.Post, request.method)
                    assertEquals("WEB", request.headers[AttendanceLogin.SYSTEM_HEADER])
                    respond("""{"code":0,"data":{"tokenValue":"fixture-${++tokens}"}}""")
                }
                base + AttendanceRead.RECORDS.path -> {
                    assertEquals(HttpMethod.Post, request.method)
                    assertEquals("fixture-$tokens", request.headers[AttendanceLogin.TOKEN_HEADER])
                    assertEquals("""{"pageNum":1}""", body())
                    if (offline) throw java.io.IOException("network lost")
                    if (++attendanceReads <= expireReads) redirect("/login/") else respond("""{"code":0,"data":[]}""")
                }
                IclassfaceLogin.LOGIN_URL.substringBefore('?') -> {
                    assertEquals("1543", url.parameters["client_id"])
                    faceLogins++
                    redirect(if (viaVpn) vpn.toVpnUrl(IclassfaceLogin.FACE_DETECT_URL) else IclassfaceLogin.FACE_DETECT_URL)
                }
                IclassfaceLogin.FACE_DETECT_URL -> respond("synthetic landing")
                IclassfaceLogin.CHECKIN_URL -> {
                    assertEquals(HttpMethod.Post, request.method)
                    assertEquals(request.url.toString(), request.headers[HttpHeaders.Referrer])
                    assertEquals("date=2026-06-04", body())
                    if (++faceReads <= expireReads) redirect("/login/") else respond("records")
                }
                "${AttendanceLogin.BASE_URL}/auth/portal/semester" -> {
                    assertEquals(HttpMethod.Get, request.method)
                    when (++semesterReads) {
                        1 -> redirect("/login/")
                        2 -> respond("""{"code":4001}""")
                        else -> respond("""{"code":0,"data":{"undergraduate":{"scope":"BK","available":true,
                            "payload":{"semester":{"academicYear":"2025-2026","semesterName":"第二学期"},"courses":[]}}}}""")
                    }
                }
                "${AttendanceLogin.BASE_URL}/auth/cas/exchange" -> {
                    portalExchanges++
                    assertEquals(HttpMethod.Post, request.method)
                    assertContains(body(), """"ticket":"test"""")
                    respond("""{"code":0}""")
                }
                else -> error("Unexpected fixture path ${url.encodedPath}")
            }
        }

        suspend fun attendance() = session.attendanceRead(AttendanceRead.RECORDS, """{"pageNum":1}""", interactive = false)
        suspend fun face() = session.checkinRecords(checkin, interactive = false).casText()
    }

    @Test fun bothAttendanceSitesFollowTheModeAndAutomaticProbe() = runTest {
        data class Case(val mode: String, val vpn: Boolean, val response: String? = null)
        for (case in listOf(
            Case(SettingsStore.NETWORK_DIRECT, false),
            Case(SettingsStore.NETWORK_VPN, true),
            Case(SettingsStore.NETWORK_AUTO, false, """{"code":0,"data":true}"""),
            Case(SettingsStore.NETWORK_AUTO, true, """{"code":0,"data":false}"""),
            Case(SettingsStore.NETWORK_AUTO, false, """{"code":-1}"""),
        )) with(Fixture(case.mode, case.vpn, case.response)) {
            try {
                assertFalse(session.browserUsesGateway(LoginType.ATTENDANCE))
                repeat(2) {
                    assertEquals(200, attendance().first)
                    assertEquals("records", face())
                }
                assertEquals(if (verdict == null) 0 else 2, probes)
                assertEquals(if (viaVpn) 2 else 0, gateways)
                assertEquals(1, tokens)
                assertEquals(1, faceLogins)
                for (type in listOf(LoginType.ATTENDANCE, LoginType.ICLASSFACE)) {
                    assertTrue(session.isSiteReady(type))
                    assertEquals(viaVpn, session.browserUsesGateway(type))
                }
            } finally { session.close() }
        }
    }

    // MockEngine responds on a real dispatcher. Virtual time can expire the route probe before it responds.
    @Test fun switchRechecksOnlyTheRouteAndLeavesBusinessCallsToTheCaller() = runBlocking {
        val direct = """{"code":0,"data":true}"""
        val gateway = """{"code":0,"data":false}"""
        with(Fixture(SettingsStore.NETWORK_AUTO, false, direct)) {
            try {
                attendance()
                val first = session.sites[LoginType.ATTENDANCE]
                val before = requests
                suspend fun notify(online: Boolean = true, current: Boolean = true) {
                    session.refreshNetworkRoute({ online }, { current })
                }
                notify(false)
                notify(current = false)
                assertEquals(1, probes)
                probeTimeout = true
                notify()
                probeTimeout = false
                assertSame(first, session.sites[LoginType.ATTENDANCE])
                verdict = """{"code":-1}"""
                notify()
                verdict = direct
                notify()
                assertSame(first, session.sites[LoginType.ATTENDANCE])
                verdict = gateway
                var checks = 0
                session.refreshNetworkRoute({ true }, { ++checks == 1 })
                assertSame(first, session.sites[LoginType.ATTENDANCE])
                notify()
                assertFalse(session.isSiteReady(LoginType.ATTENDANCE))
                assertEquals(before, requests)
                assertEquals(0, gateways)
                viaVpn = true
                assertEquals(6, probes)
                val afterSwitch = probes
                attendance()
                assertEquals(afterSwitch, probes)
                assertTrue(session.browserUsesGateway(LoginType.ATTENDANCE))
                val beforeReturn = requests
                verdict = direct
                notify()
                assertEquals(beforeReturn, requests)
                assertFalse(session.isSiteReady(LoginType.ATTENDANCE))
                viaVpn = false
                attendance()
                assertFalse(session.browserUsesGateway(LoginType.ATTENDANCE))
                assertEquals(3, attendanceReads)
            } finally { session.close() }
        }
    }

    @Test fun networkLossInvalidatesOnlyTheOldRouteAndDoesNotReplayTheRead() = runTest {
        with(Fixture(SettingsStore.NETWORK_AUTO, false, """{"code":0,"data":true}""")) {
            try {
                attendance()
                offline = true
                assertFailsWith<java.io.IOException> { attendance() }
                assertFalse(session.isSiteReady(LoginType.ATTENDANCE))
                assertEquals(1, probes)
                assertEquals(1, tokens)
                offline = false
                viaVpn = true
                verdict = """{"code":0,"data":false}"""
                assertEquals(200, attendance().first)
                assertTrue(session.browserUsesGateway(LoginType.ATTENDANCE))
                assertEquals(2, probes)
                assertEquals(2, tokens)
            } finally { session.close() }
        }
    }

    @Test fun gatewayLoginRedirectRenewsEachReadOnceWithFreshCredentials() = runTest {
        with(Fixture()) {
            try {
                expireReads = 1
                assertEquals(200, attendance().first)
                assertEquals("records", face())
                assertEquals(2, tokens)
                assertEquals(2, attendanceReads)
                assertEquals(2, faceLogins)
                assertEquals(2, faceReads)
                assertEquals(4, gateways)
            } finally { session.close() }
        }
    }

    @Test fun repeatedGatewayExpiryDiscardsBothSitesWithoutAnotherReplay() = runTest {
        with(Fixture()) {
            try {
                expireReads = 3
                assertFailsWith<AuthExpiredException> { attendance() }
                assertFailsWith<AuthExpiredException> { face() }
                assertEquals(2, attendanceReads)
                assertEquals(2, faceReads)
                for (type in listOf(LoginType.ATTENDANCE, LoginType.ICLASSFACE)) {
                    assertFalse(session.isSiteReady(type))
                    assertFalse(session.browserUsesGateway(type))
                }
            } finally { session.close() }
        }
    }

    @Test fun portalRenewsGatewayThenExchangesItsOwnTicketWithoutTheBusinessToken() = runTest {
        with(Fixture()) {
            try {
                val term = session.portalSchedule(interactive = false).single()
                assertEquals("BK", term.scope)
                assertEquals("2025-2026-2", term.termCode)
                assertEquals(2, gateways)
                assertEquals(3, semesterReads)
                assertEquals(1, portalExchanges)
                assertEquals(1, tokens)
            } finally { session.close() }
        }
    }

    @Test fun closingAccountRetiresGatewayAndStopsAllFurtherReads() = runTest {
        with(Fixture()) {
            try {
                attendance()
                face()
            } finally { session.close() }
            val before = requests
            assertFailsWith<CancellationException> { attendance() }
            assertFailsWith<CancellationException> { face() }
            assertFailsWith<CancellationException> { session.portalSchedule(false) }
            assertEquals(before, requests)
            for (type in listOf(LoginType.ATTENDANCE, LoginType.ICLASSFACE)) {
                assertFalse(session.isSiteReady(type))
                assertFalse(session.browserUsesGateway(type))
            }
        }
    }

    private companion object {
        val publicKey by lazy {
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            Base64.getEncoder().encodeToString(pair.public.encoded)
        }
    }
}
