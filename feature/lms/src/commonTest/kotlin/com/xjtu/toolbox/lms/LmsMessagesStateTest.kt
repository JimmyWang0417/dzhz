package com.xjtu.toolbox.lms

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 从公告详情返回学堂消息时，整页重拉和底部自动翻页会同时在路上：
 * 两路结果交错曾让同一页公告追加两遍，列表键 `b_<id>` 重复，LazyColumn 直接崩。
 */
class LmsMessagesStateTest {

    private fun page(from: Int, org: Boolean) = (from until from + LMS_MESSAGE_PAGE_SIZE).map {
        LmsBulletin(id = it, courseId = if (org) 0 else 7, title = "b$it", content = "", createdAt = "2026-12-${10 + it % 10}")
    }

    /** 每一页的结果由测试手动放行，好排出交错的先后。 */
    private class GatedSource(
        val messages: suspend (Int) -> List<LmsNotification> = { emptyList() },
    ) : LmsSource {
        val orgGates = mutableMapOf<Int, MutableList<CompletableDeferred<List<LmsBulletin>>>>()
        fun gate(page: Int) = CompletableDeferred<List<LmsBulletin>>().also { orgGates.getOrPut(page) { mutableListOf() } += it }

        override val supportsMessages = true
        override suspend fun orgBulletins(page: Int): List<LmsBulletin> =
            orgGates[page]?.removeFirstOrNull()?.await() ?: emptyList()
        override suspend fun allCourseBulletins(page: Int): List<LmsBulletin> = emptyList()
        override suspend fun notifications(offset: Int) = messages(offset)

        override suspend fun myCourses() = emptyList<LmsCourseSummary>()
        override suspend fun courseActivities(courseId: Int) = emptyList<LmsActivity>()
        override suspend fun activityDetail(activityId: Int, brief: LmsActivity?) = brief ?: LmsActivity(id = activityId)
        override suspend fun userSubmitCount(activityId: Int) = 0
        override suspend fun htmlToPlainText(html: String) = html
        override suspend fun uploadBytes(upload: LmsUpload): ByteArray? = null
        override suspend fun saveDownload(job: LmsDownloadJob) = LmsDownloadResult.Failed
        override val supportsVideoQueue = false
        override suspend fun queueReplayVideos(courseName: String, activityTitle: String, activityId: Int, videos: List<LmsReplayVideo>) = 0
        override fun publicPathLabel() = ""
    }

    private val deadline = LmsNotification(
        id = "deadline", courseId = 1, activityId = 7, type = "homework_expiring", unread = true,
    )

    @Test
    fun filterChecksCurrentSubmissionsWithoutAcknowledgingHiddenDeadlines() = runTest {
        val other = deadline.copy(id = "other", courseId = 2)
        val score = deadline.copy(id = "score", type = "homework_score_updated")
        val rows = listOf(deadline, other, score)
        var enabled = false
        var submitted = true
        var allReceipts = 0
        var partialReceipts = 0
        val lookups = mutableListOf<Int>()
        val source = object : LmsSource by GatedSource({ rows }) {
            override suspend fun unreadNotificationCount() = rows.size - partialReceipts
            override suspend fun completedHomework(courseId: Int): Set<Int> {
                lookups += courseId
                if (courseId == 2) error("无法查询")
                return if (submitted) setOf(7) else emptySet()
            }
            override suspend fun markNotificationsRead(): Boolean {
                allReceipts++
                return true
            }
            override suspend fun markNonDeadlineNotificationsRead(): Boolean {
                partialReceipts++
                return true
            }
        }
        val state = LmsMessagesState { enabled }
        state.refresh(source)
        assertEquals(rows, state.notifications)
        assertEquals(emptyList(), lookups)
        enabled = true
        state.refreshUnread(source)
        assertEquals(2, state.unreadTotal)
        state.refresh(source)
        assertEquals(listOf(other, score), state.notifications)
        assertEquals(2, state.unreadTotal)
        state.acknowledgeList(source, fresh = true, fromReminder = true)
        assertEquals(0, partialReceipts)
        state.acknowledgeList(source, fresh = true, fromReminder = false)
        assertEquals(0, allReceipts)
        assertEquals(1, partialReceipts)
        assertEquals(listOf(other, score.copy(unread = false)), state.notifications)
        assertEquals(1, state.unreadTotal)
        submitted = false
        state.refresh(source)
        assertEquals(rows, state.notifications)
        enabled = false
        submitted = true
        state.refresh(source)
        assertEquals(rows, state.notifications)
        assertEquals(listOf(1, 2, 1, 2, 1, 2), lookups)
    }

    @Test
    fun wholePageOfCompletedDeadlinesStillAdvancesByServerOffset() = runTest {
        val size = LMS_MESSAGE_PAGE_SIZE
        val page = List(size) { deadline.copy(id = "item-$it") }
        val feedback = deadline.copy(id = "feedback", type = "homework_redo")
        val offsets = mutableListOf<Int>()
        val source = object : LmsSource by GatedSource({ offset ->
            offsets += offset
            if (offset == 0) page else listOf(page.last(), feedback)
        }) {
            override suspend fun unreadNotificationCount() = size + 1
            override suspend fun completedHomework(courseId: Int) = setOf(7)
        }
        val state = LmsMessagesState { true }
        state.refresh(source)
        assertEquals(emptyList(), state.notifications)
        assertEquals(false, state.notificationsEnd)
        assertEquals(1, state.unreadTotal)
        state.loadMore(source, MessagesTab.Notifications)
        assertEquals(listOf(0, size), offsets)
        assertEquals(listOf(feedback), state.notifications)
        assertEquals(1, state.unreadTotal)
        assertEquals(true, state.notificationsEnd)
    }

    @Test
    fun overlappingReadDeadlineDoesNotSuppressNewUnreadDeadline() = runTest {
        val first = List(LMS_MESSAGE_PAGE_SIZE) { deadline.copy(id = "item-$it", unread = it == 0) }
        val score = deadline.copy(id = "score", type = "homework_score_updated")
        var serverUnread = 2
        val source = object : LmsSource by GatedSource({ offset ->
            if (offset == 0) first else listOf(first.first().copy(unread = false), score)
        }) {
            override suspend fun unreadNotificationCount() = serverUnread
            override suspend fun completedHomework(courseId: Int) = setOf(7)
            override suspend fun markNonDeadlineNotificationsRead(): Boolean {
                // 旧提醒在别处已读，新作业的截止提醒仍未读。
                serverUnread = 1
                return true
            }
        }
        val state = LmsMessagesState { true }
        state.refresh(source)
        assertEquals(1, state.unreadTotal)
        state.loadMore(source, MessagesTab.Notifications)
        assertEquals(listOf(score), state.notifications)
        assertEquals(1, state.unreadTotal)
        state.acknowledgeList(source, fresh = true, fromReminder = false)
        assertEquals(1, serverUnread)
        assertEquals(1, state.unreadTotal)
    }

    @Test
    fun switchingFilterDuringLookupDiscardsOldResults() = runTest {
        val waiting = CompletableDeferred<Set<Int>>()
        val source = object : LmsSource by GatedSource({ listOf(deadline) }) {
            override suspend fun completedHomework(courseId: Int) = waiting.await()
        }
        var enabled = true
        val state = LmsMessagesState { enabled }
        val old = launch { state.refresh(source) }
        runCurrent()
        enabled = false
        state.refresh(source)
        waiting.complete(setOf(7))
        old.join()
        assertEquals(listOf(deadline), state.notifications)
    }

    @Test
    fun reminderEntryDoesNotAcknowledgeOtherGroupsOrNewMessages() = runTest {
        val state = LmsMessagesState()
        var writes = 0
        val source = object : LmsSource by GatedSource() {
            override suspend fun markNotificationsRead(): Boolean {
                writes++
                return true
            }
        }
        state.notifications = listOf(LmsNotification(id = "1", unread = true), LmsNotification(id = "2", unread = true))
        state.unreadNotifications = 2
        state.acknowledgeList(source, fresh = true, fromReminder = true)
        state.acknowledgeList(source, fresh = false, fromReminder = false)
        assertEquals(0, writes)
        assertEquals(2, state.unreadNotifications)
        state.acknowledgeList(source, fresh = true, fromReminder = false)
        assertEquals(1, writes)
        assertEquals(0, state.unreadNotifications)
    }

    @Test
    fun notificationResolvesByScopeWithoutMarkingRead() = runTest {
        val state = LmsMessagesState()
        val org = page(5, org = true).first()
        val course = page(5, org = false).first()
        state.courseBulletins = listOf(course)
        state.unreadBulletins = setOf(-5, 5)
        var calls = 0
        val source = object : LmsSource by GatedSource() {
            override suspend fun bulletinDetail(id: Int, courseId: Int): LmsBulletin {
                calls++
                return org
            }
            override suspend fun markBulletinRead(bulletin: LmsBulletin): Boolean = error("查询不能标已读")
        }
        val n = LmsNotification(bulletinId = 5)
        assertEquals(course, state.resolveBulletin(source, n.copy(courseId = 7)))
        assertEquals(0, calls)
        assertEquals(org, state.resolveBulletin(source, n))
        assertEquals(1, calls)
        assertEquals(null, state.resolveBulletin(source, n.copy(courseId = 9)))
        assertEquals(null, state.resolveBulletin(source, n.copy(bulletinId = 6)))
        assertEquals(setOf(-5, 5), state.unreadBulletins)
    }

    private fun LmsMessagesState.assertNoDuplicateKeys() {
        val keys = bulletins.orEmpty().map { if (it.courseId == 0) -it.id else it.id }
        assertEquals(keys.size, keys.toSet().size, "公告列表里有重复的条目：$keys")
    }

    @Test
    fun `重拉期间在途的翻页结果被丢掉，不会把同一页追加两遍`() = runTest {
        val source = GatedSource()
        val state = LmsMessagesState()
        // 先正常拉到两页
        source.gate(1).complete(page(0, org = true))
        state.refresh(source)
        source.gate(2).complete(page(20, org = true))
        state.loadMore(source, MessagesTab.Bulletins)
        assertEquals(40, state.bulletins!!.size)

        // 返回时：底部翻第 3 页在路上，这时整页重拉
        val third = source.gate(3)
        val more = launch { state.loadMore(source, MessagesTab.Bulletins) }
        runCurrent()
        val first = source.gate(1)
        val refresh = launch { state.refresh(source) }
        runCurrent()
        // 翻页先回来（按旧页码），重拉后回来
        third.complete(page(40, org = true))
        runCurrent()
        first.complete(page(0, org = true))
        more.join(); refresh.join()
        state.assertNoDuplicateKeys()
        assertEquals(20, state.bulletins!!.size)

        // 之后正常往下翻，接的是第 2 页，不重复
        source.gate(2).complete(page(20, org = true))
        state.loadMore(source, MessagesTab.Bulletins)
        state.assertNoDuplicateKeys()
        assertEquals(40, state.bulletins!!.size)
    }

    @Test
    fun `翻页时整页后挪一条，下一页头一条和上一页尾巴重复也只留一份`() = runTest {
        val source = GatedSource()
        val state = LmsMessagesState()
        source.gate(1).complete(page(0, org = true))
        state.refresh(source)
        // 学校新发了一条：第 2 页从第 19 条开始
        source.gate(2).complete(page(19, org = true))
        state.loadMore(source, MessagesTab.Bulletins)
        state.assertNoDuplicateKeys()
        assertEquals(39, state.bulletins!!.size)
    }

    @Test
    fun `重拉进行中不翻页`() = runTest {
        val source = GatedSource()
        val state = LmsMessagesState()
        val first = source.gate(1)
        val refresh = launch { state.refresh(source) }
        runCurrent()
        state.loadMore(source, MessagesTab.Bulletins) // 立即返回，不发请求
        assertEquals(false, state.loadingMore)
        first.complete(page(0, org = true))
        refresh.join()
        assertEquals(20, state.bulletins!!.size)
    }

    @Test
    fun `整页消息重复时继续按服务端条数翻页，刷新后从头计数`() = runTest {
        val size = LMS_MESSAGE_PAGE_SIZE
        val first = List(size) { LmsNotification(id = "n$it") }
        val last = LmsNotification(id = "last")
        val offsets = mutableListOf<Int>()
        val source = GatedSource { offset ->
            offsets += offset
            if (offset < 2 * size) first else listOf(last)
        }
        val state = LmsMessagesState()
        state.refresh(source)
        state.loadMore(source, MessagesTab.Notifications)
        assertEquals(first, state.notifications)
        assertEquals(2 * size, state.notificationOffset)
        state.loadMore(source, MessagesTab.Notifications)
        assertEquals(first + last, state.notifications)
        assertEquals(true, state.notificationsEnd)
        state.refresh(source)
        state.loadMore(source, MessagesTab.Notifications)
        assertEquals(2 * size, state.notificationOffset)
        assertEquals(listOf(0, size, 2 * size, 0, size), offsets)
    }

    @Test
    fun `刷新后旧消息翻页报错不污染新列表，失败重试不跳页`() = runTest {
        val size = LMS_MESSAGE_PAGE_SIZE
        val first = List(size) { LmsNotification(id = "n$it") }
        val delayed = CompletableDeferred<List<LmsNotification>>()
        val offsets = mutableListOf<Int>()
        val source = GatedSource { offset ->
            offsets += offset
            when {
                offset == 0 -> first
                offsets.size == 2 -> delayed.await()
                offsets.size == 4 -> error("临时失败")
                else -> emptyList()
            }
        }
        val state = LmsMessagesState()
        state.refresh(source)
        val oldPage = launch { state.loadMore(source, MessagesTab.Notifications) }
        runCurrent()
        state.refresh(source)
        delayed.completeExceptionally(IllegalStateException("已过期"))
        oldPage.join()
        assertEquals(null, state.moreError)
        state.loadMore(source, MessagesTab.Notifications)
        assertEquals(true, state.moreError != null)
        state.loadMore(source, MessagesTab.Notifications)
        assertEquals(null, state.moreError)
        assertEquals(listOf(0, size, 0, size, size), offsets)
    }
}
