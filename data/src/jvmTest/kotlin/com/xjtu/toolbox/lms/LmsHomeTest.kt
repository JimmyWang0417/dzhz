package com.xjtu.toolbox.lms

import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.nav.AppRoute
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.*
import kotlin.time.Instant

class LmsHomeTest {
    private fun course(id: Int, term: String = "2026-1") =
        LmsCourseSummary(id = id, name = "课程$id", semester = LmsSemester(code = term))

    @Test fun latestTermAndFallbackTimes() = runTest {
        val calls = mutableListOf<Int>()
        val stat = loadLmsHome({ listOf(course(1, "2025-2"), course(2), course(3)) }, { id ->
            calls += id
            when (id) {
                2 -> listOf(
                    LmsActivity(7, type = LmsActivityType.HOMEWORK, title = "作业甲", deadline = "2026-04-08", endTime = "2026-01-01"),
                    LmsActivity(8, type = LmsActivityType.MATERIAL, title = "资料乙", startTime = "2026-03-02"),
                    LmsActivity(9, updatedAt = "2026-09-09"),
                )
                else -> listOf(LmsActivity(10, type = LmsActivityType.MATERIAL, createdAt = "2026-02-02"))
            }
        }, { true }) { calls += 99 }
        assertEquals(listOf(2, 3, 99), calls)
        assertNotNull(stat)
        assertEquals("作业甲", stat.value)
        assertEquals("课程2", stat.detail)
        assertEquals(listOf(7, 8, 10).map { "app:" + AppRoute.Lms(if (it == 10) 3 else 2, it).id }, stat.lines.map { it.link })
    }

    @Test fun failureOfOneCourseOrDeadlinesKeepsOtherResults() = runTest {
        val stat = loadLmsHome({ listOf(course(1), course(2)) }, {
            if (it == 1) error("unavailable")
            listOf(LmsActivity(3, type = LmsActivityType.HOMEWORK))
        }, { true }) { error("offline") }
        assertEquals("未命名", stat?.value)
        assertEquals("课程和待办同步不完整｜课程2", stat?.detail)
        assertTrue(assertNotNull(stat).needsRetry)
    }

    @Test fun emptyActivityListRetainsCourseLinksAndLimit() = runTest {
        val stat = loadLmsHome({ (1..12).map { course(it) } }, { emptyList() }, { true }) {}
        assertEquals("12 门课程", stat?.value)
        assertEquals("本学期暂无作业或资料", stat?.detail)
        assertFalse(assertNotNull(stat).needsRetry)
        assertEquals(LMS_HOME_TILE_LINES, stat?.lines?.size)
        assertEquals("app:" + AppRoute.Lms(1).id, stat?.lines?.first()?.link)
    }

    @Test fun partialReadWithNoVisibleActivityIsNotAnEmptySemester() = runTest {
        val stat = assertNotNull(loadLmsHome({ listOf(course(1), course(2)) }, {
            if (it == 1) error("timeout")
            emptyList()
        }, { true }) {})
        assertTrue(stat.needsRetry)
        assertEquals("部分课程未同步", stat.detail)
        assertEquals(2, stat.lines.size)
    }

    @Test fun partialReadKeepsActivityAndNoticeWhenDeadlineIsReworded() = runTest {
        val stat = assertNotNull(loadLmsHome({ listOf(course(1), course(2)) }, {
            if (it == 2) error("offline")
            listOf(homework("2026-12-24T15:59:00Z"))
        }, { true }) {})
        assertEquals("第6章作业", stat.value)
        assertEquals("部分课程未同步｜课程1 · 明天 23:59 截止", stat.withLmsDue(now).detail)
        assertTrue(stat.needsRetry)
    }

    @Test fun failedDeadlinesDoNotMarkTheRefreshComplete() = runTest {
        val stat = assertNotNull(loadLmsHome({ listOf(course(1)) }, { emptyList() }, { true }) { error("todos") })
        assertEquals("待办未同步", stat.detail)
        assertTrue(stat.needsRetry)
    }

    @Test fun allFailedActivitiesStillCollectDeadlinesAndDoNotPublishAnEmptyResult() = runTest {
        var collected = false
        assertFailsWith<IllegalStateException> {
            loadLmsHome({ listOf(course(1), course(2)) }, { error("offline") }, { true }) { collected = true }
        }
        assertTrue(collected)
    }

    @Test fun failedRefreshLabelsPreviousResultsWithoutClaimingThereIsNoHomework() {
        val cached = tile(homework("2026-12-24T15:59:00Z"))
        val fallback = unavailableLmsHome(cached, now)
        assertEquals(cached.value, fallback.value)
        assertEquals(cached.lines, fallback.lines)
        assertEquals("同步失败 · 12/23 12:00", fallback.withLmsDue(now).detail)
        assertEquals("下拉重试", unavailableLmsHome(null, null).detail)
    }

    @Test fun switchingStopsRequestsAndDiscardsOutput() = runTest {
        var current = true
        var calls = 0
        val stat = loadLmsHome({ listOf(course(1), course(2)) }, {
            calls++
            current = false
            emptyList()
        }, { current }) { fail("stale deadline refresh") }
        assertNull(stat)
        assertEquals(1, calls)
        current = true
        assertNull(loadLmsHome({ listOf(course(1)) }, { emptyList() }, { current }) { current = false })
    }

    @Test fun cancellationAndSessionChangePropagate() = runTest {
        for (failure in listOf(CancellationException(), AccountSwitchedException(""))) {
            val thrown = assertFails {
                loadLmsHome({ listOf(course(1)) }, { throw failure }, { true }) { fail() }
            }
            assertSame(failure, thrown)
        }
    }

    /** 北京时间 2026-12-23 周三 12:00。 */
    private val now = Instant.parse("2026-12-23T04:00:00Z")

    private fun tile(activity: LmsActivity, course: String = "数学物理方法") =
        lmsHomeSummary(listOf(LmsCourseSummary(id = 5, name = course) to listOf(activity)), now = now)

    private fun homework(deadline: String? = null, endTime: String? = null) =
        LmsActivity(7, type = LmsActivityType.HOMEWORK, title = "第6章作业", deadline = deadline, endTime = endTime)

    @Test fun homeworkShowsCourseAndDeadline() {
        val stat = tile(homework("2026-12-27T15:59:00Z", endTime = "2026-12-24T15:59:00Z"))
        assertEquals("第6章作业", stat.value)
        assertEquals("数学物理方法 · 周日 23:59 截止", stat.detail)
        assertEquals("app:" + AppRoute.Lms(5, 7).id, stat.lines.single().link)
        assertEquals("数学物理方法 · 1/5 23:59 截止", tile(homework("2027-01-05T15:59:00Z")).detail)
        // 没有 deadline 才看 end_time
        assertEquals("数学物理方法 · 明天 23:59 截止", tile(homework(endTime = "2026-12-24T15:59:00Z")).detail)
    }

    @Test fun homeworkWithoutDeadlineShowsCourseOnly() {
        for (stat in listOf(tile(homework()), tile(homework("待定")))) {
            assertEquals("数学物理方法", stat.detail)
            assertNull(stat.dueAt)
        }
    }

    @Test fun pastDeadlineSaysClosed() {
        assertEquals("数学物理方法 · 已截止", tile(homework("2026-12-23T04:00:00Z")).detail)
        assertEquals("数学物理方法 · 已截止", tile(homework("2026-12-20T15:59:00Z")).detail)
    }

    @Test fun cachedDeadlineIsRewordedWhenRead() {
        val stat = tile(homework("2026-12-24T15:59:00Z"))
        assertEquals("数学物理方法 · 明天 23:59 截止", stat.detail)
        assertEquals("数学物理方法 · 今天 23:59 截止", stat.withLmsDue(Instant.parse("2026-12-24T01:00:00Z")).detail)
        assertEquals("数学物理方法 · 已截止", stat.withLmsDue(Instant.parse("2026-12-24T16:00:00Z")).detail)
    }

    @Test fun materialIsMarkedAndItsEndTimeIsNotADeadline() {
        val stat = tile(LmsActivity(8, type = LmsActivityType.MATERIAL, title = "第6章课件", endTime = "2026-12-27T15:59:00Z"))
        assertEquals("第6章课件", stat.value)
        assertEquals("数学物理方法 · 资料", stat.detail)
        assertEquals(stat, stat.withLmsDue(now))
    }

    @Test fun longCourseNameIsCutBeforeTheDeadline() {
        val stat = tile(homework("2026-12-27T15:59:00Z"), course = "习近平新时代中国特色社会主义思想概论")
        assertEquals("习近平新时代中国特… · 周日 23:59 截止", stat.detail)
        // 课程名自带「 · 」时，重写截止时间不会把课程名截掉
        val dotted = tile(homework("2026-12-27T15:59:00Z"), course = "物理 · 实验")
        assertEquals("物理 实验 · 周日 23:59 截止", dotted.withLmsDue(now).detail)
    }

    @Test fun blankCourseNameSurvivesRewording() {
        val stat = tile(homework("2026-12-24T15:59:00Z"), course = " ")
        assertEquals("未命名课程 · 明天 23:59 截止", stat.detail)
        assertEquals(stat, stat.withLmsDue(now))
        assertEquals("未命名课程 · 今天 23:59 截止", stat.withLmsDue(Instant.parse("2026-12-24T01:00:00Z")).detail)
    }

    @Test fun incompleteOfflineCacheDoesNotClaimNoHomework() {
        val courses = listOf(course(1) to emptyList<LmsActivity>())
        assertEquals("本学期暂无作业或资料", lmsHomeSummary(courses).detail)
        assertEquals("部分课程活动未缓存", lmsHomeSummary(courses, complete = false).detail)
    }
}
