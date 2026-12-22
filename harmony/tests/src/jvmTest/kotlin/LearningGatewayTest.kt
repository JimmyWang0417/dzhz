package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.BrowserLoginScope
import com.xjtu.toolbox.account.browserCookieInstalls
import com.xjtu.toolbox.browser.BrowserDestination
import com.xjtu.toolbox.browser.BrowserPreferences
import com.xjtu.toolbox.home.EnrollmentCertificate
import com.xjtu.toolbox.lms.LmsLogin
import com.xjtu.toolbox.lms.LmsPath
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.*
import java.security.KeyPairGenerator
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class LearningGatewayTest {
    private val vpn = CampusWebVpnCodec { key, bytes, decrypt ->
        Cipher.getInstance("AES/CFB/NoPadding").apply {
            init(if (decrypt) Cipher.DECRYPT_MODE else Cipher.ENCRYPT_MODE,
                SecretKeySpec(key, "AES"), IvParameterSpec(key))
        }.doFinal(bytes)
    }
    private val publicKey by lazy {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        Base64.getEncoder().encodeToString(key.public.encoded)
    }

    private fun session(serve: MockRequestHandleScope.(HttpRequestData, Url) -> HttpResponseData) =
        CampusSession(
            Account("fixture", "synthetic", rsaPublicKey = publicKey, rsaKeyTime = System.currentTimeMillis()),
            MfaCoordinator(),
            CasClient.create(engine = MockEngine { error("Unexpected direct request") }),
            networkMode = { SettingsStore.NETWORK_VPN },
            allSitesViaWebVpn = true,
            gatewayCodec = vpn,
            gatewayFactory = { policy ->
                assertIs<LearningOrigins>(policy)
                CasClient.create(isolatedOrigins = policy, engine = MockEngine { request ->
                    assertTrue(request.url.isHttps)
                    assertEquals(WebVpnUrl.INSTITUTION, request.url.host)
                    val logical = assertNotNull(policy.logical(request.url))
                    when (logical.toString()) {
                        WebVpnUrl.LOGIN_URL -> respond("gateway ready", headers = headersOf(
                            HttpHeaders.SetCookie, "wengine_vpn_ticketwebvpn_xjtu_edu_cn=fixture; Path=/; Secure; HttpOnly",
                        ))
                        "https://login.xjtu.edu.cn/cas/jwt/publicKey" -> respond(publicKey)
                        else -> serve(request, logical)
                    }
                })
            },
        )

    @Test
    fun lmsUsesScopedSessionAndHandsSignedMediaToAnonymousClient() = runTest {
        val base = LmsLogin.BASE_URL
        val media = "https://media.xjtu.edu.cn/doc.pdf?signature=fixture%2Bvalue"
        val pdf = "%PDF-fixture".encodeToByteArray()
        val anonymous = HttpClient(MockEngine { request ->
            assertEquals(Url(media), request.url)
            assertNull(request.headers[HttpHeaders.Cookie])
            assertNull(request.headers[HttpHeaders.Authorization])
            respond(pdf, headers = headersOf(HttpHeaders.ContentType, "application/pdf"))
        }) { followRedirects = false }
        val session = session { request, url ->
            when (url.toString().substringBefore('?')) {
                LmsLogin.AUTH_URL -> {
                    val state = assertNotNull(url.parameters["state"])
                    respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location,
                        "$base/en/auth/callback?code=fixture&state=$state"))
                }
                "$base/en/auth/callback" -> respond("callback")
                LmsLogin.TOKEN_URL -> {
                    assertEquals(HttpMethod.Post, request.method)
                    respond("""{"access_token":"synthetic"}""")
                }
                "$base/next/api/login" -> respond("", headers = headersOf(LmsLogin.SESSION_HEADER, "synthetic-session"))
                "$base/api/my-courses", "$base/api/uploads/15/blob" -> {
                    assertContains(request.headers[HttpHeaders.Cookie].orEmpty(), "session=synthetic-session")
                    assertEquals(vpn.toVpnUrl("$base/user/courses"), request.headers[HttpHeaders.Referrer])
                    if (url.encodedPath.endsWith("/blob")) {
                        respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, vpn.toVpnUrl(media)))
                    } else {
                        assertEquals(HttpMethod.Post, request.method)
                        respond("""{"courses":[]}""")
                    }
                }
                else -> error("Unexpected LMS route")
            }
        }
        try {
            assertEquals("""{"courses":[]}""", session.requestLms("$base/api/my-courses", "", interactive = true))
            assertFailsWith<IllegalArgumentException> {
                session.requestLms(XJTULogin.JWXT_URL, null, interactive = true)
            }
            val document = session.lmsAttachment("/api/uploads/15/blob", "doc.pdf", "application/pdf", anonymous)
            assertContentEquals(pdf, document.bytes)
        } finally {
            session.close()
            anonymous.close()
        }
    }

    @Test
    fun transcriptUsesLoginCookieOnGatewayForFormsAndPdf() = runTest {
        val base = DzpzLogin.BASE_URL
        val page = "$base/spa/workflow/static4form/index.html"
        val operation = "$base/api/workflow/reqform/requestOperation"
        var writes = 0
        val pdf = "%PDF-fixture".encodeToByteArray()
        val session = session { request, url ->
            when (url.encodedPath) {
                "/login/Login.jsp" -> if (url.parameters["code"] == null) {
                    respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "/login/Login.jsp?code=fixture"))
                } else {
                    respond("", HttpStatusCode.Found, headersOf(
                        HttpHeaders.Location to listOf("/wui/index.html"),
                        HttpHeaders.SetCookie to listOf("loginidweaver=17; Path=/; Secure; HttpOnly"),
                    ))
                }
                "/wui/index.html" -> respond("fixture")
                "/api/workflow/reqform/loadForm" -> {
                    assertEquals(HttpMethod.Post, request.method)
                    assertContains(request.headers[HttpHeaders.Cookie].orEmpty(), "loginidweaver=17")
                    respond("{}")
                }
                "/api/workflow/reqform/requestOperation" -> {
                    writes++
                    respond("", HttpStatusCode.PermanentRedirect, headersOf(HttpHeaders.Location, operation))
                }
                "/weaver/file/download" -> {
                    assertEquals("fixture+value", url.parameters["ticket"])
                    assertEquals(vpn.toVpnUrl(page), request.headers[HttpHeaders.Referrer])
                    assertContains(request.headers[HttpHeaders.Cookie].orEmpty(), "loginidweaver=17")
                    respond(pdf, headers = headersOf(HttpHeaders.ContentType, "application/pdf"))
                }
                else -> error("Unexpected transcript route")
            }
        }
        try {
            assertEquals("17", session.transcriptUserId())
            for (original in EnrollmentCertificate.entries.map { it.url } + EnrollmentCertificate.HOME) {
                val page = BrowserDestination(original, "")
                assertEquals(LoginType.DZPZ, page.site)
                val certificate = page.resolve(true, vpn).url
                assertEquals(vpn.toVpnUrl(original), certificate)
                assertEquals(original, vpn.fromVpnUrl(certificate))
                assertTrue(BrowserPreferences.desktopByDefault(certificate, vpn))
                val install = session.browserCookieInstalls(certificate, BrowserLoginScope.SCHOOL_LINK).single()
                assertEquals(certificate.substringBefore('#'), install.url)
                assertTrue(install.line.startsWith("wengine_vpn_ticketwebvpn_xjtu_edu_cn=fixture;"))
                assertTrue(session.browserCookieInstalls("$certificate&other=1", BrowserLoginScope.SCHOOL_LINK).isEmpty())
            }
            val home = vpn.toVpnUrl(EnrollmentCertificate.HOME)
            for (other in listOf(home.removeSuffix("/"), "${home}other", "${home}?next=other", "${home}#other")) {
                assertTrue(session.browserCookieInstalls(other, BrowserLoginScope.SCHOOL_LINK).isEmpty())
            }
            val form = CasRequest("$base/api/workflow/reqform/loadForm", form = listOf("iscreate" to "1"))
            assertEquals("{}", session.requestTranscript(form).casText())
            val download = CasRequest("$base/weaver/file/download?ticket=fixture%2Bvalue",
                mapOf("Referer" to page), transcriptPdf = true)
            assertContentEquals(pdf, session.requestTranscript(download).casBytes())
            assertEquals(308, assertFailsWith<CampusHttpError> {
                session.requestTranscript(CasRequest(operation, form = listOf("iscreate" to "1")))
            }.status)
            assertEquals(1, writes)
        } finally {
            session.close()
        }
    }

    @Test
    fun sharedCallbacksKeepGatewayLocaleAndHeaderLimits() {
        val lms = LearningOrigins(LoginType.LMS, vpn)
        for (prefix in listOf("", "/en", "/zh-CN")) {
            val callback = Url("${LmsLogin.BASE_URL}$prefix/auth/callback?code=fixture")
            assertTrue(LmsLogin.isCallback(callback, strictLocale = false))
            assertNotNull(lms.wire(callback))
            assertFalse(lms.canPost(callback))
        }
        val nested = Url("${LmsLogin.BASE_URL}/extra/en/auth/callback")
        assertTrue(LmsLogin.isCallback(nested, strictLocale = false))
        assertNull(lms.wire(nested))
        assertNull(lms.wire(Url(LmsLogin.REDIRECT_URI + "/extra")))
        assertNull(lms.wire(Url(LmsLogin.REDIRECT_URI + "#fragment")))
        assertFalse(LmsLogin.isCallback(Url("${DzpzLogin.BASE_URL}/auth/callback"), strictLocale = false))
        val api = LmsLogin.API_HEADERS
        val referer = api.getValue(HttpHeaders.Referrer)
        assertEquals(vpn.toVpnUrl(referer), lms.header(HttpHeaders.Referrer, referer))
        assertEquals("application/json, text/plain, */*", lms.header(HttpHeaders.Accept, api.getValue(HttpHeaders.Accept)))
        assertEquals("XMLHttpRequest", lms.header("x-requested-with", "XMLHttpRequest"))
        assertNull(lms.header("X-Requested-With", "other"))
        assertNull(lms.header(HttpHeaders.Cookie, "session=fixture"))
        assertNull(lms.header(HttpHeaders.Referrer, DzpzLogin.INDEX_URL))
    }

    @Test
    fun transcriptAndCertificateUseOneHostAndFormPage() {
        val dzpz = LearningOrigins(LoginType.DZPZ, vpn)
        val login = Url(DzpzLogin.DZPZ_LOGIN_ENTRY + "?code=fixture")
        assertTrue(DzpzLogin.isLoginEntry(login))
        assertNotNull(dzpz.wire(login))
        assertFalse(dzpz.canPost(login))
        assertNull(dzpz.wire(Url(DzpzLogin.DZPZ_LOGIN_ENTRY + "/other")))
        assertEquals("${DzpzLogin.BASE_URL}/", EnrollmentCertificate.HOME)
        for (certificate in EnrollmentCertificate.entries) {
            assertEquals(LoginType.DZPZ, AppRoute.Browser(certificate.url).loginType)
            val form = certificate.url.substringBefore('#')
            assertEquals(vpn.toVpnUrl(form), dzpz.header(HttpHeaders.Referrer, form))
            assertFalse(dzpz.canPost(Url(form)))
            assertNull(dzpz.wire(Url(certificate.url)))
        }
        assertNull(AppRoute.Browser("${DzpzLogin.BASE_URL}.other/").loginType)
        assertNull(dzpz.wire(Url("${DzpzLogin.BASE_URL}/weaver/file/upload")))
    }

    @Test
    fun sitePathsMethodsAndAnonymousHandoffAreSeparate() {
        val lms = LearningOrigins(LoginType.LMS, vpn)
        val dzpz = LearningOrigins(LoginType.DZPZ, vpn)
        val base = LmsLogin.BASE_URL
        val profile = Url("$base/api/profile")
        val form = Url(DzpzLogin.BASE_URL + "/api/workflow/reqform/requestOperation")
        val blob = Url("$base/api/uploads/15/blob")
        val media = "https://media.xjtu.edu.cn/doc.pdf?signature=fixture"
        assertNotNull(lms.wire(Url(base)))
        assertNotNull(dzpz.wire(Url(DzpzLogin.BASE_URL)))
        assertTrue(dzpz.canPost(form))
        assertNull(lms.wire(assertNotNull(dzpz.wire(form))))
        assertNull(dzpz.wire(assertNotNull(lms.wire(profile))))
        for (route in LmsPath.entries.filterNot { it.receipt }) {
            val url = Url("$base/${route.path(8, 9)}")
            assertNotNull(lms.wire(url), route.name)
            assertFalse(lms.canPost(url), route.name)
        }
        assertFalse(lms.canPost(profile))
        assertFalse(lms.canPost(Url(LmsLogin.AUTH_URL)))
        assertTrue(lms.canPost(Url("$base/ntf/users/7/notifications/read?types=one&types=two")))
        assertTrue(lms.canPost(Url("$base/api/bulletins/5/read?org_id=3")))
        assertFalse(lms.canPost(Url("$base/api/bulletins/5/read?org_id=3&next=other")))
        assertNull(lms.wire(Url("$base/api/uploads/15%2Fblob")))
        assertNull(lms.wire(Url(media)))
        assertNull(lms.header(HttpHeaders.Authorization, "fixture"))
        val link = headersOf(HttpHeaders.Location, media)
        assertEquals(media, lms.redirectHeaders(blob, assertNotNull(lms.wire(blob)), link)[HttpHeaders.Location])
        assertFailsWith<CasOriginRejected> {
            lms.redirectHeaders(profile, assertNotNull(lms.wire(profile)), link)
        }
    }
}
