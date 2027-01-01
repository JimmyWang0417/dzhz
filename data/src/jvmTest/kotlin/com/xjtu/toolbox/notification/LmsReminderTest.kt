package com.xjtu.toolbox.notification

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.lms.LMS_MESSAGE_PAGE_SIZE
import com.xjtu.toolbox.lms.LmsDueStore
import com.xjtu.toolbox.lms.LmsNotification
import com.xjtu.toolbox.lms.LmsTodo
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

class LmsReminderTest {
    private val now = Clock.System.now()
    private val owner = "lms-reminder-test"
    private val another = "lms_reminder_test"
    private val prefs = keyValueStore("lms_reminder_fixture")
    private val state = ReminderState(prefs)
    private val reminder = LmsReminder(state, { now })
    private val due = ReminderKind.LMS
    private val messages = ReminderKind.LMS_MESSAGE
    private val homework = LmsTodo("homework", 1, 2, "课程", "练习", (now + 2.hours).toString())

    private fun message(id: Int, type: String = "bulletin_created") = LmsNotification(
        id = id.toString(), type = type, timestamp = now.toEpochMilliseconds(),
        courseName = "课程", title = "消息$id", unread = true,
    )

    @Test fun collectedDueAndMessagesAreIndependentAcrossAccountSwitches() {
        val items = LmsDueStore.merge(listOf(homework), emptyList(), now)
        fun prepare(account: String): List<ReminderMessage> {
            val session = if (account.isBlank()) "" else state.beginLmsCheck(account)
            return reminder.prepareCollectedDue(items, account, state.generation(due), session) +
                reminder.prepareVisibleMessages(listOf(message(1)), account, state.generation(messages), session)
        }

        val a = prepare(owner)
        assertEquals(2, a.size)
        a.forEach { reminder.onDelivery(it, true) }
        val b = prepare(another)
        assertEquals(2, b.size)
        b.forEach { reminder.onDelivery(it, false) }
        assertTrue(prepare(owner).isEmpty())
        val retry = prepare(another)
        assertEquals(2, retry.size)
        retry.forEach { reminder.onDelivery(it, true) }
        assertTrue(prepare(another).isEmpty())
        assertTrue(prepare(owner).isEmpty())
        assertTrue(prepare("").isEmpty())
    }

    @Test fun clearingOneAccountDoesNotInvalidateOtherPendingDeliveries() {
        fun pending(account: String) =
            reminder.prepareVisibleMessages(listOf(message(1)), account, state.generation(messages), state.beginLmsCheck(account))
        val a = pending(owner).single()
        val b = pending(another).single()
        state.clearLmsAccount(another)
        reminder.onDelivery(b, true)
        reminder.onDelivery(a, true)
        assertTrue(pending(owner).isEmpty())
        assertEquals(1, pending(another).size)
    }

    @Test fun removalDuringFetchLeavesNoAccountKeyAndRejectsResultsAfterReadding() {
        val account = "fixture12345"
        val session = state.beginLmsCheck(account)
        val items = LmsDueStore.merge(listOf(homework), emptyList(), now)
        val late = reminder.prepareCollectedDue(items, account, state.generation(due), session).single()
        state.clearLmsAccount(account)
        assertTrue(reminder.prepareVisibleMessages(listOf(message(1)), account, state.generation(messages), session).isEmpty())
        assertTrue(prefs.keys().none { account in it })
        val next = state.beginLmsCheck(account)
        assertTrue(next != session)
        reminder.onDelivery(late, true)
        assertTrue(reminder.prepareCollectedDue(items, account, state.generation(due), session).isEmpty())
        assertEquals(1, reminder.prepareCollectedDue(items, account, state.generation(due), next).size)
    }

    @BeforeTest fun start() {
        cleanup()
        state.setEnabled(due, true)
        state.setEnabled(messages, true)
    }

    @AfterTest fun cleanup() {
        prefs.clear()
        for (account in listOf(owner, another)) {
            LmsDueStore.clear(account)
            InboxStore.clearAccount(account)
        }
    }

    /** 安卓没有收件账号就不发通知：每一批都得带着。 */
    @Test fun onlyMessageSubscriptionFiltersBeforeDeliveryWithoutConsumingHiddenIds() = runBlocking {
        state.setEnabled(due, false)
        val deadline = message(1, "homework_expiring").copy(courseId = 2, activityId = 1)
        val rows = listOf(deadline, deadline.copy(id = "2", courseId = 3), message(3))
        assertEquals(rows, reminder.visibleMessages(rows, false, { true }) { error("默认不查") })
        state.filterCompletedLms = true
        val visible = reminder.visibleMessages(rows, false, { true }) { if (it == 2) setOf(1) else emptySet() }
        val batches = reminder.checkMessages(visible, owner)
        assertEquals(listOf("lms:ntf:2", "lms:ntf:3"), batches.flatMap { it.inboxIds })
        batches.forEach { reminder.onDelivery(it, true) }
        val returned = reminder.visibleMessages(rows, false, { true }) { emptySet() }
        assertEquals(listOf("lms:ntf:1"), reminder.checkMessages(returned, owner).single().inboxIds)
    }

    @Test fun completedDueAffectsOnlyTheReminderAndNotTestsOrScheduleHistory() = runBlocking {
        state.filterCompletedLms = true
        val rows = listOf(homework, homework.copy(id = 2, title = "未交"), homework.copy(type = "exam"))
        val batch = reminder.checkFilteredDue(rows, owner, state.generation(due), { true }) { setOf(1) }.single()
        assertEquals("作业快截止了", batch.title)
        assertTrue("未交" in batch.lines.single())
        val ids = InboxStore.readForWidget(owner).todos.getValue(InboxCategories.LMS).map { it.id }
        assertEquals(setOf("lms:2:1", "lms:2:2", "lms:exam:2:1"), ids.toSet())
        assertEquals(3, LmsDueStore.load(owner).size)
        assertTrue(reminder.checkFilteredDue(rows, owner, state.generation(due), { true }) { setOf(1, 2) }.isEmpty())
    }

    @Test fun messageToggleDoesNotCancelLocalDeadlineButBothRespectFilterChanges() {
        val d = state.generation(due)
        val m = state.generation(messages)
        state.setEnabled(messages, false)
        assertTrue(state.lmsCurrent(due, d, m))
        state.setEnabled(messages, true)
        assertTrue(!state.lmsCurrent(messages, d, m))
        val next = state.generation(messages)
        state.filterCompletedLms = true
        assertTrue(!state.lmsCurrent(due, d, next))
        assertTrue(!state.lmsCurrent(messages, d, next))
        val current = state.generation(messages)
        state.setEnabled(due, false)
        assertTrue(!state.lmsCurrent(messages, state.generation(due) - 1, current))
    }

    private suspend fun dispatchLearning(
        notices: List<LmsNotification> = emptyList(),
        active: () -> String = { owner },
        quiet: (String, ReminderMessage) -> Long? = { _, _ -> null },
        todo: LmsTodo = homework,
        lookup: suspend (Int) -> Set<Int>,
    ) = CampusReminderWork(state).dispatch(
        CampusWatch.LEARNING.taskId, null,
        cache = { _, _ -> error("cache") }, holidays = { error("holidays") },
        timetable = { _, _ -> error("timetable") },
        learning = { _, _, read -> read({ listOf(todo) }, { _, _ -> notices }, lookup) },
        grades = { _, _ -> error("grades") }, balance = { _, _ -> error("balance") },
        active = { Account(accountId = active()) }, quietUntil = quiet,
    )

    @Test fun dispatchForwardsQuietDeadlineAndSkipsLookupsByDefault() = runBlocking {
        var queries = 0
        val output = dispatchLearning(quiet = { recipient, row ->
            assertEquals(owner, recipient)
            assertEquals(ReminderMessage.LMS, row.tag)
            1_900_000_000_000L
        }) { queries++; emptySet() }
        assertEquals(0, queries)
        assertTrue("\"quietUntil\":1900000000000" in output)
    }

    @Test fun dispatchHidesCompletedHomeworkButRetainsHistoryAndUncertainReminders() = runBlocking {
        state.filterCompletedLms = true
        val courses = mutableListOf<Int>()
        assertEquals("", dispatchLearning { courses += it; setOf(1) })
        assertEquals(listOf(2), courses)
        assertEquals(1, LmsDueStore.load(owner).size)
        val retry = dispatchLearning { error("offline") }
        assertTrue(retry.isNotEmpty() && "quietUntil" !in retry)
    }

    @Test fun onlyMessagesSubscribedFiltersCompletedDeadlinesDuringDispatch() = runBlocking {
        state.setEnabled(due, false)
        state.filterCompletedLms = true
        val notices = listOf(message(1, "homework_expiring").copy(courseId = 2, activityId = 1))
        assertEquals("", dispatchLearning(notices) { setOf(1) })
        assertTrue(dispatchLearning(notices) { emptySet() }.isNotEmpty())
    }

    @Test fun dispatchFiltersCompletedHomeworkWhoseDeadlineCameFromMessages() = runBlocking {
        state.filterCompletedLms = true
        val notice = message(1, "homework_expiring").copy(
            courseId = homework.courseId, activityId = homework.id, deadline = homework.endTime,
        )
        val courses = mutableListOf<Int>()
        val output = dispatchLearning(listOf(notice), todo = homework.copy(endTime = null)) {
            courses += it
            setOf(homework.id)
        }
        assertEquals(listOf(homework.courseId), courses)
        assertEquals("", output)
        val saved = LmsDueStore.load(owner).single()
        assertEquals(notice.deadline, saved.deadline)
        assertEquals(notice.timestamp, saved.deadlineNotificationAt)
        assertTrue(!saved.submitted)
    }

    @Test fun dispatchRetainsNewerResubmissionDuringCompletionLookup() = runBlocking {
        state.filterCompletedLms = true
        val reopened = homework.copy(title = "退回重交")
        val output = dispatchLearning {
            val newer = LmsDueStore.merge(listOf(reopened), emptyList(), now + 1.hours)
            LmsDueStore.save(newer, owner)
            setOf(homework.id)
        }
        assertTrue("退回重交" in output)
        assertEquals(reopened.title, LmsDueStore.load(owner).single().title)
    }

    @Test fun switchDuringCompletionLookupDoesNotWriteOrPublishForOldAccount() = runBlocking {
        state.filterCompletedLms = true
        var account = owner
        val output = dispatchLearning(active = { account }, quiet = { _, _ -> error("stale notice") }) {
            account = another
            emptySet()
        }
        assertEquals(another, account)
        assertEquals("", output)
        assertTrue(LmsDueStore.load(owner).isEmpty())
    }

    @Test fun messagesCarryTheirRecipient() {
        val batches = reminder.messageBatches(listOf(message(1)), emptySet(), false, owner)
        assertEquals(listOf<String?>(owner), batches.map { it.message.recipient })
    }

    @Test fun disablingDueDuringFetchKeepsMessagesAndRejectsOldDueData() = runBlocking {
        val work = CampusReminderWork(state)
        val result = work.learning(owner, { true }, null) { active, dueActive, messageActive, _ ->
            assertTrue(dueActive())
            state.setEnabled(due, false)
            state.setEnabled(due, true)
            assertTrue(active() && messageActive() && !dueActive())
            CampusReminderWork.LearningReading(listOf(homework), listOf(message(1)))
        }
        assertTrue(result.isNotEmpty())
        assertEquals(1, reminder.checkDue(listOf(homework), owner).size)
    }

    @Test fun lateReceiptsCheckTheIndividualSubscriptionAndTheAccount() = runBlocking {
        val work = CampusReminderWork(state)
        var owns = true
        lateinit var receipt: (Int, Boolean?) -> Boolean
        work.learning(owner, { owns }, { receipt = it }) { _, _, _, _ ->
            CampusReminderWork.LearningReading(listOf(homework), listOf(message(1)))
        }
        assertTrue(receipt(0, null) && receipt(1, null))
        state.setEnabled(messages, false)
        state.setEnabled(messages, true)
        assertTrue(!receipt(1, true))
        assertTrue(receipt(0, true))
        assertTrue(reminder.checkDue(listOf(homework), owner).isEmpty())
        assertEquals(1, reminder.checkMessages(listOf(message(1)), owner).size)
        work.learning(owner, { owns }, { receipt = it }) { _, _, _, _ ->
            CampusReminderWork.LearningReading(null, listOf(message(2)))
        }
        assertTrue(receipt(0, null))
        owns = false
        assertTrue(!receipt(0, true))
    }

    @Test fun onlyUnsubmittedHomeworkWithinTwoDaysNotifiesButTestsStayInDurableTodos() {
        val rows = listOf(
            homework, homework.copy(type = "exam", title = "测试"),
            homework.copy(id = 2, endTime = (now + 49.hours).toString()),
            homework.copy(id = 3, endTime = (now - 1.hours).toString()),
        )
        val batch = reminder.checkDue(rows, owner).single()
        assertEquals("作业快截止了", batch.title)
        assertEquals("[课程] 练习 · 剩 2 小时", batch.lines.single())
        val inbox = InboxStore.readForWidget(owner)
        assertTrue(inbox.todos.getValue(InboxCategories.LMS).any { it.id == "lms:exam:2:1" })
        assertTrue(inbox.messages.isEmpty())
        reminder.onDelivery(batch, false)
        reminder.onDelivery(batch, true)
        val retry = reminder.checkDue(rows, owner).single()
        reminder.onDelivery(retry, true)
        assertTrue(reminder.checkDue(rows, owner).isEmpty())
        assertEquals(1, reminder.checkDue(rows, another).size)
    }

    @Test fun messagesUseIndependentGroupsAndOnlyHomeworkExpiryIsSuppressed() {
        val rows = listOf(message(1), message(2), message(1), message(3, "exam_expiring"),
            message(4, "homework_expiring"), message(5).copy(unread = false),
            message(6).copy(timestamp = (now - 15.days).toEpochMilliseconds()))
        val result = reminder.checkMessages(rows, owner)
        assertEquals(listOf("bulletin", "exam"), result.map { it.key })
        assertEquals(listOf("课程：消息1", "课程：消息2"), result.first().lines)
        assertEquals(3, InboxStore.readForWidget(owner).messages.size)
        result.reversed().forEach { reminder.onDelivery(it, true) }
        assertTrue(reminder.checkMessages(rows, owner).isEmpty())
        state.setEnabled(due, false)
        assertEquals("homework", reminder.checkMessages(rows, owner).single().key)
        val other = reminder.checkMessages(rows, another)
        assertEquals(3, other.size)
        other.forEach { reminder.onDelivery(it, true) }
        state.clearLmsAccount(owner)
        assertTrue(reminder.checkMessages(rows, another).isEmpty())
        assertEquals(3, reminder.checkMessages(rows, owner).size)
    }

    @Test fun onlySuccessfullyDeliveredGroupsAdvanceAndTheInboxDoesNotDuplicateOnRetry() {
        val rows = listOf(message(1), message(2, "exam_expiring"), message(3, "homework_redo"))
        val submitted = reminder.checkMessages(rows, owner)
        val deadline = reminder.checkDue(listOf(homework), owner).single()
        reminder.onDelivery(submitted[1], true)
        reminder.onDelivery(submitted[0], false)
        reminder.onDelivery(submitted[0], true)
        // 作业组没有收到系统回执，截止提醒与各个消息组互不影响。
        reminder.onDelivery(deadline, true)
        assertTrue(reminder.checkDue(listOf(homework), owner).isEmpty())
        val retry = reminder.checkMessages(rows, owner)
        assertEquals(listOf("bulletin", "homework"), retry.map { it.key })
        assertEquals(3, InboxStore.readForWidget(owner).messages.size)
        reminder.onDelivery(submitted[2], true)
        reminder.onDelivery(retry.last().copy(), true)
        reminder.onDelivery(retry.first(), true)
        assertEquals("homework", reminder.checkMessages(rows, owner).single().key)
    }

    @Test fun lateReceiptsCannotRecreateClearedCursorsOrCrossSwitchGenerations() {
        val rows = listOf(message(1))
        val stale = reminder.checkMessages(rows, owner).single()
        state.clearLmsAccount(owner)
        reminder.onDelivery(stale, true)
        val beforeToggle = reminder.checkMessages(rows, owner).single()
        state.setEnabled(messages, false)
        state.setEnabled(messages, true)
        reminder.onDelivery(beforeToggle, true)
        val current = reminder.checkMessages(rows, owner).single()
        reminder.onDelivery(current, true)
        assertTrue(reminder.checkMessages(rows, owner).isEmpty())
    }

    /** 学校待办没给截止时，用学堂消息里的补上，照常提醒。 */
    @Test fun missingDeadlineIsFilledFromMessages() = runBlocking {
        val expiring = message(1, "homework_expiring").copy(courseId = homework.courseId, activityId = homework.id, deadline = (now + 2.hours).toString())
        val rows = listOf(homework.copy(endTime = null))
        suspend fun check(messages: List<LmsNotification>) =
            reminder.checkFilteredDue(rows, owner, state.generation(due), { true }, messages) { emptySet() }
        assertTrue(check(emptyList()).isEmpty())
        assertEquals(1, check(listOf(expiring)).single().lines.size)
        assertEquals(expiring.deadline, LmsDueStore.load(owner).single().deadline)
    }

    @Test fun failedInboxWritesLeaveBothCursorsRetryable() {
        val failed = LmsReminder(state, { now }, post = { _, _ -> error("write failed") },
            save = { _, _ -> error("write failed") })
        val rows = listOf(message(1))
        assertFailsWith<IllegalStateException> { failed.checkMessages(rows, owner) }
        assertFailsWith<IllegalStateException> { failed.checkDue(listOf(homework), owner) }
        assertEquals(1, reminder.checkMessages(rows, owner).size)
        assertEquals(1, reminder.checkDue(listOf(homework), owner).size)
    }

    @Test fun disabledAndSupersededResultsDoNotMutateTheCacheOrInbox() {
        val previous = state.generation(due)
        state.setEnabled(due, false)
        state.setEnabled(messages, false)
        assertTrue(reminder.checkMessages(listOf(message(1)), owner).isEmpty())
        state.setEnabled(due, true)
        assertTrue(reminder.checkDue(listOf(homework), owner, previous).isEmpty())
        assertTrue(LmsDueStore.load(owner).isEmpty())
        assertTrue(InboxStore.load(owner).messages.isEmpty())
    }

    @Test fun paginationStopsOnRepeatedPagesAndDropsStaleResponses() = runBlocking {
        val offsets = mutableListOf<Int>()
        val page = List(LMS_MESSAGE_PAGE_SIZE) { message(it) }
        val result = reminder.recentNotifications({ true }) { offset ->
            offsets.add(offset)
            page
        }
        assertEquals(listOf(0, page.size), offsets)
        assertEquals(page, result)
        var active = true
        assertTrue(reminder.recentNotifications({ active }) { active = false; page }.isEmpty())
        assertFailsWith<CancellationException> {
            reminder.recentNotifications({ true }) { throw CancellationException() }
        }
        Unit
    }
}
