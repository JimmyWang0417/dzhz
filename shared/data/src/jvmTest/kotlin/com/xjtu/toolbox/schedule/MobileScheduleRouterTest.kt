package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.platform.keyValueStore
import java.lang.reflect.Proxy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class MobileScheduleRouterTest {
    @Test fun boundChangeNotesNeverUseAnAmbiguousLegacyAccountName() {
        val known = keyValueStore("schedule_changes_fixtureAgent123")
        val ambiguous = keyValueStore("schedule_changes_fixture_Agent123")
        val sample = """[{"courseName":"合成调课","kind":"ADDED"}]"""
        try {
            known.putString(term, sample)
            ambiguous.putString(term, sample)
            assertEquals("合成调课", MobileScheduleRouter.changeEvents(term, "fixtureAgent123").single().courseName)
            assertTrue(MobileScheduleRouter.changeEvents(term, "fixture-Agent123").isEmpty())
            assertTrue(MobileScheduleRouter.changeEvents(term, "fixture_Agent123").isEmpty())
        } finally {
            known.remove(term)
            ambiguous.remove(term)
        }
    }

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

    @Test fun backgroundFetchUsesBoundOwnersSourceWithoutPublishing() = runBlocking {
        val owner = "fixtureScheduleReminder123"
        val prefs = keyValueStore("schedule_source_$owner")
        suspend fun fetch() = MobileScheduleRouter.fetch(
            jwxt, term, alternatives { error("offline") }, false, { error("read-only") },
            ScheduleSource.JS, readOnlyOwner = owner,
        )
        try {
            prefs.putString("served", ScheduleSource.JS.key)
            assertTrue(runCatching { fetch() }.exceptionOrNull() is kotlinx.io.IOException)
            assertEquals(0, reads)
            prefs.putString("served", ScheduleSource.ATTENDANCE.key)
            assertEquals("jwxt", fetch().sourceKey)
            assertEquals(1, reads)
            assertEquals(ScheduleSource.ATTENDANCE.key, prefs.getString("served"))
        } finally {
            prefs.remove("served")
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

    /** 登站点途中切了账号，不能当成「这个站点连不上」去退回教务：那时教务用的已经是新账号的会话。 */
    @Test fun switchingWhileOpeningASiteIsNotTreatedAsUnreachable() = runBlocking {
        suspend fun fetch(failure: Exception) = runCatching {
            MobileScheduleRouter.fetch(jwxt, term, SiteSchedules { _, _ -> throw failure }, true, { false }, ScheduleSource.ATTENDANCE)
        }
        assertTrue(fetch(AccountSwitchedException("")).exceptionOrNull() is AccountSwitchedException)
        assertEquals(0, reads)
        assertEquals("jwxt", fetch(java.io.IOException("offline")).getOrThrow().sourceKey)
        assertEquals(1, reads)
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
