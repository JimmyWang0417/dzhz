package com.xjtu.toolbox.notification

import com.xjtu.toolbox.account.AccountPreferences
import com.xjtu.toolbox.home.publishGradeChange
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.jwapp.ScoreItem
import com.xjtu.toolbox.jwapp.TermScore
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.keyValueStore
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GradeReminderTest {
    private val first = "gradeReminderFixtureA"
    private val second = "gradeReminderFixtureB"
    private val prefs = keyValueStore("grade_reminder_fixture")
    private val state = ReminderState(prefs)
    private val reminder = GradeReminder(state)
    private val kind = ReminderKind.GRADE
    private val base = grades("数学")
    private val changed = grades("物理(PHYS01)")

    private fun grades(vararg names: String) = listOf(TermScore(
        termCode = "2026-2027-1",
        scoreList = names.map { ScoreItem(courseName = it, score = "97") },
    ))

    @BeforeTest fun setUp() = clear()
    @AfterTest fun tearDown() = clear()

    private fun clear() {
        prefs.clear()
        for (account in listOf(first, second)) {
            GradeCursorStore.clearAccount(account)
            InboxStore.clearAccount(account)
        }
    }

    @Test fun legacyAlphanumericCursorAndPendingCountArePreserved() {
        val original = keyValueStore("score_cursor_$first")
        original.putString("seen_grade_keys", "2026-2027-1|数学")
        original.putInt("proactive_score_new", 7)
        assertEquals(7, GradeCursorStore.pending(first))
        assertEquals(listOf("物理(PHYS01)"), GradeCursorStore.advance(changed, first).map { it.courseName })
        assertEquals(listOf("score_cursor_$first"), AccountPreferences.cleanupStores("score_cursor", first, null))
    }

    @Test fun punctuationCannotShareTheLegacyCursorOrDeleteAnotherOwnersPendingCount() {
        val a = "grade-reminder-fixture"
        val b = "grade_reminder_fixture"
        val old = "score_cursor_grade_reminder_fixture"
        val legacy = keyValueStore(old)
        val current = GradeCursorStore.storeName(a)
        GradeCursorStore.clearAccount(a)
        GradeCursorStore.clearAccount(b)
        try {
            legacy.putInt("proactive_score_new", 9)
            assertEquals(0, GradeCursorStore.pending(a))
            assertEquals(0, GradeCursorStore.pending(b))
            assertTrue(GradeCursorStore.advance(base, a).isEmpty())
            assertTrue(GradeCursorStore.advance(changed, b).isEmpty())
            GradeCursorStore.setPending(2, a)
            GradeCursorStore.setPending(4, b)
            assertEquals(listOf(current), AccountPreferences.cleanupStores("score_cursor", a, null))
            assertEquals(listOf(current), AccountPreferences.cleanupStores("score_cursor", a, listOf(b)))
            assertEquals(listOf(current, old), AccountPreferences.cleanupStores("score_cursor", a, emptyList()))
            kotlinx.coroutines.runBlocking { withExamReminderCacheCleared(a) {} }
            assertEquals(0, GradeCursorStore.pending(a))
            assertTrue(GradeCursorStore.advance(changed, a).isEmpty())
            assertEquals(4, GradeCursorStore.pending(b))
            assertEquals("数学", GradeCursorStore.advance(base, b).single().courseName)
            assertEquals(9, legacy.getInt("proactive_score_new", 0))
        } finally {
            GradeCursorStore.clearAccount(a)
            GradeCursorStore.clearAccount(b)
            legacy.clear()
        }
    }

    @Test fun emptyResultsDoNotBaselineAndEqualTotalsCanStillHaveANewGrade() {
        assertNull(reminder.check(grades(), first))
        assertNull(reminder.check(base, first))
        val message = assertNotNull(reminder.check(changed, first))
        assertEquals(ReminderMessage(ReminderMessage.GRADE, "出新成绩了", "物理 出分了", AppRoute.JwappScore), message)
        assertNull(reminder.check(changed, first))
        assertNull(reminder.check(changed, second))
        assertTrue(InboxStore.load(second).messages.isEmpty())
        assertEquals("物理 · 目前共 1 门", InboxStore.load(first).messages.single().body)
    }

    @Test fun homeAndBackgroundClaimEachNewGradeOnlyOnce() {
        assertEquals(0, publishGradeChange(base, first))
        assertNotNull(reminder.check(changed, first))
        assertEquals(0, publishGradeChange(changed, first))
        val next = grades("化学")
        assertEquals(1, publishGradeChange(next, first))
        assertNull(reminder.check(next, first))
        assertEquals(2, InboxStore.load(first).messages.size)
    }

    @Test fun disablingAndReenablingRejectsTheOldResultWithoutConsumingIt() {
        val previous = state.generation(kind)
        assertNull(reminder.check(base, first, previous))
        state.setEnabled(kind, false)
        assertNull(reminder.check(changed, first))
        state.setEnabled(kind, true)
        assertNull(reminder.check(changed, first, previous))
        assertTrue(InboxStore.load(first).messages.isEmpty())
        assertNotNull(reminder.check(changed, first, state.generation(kind)))
    }

    @Test fun androidOnlyAddsUndeliveredFreshCoursesToThePendingCount() {
        assertNull(reminder.publish(base, first) { error("baseline") })
        GradeCursorStore.setPending(3, first)
        val two = grades("物理", "化学")
        assertNotNull(reminder.publish(two, first) { false })
        assertNull(reminder.publish(two, first) { error("duplicate") })
        assertEquals(5, GradeCursorStore.pending(first))
        assertNotNull(reminder.publish(grades("生物"), first) { true })
        assertEquals(5, GradeCursorStore.pending(first))
        assertEquals(0, GradeCursorStore.pending(second))
        assertEquals(2, InboxStore.load(first).messages.size)
    }
}
