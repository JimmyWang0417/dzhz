package com.xjtu.toolbox.auth

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

class SsSessionProbeTest {
    @Test fun topLevelSuccessOnlyAndNoHtmlOrDifferentEndpoint() {
        fun accepts(body: String, url: String = SsLogin.MY_APPLICATIONS_URL, type: String = "application/json"): Boolean {
            val response = Response.Builder().request(okhttp3.Request.Builder().url(url).build())
                .protocol(Protocol.HTTP_1_1).code(200).message("ok").header("Content-Type", type)
                .body(body.toResponseBody()).build()
            return response.use { SsLogin.validatesSession(it, body) }
        }
        val ok = """{"code":0}"""
        assertEquals(true, accepts(ok))
        assertEquals(true, accepts("""{"code":"0"}"""))
        assertFalse(accepts("""{"code":1,"data":{"code":0}}"""))
        assertFalse(accepts("""{"data":{"code":0}}"""))
        assertFalse(accepts("""<script>{"code":0}</script>"""))
        assertFalse(accepts(ok, type = "text/html; charset=utf-8"))
        assertFalse(accepts(ok, url = SsLogin.APP_INDEX))
    }

    @Test fun redirectedProbeInvalidatesInsteadOfKeepingAStaleSession() {
        for (status in listOf(302, 307, 308)) {
            var calls = 0
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                calls++
                assertEquals("POST", request.method)
                assertEquals("${SsLogin.APP_BASE}/${SsLogin.MY_APPLICATIONS}", request.url.toString())
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(status).message("redirect").header("Location", SsLogin.APP_INDEX)
                    .body("""{"code":0}""".toResponseBody()).build()
            }.build()
            assertFalse(SsLogin.validate(client))
            assertEquals(1, calls)
        }
    }
}
