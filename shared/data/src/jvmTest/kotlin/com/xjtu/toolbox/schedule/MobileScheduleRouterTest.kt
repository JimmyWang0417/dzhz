package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.auth.AccountSwitchedException
import java.lang.reflect.Proxy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class MobileScheduleRouterTest {
    private val term = "2026-2027-1"
    private var reads = 0
    private val jwxt = Proxy.newProxyInstance(
        javaClass.classLoader, arrayOf(JwxtScheduleSource::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "currentTerm" -> term
            "schedule" -> SourceSchedule(emptyList()).also { reads++ }
            else -> error(method.name)
        }
    } as JwxtScheduleSource

    private fun alternatives(load: (Boolean) -> Unit) = object : AlternateSchedules {
        override suspend fun attendance(userInitiated: Boolean): List<PortalTerm> {
            load(userInitiated)
            return listOf(PortalTerm("2025-2026-2", emptyList()))
        }

        override suspend fun classroom(term: String, userInitiated: Boolean): List<CourseItem> {
            load(userInitiated)
            return emptyList()
        }
    }

    @Test fun historicalTermNeverStartsAlternateAuthentication() = runBlocking {
        for (source in ScheduleSource.entries) {
            val result = MobileScheduleRouter.fetch(jwxt, "2025-2026-1", alternatives { error("unexpected login") },
                false, { false }, source)
            assertEquals("jwxt", result.sourceKey)
        }
        assertEquals(3, reads)
    }

    @Test fun wrongSemesterOrEmptyAlternativeReturnsActualSource() = runBlocking {
        val calls = mutableListOf<Boolean>()
        for (source in listOf(ScheduleSource.ATTENDANCE, ScheduleSource.JS)) {
            val result = MobileScheduleRouter.fetch(jwxt, term, alternatives { calls.add(it) },
                source == ScheduleSource.JS, { false }, source)
            assertEquals("jwxt", result.sourceKey)
        }
        assertEquals(listOf(false, true), calls)
        assertEquals(2, reads)
    }

    @Test fun switchAndCancellationNeverStartFallback() = runBlocking {
        for (failure in listOf(AccountSwitchedException(""), CancellationException())) {
            val result = runCatching {
                MobileScheduleRouter.fetch(jwxt, term, alternatives { throw failure }, true, { false }, ScheduleSource.JS)
            }
            assertTrue(failure.javaClass.isInstance(result.exceptionOrNull()))
        }
        assertEquals(0, reads)
    }
}
