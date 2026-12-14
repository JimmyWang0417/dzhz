package com.xjtu.toolbox.lms

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlinx.coroutines.runBlocking

/** [LmsDueCollector.refreshIfStale] 的节流规则：桌面和 serve 每次读待交缓存前都会调它。 */
class LmsDueCollectorJvmTest {

    private var siteCalls = 0
    private val offlineSite: suspend () -> com.xjtu.toolbox.auth.SiteSession = {
        siteCalls++
        error("学堂登不上")
    }

    @BeforeTest
    fun reset() {
        LmsDueCollector.resetRefreshClock()
        siteCalls = 0
    }

    @AfterTest
    fun cleanup() = LmsDueCollector.resetRefreshClock()

    @Test
    fun `没有账号时不采集`() = runBlocking {
        assertFalse(LmsDueCollector.refreshIfStale("", offlineSite))
        assertEquals(0, siteCalls)
    }

    @Test
    fun `TTL 内第二次调用不再请求学堂，失败那轮也算数`() = runBlocking {
        assertTrue(LmsDueCollector.refreshIfStale("2200000001", offlineSite))
        assertFalse(LmsDueCollector.refreshIfStale("2200000001", offlineSite))
        assertEquals(1, siteCalls)
    }

    @Test
    fun `节流按账号分开`() = runBlocking {
        assertTrue(LmsDueCollector.refreshIfStale("2200000001", offlineSite))
        assertTrue(LmsDueCollector.refreshIfStale("2200000002", offlineSite))
        assertEquals(2, siteCalls)
    }

    @Test
    fun `过了 TTL 再采一轮`() = runBlocking {
        assertTrue(LmsDueCollector.refreshIfStale("2200000001", offlineSite, ttl = Duration.ZERO))
        assertTrue(LmsDueCollector.refreshIfStale("2200000001", offlineSite, ttl = Duration.ZERO))
        assertEquals(2, siteCalls)
    }

    private val now = java.time.Instant.parse("2026-12-07T08:00:00Z")
    private fun todo(id: Int, end: String?, type: String = "homework") = LmsTodo(type, id, 1, "课", "作业$id", end)
    private fun due(id: Int, deadline: String, submitted: Boolean = false, exam: Boolean = false) =
        LmsDue(courseId = 1, activityId = id, title = "作业$id", deadline = deadline, submitted = submitted, exam = exam)

    @Test
    fun `还在待办里的一律没交，哪怕旧记录写着已交`() {
        val merged = LmsDueCollector.merge(listOf(todo(7, "2026-12-10T00:00:00Z")), listOf(due(7, "2026-12-10T00:00:00Z", submitted = true)), now)
        assertEquals(listOf(false), merged.map { it.submitted })
    }

    @Test
    fun `截止解析不了也留在待办里，有旧截止就沿用`() {
        val merged = LmsDueCollector.merge(listOf(todo(7, "坏的"), todo(8, null)), listOf(due(7, "2026-12-10T00:00:00Z")), now)
        assertEquals(mapOf(7 to "2026-12-10T00:00:00Z", 8 to ""), merged.associate { it.activityId to it.deadline })
        assertTrue(merged.none { it.submitted })
    }

    @Test
    fun `作业与测试同号互不顶替，不在待办里且没到截止的算交了`() {
        val merged = LmsDueCollector.merge(
            listOf(todo(7, "2026-12-10T00:00:00Z", type = "exam")),
            listOf(due(7, "2026-12-09T00:00:00Z")),
            now,
        )
        assertEquals(setOf(true to false, false to true), merged.mapTo(HashSet()) { it.exam to it.submitted })
    }
}
