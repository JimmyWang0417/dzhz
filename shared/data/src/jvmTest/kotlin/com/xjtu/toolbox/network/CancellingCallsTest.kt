package com.xjtu.toolbox.network

import com.xjtu.toolbox.FakeCampusProxy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** #874：服务器慢慢吐数据时每次读都不超时，整体超时要能打断阻塞读。 */
class CancellingCallsTest {
    // 进程级的网络客户端会在这里建出来：先装好假上游，不连累同一进程里后面的登录测试
    init { FakeCampusProxy.installFakeUpstreams() }

    @Test
    fun timeoutInterruptsBlockingRead() {
        ServerSocket(0).use { server ->
            val drip = thread(isDaemon = true) {
                runCatching {
                    server.accept().use { socket ->
                        val out = socket.getOutputStream()
                        out.write("HTTP/1.1 200 OK\r\nContent-Length: 100000\r\n\r\n".toByteArray())
                        while (true) {
                            out.write('x'.code)
                            out.flush()
                            Thread.sleep(100)
                        }
                    }
                }
            }
            val request = Request.Builder().url("http://127.0.0.1:${server.localPort}/").build()
            val started = System.nanoTime()
            val body = runBlocking {
                withTimeoutOrNull(500) {
                    cancellingCalls {
                        withContext(Dispatchers.IO) { HttpClients.base.newCall(request).execute().use { it.body.string() } }
                    }
                }
            }
            assertNull(body)
            assertTrue((System.nanoTime() - started) / 1_000_000 < 5_000, "阻塞读没有被打断")
            drip.interrupt()
        }
    }
}
