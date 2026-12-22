package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.demo.DemoScheduleHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import org.junit.Test
import kotlin.time.Instant

class SystemCalendarOpenerTest {
    private val past = SystemCalendarEvent(
        title = "组会", begin = Instant.fromEpochMilliseconds(1_000),
        end = Instant.fromEpochMilliseconds(2_000), allDay = false, eventId = 42,
    )

    @Test fun exactPreservesTheOccurrenceAndUnsupportedHostsHaveNoAction() = runTest {
        assertNull(DemoScheduleHost().systemCalendarOpener)
        var received: SystemCalendarEvent? = null
        val opener = SystemCalendarOpener.Exact { received = it; true }
        assertNull(opener.openFromDetails(past, 50_000L, { true }))
        assertSame(past, received)
        val missing = SystemCalendarOpener.Exact { false }
        assertEquals("没有能打开这条日程的日历应用", missing.openFromDetails(past, 50_000L, { true }))
    }

    @Test fun homeUsesTheTapWindowEvenForPastEventsAndRejectsStaleRequests() = runTest {
        val calls = mutableListOf<Pair<Long, Long>>()
        val opener = SystemCalendarOpener.Home { start, until ->
            calls += start to until
            true
        }
        val tapped = 50_000L
        suspend fun open(at: Long, current: Boolean = true) =
            opener.openFromDetails(past, tapped, { current }) { at }
        assertNull(open(tapped, current = false))
        assertNull(open(tapped - 1))
        assertNull(open(tapped + 10_000))
        assertNull(open(tapped + 9_999))
        assertEquals(listOf(tapped to 60_000L), calls)
    }

    @Test fun homeDistinguishesUnconfirmedLaunchFromCancellationAndAccountChange() = runTest {
        var current = true
        suspend fun attempt(action: () -> Boolean) =
            SystemCalendarOpener.Home { _, _ -> action() }.openFromDetails(past, 50_000L, { current }) { 50_001L }
        val message = "未能确认系统日历已打开，请手动查找这条日程"
        assertEquals(message, attempt { false })
        assertEquals(message, attempt { error("host unavailable") })
        assertFailsWith<CancellationException> { attempt { throw CancellationException() } }
        assertNull(attempt { current = false; false })
    }
}
