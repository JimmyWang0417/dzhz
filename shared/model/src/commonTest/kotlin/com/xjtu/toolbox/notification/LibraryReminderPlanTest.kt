package com.xjtu.toolbox.notification

import com.xjtu.toolbox.library.MyBookingInfo
import com.xjtu.toolbox.notification.LibraryReminderPlan.CHECK_IN
import com.xjtu.toolbox.notification.LibraryReminderPlan.Check
import com.xjtu.toolbox.notification.LibraryReminderPlan.RESTORE
import com.xjtu.toolbox.notification.LibraryReminderPlan.RETURN
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class LibraryReminderPlanTest {
    private fun booking(vararg actions: String) =
        MyBookingInfo("A101", null, null, actions.associateWith { "fixture" })

    private suspend fun decide(action: String, attempt: Int, vararg pending: String) =
        assertNotNull(LibraryReminderPlan.check(action, attempt, { true }) { Result.success(booking(*pending)) })

    @Test fun firstObservationUsesCampusMealsOnlyForTheFirstReturn() {
        for (minute in listOf(11 * 60, 13 * 60 + 29, 17 * 60, 19 * 60 + 29)) {
            assertEquals(listOf(Check(CHECK_IN, 1, 15), Check(RETURN, 1, 50)),
                LibraryReminderPlan.initial(booking(CHECK_IN, RETURN), minute))
        }
        for (minute in listOf(10 * 60 + 59, 13 * 60 + 30, 16 * 60 + 59, 19 * 60 + 30)) {
            assertEquals(listOf(Check(RETURN, 1, 20)), LibraryReminderPlan.initial(booking(RETURN), minute))
        }
        assertTrue(LibraryReminderPlan.initial(null, 0).isEmpty())
        assertTrue(LibraryReminderPlan.initial(booking("取消预约"), 0).isEmpty())
    }

    @Test fun repeatOnlyTheActionConfirmedByAFreshLookup() = runTest {
        assertEquals(Check(CHECK_IN, 2, 10), decide(CHECK_IN, 1, CHECK_IN).next)
        assertNull(decide(CHECK_IN, 2, CHECK_IN).next)
        assertEquals(Check(RETURN, 12, 20), decide(RETURN, 11, RETURN).next)
        assertNull(decide(RETURN, 12, RETURN).next)
        assertNull(decide(CHECK_IN, 1, RETURN).action)
        assertNull(decide(RETURN, 1, CHECK_IN).next)
        val restore = decide(RESTORE, 1, RETURN, CHECK_IN)
        assertEquals(CHECK_IN, restore.action)
        assertNull(restore.next)
        assertEquals("图书馆座位要中途返回", LibraryReminderPlan.title(RETURN))
        assertEquals("座位 A101 · 还没返座，记得回去签一下", LibraryReminderPlan.text(RETURN, "A101"))
        assertEquals("超时没签到今天就不能再线上预约了", LibraryReminderPlan.text(CHECK_IN, " "))
    }

    @Test fun lookupFailureAndRevocationNeverMasqueradeAsCancellationOfABooking() = runTest {
        assertNull(LibraryReminderPlan.check(RETURN, 13, { true }) { error("invalid attempt") })
        assertNull(LibraryReminderPlan.check(CHECK_IN, 1, { false }) { error("disabled") })
        assertNull(LibraryReminderPlan.check(CHECK_IN, 1, { true }) { null })
        var active = true
        assertNull(LibraryReminderPlan.check(CHECK_IN, 1, { active }) {
            active = false
            Result.success(booking(CHECK_IN))
        })
        val empty = LibraryReminderPlan.check(CHECK_IN, 1, { true }) { Result.success(null) }
        assertNull(assertNotNull(empty).action)
        assertFailsWith<IllegalStateException> {
            LibraryReminderPlan.check(RETURN, 1, { true }) { Result.failure(IllegalStateException("offline")) }
        }
        assertFailsWith<CancellationException> {
            LibraryReminderPlan.check(RETURN, 1, { true }) { throw CancellationException() }
        }
    }
}
