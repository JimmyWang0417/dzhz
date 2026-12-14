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
    private class GatedSource : LmsSource {
        val orgGates = mutableMapOf<Int, MutableList<CompletableDeferred<List<LmsBulletin>>>>()
        fun gate(page: Int) = CompletableDeferred<List<LmsBulletin>>().also { orgGates.getOrPut(page) { mutableListOf() } += it }

        override val supportsMessages = true
        override suspend fun orgBulletins(page: Int): List<LmsBulletin> =
            orgGates[page]?.removeFirstOrNull()?.await() ?: emptyList()
        override suspend fun allCourseBulletins(page: Int): List<LmsBulletin> = emptyList()
        override suspend fun notifications(offset: Int): List<LmsNotification> = emptyList()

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
}
