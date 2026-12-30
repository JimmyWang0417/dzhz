package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.lms.LmsCourseSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource

class CourseLinkCacheReplayTest {
    private val old = LmsCourseSummary(id = 1, name = "Physics", courseCode = "PHYS1001")
    private val target = LmsCourseSummary(id = 2, name = "Calculus", courseCode = "MATH1001")
    private val session = LessonSession(
        CourseItem(courseName = target.name, courseCode = target.courseCode, startSection = 1, endSection = 2),
        LocalDate(2026, 9, 15),
    )
    private val clock = TestTimeSource()
    private var current = true
    private val cache = CourseLinkCache("student", current = { current }, clock = clock)

    private suspend fun lookup(fetch: suspend () -> List<LmsCourseSummary>?) = cache.replay(
        session, fetch, activities = { emptyList() }, metadata = { it }, hasReplay = { false },
    )

    @Test fun coldMissLoadsOnceAndRepeatedExpansionWaitsBeforeRefreshing() = runTest {
        var loads = 0
        repeat(5) {
            assertNull(lookup { loads++; listOf(old) })
        }
        assertEquals(1, loads)
        clock += 1.minutes
        assertEquals(LessonReplayLink(target.id), lookup { loads++; listOf(target) })
        assertEquals(2, loads)
        clock += 1.minutes
        assertEquals(LessonReplayLink(target.id), lookup { loads++; emptyList() })
        assertEquals(2, loads, "An existing course without a recording does not need a catalog refresh")
    }

    @Test fun emptyListsDoNotPoisonTheSharedCache() = runTest {
        var loads = 0
        assertNull(cache.lms(session.course) { loads++; emptyList() })
        assertNull(lookup { loads++; emptyList() })
        assertEquals(2, loads)
        assertEquals(LessonReplayLink(target.id), lookup { loads++; listOf(target) })
        assertEquals(3, loads)
    }

    @Test fun unchangedRefreshDoesNotProbeTheSameCandidatesTwice() = runTest {
        val groups = listOf(target.copy(id = 3), target.copy(id = 4))
        cache.lms(session.course) { groups }
        val probes = mutableListOf<Int>()
        assertNull(cache.replay(session, { groups.toList() },
            activities = { probes += it; emptyList() }, metadata = { it }, hasReplay = { false },
        ))
        assertEquals(listOf(3, 4), probes)
    }

    @Test fun switchingAccountsStopsTheNextClassLookup() = runTest {
        val probes = mutableListOf<Int>()
        assertNull(cache.replay(session, { listOf(target.copy(id = 3), target.copy(id = 4)) },
            activities = { probes += it; current = false; emptyList() }, metadata = { it }, hasReplay = { false },
        ))
        assertEquals(listOf(3), probes)
    }

    @Test fun concurrentReplayMissesShareOneRefreshOfTheScheduleCatalog() = runTest {
        cache.lms(session.course) { listOf(old) }
        val release = CompletableDeferred<Unit>()
        var loads = 0
        val requests = List(4) {
            async(start = CoroutineStart.UNDISPATCHED) {
                lookup { loads++; release.await(); listOf(old, target) }
            }
        }
        release.complete(Unit)
        assertEquals(List(4) { LessonReplayLink(target.id) }, requests.awaitAll())
        assertEquals(1, loads)
        assertEquals(target, cache.lms(session.course) { emptyList() })
    }

    @Test fun failedRefreshIsRateLimitedAndPreservesKnownCourses() = runTest {
        val physics = CourseItem(courseName = old.name, courseCode = old.courseCode)
        assertEquals(old, cache.lms(physics) { listOf(old) })
        var loads = 0
        repeat(3) { assertNull(lookup { loads++; error("offline") }) }
        assertEquals(1, loads)
        assertEquals(old, cache.lms(physics) { emptyList() })
        clock += 1.minutes
        assertEquals(LessonReplayLink(target.id), lookup { listOf(target) })
    }

    @Test fun cancellationAndAccountSwitchDoNotPublishOrThrottleTheNextLookup() = runTest {
        cache.lms(session.course) { listOf(old) }
        assertFailsWith<CancellationException> { lookup { throw CancellationException() } }
        assertNull(lookup { current = false; listOf(target) })
        var loads = 0
        assertNull(lookup { loads++; listOf(target) })
        assertEquals(0, loads)
        current = true
        assertEquals(LessonReplayLink(target.id), lookup { loads++; listOf(target) })
        assertEquals(1, loads)
    }
}
