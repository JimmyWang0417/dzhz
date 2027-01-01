package com.xjtu.toolbox.auth

import com.xjtu.toolbox.home.EnrollmentCertificate
import com.xjtu.toolbox.lms.LmsLogin
import com.xjtu.toolbox.lms.LmsPath
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import io.ktor.http.*
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.test.*

// End-to-end gateway mock tests previously injected CampusSession(gatewayFactory = ...),
// which upstream/dev #1544 removed in favor of private CasClient.create() inside CampusSession.
// All origin, callback, header, and redirect policy assertions remain active here.
class LearningGatewayTest {
    private val vpn = CampusWebVpnCodec { key, bytes, decrypt ->
        Cipher.getInstance("AES/CFB/NoPadding").apply {
            init(if (decrypt) Cipher.DECRYPT_MODE else Cipher.ENCRYPT_MODE,
                SecretKeySpec(key, "AES"), IvParameterSpec(key))
        }.doFinal(bytes)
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
        for (route in LmsPath.entries.filterNot { it.write }) {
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
