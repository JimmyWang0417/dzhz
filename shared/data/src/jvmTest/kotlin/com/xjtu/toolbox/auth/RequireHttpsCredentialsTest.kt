package com.xjtu.toolbox.auth

import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer

/**
 * `requireHttpsCredentials`（插件站点专用）的逐跳明文拦截（CodeRabbit 七轮 Major / 七轮核）：
 * 凭据 POST 自身的 307/308 降级跳转会保留请求体，网络拦截器在任何明文跳转的请求字节发出前直接失败。
 *
 * 动态验证覆盖三个方向（全部用 POST 带凭据形状的请求体）：
 * 1. 首跳明文：连接建立（本地监听 socket）但服务端收到 **0 字节**请求（接收线程 join 后断言）；
 * 2. https 上 307 跳明文：首跳到达，降级跳转的请求字节没有发出；
 * 3. 默认关闭（非插件站点）：307 正常跟随，明文跳转发出去（原有行为不变）。
 */
class RequireHttpsCredentialsTest {

    // SessionManager and XJTULogin can initialize the process-wide client before site fixtures run.
    init { com.xjtu.toolbox.FakeCampusProxy.installFakeUpstreams() }

    /** 凭据形状的 POST 请求（先设 URL 再 post，OkHttp 要求）：307/308 会原样保留请求体，降级跳转发出去即明文凭据泄露。 */
    private fun credentialsPost(url: okhttp3.HttpUrl): Request = Request.Builder()
        .url(url)
        .post("username=alice&password=hunter2".toRequestBody("application/x-www-form-urlencoded".toMediaType()))
        .build()

    /** 本地监听 socket 的明文落点：返回 (socket, 接收线程, 收到字节数)——join 后断言零字节才可信。 */
    private fun startVictim(): Triple<ServerSocket, Thread, AtomicInteger> {
        val victim = ServerSocket(0)
        val receivedBytes = AtomicInteger(0)
        val thread = Thread {
            runCatching {
                victim.accept().use { s ->
                    receivedBytes.addAndGet(s.getInputStream().readNBytes(4096).size)
                }
            }
        }.apply { isDaemon = true }
        thread.start()
        return Triple(victim, thread, receivedBytes)
    }

    @Test
    fun 开启后明文请求在发出前被拦截() {
        val (server, receiver, receivedBytes) = startVictim()
        try {
            val login = XJTULogin("https://cas.xjtu.edu.cn/cas/login", requireHttpsCredentials = true)
            val e = runCatching {
                login.client.newCall(
                    credentialsPost("http://127.0.0.1:${server.localPort}/x".toHttpUrl()),
                ).execute()
            }.exceptionOrNull()
            assertNotNull(e, "明文请求应失败")
            assertTrue(
                e is IOException && e.message.orEmpty().contains("cleartext hop"),
                "期望拦截器抛 cleartext hop，实际：${e::class.simpleName}: ${e.message}",
            )
            receiver.join(2000)
            assertEquals(0, receivedBytes.get(), "服务端不应收到任何请求字节")
        } finally {
            server.close()
        }
    }

    @Test
    fun 开启后https上的307降级跳转不发出() {
        // 明文落点必须可连接（真实降级场景里攻击方服务器当然开着）——网络拦截器在连接
        // 建立之后、请求字节写出之前运行，目标不可连只会得到 ConnectException
        val (victim, receiver, receivedBytes) = startVictim()
        try {
            val serverCert = HeldCertificate.Builder().addSubjectAlternativeName("127.0.0.1").build()
            val serverCerts = HandshakeCertificates.Builder().heldCertificate(serverCert).build()
            val server = MockWebServer()
            server.useHttps(serverCerts.sslSocketFactory())
            server.enqueue(MockResponse.Builder().code(307).setHeader("Location", "http://127.0.0.1:${victim.localPort}/x").build())
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            try {
                // 信任自签证书的 client 作为 existingClient 注入，复用 XJTULogin 真实的拦截器装配
                val trust = HandshakeCertificates.Builder().addTrustedCertificate(serverCert.certificate).build()
                val trusting = OkHttpClient.Builder()
                    .sslSocketFactory(trust.sslSocketFactory(), trust.trustManager)
                    .build()
                val login = XJTULogin(
                    "https://cas.xjtu.edu.cn/cas/login",
                    existingClient = trusting,
                    requireHttpsCredentials = true,
                )
                val e = runCatching {
                    login.client.newCall(
                        // server.url() 的 host 是 localhost：Linux 解析成 ::1 连不上只听 127.0.0.1 的服务器，
                        // 显式改写 host（证书 SAN 也是 127.0.0.1）
                        credentialsPost(server.url("/a").newBuilder().host("127.0.0.1").build()),
                    ).execute()
                }.exceptionOrNull()
                assertNotNull(e, "307 跳明文应失败")
                assertTrue(
                    e is IOException && e.message.orEmpty().contains("cleartext hop"),
                    "期望降级跳转被拦截，实际：${e::class.simpleName}: ${e.message}",
                )
                receiver.join(2000)
                assertEquals(0, receivedBytes.get(), "明文落点不应收到任何请求字节")
                // 只有首跳到达服务器；307 的明文跳转没有发出
                assertNotNull(server.takeRequest(500, TimeUnit.MILLISECONDS), "首跳应到达")
                assertEquals(null, server.takeRequest(500, TimeUnit.MILLISECONDS), "降级跳转不应发出")
            } finally {
                server.close()
            }
        } finally {
            victim.close()
        }
    }

    @Test
    fun 默认关闭时307正常跟随明文跳转() {
        val serverCert = HeldCertificate.Builder().addSubjectAlternativeName("127.0.0.1").build()
        val serverCerts = HandshakeCertificates.Builder().heldCertificate(serverCert).build()
        val server = MockWebServer()
        server.useHttps(serverCerts.sslSocketFactory())
        // 降级跳转的明文落点用真实可应答的服务器：验证重定向后的 POST（含凭据请求体）确实到达目标
        val victim = MockWebServer()
        victim.start(InetAddress.getByName("127.0.0.1"), 0)
        victim.enqueue(MockResponse.Builder().code(200).build())
        server.enqueue(
            MockResponse.Builder().code(307)
                .setHeader("Location", "http://127.0.0.1:${victim.url("/x").port}/x")
                .build(),
        )
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val trust = HandshakeCertificates.Builder().addTrustedCertificate(serverCert.certificate).build()
            val trusting = OkHttpClient.Builder()
                .sslSocketFactory(trust.sslSocketFactory(), trust.trustManager)
                .build()
            val login = XJTULogin("https://cas.xjtu.edu.cn/cas/login", existingClient = trusting)
            val response = login.client.newCall(
                credentialsPost(server.url("/a").newBuilder().host("127.0.0.1").build()),
            ).execute()
            response.use { assertEquals(200, it.code, "307 应正常跟随并拿到落点响应") }
            // 首跳到达 https 服务器
            assertNotNull(server.takeRequest(500, TimeUnit.MILLISECONDS), "首跳应到达")
            // 明文落点收到的是 307 保留下来的 POST（凭据请求体原样转发）
            val forwarded = victim.takeRequest(500, TimeUnit.MILLISECONDS)
            assertNotNull(forwarded, "明文落点应收到重定向后的请求")
            assertEquals("POST", forwarded.method, "307 重定向应保留 POST 方法")
            assertEquals(
                "username=alice&password=hunter2",
                forwarded.body?.utf8() ?: "",
                "重定向后的 POST 应携带原凭据请求体（这正是默认明文转发、插件侧需要拦截的原因）",
            )
        } finally {
            server.close()
            victim.close()
        }
    }
}
