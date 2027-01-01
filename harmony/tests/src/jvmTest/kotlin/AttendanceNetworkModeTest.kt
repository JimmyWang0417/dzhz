package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.attendance.AttendanceLogin
import com.xjtu.toolbox.attendance.AttendanceRead
import com.xjtu.toolbox.attendance.KqHttp
import com.xjtu.toolbox.attendance.KqPortal
import com.xjtu.toolbox.iclassface.IclassfaceLogin
import com.xjtu.toolbox.settings.SettingsStore
import io.ktor.client.engine.mock.*
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.*
import io.ktor.http.content.OutgoingContent
import java.security.KeyPairGenerator
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.*

// Gateway-proxied cases (viaVpn = true) previously injected CampusSession(gatewayFactory = ...),
// which upstream/dev #1544 removed in favor of private CasClient.create() inside CampusSession.
// Direct-mode and portal cases remain covered here via CampusSession.channel(...).
class AttendanceNetworkModeTest {
    private val base = "https://${AttendanceLogin.UNDERGRAD_HOST}/sa"
    private val checkin = CasRequest(
        IclassfaceLogin.CHECKIN_URL,
        mapOf("Referer" to IclassfaceLogin.CHECKIN_URL),
        form = listOf("date" to "2026-06-04"),
    )

    private inner class Fixture(
        mode: String = SettingsStore.NETWORK_DIRECT,
        var verdict: String? = null,
    ) {
        var offline = false
        var probes = 0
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
                    assertNull(request.headers[AttendanceLogin.TOKEN_HEADER])
                    respond(checkNotNull(verdict))
                } else {
                    serve(this, request, request.url)
                }
            }),
            networkMode = { mode },
        )

        private fun serve(scope: MockRequestHandleScope, request: HttpRequestData, url: Url): HttpResponseData = with(scope) {
            requests++
            fun redirect(to: String) = respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, to))
            fun body() = assertIs<OutgoingContent.ByteArrayContent>(request.body).bytes().decodeToString()
            if (url.host != AttendanceLogin.UNDERGRAD_HOST) assertNull(request.headers[AttendanceLogin.TOKEN_HEADER])
            when (url.toString().substringBefore('?')) {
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
                    if (++attendanceReads <= expireReads) redirect("https://login.xjtu.edu.cn/cas/login") else respond("""{"code":0,"data":[]}""")
                }
                IclassfaceLogin.LOGIN_URL.substringBefore('?') -> {
                    assertEquals("1543", url.parameters["client_id"])
                    faceLogins++
                    redirect(IclassfaceLogin.FACE_DETECT_URL)
                }
                IclassfaceLogin.FACE_DETECT_URL -> respond("synthetic landing")
                IclassfaceLogin.CHECKIN_URL -> {
                    assertEquals(HttpMethod.Post, request.method)
                    assertEquals(request.url.toString(), request.headers[HttpHeaders.Referrer])
                    assertEquals("date=2026-06-04", body())
                    if (++faceReads <= expireReads) redirect("https://login.xjtu.edu.cn/cas/login") else respond("records")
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

        suspend fun attendance() = session.channel(LoginType.ATTENDANCE, interactive = false).read(
            CasRequest(base + AttendanceRead.RECORDS.path, AttendanceLogin.headers, json = """{"pageNum":1}"""),
        )
        suspend fun face() = session.channel(LoginType.ICLASSFACE, interactive = false).read(checkin).text
    }

    @Test fun bothAttendanceSitesFollowDirectMode() = runTest {
        with(Fixture(SettingsStore.NETWORK_DIRECT)) {
            try {
                assertFalse(session.browserUsesGateway(LoginType.ATTENDANCE))
                repeat(2) {
                    assertEquals(200, attendance().code)
                    assertEquals("records", face())
                }
                assertEquals(0, probes)
                assertEquals(1, tokens)
                assertEquals(1, faceLogins)
                for (type in listOf(LoginType.ATTENDANCE, LoginType.ICLASSFACE)) {
                    assertTrue(session.isSiteReady(type))
                    assertFalse(session.browserUsesGateway(type))
                }
            } finally { session.close() }
        }
    }

    @Test fun directExpiryRenewsEachReadOnceWithFreshCredentials() = runTest {
        with(Fixture()) {
            try {
                expireReads = 1
                assertEquals(200, attendance().code)
                assertEquals("records", face())
                assertEquals(2, tokens)
                assertEquals(2, attendanceReads)
                assertEquals(2, faceLogins)
                assertEquals(2, faceReads)
            } finally { session.close() }
        }
    }

    @Test fun repeatedExpiryDiscardsBothSitesWithoutAnotherReplay() = runTest {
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

    @Test fun closingAccountStopsAllFurtherReads() = runTest {
        with(Fixture()) {
            try {
                attendance()
                face()
            } finally { session.close() }
            val before = requests
            assertFailsWith<AccountSwitchedException> { attendance() }
            assertFailsWith<AccountSwitchedException> { face() }
            assertFailsWith<AccountSwitchedException> { KqPortal.currentSemester(session.channel(LoginType.ATTENDANCE, false)) }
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
