package com.xjtu.toolbox.auth

import com.xjtu.toolbox.attendance.AttendanceLogin
import com.xjtu.toolbox.attendance.KqPortalProtocol
import com.xjtu.toolbox.schedule.JsScheduleCore
import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import java.security.KeyPairGenerator
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

import kotlinx.coroutines.test.runTest
import kotlin.test.*

class ScheduleSourcesTest {
    private val vpn = CampusWebVpnCodec { key, bytes, decrypt ->
        Cipher.getInstance("AES/CFB/NoPadding").apply {
            init(if (decrypt) Cipher.DECRYPT_MODE else Cipher.ENCRYPT_MODE,
                SecretKeySpec(key, "AES"), IvParameterSpec(key))
        }.doFinal(bytes)
    }

    @Test fun classroomOnlyUsesGatewayAndReusesItsGrant() = kotlinx.coroutines.runBlocking {
        val policy = ClassroomOrigins(vpn)
        val grantCount = java.util.concurrent.atomic.AtomicInteger()
        val weekCount = java.util.concurrent.atomic.AtomicInteger()
        val landing = JsLogin.SERVICE_URL + "?ticket=ST-fixture"
        assertNull(policy.wire(Url("https://js.xjtu.edu.cn/other")))
        assertFalse(policy.canPost(Url(landing)))
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val encoded = Base64.getEncoder().encodeToString(key.public.encoded)
        val owner = CampusSession(Account("fixture", "fixture", rsaPublicKey = encoded,
            rsaKeyTime = System.currentTimeMillis()), MfaCoordinator(),
            CasClient.create(engine = MockEngine { error("must not use the ordinary session") }),
            classroomClientFactory = {
                CasClient.create(isolatedOrigins = policy, engine = MockEngine { request ->
                    assertTrue(request.url.isHttps)
                    assertEquals(WebVpnUrl.INSTITUTION, request.url.host)
                    when (val url = vpn.fromVpnUrl(request.url.toString()) ?: request.url.toString()) {
                        WebVpnUrl.LOGIN_URL -> respond("gateway")
                        "https://login.xjtu.edu.cn/cas/jwt/publicKey" -> respond(encoded)
                        JsLogin.LOGIN_URL -> respond("", HttpStatusCode.Found,
                            headersOf(HttpHeaders.Location, vpn.toVpnUrl(landing)))
                        landing -> respond("ok")
                        JsLogin.EXCHANGE_URL -> {
                            grantCount.incrementAndGet()
                            assertNull(request.headers[JsLogin.TOKEN_HEADER])
                            respond("""{"code":200,"data":{"tokenValue":"fixture","tokenTimeout":36000}}""")
                        }
                        JsLogin.SCHEDULE_URL -> {
                            assertEquals(HttpMethod.Post, request.method)
                            assertEquals("fixture", request.headers[JsLogin.TOKEN_HEADER])
                            assertEquals("WEB", request.headers[JsLogin.SYSTEM_HEADER])
                            weekCount.incrementAndGet()
                            respond("""{"code":400}""")
                        }
                        else -> error("unexpected classroom route: " + Url(url).encodedPath)
                    }
                })
            })
        try {
            repeat(2) { assertTrue(owner.classroomSchedule("2026-2027-1", false).isEmpty()) }
            assertEquals(1, grantCount.get())
            assertEquals(40, weekCount.get())
        } finally { owner.close() }
    }

    private fun reply(url: String, body: String) = CasResponse(Url(url), 200, body.encodeToByteArray(), Headers.Empty)

    @Test fun portalOpensOnceThenRetriesWithoutBusinessToken() = runTest {
        val urls = mutableListOf<String>()
        val result = KqPortalProtocol.currentSemester { request ->
            urls.add(request.url)
            when (urls.size) {
                1 -> reply(request.url, """{"code":401}""")
                2 -> reply(AttendanceLogin.BASE_URL + "/?ticket=ST-fake&loginRequestId=test", "")
                3 -> {
                    assertEquals("""{"loginRequestId":"test","ticket":"ST-fake"}""", request.json)
                    reply(request.url, """{"code":0}""")
                }
                4 -> reply(request.url, """{"code":0,"data":{}}""")
                else -> error("unexpected retry")
            }
        }
        assertTrue(result.isEmpty())
        val path = AttendanceLogin.BASE_URL + "/auth/portal/semester"
        assertEquals(listOf(path, AttendanceLogin.LOGIN_URL, AttendanceLogin.BASE_URL + "/auth/cas/exchange", path), urls)
    }

    @Test fun portalRejectsUnrelatedLanding() = runTest {
        var requests = 0
        assertFailsWith<kotlinx.io.IOException> {
            KqPortalProtocol.currentSemester {
                requests++
                reply("https://example.org/?ticket=ST-test&loginRequestId=x", "{}")
            }
        }
        assertEquals(2, requests)
    }

    @Test fun classroomValidatesServiceAndExpiry() {
        assertEquals("ST-demo", JsLogin.findTicket(reply(JsLogin.SERVICE_URL + "?ticket=ST-demo", "")))
        assertNull(JsLogin.findTicket(reply("https://example.org/?ticket=ST-demo", "")))
        assertNull(JsLogin.findTicket(reply("http://js.xjtu.edu.cn/?ticket=ST-demo", "")))
        assertTrue(JsLogin.validUntil(600001, 0))
        assertFalse(JsLogin.validUntil(600000, 0))
        assertTrue(JsLogin.expiredBody("""{"code":401}"""))
    }

    @Test fun classroomReadsTailOnlyForLateCourses() = runTest {
        for (hasLateCourse in listOf(false, true)) {
            var count = 0
            val result = JsScheduleCore { req ->
                count++
                assertEquals(JsLogin.SCHEDULE_URL, req.url)
                val body = assertNotNull(req.json)
                assertTrue(body.contains("2026-2027-1"))
                200 to if (hasLateCourse && body.contains(""""skzc":"20"""")) {
                    """{"code":0,"data":{"dataList":[{"classInfo":[{"classJc":1,"classData":{"kcm":"模拟课程","xm":"甲","jasmc":"A"}}]}]}}"""
                } else """{"code":400}"""
            }.getSchedule("2026-2027-1")
            assertEquals(if (hasLateCourse) 26 else 20, count)
            assertEquals(hasLateCourse, result.isNotEmpty())
        }
    }
}
