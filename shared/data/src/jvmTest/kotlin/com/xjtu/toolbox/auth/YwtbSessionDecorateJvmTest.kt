package com.xjtu.toolbox.auth

import okhttp3.Request
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 一网通办请求的两个身份头（`x-id-token` 与 `x-user-name`）必须出自同一份令牌：
 * 重认证后重放时令牌已换，旧请求里的学号头要跟着装饰时的令牌重写。
 */
class YwtbSessionDecorateJvmTest {

    private fun jwt(sub: String): String {
        val enc = Base64.getUrlEncoder().withoutPadding()
        val header = enc.encodeToString("""{"alg":"none"}""".toByteArray())
        val payload = enc.encodeToString("""{"sub":"$sub","exp":1}""".toByteArray())
        return "$header.$payload.sig"
    }

    private fun decorated(session: YwtbSession, builder: Request.Builder): Request =
        session.decorateRequest(builder).build()

    @Test
    fun `学号头按装饰时附上的令牌重写`() {
        val session = YwtbSession()
        session.localToken["id_token"] = jwt("2222")
        // 请求是在旧令牌（学号 1111）下构造的
        val request = decorated(session, Request.Builder().url("https://ywtb.xjtu.edu.cn/portal-api/v1/service/list").header("x-user-name", "1111"))
        assertEquals(jwt("2222"), request.header("x-id-token"))
        assertEquals("2222", request.header("x-user-name"))
    }

    @Test
    fun `调用方没带学号头时不额外加`() {
        val session = YwtbSession()
        session.localToken["id_token"] = jwt("2222")
        val request = decorated(session, Request.Builder().url("https://ywtb.xjtu.edu.cn/portal-api/v2/message"))
        assertEquals(jwt("2222"), request.header("x-id-token"))
        assertNull(request.header("x-user-name"))
    }
}
