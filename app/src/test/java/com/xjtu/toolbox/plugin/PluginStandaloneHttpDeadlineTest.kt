package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.network.HttpClients
import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException
import java.net.URI
import java.security.cert.Certificate
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.buffer
import okio.source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginStandaloneHttpDeadlineTest {
    private val request = PluginHttpRequest("GET", "https://example.org/data", maxResponseBytes = 4)

    private class WifiConnection(private val stream: InputStream) :
        HttpsURLConnection(URI.create("https://example.org/").toURL()) {
        val disconnects = AtomicInteger()
        override fun disconnect() { disconnects.incrementAndGet() }
        override fun connect() = Unit
        override fun usingProxy() = false
        override fun getCipherSuite() = "test"
        override fun getLocalCertificates() = null
        override fun getServerCertificates() = emptyArray<Certificate>()
        override fun getResponseCode() = 200
        override fun getInputStream() = stream
        override fun getHeaderFields() = emptyMap<String, List<String>>()
        override fun getContentType() = "application/octet-stream"
    }

    private fun client(stream: (Call) -> InputStream) = HttpClients.base.newBuilder().addInterceptor { chain ->
        Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(stream(chain.call()).source().buffer().asResponseBody())
            .build()
    }.build()

    private class BlockingRead : InputStream() {
        val started = CompletableDeferred<Unit>()
        lateinit var disconnected: () -> Boolean

        override fun read(): Int {
            started.complete(Unit)
            repeat(400) {
                if (disconnected()) throw IOException("cancelled")
                Thread.sleep(10)
            }
            throw AssertionError("Read was never interrupted")
        }
    }

    private suspend fun read(wifi: Boolean, stream: BlockingRead, timeoutMs: Long): PluginHttpResponse {
        if (wifi) {
            val connection = WifiConnection(stream)
            stream.disconnected = { connection.disconnects.get() == 1 }
            return PluginV3AndroidBridge.executeWifiHttp(request, { connection }, timeoutMs = timeoutMs)
        }
        val client = client { call ->
            stream.disconnected = { call.isCanceled() }
            stream
        }
        return PluginV3AndroidBridge.executeOkHttp(request, client, timeoutMs)
    }

    @Test(timeout = 15_000)
    fun deadlineInterruptsBlockingReadsWithAnIoTimeout() = runBlocking {
        for (wifi in listOf(false, true)) {
            val stream = BlockingRead()
            val failure = runCatching { read(wifi, stream, 1_000) }.exceptionOrNull()
            assertTrue("wifi=$wifi: $failure", failure is SocketTimeoutException)
            assertTrue(stream.started.isCompleted && stream.disconnected())
        }
    }

    @Test(timeout = 15_000)
    fun callerCancellationDisconnectsBothTransports() = runBlocking {
        for (wifi in listOf(false, true)) {
            val stream = BlockingRead()
            val pending = async { read(wifi, stream, 30_000) }
            withTimeout(5_000) { stream.started.await() }
            pending.cancelAndJoin()
            assertTrue(stream.disconnected())
        }
    }

    @Test(timeout = 10_000)
    fun bothTransportsReadOneOverflowByteForTheSharedSizeCheck() = runBlocking {
        val bytes = "123456789".encodeToByteArray()
        val connection = WifiConnection(bytes.inputStream())
        val wifi = PluginV3AndroidBridge.executeWifiHttp(request, { connection })
        val http = PluginV3AndroidBridge.executeOkHttp(request, client { bytes.inputStream() })
        assertEquals("12345", wifi.bodyBytes.decodeToString())
        assertEquals("12345", http.bodyBytes.decodeToString())
        assertEquals(1, connection.disconnects.get())
    }
}
