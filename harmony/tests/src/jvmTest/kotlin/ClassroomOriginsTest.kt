package com.xjtu.toolbox.auth

import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import io.ktor.http.headersOf
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.test.*

class ClassroomOriginsTest {
    private val vpn = CampusWebVpnCodec { key, bytes, decrypt ->
        Cipher.getInstance("AES/CFB/NoPadding").apply {
            init(if (decrypt) Cipher.DECRYPT_MODE else Cipher.ENCRYPT_MODE,
                SecretKeySpec(key, "AES"), IvParameterSpec(key))
        }.doFinal(bytes)
    }
    private val policies = listOf(ClassroomOrigins(null), ClassroomOrigins(vpn))
    private val login = "https://login.xjtu.edu.cn"
    private val phone = "/attest/api/guard/securephone"

    @Test fun classroomAndMfaMethodsAreBoundToTheirOwnHostsAndPaths() {
        for (policy in policies) {
            fun checkTarget(address: String, post: Boolean) {
                val url = Url(address)
                val wire = assertNotNull(policy.wire(url))
                assertEquals(if (policy.throughVpn) WebVpnUrl.INSTITUTION else url.host, wire.host)
                assertEquals(url, policy.logical(wire))
                assertEquals(post, policy.canPost(url))
            }
            checkTarget(JsLogin.LOGIN_URL, true)
            checkTarget(JsLogin.SERVICE_URL + "?ticket=ST-fixture", false)
            checkTarget(JsLogin.EXCHANGE_URL, true)
            checkTarget(JsLogin.SCHEDULE_URL, true)
            checkTarget("https://org.xjtu.edu.cn/openplatform/oauth/authorize", false)
            checkTarget("$login/cas/mfa/detect", true)
            checkTarget("$login/cas/mfa/initByType/securephone?state=fixture", false)
            checkTarget("$login/cas/sec/initByType/securephone?state=fixture", false)
            checkTarget("$login$phone/send", true)
            checkTarget("$login$phone/valid", true)
            for (bad in listOf(
                "$login$phone/send/other", "$login$phone/valid%2f", "$login/cas/other",
                "$login:8443$phone/send", "http://login.xjtu.edu.cn$phone/send",
                JsLogin.BASE_URL + "$phone/valid", "https://org.xjtu.edu.cn$phone/send",
                JsLogin.SCHEDULE_URL + "?extra=1", JsLogin.EXCHANGE_URL + "/extra",
                "https://kq.xjtu.edu.cn/sa/auth/cas/exchange",
            )) {
                assertNull(policy.wire(Url(bad)), bad)
                assertNull(policy.wire(Url(vpn.toVpnUrl(bad))), bad)
                assertFalse(policy.canPost(Url(bad)), bad)
            }
        }
    }

    @Test fun redirectsResolveAgainstLogicalClassroomCasOrGatewayWithoutCarryingOldQueries() {
        val source = Url(JsLogin.SERVICE_URL + "?ticket=ST-old")
        val landing = JsLogin.SERVICE_URL + "?ticket=ST-new"
        val wrapped = vpn.toVpnUrl(landing)
        val wrappedPath = wrapped.removePrefix("https://" + WebVpnUrl.INSTITUTION)
        for (policy in policies) {
            val wire = assertNotNull(policy.wire(source))
            fun redirect(value: String) = policy.redirectHeaders(source, wire,
                headersOf(HttpHeaders.Location, value))[HttpHeaders.Location]
            assertEquals(JsLogin.SCHEDULE_URL, redirect("/server/onlineSchedule/dataList"))
            assertEquals("$login/cas/login?service=fixture", redirect("/cas/login?service=fixture"))
            assertEquals(landing, redirect("/?ticket=ST-new"))
            if (policy.throughVpn) {
                assertEquals(landing, redirect(wrapped))
                assertEquals(landing, redirect(wrappedPath))
                assertEquals("https://" + WebVpnUrl.INSTITUTION + "/login", redirect("/login"))
            } else {
                for (value in listOf(wrapped, wrappedPath, "/login")) {
                    assertFailsWith<CasOriginRejected> { redirect(value) }
                }
            }
            for (bad in listOf("//outside.example/", "/cas/other", "/server/other", "#fragment",
                vpn.toVpnUrl("https://outside.example/"))) {
                assertFailsWith<CasOriginRejected> { redirect(bad) }
            }
            assertFailsWith<CasOriginRejected> {
                policy.redirectHeaders(source, wire, Headers.build {
                    append(HttpHeaders.Location, landing)
                    append(HttpHeaders.Location, JsLogin.LOGIN_URL)
                })
            }
        }
    }
}
