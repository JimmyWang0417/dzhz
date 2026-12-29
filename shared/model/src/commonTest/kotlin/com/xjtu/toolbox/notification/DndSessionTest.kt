package com.xjtu.toolbox.notification

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DndSessionTest {
    private val minute = 60_000L
    private val classEnd = 48 * minute

    private fun DndSession.schedule(now: Long, filter: DndFilter = DndFilter.OFF, screenOn: Boolean = false) =
        request(DndOwner.SCHEDULE, now, filter, screenOn, classEnd)

    private fun DndSession.plugin(now: Long, filter: DndFilter = DndFilter.OFF, screenOn: Boolean = false) =
        request(DndOwner.PLUGIN, now, filter, screenOn)

    /** 已经切上去并且看到生效。 */
    private fun held() = DndSession().schedule(0L).session.filterChanged(DndFilter.ON, screenOn = false)

    @Test
    fun litScreenPostponesOnceNoMatterHowOftenItIsRecomputed() {
        var step = DndSession().schedule(0L, screenOn = true)
        assertEquals(DndAction.NONE to 2 * minute, step.action to step.recheckAt)
        for (now in listOf(30_000L, minute, 2 * minute - 1)) {
            step = step.session.schedule(now, screenOn = true)
            assertEquals(DndAction.NONE to 2 * minute, step.action to step.recheckAt)
        }
        assertEquals(DndAction.ENABLE, step.session.schedule(2 * minute, screenOn = true).action)
        assertEquals(DndAction.ENABLE, step.session.schedule(minute, screenOn = false).action)
    }

    @Test
    fun turningTheClockBackDoesNotStretchThePostponement() {
        val waiting = DndSession().schedule(100 * minute, screenOn = true).session
        assertEquals(12 * minute, waiting.schedule(10 * minute, screenOn = true).recheckAt)
    }

    @Test
    fun aTimerTheUserJustStartedIsNotPostponed() {
        assertEquals(DndAction.ENABLE, DndSession().plugin(0L, screenOn = true).action)
        val waiting = DndSession().schedule(0L, screenOn = true).session
        assertEquals(DndAction.ENABLE, waiting.plugin(1L, screenOn = true).action)
    }

    @Test
    fun takesOverAfterAnotherRuleEndsOrTheSystemStateBecomesKnown() {
        for (filter in listOf(DndFilter.ON, DndFilter.UNKNOWN)) {
            for (owner in DndOwner.entries) {
                val blocked = DndSession().request(owner, 0L, filter, screenOn = false, scheduleEnd = classEnd)
                assertEquals(DndAction.NONE, blocked.action)
                assertTrue(blocked.recheckAt!! > 0L)
                val freed = blocked.session.filterChanged(DndFilter.OFF, screenOn = false)
                assertEquals(DndAction.ENABLE, freed.request(owner, minute, DndFilter.OFF, screenOn = false).action)
            }
        }
    }

    @Test
    fun userTurningOffTheirOwnDndIsRespectedUntilTheSessionEnds() {
        val blocked = DndSession().schedule(0L, DndFilter.ON).session
        val declined = blocked.filterChanged(DndFilter.OFF, screenOn = true)
        val step = declined.schedule(10 * minute)
        assertEquals(DndAction.NONE, step.action)
        assertNull(step.recheckAt)
        val ended = step.session.release(DndOwner.SCHEDULE)
        assertEquals(DndAction.NONE, ended.action)
        assertEquals(DndAction.ENABLE, ended.session.schedule(60 * minute).action)
    }

    @Test
    fun aRefreshBeforeTheBroadcastAlsoRespectsScreenOnDismissal() {
        val blocked = DndSession().schedule(0L, DndFilter.ON).session
        val refreshed = blocked.schedule(minute, DndFilter.OFF, screenOn = true)
        assertEquals(DndAction.NONE, refreshed.action)
        assertNull(refreshed.recheckAt)
        assertTrue(refreshed.session.declined)
        assertFalse(refreshed.session.otherDnd)
        val lateBroadcast = refreshed.session.filterChanged(DndFilter.OFF, screenOn = false)
        assertEquals(DndAction.NONE, lateBroadcast.schedule(5 * minute).action)
        assertEquals(DndAction.ENABLE, blocked.schedule(minute, DndFilter.OFF, screenOn = false).action)
    }

    @Test
    fun manualOffAfterTakingOverIsNeverUndone() {
        for (now in listOf(minute, 20 * minute)) {
            val step = held().schedule(now, DndFilter.OFF)
            assertEquals(DndAction.NONE, step.action)
            assertNull(step.recheckAt)
        }
    }

    @Test
    fun aSwitchThatDidNotTakeEffectIsRepeatedExactlyOnce() {
        val first = DndSession().schedule(0L)
        assertEquals(5_000L, first.recheckAt)
        assertEquals(DndAction.NONE, first.session.schedule(1_000L).action)
        val unknown = first.session.schedule(5_000L, DndFilter.UNKNOWN)
        assertEquals(DndAction.NONE to 5_000L + 2 * minute, unknown.action to unknown.recheckAt)
        val second = first.session.schedule(5_000L)
        assertEquals(DndAction.ENABLE, second.action)
        val third = second.session.schedule(10_000L)
        assertEquals(DndAction.NONE, third.action)
        assertNull(third.recheckAt)
        assertEquals(DndAction.RESTORE, third.session.release(DndOwner.SCHEDULE).action)
    }

    @Test
    fun onlyTheLastOwnerRestoresAndOnlyWhatWasSwitched() {
        val both = held().plugin(minute, DndFilter.ON).session
        for (first in DndOwner.entries) {
            val left = both.release(first)
            assertEquals(DndAction.NONE, left.action)
            assertTrue(left.session.held)
            val last = left.session.release(DndOwner.entries.single { it != first })
            assertEquals(DndAction.RESTORE, last.action)
            assertEquals(DndSession(), last.session)
        }
        val neverSwitched = DndSession().schedule(0L, DndFilter.ON).session
        assertEquals(DndAction.NONE, neverSwitched.release(DndOwner.SCHEDULE).action)
    }

    @Test
    fun onlyAGapMeansTheLastEndWasMissed() {
        val session = held()
        assertFalse(session.lapsed(listOf(DndWindow(classEnd, classEnd + minute))))
        assertFalse(session.lapsed(listOf(DndWindow(0L, classEnd + 10 * minute))))
        assertTrue(session.lapsed(listOf(DndWindow(classEnd + 1, classEnd + minute))))
        assertFalse(DndSession().lapsed(listOf(DndWindow(classEnd + 1, classEnd + minute))))
    }
}
