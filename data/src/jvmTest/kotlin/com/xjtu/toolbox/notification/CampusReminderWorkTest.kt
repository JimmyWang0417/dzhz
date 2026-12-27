package com.xjtu.toolbox.notification

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.jwapp.ScoreItem
import com.xjtu.toolbox.jwapp.TermScore
import com.xjtu.toolbox.lms.LmsDeadlineCache
import com.xjtu.toolbox.lms.LmsNotification
import com.xjtu.toolbox.lms.LmsTodo
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.*
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours

class CampusReminderWorkTest {
    private val owner = "watch_test_67"
    private val prefs = keyValueStore("campus_watch_test")
    private val state = ReminderState(prefs)
    private val work = CampusReminderWork(state)
    private val watch = CampusWatch.GRADES

    @BeforeTest @AfterTest fun clear() {
        prefs.clear()
        LmsDeadlineCache.clear(owner)
        GradeCursorStore.clearAccount(owner)
        InboxStore.clearAccount(owner)
    }

    @Test fun registrationPreservesDefaultsIntervalsAndGuestIsolation() {
        for (id in listOf(null, "", DEMO_ACCOUNT_ID)) assertTrue(work.plan(id).none { it.enabled })
        assertEquals(listOf(watch.taskId), work.plan(owner).filter { it.enabled }.map { it.id })
        assertEquals(6L * 3600000, work.plan(owner).single { it.id == watch.taskId }.intervalMs)
        assertEquals(4L * 3600000, work.plan(owner).single { it.id == CampusWatch.BALANCE.taskId }.intervalMs)
        assertTrue(work.plan(owner).all { it.id > CommunityWatch.ID })
    }

    @Test fun onlyTheSharedLearningPollHitsTheTwoHourSchedulerFloor() {
        val hour = 3_600_000L
        val minimum = 2 * hour
        val initial = NoticeWatchSchedule.tasks(NoticeWatchSchedule.Plan.PERIODIC_AND_INITIAL)
        val tasks = initial + CommunityWatch(prefs).task() + work.plan(owner)
        assertEquals(listOf(4, 0, 4, 6, 4, 4, 1).map { it * hour }, tasks.map { it.intervalMs })
        assertEquals(listOf(4, 0, 4, 6, 4, 4, 2).map { it * hour }, tasks.map { it.intervalFor(minimum) })
        assertEquals(tasks.map { it.intervalMs }, tasks.map { it.intervalFor(0L) })
        assertFailsWith<IllegalArgumentException> { tasks.first().copy(intervalMs = -1).intervalFor(minimum) }
        for (due in listOf(false, true)) for (messages in listOf(false, true)) {
            state.setEnabled(ReminderKind.LMS, due)
            state.setEnabled(ReminderKind.LMS_MESSAGE, messages)
            val task = work.plan(owner).single { it.id == CampusWatch.LEARNING.taskId }
            assertEquals(due || messages, task.enabled)
            assertEquals(hour, task.intervalMs)
            assertEquals(minimum, task.intervalFor(minimum))
        }
    }

    @Test fun dispatchSkipsVaultAndNetworkForInactiveTasks() = runBlocking {
        var opens = 0
        suspend fun checkTask(id: Int, account: String = owner) {
            assertEquals("", work.dispatch(id, null,
                cache = { _, _ -> error("cache") }, holidays = { error("holidays") },
                timetable = { _, _ -> error("timetable") }, learning = { _, _, _ -> error("learning") },
                grades = { _, _ -> error("grades") }, balance = { _, _ -> error("balance") },
                active = { opens++; com.xjtu.toolbox.account.Account(accountId = account) }))
        }
        checkTask(-1)
        checkTask(CampusWatch.LEARNING.taskId)
        checkTask(CampusWatch.TIMETABLE.taskId)
        checkTask(CampusWatch.BALANCE.taskId)
        assertEquals(0, opens)
        checkTask(watch.taskId, DEMO_ACCOUNT_ID)
        checkTask(watch.taskId, "")
        assertEquals(2, opens)
    }

    @Test fun disablingAndReenablingDuringVaultOpenInvalidatesEveryOriginalSubscription() = runBlocking {
        for (task in CampusWatch.entries) for (kind in task.kinds) {
            task.kinds.forEach { state.setEnabled(it, it == kind) }
            var opened = false
            val result = work.dispatch(task.taskId, { error("receipt") },
                cache = { _, _ -> error("cache") }, holidays = { error("holidays") },
                timetable = { _, _ -> error("timetable") }, learning = { _, _, _ -> error("learning") },
                grades = { _, _ -> error("grades") }, balance = { _, _ -> error("balance") },
                active = {
                    if (!opened) {
                        opened = true
                        state.setEnabled(kind, false)
                        state.setEnabled(kind, true)
                    }
                    Account(accountId = owner)
                })
            assertTrue(opened)
            assertEquals("", result, kind.name)
        }
    }

    @Test fun cancellationDuringVaultOpenDoesNotStartLogin() = runBlocking {
        var opens = 0
        val task = launch {
            work.dispatch(watch.taskId, null,
                cache = { _, _ -> error("cache") }, holidays = { error("holidays") },
                timetable = { _, _ -> error("timetable") }, learning = { _, _, _ -> error("learning") },
                grades = { _, _ -> error("grades") }, balance = { _, _ -> error("balance") },
                active = {
                    opens++
                    cancel()
                    Account(accountId = owner)
                })
        }
        task.join()
        assertTrue(task.isCancelled)
        assertEquals(1, opens)
    }

    private suspend fun filteredLearning(
        activation: () -> Long = { 1L },
        lookup: suspend (Int) -> Set<Int>,
    ): String {
        val now = Clock.System.now()
        val submitted = LmsTodo("homework", 1, 7, "课程", "已交练习", (now + 2.hours).toString())
        val deadline = LmsNotification(
            id = "1", type = "homework_expiring", courseId = 7, activityId = 1,
            title = "已交消息", unread = true, timestamp = now.toEpochMilliseconds(),
        )
        state.filterCompletedLms = true
        state.setEnabled(ReminderKind.LMS_MESSAGE, true)
        return work.dispatch(CampusWatch.LEARNING.taskId, null,
            cache = { _, _ -> error("cache") }, holidays = { error("holidays") },
            timetable = { _, _ -> error("timetable") },
            learning = { _, _, query ->
                query(
                    { listOf(submitted, submitted.copy(id = 2, title = "待交练习")) },
                    { _, _ -> listOf(deadline, deadline.copy(id = "2", activityId = 2, title = "待交消息")) },
                    lookup,
                )
            },
            grades = { _, _ -> error("grades") }, balance = { _, _ -> error("balance") },
            active = { Account(accountId = owner, lastUsedAt = activation()) },
        )
    }

    @Test fun filteredDispatchChecksOnceAndKeepsTheOriginalTodoHistory() = runBlocking {
        state.setEnabled(ReminderKind.LMS, true)
        val calls = mutableListOf<Int>()
        val result = filteredLearning { calls += it; setOf(1) }
        assertEquals(listOf(7), calls)
        assertTrue("待交练习" in result)
        assertFalse("已交练习" in result || "待交消息" in result || "已交消息" in result)
        val saved = LmsDeadlineCache.load(owner)
        assertEquals(setOf(1, 2), saved.map { it.activityId }.toSet())
        assertTrue(saved.none { it.submitted })
    }

    @Test fun filteredMessagesKeepUnknownDeadlinesAndSkipCompletedOnes() = runBlocking {
        state.setEnabled(ReminderKind.LMS, false)
        val result = filteredLearning { setOf(1) }
        assertTrue("待交消息" in result)
        assertFalse("已交消息" in result)
        assertTrue(LmsDeadlineCache.load(owner).isEmpty())
        val unknown = filteredLearning { error("offline") }
        assertTrue("已交消息" in unknown && "待交消息" in unknown)
    }

    @Test fun reactivatingTheAccountDuringLookupDiscardsBothStreams() = runBlocking {
        state.setEnabled(ReminderKind.LMS, true)
        var stamp = 1L
        val result = filteredLearning({ stamp }) { stamp++; setOf(1) }
        assertEquals(2L, stamp)
        assertEquals("", result)
        assertTrue(LmsDeadlineCache.load(owner).isEmpty())
        assertTrue(InboxStore.readForWidget(owner).messages.isEmpty())
    }

    @Test fun newLearningSubscriptionDuringVaultOpenWaitsForNextDispatch() = runBlocking {
        state.setEnabled(ReminderKind.LMS, true)
        var todos = 0
        var pages = 0
        suspend fun runTask() = work.dispatch(CampusWatch.LEARNING.taskId, null,
            cache = { _, _ -> error("cache") }, holidays = { error("holidays") },
            timetable = { _, _ -> error("timetable") },
            learning = { _, _, query ->
                query({ todos++; emptyList() }, { _, messagesEnabled ->
                    assertTrue(messagesEnabled())
                    pages++
                    emptyList()
                })
            },
            grades = { _, _ -> error("grades") }, balance = { _, _ -> error("balance") },
            active = {
                state.setEnabled(ReminderKind.LMS_MESSAGE, true)
                Account(accountId = owner)
            })
        runTask()
        assertEquals(1, todos)
        assertEquals(0, pages)
        runTask()
        assertEquals(2, todos)
        assertEquals(1, pages)
    }

    @Test fun messageQueryGuardTracksItsOwnSubscription() = runBlocking {
        state.setEnabled(ReminderKind.LMS, true)
        state.setEnabled(ReminderKind.LMS_MESSAGE, true)
        var pages = 0
        work.dispatch(CampusWatch.LEARNING.taskId, null,
            cache = { _, _ -> error("cache") }, holidays = { error("holidays") },
            timetable = { _, _ -> error("timetable") },
            learning = { _, watchEnabled, query ->
                query({ emptyList() }, { _, messagesEnabled ->
                    pages++
                    assertTrue(messagesEnabled())
                    state.setEnabled(ReminderKind.LMS_MESSAGE, false)
                    assertTrue(watchEnabled())
                    assertFalse(messagesEnabled())
                    state.setEnabled(ReminderKind.LMS_MESSAGE, true)
                    assertFalse(messagesEnabled())
                    emptyList()
                })
            },
            grades = { _, _ -> error("grades") }, balance = { _, _ -> error("balance") },
            active = { Account(accountId = owner) },
        )
        assertEquals(1, pages)
    }

    @Test fun everyDispatchChecksTheOriginalActivationBeforeOpeningItsSession() = runBlocking {
        for (task in CampusWatch.entries) {
            state.setEnabled(task.kind, true)
            var activation = 1L
            var attempts = 0
            fun beforeSession(current: () -> Boolean) {
                attempts++
                assertTrue(current())
                // 同一账号切出又切回，当前账号 ID 相同，但激活时间不同。
                activation++
                assertFalse(current())
            }
            val output = work.dispatch(task.taskId, { error("receipt") },
                cache = { _, _ -> error("cache") }, holidays = { error("holidays") },
                timetable = { _, current -> beforeSession(current); null },
                learning = { _, current, _ -> beforeSession(current); null },
                grades = { _, current -> beforeSession(current); null },
                balance = { _, current -> beforeSession(current); null },
                active = { Account(accountId = owner, lastUsedAt = activation) })
            assertEquals(1, attempts)
            assertEquals("", output)
        }
    }

    private class Blocked : Exception(), com.xjtu.toolbox.error.CampusAuthenticationBlocked
    private class Deferred : Exception(), com.xjtu.toolbox.error.SiteAuthenticationDeferred

    @Test fun changingOneSubscriptionDoesNotCancelItsSiblingOrResumeTheOldRead() = runBlocking {
        state.setEnabled(ReminderKind.LMS, true)
        state.setEnabled(ReminderKind.LMS_MESSAGE, true)
        var pages = 0
        suspend fun runJob(toggle: ReminderKind) = work.dispatch(CampusWatch.LEARNING.taskId, null,
            cache = { _, _ -> error("cache") }, holidays = { error("holidays") },
            timetable = { _, _ -> error("timetable") },
            learning = { _, active, query ->
                query({
                    state.setEnabled(toggle, false)
                    state.setEnabled(toggle, true)
                    assertTrue(active())
                    emptyList()
                }, { _, _ -> pages++; emptyList() })
            },
            grades = { _, _ -> error("grades") }, balance = { _, _ -> error("balance") },
            active = { Account(accountId = owner) })
        runJob(ReminderKind.LMS_MESSAGE)
        assertEquals(0, pages)
        runJob(ReminderKind.LMS)
        assertEquals(1, pages)
    }

    @Test fun learningDoesNotStartASecondReadAfterSilentAuthenticationStops() = runBlocking {
        state.setEnabled(ReminderKind.LMS, true)
        state.setEnabled(ReminderKind.LMS_MESSAGE, true)
        var pages = 0
        suspend fun readBoth(failure: Exception) = work.dispatch(CampusWatch.LEARNING.taskId, null,
            cache = { _, _ -> error("cache") }, holidays = { error("holidays") },
            timetable = { _, _ -> error("timetable") },
            learning = { _, _, query -> query({ throw failure }, { _, _ -> pages++; emptyList() }) },
            grades = { _, _ -> error("grades") }, balance = { _, _ -> error("balance") },
            active = { Account(accountId = owner) })
        assertFailsWith<Blocked> { readBoth(Blocked()) }
        assertFailsWith<Deferred> { readBoth(Deferred()) }
        assertEquals(0, pages)
        assertEquals("", readBoth(IllegalStateException("bad todo data")))
        assertEquals(1, pages)
    }

    private suspend fun read(name: String, valid: () -> Boolean = { true }, during: () -> Unit = {}) =
        work.collect(watch, owner, valid, grades = {
            during()
            listOf(TermScore(termCode = "2026-2027-1", scoreList = listOf(ScoreItem(courseName = name, score = "97"))))
        }, balance = { error("unexpected query") })

    @Test fun resultsNeverExposeMarksOrAccount() = runBlocking {
        assertEquals("", read("数学"))
        val payload = read("物理")
        assertTrue("物理" in payload && "xjtu://score" in payload)
        assertFalse("97" in payload || owner in payload)
        assertEquals("", read("物理"))
    }

    @Test fun switchAndDisableReenableCannotAdvanceCursor() = runBlocking {
        assertEquals("", read("数学"))
        var valid = true
        assertEquals("", read("物理", { valid }) { valid = false })
        assertEquals("", read("物理") {
            state.setEnabled(watch.kind, false)
            state.setEnabled(watch.kind, true)
        })
        assertTrue("物理" in read("物理"))
    }

    @Test fun disabledNeverOpensSession() = runBlocking {
        state.setEnabled(watch.kind, false)
        assertEquals("", read("数学") { error("unexpected login") })
    }

    @Test fun rejectionFallbackIsOneUseAndBoundToAccount() = runBlocking {
        assertEquals("", read("数学"))
        var current = true
        lateinit var receipt: (Int, Boolean?) -> Boolean
        suspend fun next(name: String) = work.collect(
            watch, owner, { current }, { listOf(TermScore(termCode = "2026-2027-1", scoreList = listOf(ScoreItem(courseName = name, score = "97")))) },
            { error("unexpected") }, { receipt = it },
        )
        assertTrue(next("物理").isNotBlank())
        assertFalse(receipt(1, false))
        assertTrue(receipt(0, null))
        assertTrue(receipt(0, false))
        assertFalse(receipt(0, false))
        assertEquals(1, GradeCursorStore.pending(owner))
        assertTrue(next("化学").isNotBlank())
        current = false
        assertFalse(receipt(0, false))
        assertEquals(1, GradeCursorStore.pending(owner))
    }

    @Test fun learningSubscriptionsShareOneJobButOnlyFetchSelectedStreams() = runBlocking {
        state.setEnabled(ReminderKind.LMS_MESSAGE, true)
        assertEquals(1, work.plan(owner).count { it.id == CampusWatch.LEARNING.taskId && it.enabled })
        var calls = 0
        work.learning(owner, { true }, null) { _, due, messages, _ ->
            assertFalse(due())
            assertTrue(messages())
            calls++
            null
        }
        assertEquals(1, calls)
    }

    @Test fun groupedPreviewFitsNativeBridgeAndKeepsStableTopicIds() {
        val watch = CampusWatch.LEARNING
        val text = "\u0001".repeat(3000)
        val groups = com.xjtu.toolbox.lms.LmsNotificationGroups.ALL.map { group ->
            ReminderMessage(ReminderMessage.LMS_MESSAGE, text, text, com.xjtu.toolbox.nav.AppRoute.Lms(),
                List(500) { text }, group.key)
        }
        val output = deliveryBatch(watch, groups + groups.first().copy(tag = ReminderMessage.LMS), { true }, null) { _, _ -> }
        assertTrue(output.encodeToByteArray().size <= 65536)
        val ids = watch.notificationIds(ReminderKind.LMS_MESSAGE)
        assertEquals(groups.size, ids.toSet().size)
        val one = deliveryBatch(watch, listOf(groups.last()), { true }, null) { _, _ -> }
        assertTrue("\"id\":${ids.last()}," in one)
        assertTrue(watch.noticeId !in ids)
    }

    @Test fun lmsHandoffSurvivesPublishedNoticeAndIsRemovedWhenPublicationFails() {
        val message = ReminderMessage(
            tag = ReminderMessage.LMS_MESSAGE, title = "公告", text = "更新", route = com.xjtu.toolbox.nav.AppRoute.Lms(7, bulletinId = 42),
            recipient = owner, inboxIds = listOf("lms:ntf:1"),
        )
        lateinit var receipt: (Int, Boolean?) -> Boolean
        val output = deliveryBatch(CampusWatch.LEARNING, listOf(message), { true }, { receipt = it }) { _, _ -> }
        val uri = kotlinx.serialization.json.Json.parseToJsonElement(output).jsonObject["notices"]!!
            .jsonArray.single().jsonObject["body"]!!.jsonObject["clickUri"]!!.jsonPrimitive.content
        val token = checkNotNull(LmsNoticeHandoff.tokenFromUri(uri))
        assertTrue(receipt(0, true))
        val consumed = assertNotNull(LmsNoticeHandoff.forOwner(owner).consume(token))
        assertEquals(message.route, consumed.route)

        val failedOutput = deliveryBatch(CampusWatch.LEARNING, listOf(message.copy(inboxIds = listOf("lms:ntf:2"))),
            { true }, { receipt = it }) { _, _ -> }
        val failedUri = kotlinx.serialization.json.Json.parseToJsonElement(failedOutput).jsonObject["notices"]!!
            .jsonArray.single().jsonObject["body"]!!.jsonObject["clickUri"]!!.jsonPrimitive.content
        val failedToken = checkNotNull(LmsNoticeHandoff.tokenFromUri(failedUri))
        assertTrue(receipt(0, false))
        assertNull(LmsNoticeHandoff.forOwner(owner).consume(failedToken))
    }

    @Test fun lmsHandoffStorageFailureFallsBackWithoutBlockingNoticeBatch() {
        val message = ReminderMessage(
            tag = ReminderMessage.LMS_MESSAGE, title = "公告", text = "更新",
            route = com.xjtu.toolbox.nav.AppRoute.Lms(7, bulletinId = 42),
            recipient = owner, inboxIds = listOf("lms:ntf:1"),
        )
        val output = deliveryBatch(
            CampusWatch.LEARNING, listOf(message), { true }, null,
            onResult = { _, _ -> }, handoffForOwner = { error("handoff store unavailable") },
        )
        val clickUri = kotlinx.serialization.json.Json.parseToJsonElement(output).jsonObject["notices"]!!
            .jsonArray.single().jsonObject["body"]!!.jsonObject["clickUri"]!!.jsonPrimitive.content
        assertEquals(com.xjtu.toolbox.nav.XjtuDeepLink.linkFor(com.xjtu.toolbox.nav.AppRoute.Inbox), clickUri)
    }
}
