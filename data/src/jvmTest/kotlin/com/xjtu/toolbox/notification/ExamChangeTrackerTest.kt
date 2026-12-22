package com.xjtu.toolbox.notification

import com.xjtu.toolbox.inbox.InboxData
import com.xjtu.toolbox.inbox.InboxRules
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.ExamCountdown
import com.xjtu.toolbox.schedule.ExamItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class ExamChangeTrackerTest {
    private val original = ExamItem("概率论", "MATH", "2026-12-20", "09:00-11:00", "A101", "12")
    private val updated = original.copy(location = "B201")
    private val start = Instant.parse("2026-12-04T02:00:00Z")

    private class Harness(private val namespace: String) {
        // 每轮用一个新实例，验证去重依赖持久化状态。
        fun tracker(): ExamChangeTracker {
            val store = keyValueStore(namespace)
            return ExamChangeTracker(object : KeyValueStore by store {
                override fun keys(): Set<String> {
                    check(!rejectSnapshotRead) { "快照暂不可读" }
                    return store.keys()
                }

                override fun putStringDurably(key: String, value: String?) {
                    if (failNextWrite) {
                        failNextWrite = false
                        error("快照暂不可写")
                    }
                    store.putStringDurably(key, value)
                }
            })
        }

        var day = 4
        var inbox = InboxData()
        val notifications = mutableListOf<ExamChangeTracker.Change>()
        var rejectInbox = false
        var rejectAcknowledgment = false
        private var failNextWrite = false
        var rejectDisplayCache = false
        var rejectSnapshotRead = false
        var current = true
        var displayCache = emptyList<ExamItem>()
        var account = "account"
        var term = "term"

        suspend fun check(exams: List<ExamItem>) = check { exams }

        suspend fun check(fetch: suspend () -> List<ExamItem>?) {
            val instant = Instant.parse("2026-12-0${day}T02:00:00Z")
            tracker().check(
                account = account,
                term = term,
                isCurrent = { current },
                now = { LocalDateTime(2026, 12, day, 10, 0) },
                fetch = fetch,
                post = {
                    check(!rejectInbox) { "收纳暂不可写" }
                    inbox = InboxRules.merge(inbox, listOf(OwnInbox.examChange(it.id, it.lines.joinToString("\n"), instant)),
                        instant.toEpochMilliseconds())
                    if (rejectAcknowledgment) failNextWrite = true
                },
                deliver = { notifications += it },
                onExams = { if (!rejectDisplayCache && it.isNotEmpty()) displayCache = it },
            )
        }
    }

    @Test
    fun accountNamesWithTheSameLegacySuffixKeepSeparateSnapshots() = runTest {
        val h = Harness("exam_distinct_owners")
        h.account = "test-one"
        h.check(listOf(original))
        h.account = "test_one"
        h.check(listOf(updated))
        assertTrue(h.notifications.isEmpty())
        h.tracker().withCacheCleared("test-one") {}
        h.check(listOf(original))
        assertEquals(1, h.notifications.size)
    }

    @Test
    fun persistedBaselineIgnoresDisplayCacheAndSurvivesAcrossDays() = runTest {
        val h = Harness("exam_display_cache")
        h.check(listOf(original))
        h.rejectDisplayCache = true
        h.check(listOf(updated))
        assertEquals(listOf(original), h.displayCache)
        h.day = 5
        h.check(emptyList())
        h.check(listOf(updated.copy(location = "", examTime = "", seatNumber = "")))
        h.rejectDisplayCache = false
        h.displayCache = listOf(original)
        h.check(listOf(updated))
        assertEquals(1, h.notifications.size)
        assertEquals(1, h.inbox.messages.size)
        assertEquals(start.toEpochMilliseconds(), h.inbox.messages.single().time)

        h.check(listOf(original))
        h.check(listOf(updated))
        assertEquals(3, h.notifications.size)
        assertEquals(3, h.inbox.messages.size)
        assertNotEquals(h.notifications.first().id, h.notifications.last().id)
        assertEquals(h.notifications.first().lines, h.notifications.last().lines)
    }

    @Test
    fun staleInFlightCheckCannotCompleteAfterNewerSnapshot() = runTest {
        val h = Harness("exam_request_order")
        h.check(listOf(original))
        val oldResponse = CompletableDeferred<List<ExamItem>>()
        var latestFetchStarted = false
        val oldCheck = launch { h.check { oldResponse.await() } }
        runCurrent()
        val latestCheck = launch {
            h.check {
                latestFetchStarted = true
                listOf(updated)
            }
        }
        runCurrent()
        assertFalse(latestFetchStarted)
        oldResponse.complete(listOf(original))
        oldCheck.join()
        latestCheck.join()
        assertTrue(latestFetchStarted)
        assertEquals(listOf(updated), h.displayCache)
        assertEquals(1, h.notifications.size)
    }

    @Test
    fun inboxFailureRetriesPersistedChangeWithoutASecondNotification() = runTest {
        val h = Harness("exam_inbox_retry")
        h.check(listOf(original))
        h.rejectInbox = true
        assertFailsWith<IllegalStateException> { h.check(listOf(updated)) }
        assertTrue(h.notifications.isEmpty())
        h.day = 5
        h.rejectInbox = false
        h.check(listOf(updated))
        h.check(listOf(updated))
        assertEquals(1, h.inbox.messages.size)
        assertEquals(1, h.notifications.size)
        assertEquals("exam_change:${h.notifications.single().id}", h.inbox.messages.single().id)
    }

    @Test
    fun ambiguousChangeCheckStillPassesUsableExamsToDisplayAndUpcomingReminder() = runTest {
        val h = Harness("exam_ambiguous_with_upcoming")
        val other = original.copy(examTime = "14:00-16:00", location = "C301")
        val upcoming = original.copy(courseName = "大学物理", courseCode = "PHYS", examDate = "2026-12-05")
        h.check(listOf(original, other, upcoming))
        val ambiguous = original.copy(examTime = "", location = "", seatNumber = "")
        val latestUpcoming = upcoming.copy(location = "D401")
        val usable = listOf(ambiguous, latestUpcoming)
        h.check(usable + ExamItem())
        assertEquals(usable, h.displayCache)
        assertTrue(h.notifications.isEmpty())

        h.check(usable)
        assertEquals(usable, h.displayCache)
        assertTrue(h.notifications.isEmpty())
        h.check(listOf(original, other, latestUpcoming))
        assertEquals(listOf("大学物理：考场 A101 → D401"), h.notifications.single().lines)
    }

    @Test
    fun unreadableSnapshotStillLetsUpcomingExamUpdate() = runTest {
        val h = Harness("exam_storage_unreadable")
        h.check(listOf(original))
        h.rejectSnapshotRead = true
        h.check(listOf(updated))
        assertEquals(listOf(updated), h.displayCache)
        assertTrue(h.notifications.isEmpty())

        h.rejectSnapshotRead = false
        h.check(listOf(updated))
        assertEquals(1, h.notifications.size)
    }

    @Test
    fun temporarilyMissingDateStillReachesTheUpcomingExamWindow() = runTest {
        val h = Harness("exam_upcoming_missing_date")
        val exam = original.copy(examDate = "2026-12-08")
        h.check(listOf(exam))
        h.day = 5
        h.check(listOf(exam.copy(examDate = "", location = "")))

        assertEquals(listOf(exam), h.displayCache)
        assertEquals(3, ExamCountdown.next(h.displayCache, LocalDateTime(2026, 12, 5, 10, 0))?.daysLeft)
        assertTrue(h.notifications.isEmpty())
    }

    @Test
    fun pendingChangeCanRetryAcrossTermsWhenCurrentFetchFails() = runTest {
        val h = Harness("exam_pending_after_rollover")
        h.check(listOf(original))
        h.rejectInbox = true
        assertFailsWith<IllegalStateException> { h.check(listOf(updated)) }
        h.term = "next"
        h.check(listOf(original))
        assertEquals(listOf(original), h.displayCache)
        assertTrue(h.notifications.isEmpty())
        h.rejectInbox = false
        h.check { null }
        h.check { null }
        assertEquals(1, h.notifications.size)
        assertEquals(1, h.inbox.messages.size)
    }

    @Test
    fun clearingReminderCacheDropsPendingAndRebuildsBaselineSilently() = runTest {
        val h = Harness("exam_clear_account")
        h.check(listOf(original))
        h.rejectInbox = true
        assertFailsWith<IllegalStateException> { h.check(listOf(updated)) }
        h.tracker().withCacheCleared(h.account) {}
        h.rejectInbox = false
        h.check(listOf(updated))
        assertTrue(h.notifications.isEmpty())
        assertTrue(h.inbox.messages.isEmpty())
    }

    @Test
    fun failedAcknowledgmentRetriesNotificationWithoutDuplicatingInbox() = runTest {
        val h = Harness("exam_ack_retry")
        h.check(listOf(original))
        h.rejectAcknowledgment = true
        assertFailsWith<IllegalStateException> { h.check(listOf(updated)) }
        assertTrue(h.notifications.isEmpty())
        assertEquals(1, h.inbox.messages.size)
        h.rejectAcknowledgment = false
        h.check(listOf(updated))
        h.check(listOf(updated))
        assertEquals(1, h.notifications.size)
        assertEquals(1, h.inbox.messages.size)
    }

    @Test
    fun accountRemovalHoldsExamChecksUntilAccountIsInactive() = runTest {
        val h = Harness("exam_remove_fence")
        h.check(listOf(original))
        val removalCanFinish = CompletableDeferred<Unit>()
        val removing = launch {
            h.tracker().withCacheCleared(h.account) {
                removalCanFinish.await()
                h.current = false
            }
        }
        runCurrent()
        var fetched = false
        val checking = launch {
            h.check {
                fetched = true
                listOf(updated)
            }
        }
        runCurrent()
        assertFalse(fetched)
        removalCanFinish.complete(Unit)
        removing.join()
        checking.join()
        assertFalse(fetched)
        assertTrue(h.notifications.isEmpty())
    }

    @Test
    fun deletingAccountDoesNotWaitForTheExamRequest() = runTest {
        val h = Harness("exam_delete_during_request")
        h.check(listOf(original))
        val response = CompletableDeferred<List<ExamItem>>()
        val checking = launch { h.check { response.await() } }
        runCurrent()

        val removing = launch {
            h.tracker().withCacheCleared(h.account) { h.current = false }
        }
        runCurrent()
        assertTrue(removing.isCompleted)
        response.complete(listOf(updated))
        checking.join()
        assertTrue(h.notifications.isEmpty())
    }

    @Test
    fun termsAndAccountsHaveSeparateBaselinesAndSwitchedResponseIsDiscarded() = runTest {
        val h = Harness("exam_scope")
        h.check(listOf(original))
        h.check {
            h.current = false
            listOf(updated)
        }
        h.current = true
        h.account = "another"
        h.check(listOf(updated))
        h.account = "account"
        h.term = "another"
        h.check(listOf(updated))
        assertTrue(h.notifications.isEmpty())
        h.term = "term"
        h.check(listOf(updated))
        assertEquals(1, h.notifications.size)
    }
}
