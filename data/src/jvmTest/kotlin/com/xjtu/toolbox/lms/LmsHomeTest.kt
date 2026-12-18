package com.xjtu.toolbox.lms

import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.home.PublicHomeCards
import com.xjtu.toolbox.nav.AppRoute
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.*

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
        assertEquals("作业 · 作业甲", stat.value)
        assertEquals("资料 · 资料乙", stat.detail)
        assertEquals(listOf(7, 8, 10).map { "app:" + AppRoute.Lms(if (it == 10) 3 else 2, it).id }, stat.lines.map { it.link })
    }

    @Test fun failureOfOneCourseOrDeadlinesKeepsOtherResults() = runTest {
        val stat = loadLmsHome({ listOf(course(1), course(2)) }, {
            if (it == 1) error("unavailable")
            listOf(LmsActivity(3, type = LmsActivityType.HOMEWORK))
        }, { true }) { error("offline") }
        assertEquals("作业 · 课程2", stat?.value)
    }

    @Test fun emptyActivityListRetainsCourseLinksAndLimit() = runTest {
        val stat = loadLmsHome({ (1..12).map { course(it) } }, { emptyList() }, { true }) {}
        assertEquals("12 门课程", stat?.value)
        assertEquals(PublicHomeCards.TILE_LINES, stat?.lines?.size)
        assertEquals("app:" + AppRoute.Lms(1).id, stat?.lines?.first()?.link)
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
}
