package com.xjtu.toolbox.lms

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class LmsBatchQueueTest {
    private class Source(override val chooseDownloadLocation: Boolean) : LmsSource {
        var save: suspend (LmsDownloadJob) -> LmsDownloadResult = { LmsDownloadResult.Ok }
        var queue: suspend (Int) -> Int = { 1 }
        override suspend fun myCourses() = emptyList<LmsCourseSummary>()
        override suspend fun courseActivities(courseId: Int) = emptyList<LmsActivity>()
        override suspend fun activityDetail(activityId: Int, brief: LmsActivity?) = checkNotNull(brief)
        override suspend fun userSubmitCount(activityId: Int) = 0
        override suspend fun htmlToPlainText(html: String) = html
        override suspend fun uploadBytes(upload: LmsUpload): ByteArray? = null
        override suspend fun saveDownload(job: LmsDownloadJob) = save(job)
        override var supportsVideoQueue = true
        override suspend fun queueReplayVideos(
            courseName: String, activityTitle: String, activityId: Int, videos: List<LmsReplayVideo>,
        ) = queue(activityId)
        override fun publicPathLabel() = if (chooseDownloadLocation) error("no fixed directory") else "下载/"
    }

    private fun material(id: Int) = LmsActivity(
        id = id, title = "课件$id", type = LmsActivityType.MATERIAL,
        uploads = listOf(LmsUpload(id = id, name = "题目.pdf", type = "application/pdf")),
    )

    @Test fun pickerIsSequentialAndDoesNotInventDirectories() = runTest {
        val queue = LmsBatchDownload.Queue(this)
        val picker = Source(true)
        val requests = mutableListOf<LmsDownloadJob>()
        val release = CompletableDeferred<Unit>()
        picker.save = {
            requests += it
            release.await()
            if (requests.size == 1) LmsDownloadResult.SavedWithoutRecord else LmsDownloadResult.Ok
        }
        queue.start(picker, "课程", listOf(material(1), material(2)), LmsBatchDownload.Options())
        runCurrent()
        assertEquals(1, requests.size)
        release.complete(Unit)
        runCurrent()
        assertEquals(listOf("", ""), requests.map { it.folder })
        assertEquals(listOf("题目.pdf", "题目 (2).pdf"), requests.map { it.name })
        val done = assertIs<LmsBatchDownload.State.Finished>(queue.state.value)
        assertEquals(2, done.ok)
        assertEquals(1, done.unrecorded)
        assertEquals("逐份选择附件保存位置", picker.batchDestination())
        assertEquals("附件已保存到所选位置", picker.batchDestination("课程"))
        assertEquals("已保存到所选位置", picker.downloadToast(LmsDownloadResult.Ok))
        val fixed = Source(false)
        fixed.save = { requests += it; LmsDownloadResult.Ok }
        queue.start(fixed, "课程", listOf(material(3)), LmsBatchDownload.Options())
        runCurrent()
        assertEquals("课程/课件3", requests.last().folder)
        assertEquals("存到「下载/课程名/」", fixed.batchDestination())
        assertEquals("已保存到下载", fixed.downloadToast(LmsDownloadResult.Ok))
        assertEquals("批改版已保存到下载管理", fixed.downloadToast(LmsDownloadResult.Ok, marked = true))
    }

    @Test fun immediateRestartWaitsForCancellationAndKeepsNewProgress() = runTest {
        val queue = LmsBatchDownload.Queue(this)
        val source = Source(true)
        val release = CompletableDeferred<Unit>()
        val started = mutableListOf<Int>()
        source.save = {
            val id = checkNotNull(it.upload).id
            started += id
            if (id == 1) {
                try { awaitCancellation() } finally { withContext(NonCancellable) { release.await() } }
            }
            LmsDownloadResult.Ok
        }
        fun start(id: Int) = queue.start(source, "课程$id", listOf(material(id)), LmsBatchDownload.Options())
        start(1)
        runCurrent()
        queue.cancel()
        start(2)
        queue.cancel()
        start(3)
        runCurrent()
        assertEquals(listOf(1), started)
        assertEquals("课程3", assertIs<LmsBatchDownload.State.Collecting>(queue.state.value).courseName)
        release.complete(Unit)
        runCurrent()
        assertEquals(listOf(1, 3), started)
        val done = assertIs<LmsBatchDownload.State.Finished>(queue.state.value)
        assertEquals("课程3", done.courseName)
        assertFalse(done.cancelled)
        assertEquals(1, done.ok)
        queue.dismiss()
        assertEquals<LmsBatchDownload.State>(LmsBatchDownload.State.Idle, queue.state.value)
    }

    @Test fun liveRecordingsUseQueueKeysAndDoNotHideQueueFailures() = runTest {
        for (picker in listOf(false, true)) {
            val source = Source(picker)
            source.supportsVideoQueue = false
            assertFalse(source.canBatch(LmsActivityType.LECTURE_LIVE))
            source.supportsVideoQueue = true
            assertTrue(source.canBatch(LmsActivityType.LECTURE_LIVE))
            val recordings = listOf("a.mp4?t=1", "a.mp4?t=2", "b.mp4", "live.m3u8").map {
                LmsReplayVideo(downloadUrl = "https://example.invalid/$it")
            }
            val calls = mutableListOf<Int>()
            source.queue = { id ->
                calls += id
                if (id == 1) error("queue unavailable")
                1
            }
            val queue = LmsBatchDownload.Queue(this)
            queue.start(source, "录播", listOf(
                LmsActivity(id = 1, type = LmsActivityType.LECTURE_LIVE, liveReplayVideos = recordings),
                LmsActivity(id = 2, type = LmsActivityType.LECTURE_LIVE, liveReplayVideos = recordings.takeLast(1)),
                LmsActivity(id = 3, type = LmsActivityType.LESSON, replayVideos = recordings),
            ), LmsBatchDownload.Options(replays = true))
            runCurrent()
            val done = assertIs<LmsBatchDownload.State.Finished>(queue.state.value)
            assertEquals(listOf(1, 3), calls)
            assertEquals(1, done.videosQueued)
            assertEquals(3, done.videosFailed)
            assertEquals(0, done.failed)
        }
    }

    @Test fun cancelledPickerOrReplayDoesNotStartTheNextRequest() = runTest {
        val queue = LmsBatchDownload.Queue(this)
        val source = Source(true)
        var picks = 0
        source.save = { picks++; throw CancellationException() }
        queue.start(source, "课程", listOf(material(1), material(2)), LmsBatchDownload.Options())
        runCurrent()
        assertEquals(1, picks)
        assertTrue(assertIs<LmsBatchDownload.State.Finished>(queue.state.value).cancelled)
        var videos = 0
        source.queue = { videos++; throw CancellationException() }
        val lessons = listOf(1, 2).map { id ->
            LmsActivity(id = id, type = LmsActivityType.LESSON,
                replayVideos = listOf(LmsReplayVideo(downloadUrl = "https://example.invalid/test.mp4")))
        }
        queue.start(source, "回放", lessons, LmsBatchDownload.Options(replays = true))
        runCurrent()
        assertEquals(1, videos)
        assertTrue(assertIs<LmsBatchDownload.State.Finished>(queue.state.value).cancelled)
    }
}
