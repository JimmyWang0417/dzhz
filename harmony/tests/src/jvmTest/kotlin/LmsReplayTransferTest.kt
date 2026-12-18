package com.xjtu.toolbox.lms

import com.xjtu.toolbox.media.DownloadFileSystem
import com.xjtu.toolbox.media.DownloadItem
import com.xjtu.toolbox.media.DownloadManager
import com.xjtu.toolbox.media.DownloadRequest
import com.xjtu.toolbox.media.DownloadStatus
import com.xjtu.toolbox.media.JsonDownloadTaskStore
import com.xjtu.toolbox.platform.keyValueStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.io.IOException
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LmsReplayTransferTest {
    private val data = ByteArray(96 * 1024) { (it % 255).toByte() }.apply {
        "ftyp".encodeToByteArray().copyInto(this, 4)
    }
    private val url = "https://rms-v5.xjtu.edu.cn/recording.mp4"
    private val key = checkNotNull(lmsReplayTaskKey(12, LmsReplayVideo(id = 3, downloadUrl = "$url?sign=first")))

    @Test
    fun replayQueuePersistsOnlyAnOpaqueKeyAndResumesAfterReopening() = runBlocking {
        val directory = Files.createTempDirectory("replay-queue-test").toFile()
        val preferences = keyValueStore(directory.name)
        val fileSystem = fileSystem(directory)
        var token = "first"
        var range: String? = null
        var seenIfRange: String? = null
        val firstBytes = 70 * 1024
        val client = HttpClient(MockEngine { request ->
            assertEquals(token, request.url.parameters["sign"])
            assertEquals(LMS_SITE_URL, request.headers[HttpHeaders.Origin])
            assertNull(request.headers[HttpHeaders.Cookie])
            assertNull(request.headers[HttpHeaders.Authorization])
            range = request.headers[HttpHeaders.Range]
            seenIfRange = request.headers[HttpHeaders.IfRange]
            if (token == "first") {
                respond(data.copyOf(firstBytes), headers = headersOf(
                    HttpHeaders.ContentLength to listOf(data.size.toString()), HttpHeaders.ETag to listOf("\"replay-one\""),
                ))
            } else {
                respond(data.copyOfRange(firstBytes, data.size), HttpStatusCode.PartialContent, headersOf(
                    HttpHeaders.ContentRange to listOf("bytes $firstBytes-${data.lastIndex}/${data.size}"),
                    HttpHeaders.ContentLength to listOf((data.size - firstBytes).toString()),
                    HttpHeaders.ETag to listOf("\"replay-one\""),
                ))
            }
        }) { followRedirects = false }
        val firstScope = CoroutineScope(coroutineContext + SupervisorJob())
        val secondScope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            fun engine() = LmsReplayTransfer(client, resolve = {
                assertEquals(key, it)
                "$url?sign=$token"
            }, ownsPath = { it.startsWith(directory.path + "/") })
            val first = DownloadManager(JsonDownloadTaskStore(preferences), engine(), fileSystem, firstScope)
            val failure = async(start = CoroutineStart.UNDISPATCHED) {
                withTimeout(5_000) { first.progressFlow.first { it.status == DownloadStatus.FAILED } }
            }
            val id = first.enqueueDownloads("共享课程", "第十二讲", 12, listOf(DownloadItem("instructor", key))).single()
            failure.await()
            val incomplete = first.getAllTasks().single()
            assertEquals(DownloadStatus.FAILED, incomplete.status)
            assertFalse(File(incomplete.filePath).exists())
            assertEquals(firstBytes.toLong(), File(incomplete.filePath + ".part").length())
            assertNull(range)
            assertFalse(preferences.getString(JsonDownloadTaskStore.KEY_ROWS).orEmpty().contains("sign="))

            // Simulate an unfinished row persisted by the previous process.
            val disk = JsonDownloadTaskStore(preferences)
            disk.updateStatus(id, DownloadStatus.DOWNLOADING)
            firstScope.cancel()
            token = "second"
            val reopened = DownloadManager(JsonDownloadTaskStore(preferences), engine(), fileSystem, secondScope)
            yield()
            assertEquals(DownloadStatus.PAUSED, reopened.getAllTasks().single().status)
            val completion = async(start = CoroutineStart.UNDISPATCHED) {
                withTimeout(5_000) { reopened.progressFlow.first { it.status in setOf(DownloadStatus.FAILED, DownloadStatus.COMPLETED) } }
            }
            reopened.resumeDownload(id)
            completion.await()
            val complete = reopened.getAllTasks().single()
            assertEquals(DownloadStatus.COMPLETED, complete.status)
            assertContentEquals(data, File(complete.filePath).readBytes())
            assertEquals("bytes=$firstBytes-", range)
            assertEquals("\"replay-one\"", seenIfRange)
            assertEquals(key, complete.videoUrl)
            assertFalse(File(complete.filePath + ".part").exists())
        } finally {
            firstScope.cancel()
            secondScope.cancel()
            client.close()
            preferences.clear()
            directory.deleteRecursively()
        }
    }

    @Test
    fun malformedRangeRestartsOnceAndDoesNotAppendTheWrongBytes() = runBlocking {
        val directory = Files.createTempDirectory("replay-range-test").toFile()
        val final = File(directory, "replay.mp4")
        File(final.path + ".part").writeBytes(data.copyOf(20))
        File(final.path + ".part.tag").writeText("\"r1\"")
        val ranges = mutableListOf<String?>()
        val client = HttpClient(MockEngine { request ->
            ranges += request.headers[HttpHeaders.Range]
            if (ranges.size == 1) respond(
                data.copyOfRange(8, data.size), HttpStatusCode.PartialContent,
                headersOf(HttpHeaders.ContentRange, "bytes 8-${data.lastIndex}/${data.size}"),
            ) else respond(data)
        }) { followRedirects = false }
        try {
            LmsReplayTransfer(client, { url }, { it == final.path }).download(DownloadRequest(key, final.path)) { _, _ -> }
            assertEquals(listOf("bytes=20-", null), ranges)
            assertContentEquals(data, final.readBytes())
        } finally {
            client.close()
            directory.deleteRecursively()
        }
    }

    @Test
    fun accountSwitchAndHtmlNeverPublishACompletedReplay() = runBlocking {
        val directory = Files.createTempDirectory("replay-owner-test").toFile()
        val final = File(directory, "replay.mp4")
        var active = true
        var media = false
        val client = HttpClient(MockEngine {
            if (media) respond(data) else respond("<html>登录思源学堂</html>", headers = headersOf(HttpHeaders.ContentType, "text/html"))
        }) { followRedirects = false }
        try {
            val transfer = LmsReplayTransfer(client, { url }, { active && it == final.path })
            val task = DownloadRequest(key, final.path)
            assertFailsWith<IOException> { transfer.download(task) { _, _ -> } }
            assertFalse(final.exists())
            media = true
            assertFailsWith<CancellationException> { transfer.download(task) { _, _ -> active = false } }
            assertFalse(final.exists())
        } finally {
            client.close()
            directory.deleteRecursively()
        }
    }

    @Test
    fun signedMediaRedirectCannotForwardEarlierQueriesOrCampusHeaders() = runBlocking {
        val directory = Files.createTempDirectory("replay-location-test").toFile()
        val final = File(directory, "replay.mp4")
        val visited = mutableListOf<String>()
        val client = HttpClient(MockEngine { request ->
            visited += request.url.toString()
            if (visited.size == 1) {
                respond(
                    "", HttpStatusCode.Found,
                    headersOf(HttpHeaders.Location, "https://cdn.fixture.invalid/recording.mp4?cdn=2"),
                )
            } else {
                assertNull(request.headers[HttpHeaders.Cookie])
                assertNull(request.headers[HttpHeaders.Referrer])
                assertNull(request.headers[HttpHeaders.Origin])
                respond(data)
            }
        }) { followRedirects = false }
        try {
            LmsReplayTransfer(client, { "$url?sign=first" }, { it == final.path })
                .download(DownloadRequest(key, final.path)) { _, _ -> }
            assertEquals(listOf("$url?sign=first", "https://cdn.fixture.invalid/recording.mp4?cdn=2"), visited)
        } finally {
            client.close()
            directory.deleteRecursively()
        }
    }

    @Test
    fun locatorSurvivesSignatureRotationAndIdentifiesTheOriginalActivity() {
        val first = LmsReplayVideo(id = 5, fileKey = "server-key", downloadUrl = "$url?sign=aaa")
        val second = first.copy(downloadUrl = "$url?sign=bbb")
        val locator = checkNotNull(lmsReplayTaskKey(127, first))
        assertEquals(locator, lmsReplayTaskKey(127, second))
        assertEquals(127, lmsReplayTaskActivity(locator))
        assertFalse("server-key" in locator)
        assertFalse(locator == lmsReplayTaskKey(128, second))
        assertTrue(lmsReplayTaskKey(127, second.copy(downloadUrl = "$url.m3u8?sign=bbb")) == null)
    }

    private fun fileSystem(directory: File) = object : DownloadFileSystem {
        override val downloadRoot = directory.path
        override suspend fun ensureDirectory(path: String) = File(path).mkdirs() || File(path).isDirectory
        override suspend fun fileSize(path: String) = File(path).length()
        override suspend fun deleteFile(path: String) = File(path).delete()
    }
}
