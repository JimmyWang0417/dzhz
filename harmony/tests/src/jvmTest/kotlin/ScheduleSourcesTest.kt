package com.xjtu.toolbox.auth

import com.xjtu.toolbox.attendance.AttendanceLogin
import com.xjtu.toolbox.attendance.KqPortalProtocol
import com.xjtu.toolbox.emptyroom.LiveRoomQuery
import com.xjtu.toolbox.emptyroom.NoDataException
import com.xjtu.toolbox.schedule.JsScheduleCore
import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import java.security.KeyPairGenerator
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.test.*

class ScheduleSourcesTest {
    private val vpn = CampusWebVpnCodec { key, bytes, decrypt ->
        Cipher.getInstance("AES/CFB/NoPadding").apply {
            init(if (decrypt) Cipher.DECRYPT_MODE else Cipher.ENCRYPT_MODE,
                SecretKeySpec(key, "AES"), IvParameterSpec(key))
        }.doFinal(bytes)
    }

    private val encoded by lazy {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        Base64.getEncoder().encodeToString(key.public.encoded)
    }

    private inner class Classroom(val mode: String, var verdict: String? = null) {
        val probes = AtomicInteger()
        val gateways = AtomicInteger()
        val weeks = AtomicInteger()
        val liveTokens = CopyOnWriteArrayList<String>()
        val followedRedirects = AtomicInteger()
        var liveStatus = HttpStatusCode.OK
        var liveBody = """{"code":0,"data":{"buildingData":["1"],"classroomStatusData":{
            "1":[{"classroomName":"1-2050","status":"2","seatNum":"65"},
                 {"classroomName":"1-2051","status":1,"studentNum":"12"}]}}}"""
        private val liveUrl = LiveRoomQuery.request("创新港校区").url
        val grants = CopyOnWriteArrayList<Boolean>()
        val clients = CopyOnWriteArrayList<Boolean>()
        var expired = false
        var disconnected = false
        var timeoutSeconds = 36000
        private val landing = JsLogin.SERVICE_URL + "?ticket=ST-fixture"
        private val redirect = JsLogin.SERVICE_URL + "?ticket=ST-unexpected"

        val owner = CampusSession(Account("fixture", "fixture", rsaPublicKey = encoded,
            rsaKeyTime = System.currentTimeMillis()), MfaCoordinator(),
            CasClient.create(engine = MockEngine { request ->
                assertEquals(CampusNetworkCheck.URL, request.url.toString())
                assertNull(request.headers[JsLogin.TOKEN_HEADER])
                probes.incrementAndGet()
                respond(checkNotNull(verdict))
            }),
            classroomClientFactory = { viaVpn ->
                clients.add(viaVpn)
                val policy = ClassroomOrigins(vpn.takeIf { viaVpn })
                assertNull(policy.wire(Url("https://js.xjtu.edu.cn/other")))
                assertFalse(policy.canPost(Url(landing)))
                fun wire(url: String) = if (viaVpn) vpn.toVpnUrl(url) else url
                var token: String? = null
                CasClient.create(isolatedOrigins = policy, engine = MockEngine { request ->
                    assertTrue(request.url.isHttps)
                    assertEquals(viaVpn, request.url.host == WebVpnUrl.INSTITUTION)
                    val logical = assertNotNull(policy.logical(request.url))
                    if (logical.toString() != JsLogin.SCHEDULE_URL && logical.toString() != liveUrl) {
                        assertNull(request.headers[JsLogin.TOKEN_HEADER])
                    }
                    when (logical.toString()) {
                        WebVpnUrl.LOGIN_URL -> {
                            gateways.incrementAndGet()
                            respond("gateway")
                        }
                        "https://login.xjtu.edu.cn/cas/jwt/publicKey" -> respond(encoded)
                        JsLogin.LOGIN_URL -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, wire(landing)))
                        landing -> respond("ok")
                        redirect -> {
                            followedRedirects.incrementAndGet()
                            respond("ok")
                        }
                        JsLogin.EXCHANGE_URL -> {
                            grants.add(viaVpn)
                            token = "fixture-${grants.size}"
                            respond("""{"code":200,"data":{"tokenValue":"$token","tokenTimeout":$timeoutSeconds}}""")
                        }
                        liveUrl -> {
                            assertFalse(policy.canPost(logical))
                            assertEquals(HttpMethod.Get, request.method)
                            assertEquals("/server/classroomStatus/classroomStatusList", logical.encodedPath)
                            assertEquals(mapOf("campusName" to listOf("创新港"), "dayTime" to listOf("")),
                                logical.parameters.entries().associate { it.key to it.value })
                            assertEquals("application/json, text/plain, */*", request.headers[HttpHeaders.Accept])
                            assertEquals(wire("${JsLogin.BASE_URL}/roomStatus"), request.headers[HttpHeaders.Referrer])
                            assertEquals("WEB", request.headers[JsLogin.SYSTEM_HEADER])
                            val sent = assertNotNull(request.headers[JsLogin.TOKEN_HEADER])
                            assertEquals(checkNotNull(token), sent)
                            liveTokens.add(sent)
                            if (disconnected) throw IOException("fixture network changed")
                            if (liveStatus == HttpStatusCode.Found) {
                                respond("", liveStatus, headersOf(HttpHeaders.Location, wire(redirect)))
                            } else respond(if (expired) """{"code":401}""" else liveBody, liveStatus)
                        }
                        JsLogin.SCHEDULE_URL -> {
                            assertEquals(HttpMethod.Post, request.method)
                            assertEquals(checkNotNull(token), request.headers[JsLogin.TOKEN_HEADER])
                            assertEquals("WEB", request.headers[JsLogin.SYSTEM_HEADER])
                            assertEquals(wire(JsLogin.SERVICE_URL), request.headers[HttpHeaders.Referrer])
                            weeks.incrementAndGet()
                            if (disconnected) throw IOException("fixture network changed")
                            respond(if (expired) """{"code":401}""" else """{"code":400}""")
                        }
                        else -> error("unexpected classroom route: " + logical.encodedPath)
                    }
                })
            },
            networkMode = { mode },
        )

        suspend fun read() = owner.classroomSchedule("2026-2027-1", interactive = false)
        suspend fun live() = owner.liveRooms("创新港校区", interactive = false)
    }

    @Test fun liveRoomsUseTheIsolatedClassroomGrantDirectlyAndViaWebVpn() = runBlocking {
        for (viaVpn in listOf(false, true)) {
            with(Classroom(if (viaVpn) SettingsStore.NETWORK_VPN else SettingsStore.NETWORK_DIRECT)) {
                try {
                    val snapshot = live()
                    assertEquals("创新港校区", snapshot.campus)
                    assertEquals(listOf("1号巨构"), snapshot.buildings)
                    assertEquals(1, snapshot.freeCount)
                    assertEquals(65, snapshot.rooms.single { it.isFree }.seats)
                    assertEquals(12, snapshot.rooms.single { it.isInUse }.people)
                    assertTrue(snapshot.fetchedAt > 0)
                    assertTrue(read().isEmpty())
                    assertEquals(snapshot.rooms, live().rooms)
                    assertEquals(listOf("fixture-1", "fixture-1"), liveTokens.toList())
                    assertEquals(listOf(viaVpn), clients.toList())
                    assertEquals(listOf(viaVpn), grants.toList())
                    assertEquals(if (viaVpn) 1 else 0, gateways.get())
                    assertEquals(0, probes.get())
                } finally { owner.close() }
            }
        }
    }

    @Test fun liveRoomsRejectUnsupportedCampusesBeforeNetworkSelection() = runBlocking {
        for (codec in listOf(null, vpn)) {
            val policy = ClassroomOrigins(codec)
            for (campus in listOf("兴庆校区", "雁塔校区", "创新港校区")) {
                val url = LiveRoomQuery.request(campus).url
                assertNotNull(policy.wire(Url(url)))
                assertFalse(policy.canPost(Url(url)))
                assertNull(policy.wire(Url(url + "2026-01-01")))
                assertNull(policy.wire(Url(url + "&campusName=other")))
            }
        }
        with(Classroom(SettingsStore.NETWORK_AUTO)) {
            try {
                for (campus in listOf("", "曲江校区", "创新港", "兴庆校区&dayTime=x")) {
                    assertFailsWith<NoDataException> { owner.liveRooms(campus, interactive = false) }
                }
                assertEquals(0, probes.get())
                assertTrue(clients.isEmpty())
                assertTrue(liveTokens.isEmpty())
            } finally { owner.close() }
        }
    }

    @Test fun liveRoomsNeverFollowOrReplayExpiredRequestsAndRenewOnTheNextRead() = runBlocking {
        for (status in listOf(HttpStatusCode.Found, HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden, HttpStatusCode.OK)) {
            with(Classroom(SettingsStore.NETWORK_VPN)) {
                try {
                    liveStatus = status
                    expired = status == HttpStatusCode.OK
                    assertFailsWith<AuthExpiredException> { live() }
                    assertEquals(listOf("fixture-1"), liveTokens.toList())
                    assertEquals(1, grants.size)
                    assertEquals(0, followedRedirects.get())
                    expired = false
                    liveStatus = HttpStatusCode.OK
                    assertEquals(1, live().freeCount)
                    assertEquals(listOf("fixture-1", "fixture-2"), liveTokens.toList())
                } finally { owner.close() }
            }
        }
    }

    @Test fun liveRoomsNeverTreatHttpBusinessOrTransportFailureAsAnEmptySnapshot() = runBlocking {
        with(Classroom(SettingsStore.NETWORK_DIRECT)) {
            try {
                liveStatus = HttpStatusCode.BadGateway
                assertFailsWith<IOException> { live() }
                liveStatus = HttpStatusCode.OK
                liveBody = """{"code":400,"message":"fixture"}"""
                assertFailsWith<IOException> { live() }
                liveBody = """{"code":0,"data":{"classroomStatusData":{}}}"""
                assertFailsWith<NoDataException> { live() }
                disconnected = true
                assertFailsWith<IOException> { live() }
                assertEquals(4, liveTokens.size)
            } finally { owner.close() }
        }
    }

    @Test fun classroomSelectsAnIsolatedClientAndCachesItsGrant() = runBlocking {
        data class Case(val mode: String, val viaVpn: Boolean, val verdict: String? = null)
        for (case in listOf(
            Case(SettingsStore.NETWORK_DIRECT, false),
            Case(SettingsStore.NETWORK_VPN, true),
            Case(SettingsStore.NETWORK_AUTO, false, """{"code":0,"data":true}"""),
            Case(SettingsStore.NETWORK_AUTO, true, """{"code":0,"data":false}"""),
            Case(SettingsStore.NETWORK_AUTO, true, """{"code":-1}"""),
        )) with(Classroom(case.mode, case.verdict)) {
            try {
                repeat(2) { assertTrue(read().isEmpty()) }
                assertEquals(if (case.verdict == null) 0 else 1, probes.get())
                assertEquals(if (case.viaVpn) 1 else 0, gateways.get())
                assertEquals(listOf(case.viaVpn), clients.toList())
                assertEquals(listOf(case.viaVpn), grants.toList())
                assertEquals(40, weeks.get())
            } finally { owner.close() }
        }
    }

    @Test fun classroomRefreshesNearExpiryAndDiscardsRejectedTokens() = runBlocking {
        with(Classroom(SettingsStore.NETWORK_DIRECT)) {
            try {
                timeoutSeconds = 600
                assertTrue(read().isEmpty())
                timeoutSeconds = 36000
                assertTrue(read().isEmpty())
                assertEquals(listOf(false, false), grants.toList())
                expired = true
                assertFailsWith<AuthExpiredException> { read() }
                assertEquals(2, grants.size)
                expired = false
                assertTrue(read().isEmpty())
                assertEquals(listOf(false, false, false), grants.toList())
                assertEquals(0, gateways.get())
                assertEquals(0, probes.get())
            } finally { owner.close() }
        }
    }

    @Test fun automaticClassroomChecksTheNetworkBeforeRenewal() = runBlocking {
        for (initiallyOnCampus in listOf(true, false)) {
            with(Classroom(SettingsStore.NETWORK_AUTO, """{"code":0,"data":$initiallyOnCampus}""")) {
                try {
                    timeoutSeconds = 600
                    assertTrue(read().isEmpty())
                    verdict = """{"code":0,"data":${!initiallyOnCampus}}"""
                    timeoutSeconds = 36000
                    repeat(2) { assertTrue(read().isEmpty()) }
                    assertEquals(2, probes.get())
                    assertEquals(listOf(!initiallyOnCampus, initiallyOnCampus), grants.toList())
                    assertEquals(1, gateways.get())
                } finally { owner.close() }
            }
        }
    }

    @Test fun automaticClassroomRechecksNetworkOnlyOnTheNextReadAfterTransportFailure() = runBlocking {
        for (initiallyOnCampus in listOf(true, false)) {
            with(Classroom(SettingsStore.NETWORK_AUTO, """{"code":0,"data":$initiallyOnCampus}""")) {
                try {
                    assertTrue(read().isEmpty())
                    verdict = """{"code":0,"data":${!initiallyOnCampus}}"""
                    disconnected = true
                    assertFailsWith<IOException> { read() }
                    assertEquals(1, probes.get())
                    assertEquals(listOf(!initiallyOnCampus), grants.toList())
                    disconnected = false
                    repeat(2) { assertTrue(read().isEmpty()) }
                    assertEquals(2, probes.get())
                    assertEquals(listOf(!initiallyOnCampus, initiallyOnCampus), grants.toList())
                    assertEquals(1, gateways.get())
                } finally { owner.close() }
            }
        }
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
