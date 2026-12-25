package com.xjtu.toolbox.network

import com.xjtu.toolbox.FakeCampusProxy
import com.sun.net.httpserver.HttpServer
import okhttp3.Request
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap

class HttpClientsTest {
    // 进程级的网络客户端会在这里建出来：先装好假上游，不连累同一进程里后面的登录测试
    init { FakeCampusProxy.installFakeUpstreams() }

    private lateinit var server: HttpServer
    private val seen = ConcurrentHashMap<String, String>()

    @BeforeTest
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            seen[ex.requestURI.path] = ex.requestHeaders.getFirst("User-Agent").orEmpty()
            if (ex.requestURI.path == "/start") {
                ex.responseHeaders.add("Location", "/cas/login")
                ex.sendResponseHeaders(302, -1)
            } else {
                ex.sendResponseHeaders(200, -1)
            }
            ex.close()
        }
        server.start()
    }

    @AfterTest
    fun stop() = server.stop(0)

    private fun url(path: String) = "http://127.0.0.1:${server.address.port}$path"

    @Test
    fun defaultUaFollowsEveryRedirectHop() {
        val client = HttpClients.base.newBuilder().build()
        client.newCall(Request.Builder().url(url("/start")).build()).execute().close()
        assertEquals(APP_UA, seen["/start"])
        assertEquals(APP_UA, seen["/cas/login"])
    }

    @Test
    fun explicitUaIsKept() {
        HttpClients.base.newCall(
            Request.Builder().url(url("/start")).header("User-Agent", "x SuperApp").build(),
        ).execute().close()
        assertEquals("x SuperApp", seen["/start"])
        assertEquals("x SuperApp", seen["/cas/login"])
    }
}
