package com.xjtu.toolbox.update

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/** 断点续传（#1262）：用拦截器扮演下载服务器，不联网。 */
class PackageFetchTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val apk = ByteArray(200_000) { (it * 31 % 251).toByte() }.also { it[0] = 0x50; it[1] = 0x4B }
    private val sha by lazy { PackageFetch.sha256Hex(folder.newFile().apply { writeBytes(apk) }) }
    private val requests = mutableListOf<Request>()
    private lateinit var partial: File

    @Before
    fun setUp() {
        partial = File(folder.root, "update.part")
    }

    private fun fetch(
        beforeRequest: () -> Unit = {},
        progress: MutableList<Float> = mutableListOf(),
        server: (Request) -> Response,
    ): PackageFetch {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requests += chain.request()
            server(chain.request())
        }.build()
        return PackageFetch(partial, sha, client::newCall, beforeRequest, onProgress = { progress += it })
    }

    private fun respond(request: Request, code: Int, body: ResponseBody, vararg headers: Pair<String, String>) =
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("").body(body)
            .apply { headers.forEach { (name, value) -> header(name, value) } }.build()

    /** 支持续传的服务器。 */
    private fun serve(request: Request, content: ByteArray = apk): Response {
        val from = request.header("Range")?.removePrefix("bytes=")?.removeSuffix("-")?.toInt()
            ?: return respond(request, 200, content.toResponseBody())
        if (from >= content.size) return respond(request, 416, ByteArray(0).toResponseBody())
        return respond(
            request, 206, content.copyOfRange(from, content.size).toResponseBody(),
            "Content-Range" to "bytes $from-${content.size - 1}/${content.size}",
        )
    }

    /** 发完 [count] 字节就断网。 */
    private fun dropAfter(count: Int): ResponseBody = object : ResponseBody() {
        override fun contentType() = "application/octet-stream".toMediaType()
        override fun contentLength() = apk.size.toLong()
        override fun source(): BufferedSource = object : ForwardingSource(Buffer().write(apk, 0, count)) {
            override fun read(sink: Buffer, byteCount: Long): Long {
                val n = super.read(sink, byteCount)
                if (n < 0) throw IOException("断网")
                return n
            }
        }.buffer()
    }

    @Test
    fun resumesWhereItStopped() = runBlocking {
        partial.writeBytes(apk.copyOf(120_000))
        val progress = mutableListOf<Float>()
        fetch(progress = progress) { serve(it) }.run(listOf("https://a.test/x.apk"))
        assertArrayEquals(apk, partial.readBytes())
        assertEquals("bytes=120000-", requests.single().header("Range"))
        assertTrue("进度从已下的那截算起", progress.first() > 0.6f)
        assertEquals(1f, progress.last())
    }

    @Test
    fun brokenConnectionKeepsWhatArrivedAndTheMirrorContinues() = runBlocking {
        fetch { if (it.url.host == "a.test") respond(it, 200, dropAfter(90_000)) else serve(it) }
            .run(listOf("https://a.test/x.apk", "https://b.test/x.apk"))
        assertArrayEquals(apk, partial.readBytes())
        assertNull(requests[0].header("Range"))
        assertEquals("bytes=90000-", requests[1].header("Range"))
    }

    @Test
    fun failureLeavesThePartialForNextTime() {
        val fetch = fetch { respond(it, 200, dropAfter(90_000)) }
        assertThrows(IOException::class.java) { runBlocking { fetch.run(listOf("https://a.test/x.apk"), rounds = 1) } }
        assertEquals(90_000L, partial.length())
    }

    @Test
    fun serverIgnoringRangeStartsOver() = runBlocking {
        partial.writeBytes(apk.copyOf(120_000))
        fetch { respond(it, 200, apk.toResponseBody()) }.run(listOf("https://a.test/x.apk"))
        assertArrayEquals(apk, partial.readBytes())
        assertEquals(1, requests.size)
    }

    @Test
    fun damagedPartialIsThrownAwayAndDownloadedAgain() = runBlocking {
        partial.writeBytes(ByteArray(120_000))
        fetch { serve(it) }.run(listOf("https://a.test/x.apk"))
        assertArrayEquals(apk, partial.readBytes())
        assertEquals(listOf("bytes=120000-", null), requests.map { it.header("Range") })
    }

    @Test
    fun partialLongerThanTheFileStartsOver() = runBlocking {
        partial.writeBytes(ByteArray(apk.size + 10))
        fetch { serve(it) }.run(listOf("https://a.test/x.apk"))
        assertArrayEquals(apk, partial.readBytes())
    }

    @Test
    fun finishedPartialNeedsNoRequest() = runBlocking {
        partial.writeBytes(apk)
        fetch { serve(it) }.run(listOf("https://a.test/x.apk"))
        assertTrue(requests.isEmpty())
    }

    @Test
    fun wrongContentIsNeverKept() {
        val wrong = apk.copyOf().also { it[500] = (it[500] + 1).toByte() }
        val fetch = fetch { serve(it, wrong) }
        assertThrows(IllegalStateException::class.java) { runBlocking { fetch.run(listOf("https://a.test/x.apk")) } }
        assertFalse(partial.exists())
        assertEquals("内容不对不用再等一轮", 1, requests.size)
    }

    @Test
    fun partialContentWithoutAskingIsNotRetriedForever() {
        val wrong = apk.copyOf().also { it[500] = (it[500] + 1).toByte() }
        val fetch = fetch {
            respond(it, 206, wrong.toResponseBody(), "Content-Range" to "bytes 0-${wrong.size - 1}/${wrong.size}")
        }
        assertThrows(IllegalStateException::class.java) { runBlocking { fetch.run(listOf("https://a.test/x.apk")) } }
        assertEquals(1, requests.size)
    }

    @Test
    fun cancelCutsAStalledConnection() = runBlocking {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            // 发一点数据就不动了，连接也不断：以前要等到读超时才退出
            val stalled = CompletableDeferred<Unit>()
            val peer = thread {
                runCatching {
                    server.accept().use { socket ->
                        socket.getInputStream().read(ByteArray(1024))
                        socket.getOutputStream().apply {
                            write("HTTP/1.1 200 OK\r\nContent-Length: ${apk.size}\r\n\r\n".toByteArray())
                            write(apk, 0, 1000)
                            flush()
                        }
                        stalled.complete(Unit)
                        socket.getInputStream().read()
                    }
                }
            }
            val client = OkHttpClient()
            val fetch = PackageFetch(partial, sha, client::newCall, onProgress = {})
            val job = launch(Dispatchers.IO) { fetch.run(listOf("http://127.0.0.1:${server.localPort}/x.apk")) }
            stalled.await()
            delay(200)
            withTimeout(3_000) { job.cancelAndJoin() }
            peer.join(3_000)
        }
    }

    @Test
    fun gateStopsBeforeAnyRequest() {
        val fetch = fetch(beforeRequest = { error("已离开 Wi-Fi") }) { serve(it) }
        assertThrows(IllegalStateException::class.java) { runBlocking { fetch.run(listOf("https://a.test/x.apk")) } }
        assertTrue(requests.isEmpty())
    }

    @Test
    fun contentRangeStart() {
        assertEquals(100L, PackageFetch.startOf("bytes 100-199/200"))
        assertNull(PackageFetch.startOf("bytes */200"))
        assertNull(PackageFetch.startOf(null))
    }
}
