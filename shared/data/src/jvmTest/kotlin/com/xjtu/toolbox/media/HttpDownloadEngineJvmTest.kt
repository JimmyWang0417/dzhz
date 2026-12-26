package com.xjtu.toolbox.media

import com.xjtu.toolbox.FakeCampusProxy
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** 共用执行器（[HttpDownloadEngine]）在真 HTTP 上的行为。 */
class HttpDownloadEngineJvmTest {
    // 进程级的网络客户端会在这里建出来：先装好假上游，不连累同一进程里后面的登录测试
    init { FakeCampusProxy.installFakeUpstreams() }

    private lateinit var server: HttpServer
    private var port: Int = 0

    private val body: ByteArray = ByteArray(20_000) { index -> ((index * 37 + 11) % 253).toByte() }

    /** 服务器见过的 `Range` 头（验「续传那一枪真带了 Range」）。 */
    private val seenRanges = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val seenIfRange = java.util.concurrent.CopyOnWriteArrayList<String>()

    @BeforeTest
    fun startServer() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/file.mp4") { exchange ->
            exchange.requestHeaders.getFirst("Range")?.let { seenRanges.add(it) }
            exchange.requestHeaders.getFirst("If-Range")?.let { seenIfRange.add(it) }
            exchange.responseHeaders.add("ETag", "\"v1\"")
            val total = body.size.toLong()
            val ifRange = exchange.requestHeaders.getFirst("If-Range")
            val start = exchange.requestHeaders.getFirst("Range")
                ?.takeIf { ifRange == null || ifRange == "\"v1\"" }
                ?.substringAfter("bytes=", "")?.substringBefore('-')?.toLongOrNull()
            if (start != null && start >= total) {
                exchange.responseHeaders.add("Content-Range", "bytes */$total")
                exchange.sendResponseHeaders(416, -1)
                exchange.close()
                return@createContext
            }
            val from = start ?: 0L
            val slice = body.copyOfRange(from.toInt(), body.size)
            if (from > 0) exchange.responseHeaders.add("Content-Range", "bytes $from-${total - 1}/$total")
            exchange.sendResponseHeaders(if (from > 0) 206 else 200, slice.size.toLong())
            exchange.responseBody.write(slice)
            exchange.close()
        }
        // 「不认 Range 的服务器」：收到 Range 也回整份 200
        server.createContext("/ignores-range.mp4") { exchange ->
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.write(body)
            exchange.close()
        }
        // 慢速服务器：给「取消真能中断搬运」用（每次 8 KB 之间歇 20 ms ⇒ 200 KB 要约 500 ms）
        server.createContext("/slow.mp4") { exchange ->
            exchange.sendResponseHeaders(200, slowBody.size.toLong())
            exchange.responseBody.use { out ->
                var offset = 0
                while (offset < slowBody.size) {
                    val end = minOf(offset + 8192, slowBody.size)
                    out.write(slowBody, offset, end - offset)
                    out.flush()
                    offset = end
                    Thread.sleep(20)
                }
            }
        }
        // 续传时回 206 但起点不对（某些代理会这样）：应当丢掉本地半截从头下
        server.createContext("/wrong-start.mp4") { exchange ->
            val ranged = exchange.requestHeaders.getFirst("Range") != null
            if (ranged) {
                exchange.responseHeaders.add("Content-Range", "bytes 0-${body.size - 1}/${body.size}")
                exchange.sendResponseHeaders(206, body.size.toLong())
            } else exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.write(body)
            exchange.close()
        }
        // 说好 20000 字节、只给一半就断开：不能当成下完
        server.createContext("/truncated.mp4") { exchange ->
            exchange.sendResponseHeaders(200, body.size.toLong())
            runCatching { exchange.responseBody.write(body, 0, body.size / 2); exchange.responseBody.flush() }
            exchange.close()
        }
        server.createContext("/missing.mp4") { exchange ->
            val bytes = "no such file".toByteArray()
            exchange.sendResponseHeaders(404, bytes.size.toLong())
            exchange.responseBody.write(bytes)
            exchange.close()
        }
        server.executor = null
        server.start()
        port = server.address.port
    }

    @AfterTest
    fun stopServer() {
        server.stop(0)
    }

    private fun url(path: String) = "http://127.0.0.1:$port$path"

    private fun tempFile(name: String) = Files.createTempDirectory("xjtu-download-test")
        .resolve(name).toFile()

    @Test
    fun `全新下载：写进临时文件，下完才改成正式文件名，进度先报起点`() = runBlocking {
        val target = tempFile("fresh.mp4")
        val progress = mutableListOf<Pair<Long, Long>>()

        val outcome = HttpDownloadEngine().download(DownloadRequest(url("/file.mp4"), target.absolutePath)) { d, t -> progress.add(d to t) }

        assertEquals(body.size.toLong(), outcome.downloadedBytes)
        assertEquals(body.size.toLong(), outcome.totalBytes, "总大小来自 Content-Length")
        assertContentEquals(body, target.readBytes(), "磁盘上的字节要与上游逐字节相同")
        assertFalse(File(HttpDownloadEngine.partPathOf(target.absolutePath)).exists(), "下完后临时文件不留")
        assertFalse(File(HttpDownloadEngine.tagPathOf(target.absolutePath)).exists())
        assertEquals(0L to body.size.toLong(), progress.first(), "第一发是起点")
        assertTrue(seenRanges.isEmpty(), "全新下载不该带 Range")
    }

    @Test
    fun `续传：从临时文件的长度接着下，带 Range 和 If-Range`() = runBlocking {
        val target = tempFile("resume.mp4")
        val head = 6_000
        File(HttpDownloadEngine.partPathOf(target.absolutePath)).writeBytes(body.copyOfRange(0, head))
        File(HttpDownloadEngine.tagPathOf(target.absolutePath)).writeText("\"v1\"")

        val outcome = HttpDownloadEngine().download(DownloadRequest(url("/file.mp4"), target.absolutePath)) { _, _ -> }

        assertEquals(body.size.toLong(), outcome.downloadedBytes, "续传后的字节数是「整份」")
        assertContentEquals(body, target.readBytes())
        assertEquals(listOf("bytes=$head-"), seenRanges, "续传那一枪要带 Range")
        assertEquals(listOf("\"v1\""), seenIfRange, "带上次记下的 ETag，服务器上的文件换了就会回整份")
    }

    @Test
    fun `旧版本写在正式路径上的半截：挪成临时文件接着续`() = runBlocking {
        val target = tempFile("legacy.mp4")
        target.writeBytes(body.copyOfRange(0, 5_000))

        HttpDownloadEngine().download(DownloadRequest(url("/file.mp4"), target.absolutePath)) { _, _ -> }

        assertContentEquals(body, target.readBytes())
        assertEquals(listOf("bytes=5000-"), seenRanges)
    }

    @Test
    fun `文件换版后首次进度回调暂停再恢复不会拼入旧内容`() = runBlocking {
        val target = tempFile("changed.mp4")
        val part = File(HttpDownloadEngine.partPathOf(target.absolutePath))
        part.writeText("OLD")
        File(HttpDownloadEngine.tagPathOf(target.absolutePath)).writeText("\"old\"")
        val engine = HttpDownloadEngine()
        val request = DownloadRequest(url("/file.mp4"), target.absolutePath)
        assertFailsWith<CancellationException> {
            engine.download(request) { downloaded, _ ->
                assertEquals(0L, downloaded)
                throw CancellationException("暂停")
            }
        }

        engine.download(request) { _, _ -> }
        assertContentEquals(body, target.readBytes())
        assertEquals(listOf("bytes=3-"), seenRanges)
        assertEquals(listOf("\"old\""), seenIfRange)
    }

    @Test
    fun `服务器不认 Range（回 200 整份）：从头写，不接在旧内容后面`() = runBlocking {
        val target = tempFile("ignored-range.mp4")
        File(HttpDownloadEngine.partPathOf(target.absolutePath)).writeBytes(ByteArray(6_000) { 0x7A })

        val outcome = HttpDownloadEngine().download(DownloadRequest(url("/ignores-range.mp4"), target.absolutePath)) { _, _ -> }

        assertEquals(body.size.toLong(), outcome.downloadedBytes)
        assertContentEquals(body, target.readBytes(), "旧内容必须被截掉")
    }

    @Test
    fun `206 的起点对不上：丢掉半截从头下，不把两段拼在一起`() = runBlocking {
        val target = tempFile("wrong-start.mp4")
        File(HttpDownloadEngine.partPathOf(target.absolutePath)).writeBytes(ByteArray(6_000) { 0x7A })

        HttpDownloadEngine().download(DownloadRequest(url("/wrong-start.mp4"), target.absolutePath)) { _, _ -> }

        assertContentEquals(body, target.readBytes())
    }

    @Test
    fun `本地临时文件已完整：416 且总大小对得上才算完成`() = runBlocking {
        val target = tempFile("complete.mp4")
        File(HttpDownloadEngine.partPathOf(target.absolutePath)).writeBytes(body)

        val outcome = HttpDownloadEngine().download(DownloadRequest(url("/file.mp4"), target.absolutePath)) { _, _ -> }

        assertEquals(body.size.toLong(), outcome.downloadedBytes)
        assertContentEquals(body, target.readBytes())
    }

    @Test
    fun `本地比服务器还长：416 但总大小对不上，从头重下`() = runBlocking {
        val target = tempFile("too-long.mp4")
        File(HttpDownloadEngine.partPathOf(target.absolutePath)).writeBytes(ByteArray(body.size + 500) { 1 })

        HttpDownloadEngine().download(DownloadRequest(url("/file.mp4"), target.absolutePath)) { _, _ -> }

        assertContentEquals(body, target.readBytes())
    }

    @Test
    fun `连接中途断开：报不完整，半截留着下次续，正式文件不出现`() = runBlocking {
        val target = tempFile("truncated.mp4")
        assertFailsWith<Exception> {
            HttpDownloadEngine().download(DownloadRequest(url("/truncated.mp4"), target.absolutePath)) { _, _ -> }
        }
        assertFalse(target.exists(), "没下完不能出现正式文件")
        assertTrue(File(HttpDownloadEngine.partPathOf(target.absolutePath)).length() > 0, "半截留着续传")
    }

    @Test
    fun `失败：非 2xx 直接抛，由状态机转成 failed`() = runBlocking {
        val target = tempFile("missing.mp4")
        val error = assertFailsWith<Exception> {
            HttpDownloadEngine().download(DownloadRequest(url("/missing.mp4"), target.absolutePath)) { _, _ -> }
        }
        assertTrue(error.message.orEmpty().contains("404"), "报错里要有真正的响应码：${error.message}")
    }

    @Test
    fun `取消：中断搬运并以取消结束（状态机那边的暂停靠它）`() = runBlocking {
        val target = tempFile("cancel.mp4")
        var thrown: Throwable? = null
        val job = launch(Dispatchers.IO) {
            try {
                HttpDownloadEngine().download(DownloadRequest(url("/slow.mp4"), target.absolutePath)) { _, _ -> }
            } catch (e: Throwable) {
                thrown = e
                throw e
            }
        }
        delay(150)
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertTrue(thrown is kotlinx.coroutines.CancellationException, "取消要以 CancellationException 结束，不能是 IO 异常：$thrown")
        assertFalse(target.exists(), "取消之后不该出现正式文件")
    }

    @Test
    fun `丢弃半截：删临时文件和校验头`() = runBlocking {
        val target = tempFile("discard.mp4")
        val part = File(HttpDownloadEngine.partPathOf(target.absolutePath)).apply { writeBytes(byteArrayOf(1, 2)) }
        val tag = File(HttpDownloadEngine.tagPathOf(target.absolutePath)).apply { writeText("x") }
        HttpDownloadEngine().discardPartial(target.absolutePath)
        assertFalse(part.exists())
        assertFalse(tag.exists())
    }

    private val slowBody: ByteArray = ByteArray(200_000) { index -> (index % 251).toByte() }
}
