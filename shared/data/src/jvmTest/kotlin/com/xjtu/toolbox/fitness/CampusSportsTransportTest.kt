package com.xjtu.toolbox.fitness

import com.xjtu.toolbox.auth.SessionBackend
import com.xjtu.toolbox.FakeCampusProxy
import com.xjtu.toolbox.FakeUpstreamProxySelector
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.*
import com.xjtu.toolbox.network.PersistentCookieJar
import com.xjtu.toolbox.platform.KeyValueStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test
import java.io.IOException
import java.util.UUID
import kotlin.test.*

class CampusSportsTransportTest {
    @Test fun exactLoginInfoFailureTriggersAuthRecoveryRatherThanBecomingEmptyRecords() = runBlocking<Unit> {
        for (body in listOf("""{"status":0,"info":"获取登录信息失败!"}""",
            FitnessProtocol.encryptPayload(mapOf("status" to 0, "info" to "获取登录信息失败！")))) {
            assertTrue(sportsAuthFailure(body))
            val session = site { chain -> reply(chain, body) }
            assertFailsWith<AuthExpiredException> {
                CampusSportsHttp(session).request("extracurricular_activity/getTermScoreDetails",
                    mapOf("term_id" to "test-term", "type" to "0"), true, false)
            }
        }
        assertFalse(sportsAuthFailure("""{"status":0,"info":"参数错误"}"""))
        assertFalse(sportsAuthFailure("""{"status":0,"info":"获取课程信息失败"}"""))
    }
    @Test fun legacyRunScoreIncludesSignedLaunchAndPageDeviceFields() = runBlocking<Unit> {
        val session = site { chain ->
            val form = chain.request().body as FormBody
            val fields = (0 until form.size).associate { form.name(it) to form.value(it) }
            assertEquals("test-user", fields["uid"])
            assertEquals("test-token", fields["token"])
            assertEquals("test-school", fields["school_id"])
            assertEquals("4", fields["login_type"])
            assertEquals("2", fields["user_type"])
            assertEquals("1", fields["mobileDeviceId"])
            assertEquals("1", fields["ostype"])
            assertEquals("chosen-term", fields["term_id"])
            val signedKeys = listOf("timestamp", "nonce", "uid", "school_id", "token", "login_type", "user_type").sorted()
            val source = signedKeys.joinToString("") { "$it${fields[it]}" } + FitnessProtocol.SIGN_SALT
            val expected = java.security.MessageDigest.getInstance("MD5").digest(source.toByteArray()).joinToString("") { "%02x".format(it) }
            assertEquals(expected, fields["sign"])
            reply(chain, """{"status":1,"data":{}}""")
        }
        CampusSportsHttp(session).request("extracurricular_activity/getTermScore", mapOf("term_id" to "chosen-term"), true, false)
    }
    private fun site(handler: (Interceptor.Chain) -> Response): SiteSession {
        FakeCampusProxy.installFakeUpstreams()
        val site = object : SiteSession("fitness-test", "校园体育", mustUseWebVpn = false) {
            override suspend fun runLogin(username: String, password: String, backendHint: SessionBackend?) = Unit
        }
        site.bind(SessionBackend(
            AccessMode.NORMAL, PersistentCookieJar("sports-test-${UUID.randomUUID()}"),
            SiteSnapshots(MemoryStore()), webVpnInterceptor = Interceptor(handler),
        ))
        site.localToken.putAll(mapOf(
            "uid" to "test-user", "token" to "test-token", "school_id" to "test-school", "term_id" to "test-term",
            "student_num" to "test-student", "card_id" to "test-card", "nonce" to "123456", "role" to "1",
        ))
        return site
    }
    private fun reply(chain: Interceptor.Chain, text: String, code: Int = 200) =
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("test")
            .header("Content-Type", "application/json").body(text.toResponseBody()).build()

    @Test fun v3RequestEncryptsAndSignsActualBusinessParameters() = runBlocking {
        val session = site { chain ->
            assertEquals("POST", chain.request().method)
            assertEquals("/v3/api.php/WpCourse/myCourse", chain.request().url.encodedPath)
            assertEquals(FitnessProtocol.ORIGIN, chain.request().header("Origin"))
            val form = chain.request().body as FormBody
            assertEquals("5", form.value(0))
            val payload = FitnessProtocol.decryptPayload(form.value(1)) as JsonObject
            assertEquals("selected-term", payload.sportsText("term_id"))
            assertEquals("test-token", payload.sportsText("token"))
            assertEquals(32, payload.sportsText("sign").length)
            assertFalse(form.toString().contains("test-token"))
            reply(chain, """{"status":1,"data":[]}""")
        }
        assertTrue(CampusSportsHttp(session).request("WpCourse/myCourse", mapOf("term_id" to "selected-term"), false, false).jsonArray.isEmpty())
    }

    @Test fun legacyBookingUsesPhpCookieSessionAndOriginalClassTime() = runBlocking<Unit> {
        val session = site { chain ->
            assertEquals("/bdlp_h5_fitness_test/public/index.php/index/Appoint/setOnAppointment", chain.request().url.encodedPath)
            val form = (chain.request().body as SportsWriteBody).delegate as FormBody
            assertEquals(setOf("class_id", "class_time", "location_id"), (0 until form.size).map(form::name).toSet())
            assertEquals("2026-12-05", (0 until form.size).associate { form.name(it) to form.value(it) }["class_time"])
            reply(chain, """{"status":1,"data":{}}""")
        }
        CampusSportsHttp(session).request("Appoint/setOnAppointment",
            mapOf("class_id" to "class", "class_time" to "2026-12-05", "location_id" to "location"), true, true)
    }

    @Test fun timeoutsNeverRetryMutation() = runBlocking {
        var calls = 0
        val session = site { calls++; throw IOException("timeout") }
        assertFailsWith<SportsWriteUncertainException> {
            CampusSportsHttp(session).request("WpCourse/taskCourse", mapOf("code" to "221"), false, true)
        }
        assertEquals(1, calls)
    }

    @Test fun real503FollowUpsDoNotReplayEitherWriteProtocolButReadsStillRetry() = runBlocking<Unit> {
        FakeCampusProxy.installFakeUpstreams()
        val proxyPort = FakeUpstreamProxySelector.port
        FakeUpstreamProxySelector.port = 0
        val hits = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            hits.incrementAndGet()
            exchange.requestBody.use { it.readBytes() }
            exchange.responseHeaders.add("Retry-After", "0")
            val bytes = "unavailable".toByteArray()
            exchange.sendResponseHeaders(503, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val session = site { chain ->
                chain.proceed(chain.request().newBuilder().url("http://127.0.0.1:${server.address.port}/").build())
            }
            for ((path, legacy) in listOf("WpCourse/taskCourse" to false, "Appoint/setOnAppointment" to true)) {
                hits.set(0)
                assertFailsWith<SportsWriteUncertainException> {
                    CampusSportsHttp(session).request(path, emptyMap(), legacy, true)
                }
                assertEquals(1, hits.get(), "A server may have processed the first write already")
            }
            hits.set(0)
            assertTrue(runCatching { CampusSportsHttp(session).request("WpCourse/myCourse", emptyMap(), false, false) }.isFailure)
            assertEquals(2, hits.get(), "Control: the real OkHttp 503 follow-up path was exercised")
        } finally {
            server.stop(0)
            FakeUpstreamProxySelector.port = proxyPort
        }
    }

    @Test fun serverFailureAndUnacknowledgedSuccessKeepWriteOutcomeUncertain() = runBlocking {
        for ((code, body) in listOf(502 to "<html>gateway</html>", 200 to "{}", 200 to "<html>error</html>",
            200 to FitnessProtocol.encryptPayload(emptyMap<String, Any>()),
            200 to FitnessProtocol.encryptPayload(mapOf("unexpected" to "not-an-ack")))) {
            var calls = 0
            val session = site { calls++; reply(it, body, code) }
            assertFailsWith<SportsWriteUncertainException> {
                CampusSportsHttp(session).request("Appoint/setOnAppointment", emptyMap(), true, true)
            }
            assertEquals(1, calls)
        }
    }

    @Test fun encryptedWritesRequireTheSameExplicitStatusAsPlaintext() = runBlocking<Unit> {
        for (encrypted in listOf(false, true)) {
            fun body(status: Int) = if (encrypted) FitnessProtocol.encryptPayload(mapOf("status" to status, "data" to emptyMap<String, Any>()))
                else """{"status":$status,"data":{}}"""
            assertEquals(JsonObject(emptyMap()), CampusSportsHttp(site { reply(it, body(1)) })
                .request("WpCourse/addFavorite", emptyMap(), false, true))
            assertFailsWith<CampusSportsFailure> {
                CampusSportsHttp(site { reply(it, body(0)) }).request("WpCourse/addFavorite", emptyMap(), false, true)
            }
        }
    }

    @Test fun explicitBusinessRejectionIsNotReportedAsSuccessOrRetried() = runBlocking {
        var calls = 0
        val session = site { calls++; reply(it, """{"status":0,"info":"名额已满"}""") }
        val error = assertFailsWith<CampusSportsFailure> {
            CampusSportsHttp(session).request("Appoint/setOnAppointment", emptyMap(), true, true)
        }
        assertEquals("名额已满", error.message)
        assertEquals(1, calls)
    }

    @Test fun authFailureDoesNotReplayWrite() = runBlocking {
        var calls = 0
        val session = site { calls++; reply(it, """{"status":101,"info":"登录失效"}""") }
        assertFailsWith<AuthExpiredException> {
            CampusSportsHttp(session).request("WpCourse/taskCourse", emptyMap(), false, true)
        }
        assertEquals(1, calls)
    }

    @Test fun anOldAccountSourceCannotSendOrReturnDataAfterSwitch() = runBlocking<Unit> {
        val epoch = AccountContext.switchEpoch
        var calls = 0
        try {
            val session = site { calls++; reply(it, """{"status":1,"data":[]}""") }
            val old = CampusSportsHttp(session)
            AccountContext.switchEpoch++
            assertFailsWith<AccountSwitchedException> { old.request("WpCourse/myCourse", emptyMap(), false, false) }
            assertEquals(0, calls)
            val current = CampusSportsHttp(site {
                calls++
                AccountContext.switchEpoch++
                reply(it, """{"status":1,"data":[]}""")
            })
            assertFailsWith<AccountSwitchedException> { current.request("WpCourse/myCourse", emptyMap(), false, false) }
        } finally {
            AccountContext.switchEpoch = epoch
        }
    }

    private class MemoryStore : KeyValueStore {
        override fun getString(key: String): String? = null
        override fun putString(key: String, value: String?) {}
        override fun getBoolean(key: String, default: Boolean) = default
        override fun putBoolean(key: String, value: Boolean) {}
        override fun getInt(key: String, default: Int) = default
        override fun putInt(key: String, value: Int) {}
        override fun getStringSet(key: String): Set<String>? = null
        override fun putStringSet(key: String, value: Set<String>) {}
        override fun remove(key: String) {}
        override fun contains(key: String) = false
        override fun clear() {}
    }
}
