package com.xjtu.toolbox.lms

import com.xjtu.toolbox.account.AccountContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.assertFailsWith
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 课程列表的「待交作业」：学校待办一次拿全；待办接口不可用时才逐课查，查不全要如实标出来。 */
class LmsHomeworkScanTest {

    private class FakeSource(
        private val todos: List<LmsTodo>?,
        private val activities: Map<Int, List<LmsActivity>> = emptyMap(),
        private val failCourses: Set<Int> = emptySet(),
        private val submitted: Set<Int> = emptySet(),
        /** 这些课的活动列表和作业栏都没拿到（学校回了响应但不对）：outline 是空的、标成没查全。 */
        private val unreadableCourses: Set<Int> = emptySet(),
    ) : LmsSource {
        val activityCalls = mutableListOf<Int>()
        override suspend fun todos() = todos
        override suspend fun courseOutline(courseId: Int): LmsCourseOutline =
            if (courseId in unreadableCourses) LmsCourseOutline(homeworkComplete = false) else super.courseOutline(courseId)
        override suspend fun myCourses() = emptyList<LmsCourseSummary>()
        override suspend fun courseActivities(courseId: Int): List<LmsActivity> {
            activityCalls += courseId
            if (courseId in failCourses) error("网络错误")
            return activities[courseId].orEmpty()
        }
        override suspend fun activityDetail(activityId: Int, brief: LmsActivity?) = brief ?: LmsActivity(id = activityId)
        override suspend fun userSubmitCount(activityId: Int) = if (activityId in submitted) 1 else 0
        override suspend fun htmlToPlainText(html: String) = html
        override suspend fun uploadBytes(upload: LmsUpload): ByteArray? = null
        override suspend fun saveDownload(job: LmsDownloadJob) = LmsDownloadResult.Failed
        override val supportsVideoQueue = false
        override suspend fun queueReplayVideos(courseName: String, activityTitle: String, activityId: Int, videos: List<LmsReplayVideo>) = 0
        override fun publicPathLabel() = ""
    }

    private val future = "2099-01-01T00:00:00Z"
    private val past = "2000-01-01T00:00:00Z"
    private fun course(id: Int) = LmsCourseSummary(id = id, name = "课$id")
    private fun homework(id: Int, course: Int, end: String? = future) =
        LmsActivity(id = id, courseId = course, type = LmsActivityType.HOMEWORK, title = "作业$id", endTime = end)

    @Test
    fun webReturnRechecksOnlyTheOpenedHomeworkAndIgnoresLateDetail() = runTest {
        val item = homework(1, 10)
        val cache = LmsPageCache(null)
        val started = CompletableDeferred<Unit>()
        val previous = CompletableDeferred<LmsActivity>()
        val published = mutableListOf<Pair<Int, Int>>()
        val publish: suspend (Int, Int) -> Unit = { course, id -> published += course to id }
        val pending = listOf(LmsTodo("homework", 1, 10, "课", "作业", future))
        var requests = 0
        val source = object : LmsSource by FakeSource(pending) {
            override suspend fun activityDetail(activityId: Int, brief: LmsActivity?): LmsActivity {
                assertEquals(1, activityId)
                return when (++requests) {
                    1 -> { started.complete(Unit); previous.await() }
                    2 -> item
                    else -> item.copy(submissionList = LmsSubmissionListResponse(listOf(
                        LmsSubmissionItem(id = 4, activityId = 1, status = "submitted", isLatestVersion = true),
                    )))
                }
            }
        }
        cache.loadHomework(source)
        cache.syncSubmitted(source, listOf(item))
        val old = async { cache.refreshHomework(source, item, false, publish) }
        started.await()
        assertEquals(false, cache.submitted(item))
        assertEquals(listOf(1), cache.pendingOf(10).map { it.id })
        cache.refreshHomework(source, item, true, publish)
        previous.complete(item)
        old.await()
        assertEquals(3, requests)
        assertEquals(true, cache.submitted(item))
        assertTrue(cache.pendingOf(10).isEmpty())
        assertEquals(listOf(10 to 1), published)
        assertEquals("submitted", cache.details[1]?.submissionList?.list?.single()?.status)
    }

    @Test
    fun reenteringAndLeavingDetailCannotCancelTheHostsSubmissionCheck() = runTest {
        val item = homework(1, 10)
        val cache = LmsPageCache(null)
        val response = CompletableDeferred<Unit>()
        var requests = 0
        val source = object : LmsSource by FakeSource(null) {
            override suspend fun activityDetail(activityId: Int, brief: LmsActivity?): LmsActivity {
                requests++
                response.await()
                return item.copy(userSubmitCount = 1)
            }
            override val supportsSubmissionList = true
            override suspend fun completedHomework(courseId: Int) = setOf(item.id)
        }
        val published = mutableListOf<Pair<Int, Int>>()
        fun refresh(fromSubmission: Boolean) = async(start = CoroutineStart.UNDISPATCHED) {
            cache.refreshHomework(source, item, fromSubmission) { course, id -> published += course to id }
        }

        val host = refresh(true)
        refresh(false).cancel()
        val reentered = refresh(false)
        response.complete(Unit)

        assertEquals(host.await(), reentered.await())
        assertEquals(1, requests)
        assertEquals(listOf(10 to 1), published)
        assertEquals(true, cache.submitted(item))
        refresh(false).await()
        assertEquals(2, requests)
    }

    @Test
    fun draftReturnAndReadFailureDoNotCompleteHomework() = runTest {
        val item = homework(1, 10)
        val cache = LmsPageCache(null)
        var published = 0
        val source = object : LmsSource by FakeSource(null) {
            override suspend fun activityDetail(activityId: Int, brief: LmsActivity?): LmsActivity = error("offline")
        }
        for (current in listOf(
            LmsSubmissionItem(status = "submitted", isDraft = true),
            LmsSubmissionItem(status = "returned"),
            LmsSubmissionItem(status = "submitted", isRedo = true),
        )) {
            val result = item.copy(userSubmitCount = 2, submissionList = LmsSubmissionListResponse(listOf(
                LmsSubmissionItem(id = 20, status = "submitted"), current.copy(id = 21, isLatestVersion = true),
            )))
            cache.applyHomework(result, item, { _, _ -> published++ })
            assertEquals(false, cache.submitted(item))
        }
        assertFailsWith<IllegalStateException> {
            cache.refreshHomework(source, item, true) { _, _ -> published++ }
        }
        assertEquals(0, published)
        assertEquals(false, cache.submitted(item))
    }

    @Test
    fun countAloneCannotDismissAReminderButTheCurrentCourseCanConfirm() = runTest {
        val item = homework(1, 10)
        val cache = LmsPageCache(null)
        var published = 0
        var confirmed = false
        val source = object : LmsSource by FakeSource(null) {
            override suspend fun activityDetail(activityId: Int, brief: LmsActivity?) = item.copy(userSubmitCount = 1)
            override suspend fun completedHomework(courseId: Int) = if (confirmed) setOf(1) else emptySet()
        }
        cache.syncSubmitted(source, listOf(item))
        cache.refreshHomework(source, item, true) { _, _ -> published++ }
        assertEquals(0, published)
        assertEquals(false, cache.submitted(item))
        confirmed = true
        cache.refreshHomework(source, item, true) { _, _ -> published++ }
        assertEquals(1, published)
        assertEquals(true, cache.submitted(item))
    }

    @Test
    fun accountSwitchDuringReturnDiscardsTheResult() = runTest {
        val epoch = AccountContext.switchEpoch
        try {
            val cache = LmsPageCache(null)
            val item = homework(1, 10)
            val source = object : LmsSource by FakeSource(null) {
                override suspend fun activityDetail(activityId: Int, brief: LmsActivity?): LmsActivity {
                    AccountContext.advanceSwitchEpoch()
                    return item.copy(userSubmitCount = 1)
                }
            }
            var published = false
            cache.refreshHomework(source, item, true) { _, _ -> published = true }
            assertEquals(false, published)
            assertTrue(cache.details.isEmpty())
            assertEquals(null, cache.submitted(item))
        } finally {
            AccountContext.switchEpoch = epoch
        }
    }

    @Test
    fun `学校待办可用时一次拿全，不逐课查`() = runTest {
        val source = FakeSource(
            todos = listOf(
                LmsTodo("homework", 1, 10, "课10", "作业1", future),
                LmsTodo("homework", 2, 10, "课10", "作业2", past),
                LmsTodo("exam", 3, 10, "课10", "测试3", future),
                LmsTodo("homework", 4, 20, "课20", "作业4", null),
            ),
        )
        val cache = LmsPageCache(null)
        cache.loadHomework(source)
        cache.scanOpenHomework(source, listOf(course(10), course(20)), coursesSynced = true)

        assertEquals(HomeworkState.READY, cache.homeworkState)
        assertEquals(listOf(1), cache.pendingOf(10).map { it.id })
        assertEquals(listOf(4), cache.pendingOf(20).map { it.id })
        assertTrue(source.activityCalls.isEmpty())
    }

    @Test
    fun `待办接口不可用时逐课查，只列确实没交的`() = runTest {
        val source = FakeSource(
            todos = null,
            activities = mapOf(10 to listOf(homework(1, 10), homework(2, 10), homework(3, 10, past))),
            submitted = setOf(2),
        )
        val cache = LmsPageCache(null)
        cache.loadHomework(source)
        assertEquals(HomeworkState.FALLBACK, cache.homeworkState)
        cache.scanOpenHomework(source, listOf(course(10)), coursesSynced = true)

        assertEquals(HomeworkState.READY, cache.homeworkState)
        assertEquals(listOf(1), cache.pendingOf(10).map { it.id })
    }

    @Test
    fun `有课查失败时标成部分未查到，查到的照常显示`() = runTest {
        val source = FakeSource(
            todos = null,
            activities = mapOf(10 to listOf(homework(1, 10))),
            failCourses = setOf(20),
        )
        val cache = LmsPageCache(null)
        cache.loadHomework(source)
        cache.scanOpenHomework(source, listOf(course(10), course(20)), coursesSynced = true)

        assertEquals(HomeworkState.PARTIAL, cache.homeworkState)
        assertEquals(listOf(1), cache.pendingOf(10).map { it.id })
        assertTrue(cache.pendingOf(20).isEmpty())
    }

    @Test
    fun `课程没拿到时不报都交了，课程同步后再扫一遍`() = runTest {
        val source = FakeSource(todos = null, activities = mapOf(10 to listOf(homework(1, 10))))
        val cache = LmsPageCache(null)
        cache.loadHomework(source)
        cache.scanOpenHomework(source, emptyList(), coursesSynced = false)
        assertEquals(HomeworkState.PARTIAL, cache.homeworkState)

        cache.scanOpenHomework(source, listOf(course(10)), coursesSynced = true)
        assertEquals(HomeworkState.READY, cache.homeworkState)
        assertEquals(listOf(1), cache.pendingOf(10).map { it.id })
    }

    @Test
    fun `待办和逐课作业都没拿到时不报都交了`() = runTest {
        val source = FakeSource(todos = null, unreadableCourses = setOf(10))
        val cache = LmsPageCache(null)
        cache.loadHomework(source)
        cache.scanOpenHomework(source, listOf(course(10)), coursesSynced = true)

        assertEquals(HomeworkState.PARTIAL, cache.homeworkState)
        assertTrue(cache.pendingOf(10).isEmpty())
    }
}
