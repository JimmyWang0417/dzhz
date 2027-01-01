package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.network.HttpClients
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginSubscriptionDeadlineTest {
    private val reading = CompletableDeferred<Call>()

    // The server keeps making progress, so an idle read timeout would never fire.
    private val client = HttpClients.base.newBuilder().addInterceptor { chain ->
        val call = chain.call()
        val body = object : Source {
            private var chunks = 0

            override fun read(sink: Buffer, byteCount: Long): Long {
                reading.complete(call)
                if (call.isCanceled()) throw IOException("cancelled")
                if (++chunks > 400) return -1
                Thread.sleep(10)
                sink.writeByte(32)
                return 1
            }

            override fun timeout() = Timeout.NONE
            override fun close() = Unit
        }
        Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(body.buffer().asResponseBody())
            .build()
    }.build()

    private suspend fun fetch(timeoutMs: Long) = PluginV3AndroidBridge.fetchHttpsJsonWithClient(
        client, "https://example.org/releases.json", "application/json", timeoutMs,
    )

    @Test(timeout = 10_000)
    fun slowBodyDeadlineCancelsTheCallAndFailsOnlyThisSource() = runBlocking {
        val failure = runCatching { fetch(1_000) }.exceptionOrNull()
        assertTrue("Expected a source timeout, got $failure", failure is SocketTimeoutException)
        assertTrue(reading.isCompleted)
        assertTrue(reading.await().isCanceled())
    }

    @Test(timeout = 10_000)
    fun cancellingTheRefreshInterruptsTheBlockingRead() = runBlocking {
        val request = async { fetch(30_000) }
        val call = withTimeout(5_000) { reading.await() }
        request.cancelAndJoin()
        assertTrue(call.isCanceled())
    }
}
