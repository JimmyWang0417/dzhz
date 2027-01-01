package com.xjtu.toolbox.lms

import com.xjtu.toolbox.media.DownloadEngine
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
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
    fun replacementSessionWaitsUntilPreviousWriterReleasesThePath() = runBlocking {
        val directory = Files.createTempDirectory("replay-switch").toFile()
        val file = File(directory, "a.mp4")
        val part = File(directory, "a.mp4.part").apply { writeBytes(data) }
        val client = HttpClient(MockEngine { error("unexpected network") })
        val started = CompletableDeferred<Unit>()
        val previous = LmsReplayTransfer(client, { started.complete(Unit); awaitCancellation() }, { true })
        val replacement = LmsReplayTransfer(client, { url }, { true })
        try {
            val writer = async { previous.download(DownloadRequest(key, file.path)) { _, _ -> } }
            withTimeout(5000) { started.await() }
            val cleanup = async(start = CoroutineStart.UNDISPATCHED) { replacement.discardPartial(file.path) }
            assertTrue(part.exists())
            writer.cancel()
            withTimeout(5000) { cleanup.await() }
            assertFalse(part.exists())
        } finally {
            client.close()
            directory.deleteRecursively()
        }
    }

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
            reopened.resumeAll()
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
    fun onlyAKnownMatchingSizeReusesThePublishedReplay() = runBlocking {
        val directory = Files.createTempDirectory("replay-size-test").toFile()
        val final = File(directory, "replay.mp4")
        var resolutions = 0
        val client = HttpClient(MockEngine { request ->
            assertNull(request.headers[HttpHeaders.Range])
            assertNull(request.headers[HttpHeaders.IfRange])
            respond(data)
        })
        try {
            val transfer = LmsReplayTransfer(client, { resolutions++; url }, { it == final.path })
            val known = DownloadRequest(key, final.path, expectedSize = data.size.toLong())
            final.writeBytes(data)
            val reused = transfer.download(known) { _, _ -> error("unexpected transfer") }
            assertEquals(known.expectedSize, reused.downloadedBytes)
            assertEquals(0, resolutions)

            for (request in listOf(known, DownloadRequest(key, final.path), known.copy(expectedSize = 0L))) {
                val stale = data.copyOf(32)
                final.writeBytes(stale)
                File(final.path + ".part").writeBytes(data.copyOf(20))
                File(final.path + ".part.tag").writeText("W/\"weak\"")
                transfer.download(request) { _, _ -> assertContentEquals(stale, final.readBytes()) }
                assertContentEquals(data, final.readBytes())
                assertFalse(File(final.path + ".part").exists())
                assertFalse(File(final.path + ".part.tag").exists())
            }
            assertEquals(3, resolutions)
        } finally {
            client.close()
            directory.deleteRecursively()
        }
    }

    @Test
    fun offlineRetryPreservesPartialAndNextAttemptResolvesANewAddress() = runBlocking {
        val directory = Files.createTempDirectory("replay-offline-test").toFile()
        val final = File(directory, "replay.mp4")
        val stale = data.copyOf(32)
        final.writeBytes(stale)
        val partial = File(final.path + ".part")
        val tag = File(final.path + ".part.tag")
        partial.writeBytes(data.copyOf(20))
        tag.writeText("\"same\"")
        var resolutions = 0
        val client = HttpClient(MockEngine { request ->
            assertEquals("bytes=20-", request.headers[HttpHeaders.Range])
            assertEquals("\"same\"", request.headers[HttpHeaders.IfRange])
            if (request.url.parameters["sign"] == "1") throw IOException("offline: ${request.url}")
            assertEquals("2", request.url.parameters["sign"])
            respond(data.copyOfRange(20, data.size), HttpStatusCode.PartialContent, headersOf(
                HttpHeaders.ContentRange to listOf("bytes 20-${data.lastIndex}/${data.size}"),
                HttpHeaders.ETag to listOf("\"same\""),
            ))
        })
        try {
            val transfer = LmsReplayTransfer(client, { "$url?sign=${++resolutions}" }, { it == final.path })
            val request = DownloadRequest(key, final.path, expectedSize = data.size.toLong())
            val error = assertFailsWith<IOException> { transfer.download(request) { _, _ -> } }
            assertFalse("sign" in error.message.orEmpty())
            assertContentEquals(stale, final.readBytes())
            assertContentEquals(data.copyOf(20), partial.readBytes())
            assertEquals("\"same\"", tag.readText())
            transfer.download(request) { _, _ -> }
            assertContentEquals(data, final.readBytes())
            assertFalse(partial.exists())
            assertFalse(tag.exists())
        } finally {
            client.close()
            directory.deleteRecursively()
        }
    }

    @Test
    fun rejectedSignatureRefreshesOnceAndKeepsTheValidatedRange() = runBlocking {
        val directory = Files.createTempDirectory("replay-refresh-test").toFile()
        val final = File(directory, "replay.mp4")
        File(final.path + ".part").writeBytes(data.copyOf(20))
        File(final.path + ".part.tag").writeText("\"same\"")
        val signs = mutableListOf<String?>()
        var resolutions = 0
        val client = HttpClient(MockEngine { request ->
            signs += request.url.parameters["sign"]
            assertEquals("bytes=20-", request.headers[HttpHeaders.Range])
            assertEquals("\"same\"", request.headers[HttpHeaders.IfRange])
            if (signs.size == 1) respond("", HttpStatusCode.Forbidden)
            else respond(data.copyOfRange(20, data.size), HttpStatusCode.PartialContent, headersOf(
                HttpHeaders.ContentRange to listOf("bytes 20-${data.lastIndex}/${data.size}"),
                HttpHeaders.ETag to listOf("\"same\""),
            ))
        })
        try {
            val transfer = LmsReplayTransfer(client, { "$url?sign=${++resolutions}" }, { it == final.path })
            transfer.download(DownloadRequest(key, final.path)) { _, _ -> }
            assertEquals(listOf<String?>("1", "2"), signs)
            assertContentEquals(data, final.readBytes())
        } finally {
            client.close()
            directory.deleteRecursively()
        }
    }

    @Test
    fun refreshedSignatureWithoutMatchingValidatorRestartsFromZero() = runBlocking {
        val directory = Files.createTempDirectory("replay-refresh-unvalidated").toFile()
        val final = File(directory, "replay.mp4")
        File(final.path + ".part").writeBytes(ByteArray(20))
        File(final.path + ".part.tag").writeText("\"old\"")
        val requests = mutableListOf<Pair<String?, String?>>()
        var resolutions = 0
        val client = HttpClient(MockEngine { request ->
            requests += request.url.parameters["sign"] to request.headers[HttpHeaders.Range]
            when (requests.size) {
                1 -> respond("", HttpStatusCode.Forbidden)
                2 -> respond(data.copyOfRange(20, data.size), HttpStatusCode.PartialContent,
                    headersOf(HttpHeaders.ContentRange, "bytes 20-${data.lastIndex}/${data.size}"))
                else -> respond(data)
            }
        })
        try {
            val transfer = LmsReplayTransfer(client, { "$url?sign=${++resolutions}" }, { it == final.path })
            transfer.download(DownloadRequest(key, final.path)) { _, _ -> }
            assertEquals(listOf<Pair<String?, String?>>("1" to "bytes=20-", "2" to "bytes=20-", "2" to null), requests)
            assertContentEquals(data, final.readBytes())
        } finally {
            client.close()
            directory.deleteRecursively()
        }
    }

    @Test
    fun rangeNotSatisfiableDoesNotAcceptAnEqualLengthStaleFile() = runBlocking {
        val directory = Files.createTempDirectory("replay-equal-length-test").toFile()
        val final = File(directory, "replay.mp4")
        File(final.path + ".part").writeBytes(ByteArray(data.size))
        File(final.path + ".part.tag").writeText("\"old\"")
        val ranges = mutableListOf<String?>()
        val client = HttpClient(MockEngine { request ->
            ranges += request.headers[HttpHeaders.Range]
            if (ranges.size == 1) respond("", HttpStatusCode.RequestedRangeNotSatisfiable,
                headersOf(HttpHeaders.ContentRange, "bytes */${data.size}"))
            else respond(data)
        })
        try {
            LmsReplayTransfer(client, { url }, { it == final.path })
                .download(DownloadRequest(key, final.path)) { _, _ -> }
            assertEquals(listOf("bytes=${data.size}-", null), ranges)
            assertContentEquals(data, final.readBytes())
        } finally {
            client.close()
            directory.deleteRecursively()
        }
    }

    @Test
    fun cancelDrainsTheReplayWorkerAndDeletesItsPartialAndValidator() = runBlocking {
        val directory = Files.createTempDirectory("replay-cancel-test").toFile()
        val preferences = keyValueStore(directory.name)
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val entered = CompletableDeferred<Unit>()
        val client = HttpClient(MockEngine {
            respond(data, headers = headersOf(HttpHeaders.ETag, "\"same\""))
        })
        try {
            val transfer = LmsReplayTransfer(client, { url }, { it.startsWith(directory.path + "/") })
            val engine = object : DownloadEngine by transfer {
                override suspend fun download(request: DownloadRequest, onProgress: suspend (Long, Long) -> Unit) =
                    transfer.download(request) { _, _ ->
                        entered.complete(Unit)
                        awaitCancellation()
                    }
            }
            val manager = DownloadManager(JsonDownloadTaskStore(preferences), engine, fileSystem(directory), scope)
            val id = manager.enqueueDownloads("课程", "回放", 12, listOf(DownloadItem("instructor", key))).single()
            withTimeout(5_000) { entered.await() }
            val path = checkNotNull(manager.getTask(id)).filePath
            assertTrue(File("$path.part.tag").exists())
            withTimeout(5_000) { manager.cancelDownload(id) }
            assertNull(manager.getTask(id))
            for (suffix in listOf("", ".part", ".part.tag")) assertFalse(File(path + suffix).exists())
        } finally {
            scope.cancel()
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
    fun accountSwitchAndHtmlNeverPublishACompletedReplay() = runBlocking<Unit> {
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
            assertEquals(0L, File(final.path + ".part").length())
            assertFailsWith<CancellationException> { transfer.download(task) { _, _ -> error("retired owner") } }
        } finally {
            client.close()
            directory.deleteRecursively()
        }
    }

    @Test
    fun accountSwitchDuringRedirectStopsBeforeRequestingTheNextSignedUrl() = runBlocking {
        val directory = Files.createTempDirectory("replay-redirect-switch").toFile()
        val final = File(directory, "replay.mp4")
        var active = true
        var requests = 0
        val client = HttpClient(MockEngine {
            if (++requests == 1) {
                active = false
                respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://cdn.fixture.invalid/video?sign=temp"))
            } else respond(data)
        }) { followRedirects = false }
        try {
            val transfer = LmsReplayTransfer(client, { url }, { active && it == final.path })
            assertFailsWith<CancellationException> { transfer.download(DownloadRequest(key, final.path)) { _, _ -> } }
            assertEquals(1, requests)
            assertFalse(final.exists())
            assertFalse(File(final.path + ".part").exists())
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
        override fun ownsPrivateDownload(path: String) =
            File(path).canonicalFile.toPath().startsWith(directory.canonicalFile.toPath())
        override suspend fun ensureDirectory(path: String) = File(path).mkdirs() || File(path).isDirectory
        override suspend fun fileSize(path: String) = File(path).length()
        override suspend fun deleteFile(path: String) = File(path).let { !it.exists() || it.delete() }
    }
}
