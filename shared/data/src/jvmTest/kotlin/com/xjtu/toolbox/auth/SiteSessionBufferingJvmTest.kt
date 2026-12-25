package com.xjtu.toolbox.auth

import com.xjtu.toolbox.FakeCampusProxy
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Request
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 文本响应交回前整份读进内存；附件下载不能被一起读进去。
 * 分块传输不声明长度时 8MB 上限拦不住，学堂的 pptx 课件就会整个进内存。
 */
class SiteSessionBufferingJvmTest {
    // 进程级的网络客户端会在这里建出来：先装好假上游，不连累同一进程里后面的登录测试
    init { FakeCampusProxy.installFakeUpstreams() }

    private class PlainSite : SiteSession("buffering-test", "缓冲测试站") {
        override suspend fun runLogin(username: String, password: String, backendHint: SessionBackend?) = Unit
    }

    private fun fetch(contentType: String, body: String): Long {
        val server = MockWebServer().apply { start(java.net.InetAddress.getByName("127.0.0.1"), 0) }
        try {
            server.enqueue(
                MockResponse.Builder()
                    .setHeader("Content-Type", contentType)
                    .chunkedBody(body, 64)
                    .build(),
            )
            val site = PlainSite()
            SessionManager().register(site)
            val url = server.url("/file").newBuilder().host("127.0.0.1").build()
            val response = kotlinx.coroutines.runBlocking {
                site.executeWithReAuth(Request.Builder().url(url).build())
            }
            return response.use { it.body.contentLength() }
        } finally {
            server.close()
        }
    }

    @Test
    fun `Office 课件按流交回，不整份读进内存`() {
        val types = listOf(
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.oasis.opendocument.text",
        )
        for (type in types) {
            assertEquals(-1L, fetch(type, "x".repeat(1000)), "$type 不该被缓冲")
        }
    }

    @Test
    fun `文本响应仍整份读完再交回`() {
        val body = """{"ok":true}""".repeat(50)
        for (type in listOf("application/json;charset=UTF-8", "text/xml", "application/atom+xml")) {
            assertEquals(body.length.toLong(), fetch(type, body), "$type 应被缓冲")
        }
    }
}
