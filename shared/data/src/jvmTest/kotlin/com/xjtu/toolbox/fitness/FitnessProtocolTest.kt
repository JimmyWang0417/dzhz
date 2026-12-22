package com.xjtu.toolbox.fitness

import com.xjtu.toolbox.util.stringValue
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class FitnessProtocolTest {

    private fun callback(query: String = "", overrides: Map<String, String> = emptyMap()): String {
        val values = mutableMapOf(
            "timestamp" to "1700000000",
            "nonce" to "123456",
            "course_id" to "course-id",
            "uid" to "user-id",
            "card_id" to "card-id",
            "login_type" to "4",
            "type" to "1",
            "school_id" to "school-id",
            "student_num" to "student-id",
            "user_type" to "2",
            "token" to "session-token",
            "sign" to "launch-signature",
            "term_id" to "term-id",
        )
        values.putAll(overrides)
        val fragment = values.entries.joinToString("&") { "${it.key}=${it.value}" }
        val querySuffix = if (query.isBlank()) "" else "?$query"
        return "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/$querySuffix#/pages/index/index?$fragment"
    }

    @Test
    fun expiryMessageDoesNotInspectNoticeContent() {
        assertEquals(true, sportsAuthFailure("登录信息失效"))
        assertEquals(true, sportsAuthFailure("\"获取登录信息失败！\""))
        assertEquals(false, sportsAuthFailure("""{"status":1,"data":{"content":"遇到登录信息失效，请刷新后重试"}}"""))
    }

    @Test
    fun extract_readsFragmentNotQuery() {
        val launch = FitnessProtocol.extractLaunch(
            callback(query = "token=query-token&sign=query-sign")
        )
        assertEquals("session-token", launch.session["token"])
        assertNotEquals("query-token", launch.session["token"])
        assertEquals(1, launch.session["role"])
        assertEquals("5", launch.session["ostype"])
        assertEquals(
            "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/#/pages/index/index",
            launch.referer,
        )
        assertNull(launch.session["course_id"])
        assertNull(launch.session["sign"])
        assertNull(launch.session["user_type"])
    }

    @Test(expected = RuntimeException::class)
    fun extract_rejectsMissingUid() {
        FitnessProtocol.extractLaunch(callback(overrides = mapOf("uid" to "")))
    }

    @Test(expected = RuntimeException::class)
    fun extract_rejectsUnknownUserType() {
        FitnessProtocol.extractLaunch(callback(overrides = mapOf("user_type" to "99")))
    }

    @Test
    fun payload_signMatchesSortedFields() {
        val session = FitnessProtocol.extractLaunch(callback()).session
        val payload = FitnessProtocol.buildApiPayload(
            session,
            extra = mapOf("uid" to "user-id"),
            timestamp = 1_800_000_000L,
            nonce = "654321",
        )
        val copy = payload.toMutableMap()
        val sign = copy.remove("sign") as String
        val source = copy.keys.sorted().joinToString("") { "$it${copy[it]}" } + FitnessProtocol.SIGN_SALT
        val expected = java.security.MessageDigest.getInstance("MD5")
            .digest(source.toByteArray())
            .joinToString("") { "%02x".format(it) }
        assertEquals(expected, sign)
        assertEquals(1, payload["role"])
        assertEquals(0, payload["class_id"])
        assertEquals(1, payload["version"])
        assertEquals("5", payload["ostype"])
        assertEquals(1_800_000_000L, payload["timestamp"])
    }

    @Test
    fun encrypt_roundTripAndEnvelope() {
        val original = linkedMapOf<String, Any>("uid" to "user-id", "token" to "session-token")
        val cipher = FitnessProtocol.encryptPayload(original)
        val decrypted = FitnessProtocol.decryptPayload(cipher)
        assertNotNull(decrypted)
        val envelope = """{"status":1,"info":"ok","is_encrypt":1,"data":"$cipher"}"""
        val user = FitnessProtocol.unwrapUserInfo(envelope)
        assertEquals("user-id", user?.get("uid")?.stringValue)
        assertEquals("user-id", FitnessProtocol.unwrapUserInfo("\n$cipher\r\n")?.get("uid")?.stringValue)
        assertNull(FitnessProtocol.unwrapUserInfo("""{"status":1,"data":"not-base64"}"""))
        assertNull(FitnessProtocol.unwrapUserInfo("""{"status":1,"data":{}}"""))
    }

    @Test
    fun loginRetriesAnIncompleteLandingOnceAndKeepsEachAccountsOwnLaunch() {
        fun signIn(uid: String): FitnessLogin {
            var visits = 0
            var info = 0
            var legacy = 0
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                val finalRequest = when (request.url.toString()) {
                    FitnessProtocol.LOGIN_URL -> if (++visits == 1) request else
                        request.newBuilder().url(callback(overrides = mapOf("uid" to uid))).build()
                    FitnessProtocol.USER_INFO_URL -> {
                        info++
                        assertEquals("POST", request.method)
                        assertEquals("XMLHttpRequest", request.header("X-Requested-With"))
                        assertEquals(FitnessProtocol.ORIGIN, request.header("Origin"))
                        request
                    }
                    "${FitnessProtocol.LEGACY_API_ROOT}/Index/checkLogin" -> {
                        legacy++
                        throw IOException("synthetic legacy outage")
                    }
                    else -> error("unexpected fitness request")
                }
                Response.Builder().request(finalRequest).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body("""{"status":1,"data":{"number":"fixture"}}""".toResponseBody()).build()
            }.build()
            val login = FitnessLogin(client)
            login.login()
            assertEquals(2, visits)
            assertEquals(1, info)
            assertEquals(1, legacy)
            return login
        }
        val first = signIn("first")
        val second = signIn("second")
        assertEquals("first", first.launch?.session?.get("uid"))
        assertEquals("second", second.launch?.session?.get("uid"))
    }

    @Test
    fun userInfo_serverErrorSaysItIsTheSchool() {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder()
                .request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(502).message("Bad Gateway")
                .body("<html>502</html>".toResponseBody())
                .build()
        }.build()
        try {
            FitnessProtocol.requestUserInfo(client, FitnessProtocol.extractLaunch(callback()).session, FitnessProtocol.H5_HOME_URL)
            fail("5xx 应当直接报学校服务故障")
        } catch (e: IOException) {
            assertEquals("学校体测服务暂不可用，请过段时间再试。", com.xjtu.toolbox.error.FriendlyError.of(e))
        }
    }
}
