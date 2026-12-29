package com.xjtu.toolbox.lms

import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.notification.ReminderRules
import com.xjtu.toolbox.util.AppJson
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlinx.coroutines.runBlocking

/** [LmsDueCollector.refreshIfStale] 的节流规则：桌面和 serve 每次读待交缓存前都会调它。 */
class LmsDueCollectorJvmTest {

    private var siteCalls = 0
    private val offlineSite: suspend () -> com.xjtu.toolbox.auth.SiteSession = {
        siteCalls++
        error("学堂登不上")
    }

    @BeforeTest
    fun reset() {
        LmsDueCollector.resetRefreshClock()
        siteCalls = 0
    }

    @AfterTest
    fun cleanup() = LmsDueCollector.resetRefreshClock()

    @Test
    fun `没有账号时不采集`() = runBlocking {
        assertFalse(LmsDueCollector.refreshIfStale("", offlineSite))
        assertEquals(0, siteCalls)
    }

    @Test
    fun `TTL 内第二次调用不再请求学堂，失败那轮也算数`() = runBlocking {
        assertTrue(LmsDueCollector.refreshIfStale("2200000001", offlineSite))
        assertFalse(LmsDueCollector.refreshIfStale("2200000001", offlineSite))
        assertEquals(1, siteCalls)
    }

    @Test
    fun `节流按账号分开`() = runBlocking {
        assertTrue(LmsDueCollector.refreshIfStale("2200000001", offlineSite))
        assertTrue(LmsDueCollector.refreshIfStale("2200000002", offlineSite))
        assertEquals(2, siteCalls)
    }

    @Test
    fun `过了 TTL 再采一轮`() = runBlocking {
        assertTrue(LmsDueCollector.refreshIfStale("2200000001", offlineSite, ttl = Duration.ZERO))
        assertTrue(LmsDueCollector.refreshIfStale("2200000001", offlineSite, ttl = Duration.ZERO))
        assertEquals(2, siteCalls)
    }

    private val now = java.time.Instant.parse("2026-12-07T08:00:00Z")
    private fun todo(id: Int, end: String?, type: String = "homework") = LmsTodo(type, id, 1, "课", "作业$id", end)
    private fun due(id: Int, deadline: String, submitted: Boolean = false, exam: Boolean = false) =
        LmsDue(courseId = 1, activityId = id, title = "作业$id", deadline = deadline, submitted = submitted, exam = exam)

    @Test
    fun submittedDetailUpdatesOnlyMatchingHomeworkAndSurvivesEarlierRefresh() {
        val item = due(7, "2026-12-10T00:00:00Z").copy(fetchedAt = 10)
        val otherCourse = item.copy(courseId = 2)
        val exam = item.copy(exam = true)
        val updated = LmsDueStore.confirmSubmitted(listOf(item, otherCourse, exam), 1, 7, 30)
        assertEquals(listOf(false, false), updated.drop(1).map { it.submitted })
        assertEquals(10L, updated.first().deadlineConfirmedAt)
        assertEquals(listOf("lms:2:7", "lms:exam:1:7"), OwnInbox.lmsTodos(updated).map { it.id })
        val delayed = LmsDueStore.mergeDue(updated, listOf(item.copy(fetchedAt = 20)), now)
        assertTrue(delayed.first().submitted)
        val reopened = LmsDueStore.mergeDue(delayed, listOf(item.copy(fetchedAt = 40)), now)
        assertFalse(reopened.first().submitted)
    }

    @Test
    fun `还在待办里的一律没交，哪怕旧记录写着已交`() {
        val merged = LmsDueCollector.merge(listOf(todo(7, "2026-12-10T00:00:00Z")), listOf(due(7, "2026-12-10T00:00:00Z", submitted = true)), now)
        assertEquals(listOf(false), merged.map { it.submitted })
    }

    @Test
    fun `截止解析不了也留在待办里，有旧截止就沿用`() {
        val merged = LmsDueCollector.merge(listOf(todo(7, "坏的"), todo(8, null)), listOf(due(7, "2026-12-10T00:00:00Z")), now)
        assertEquals(mapOf(7 to "2026-12-10T00:00:00Z", 8 to ""), merged.associate { it.activityId to it.deadline })
        assertTrue(merged.none { it.submitted })
    }

    @Test
    fun `作业与测试同号互不顶替，不在待办里且没到截止的算交了`() {
        val merged = LmsDueCollector.merge(
            listOf(todo(7, "2026-12-10T00:00:00Z", type = "exam")),
            listOf(due(7, "2026-12-09T00:00:00Z")),
            now,
        )
        assertEquals(setOf(true to false, false to true), merged.mapTo(HashSet()) { it.exam to it.submitted })
    }

    @Test
    fun homeworkNotificationOnlyFillsMissingPendingDeadline() {
        val deadline = "2026-12-10T00:00:00Z"
        val later = "2026-12-11T00:00:00Z"
        val n = LmsNotification(type = "homework_expiring", courseId = 1, activityId = 7, timestamp = 2, deadline = deadline)
        val merged = LmsDueCollector.merge(
            listOf(todo(7, null), todo(7, null, "exam"), todo(8, later), todo(9, null)),
            emptyList(), now,
            listOf(
                n, n.copy(timestamp = 1, deadline = later), n.copy(activityId = 8),
                n.copy(activityId = 9, courseId = 2), n.copy(activityId = 9, type = "exam_expiring"),
                n.copy(activityId = 10),
            ),
        )
        assertEquals(listOf(deadline, "", later, ""), merged.map { it.deadline })
    }

    @Test
    fun validStoredDeadlinePrecedesNotificationAndExpiredUpdateSupersedesOlderDeadline() {
        val stored = "2026-12-09T00:00:00Z"
        val future = "2026-12-10T00:00:00Z"
        val past = "2026-12-06T00:00:00Z"
        val notification = LmsNotification(
            type = "homework_expiring", courseId = 1, activityId = 7, timestamp = 1, deadline = future,
        )
        val merged = LmsDueCollector.merge(
            listOf(todo(7, null), todo(8, null), todo(9, null), todo(10, null)),
            listOf(due(7, stored), due(9, "bad"), due(10, past)), now,
            listOf(
                notification.copy(activityId = 8, timestamp = 2, deadline = past),
                notification.copy(activityId = 8), notification, notification.copy(activityId = 9),
                notification.copy(activityId = 10),
            ),
        )
        assertEquals(listOf(stored, "", future, past), merged.map { it.deadline })
    }

    private fun notice(timestamp: Long, deadline: String) = LmsNotification(
        type = "homework_expiring", courseId = 1, activityId = 7, timestamp = timestamp, deadline = deadline,
    )

    private fun roundTrip(items: List<LmsDue>) =
        AppJson.decodeFromString<List<LmsDue>>(AppJson.encodeToString(items))

    @Test
    fun storedNotificationCanBeCorrectedEvenAfterExpiryAndRemindedOnceAtNewTime() {
        val first = notice(1, "2026-12-07T09:00:00Z")
        val corrected = notice(2, "2026-12-07T12:00:00Z")
        val pending = listOf(todo(7, null))
        val original = roundTrip(LmsDueCollector.merge(pending, emptyList(), now, listOf(first)))
        assertEquals(1L, original.single().deadlineNotificationAt)
        val seen = ReminderRules.lmsFresh(original, kotlin.time.Instant.parse(now.toString())) { false }
            .mapTo(mutableSetOf()) { it.first }
        assertEquals(1, seen.size)
        // 普通首页刷新没有通知，不能把上一次补全变成已确认截止。
        val later = now.plusSeconds(7200)
        val cached = roundTrip(LmsDueCollector.merge(pending, original, later))
        assertEquals(1L, cached.single().deadlineNotificationAt)
        val incoming = LmsDueCollector.merge(listOf(todo(7, "bad")), cached, later.plusSeconds(1), listOf(corrected))
        val saved = roundTrip(LmsDueStore.mergeDue(cached, incoming, later))
        assertEquals(corrected.deadline, saved.single().deadline)
        assertEquals(2L, saved.single().deadlineNotificationAt)
        val dueAt = kotlin.time.Instant.parse(corrected.deadline!!)
        assertEquals(dueAt.toEpochMilliseconds(), OwnInbox.lmsTodos(saved).single().expiresAt)
        val checkTime = kotlin.time.Instant.parse(later.toString())
        val reminder = ReminderRules.lmsFresh(saved, checkTime, seen::contains).single()
        assertEquals("1-7-$dueAt", reminder.first)
        seen.add(reminder.first)
        assertTrue(ReminderRules.lmsFresh(saved, checkTime, seen::contains).isEmpty())
    }

    @Test
    fun expiredCorrectionInvalidatesFutureFallbackAndRejectsReplayedNotifications() {
        val pending = listOf(todo(7, null))
        fun refresh(old: List<LmsDue>, vararg notifications: LmsNotification) =
            roundTrip(LmsDueCollector.merge(pending, old, now, notifications.toList()))
        val future = notice(10, "2026-12-08T00:00:00Z")
        val fallback = refresh(emptyList(), future)
        val expiration = notice(12, "2026-12-07T08:00:00Z")
        val cleared = refresh(fallback, expiration)
        assertEquals("", cleared.single().deadline)
        assertEquals(12L, cleared.single().deadlineNotificationAt)
        assertEquals(cleared, refresh(cleared, future, notice(13, "bad")))
        assertTrue(ReminderRules.lmsFresh(cleared, kotlin.time.Instant.parse(now.toString())) { false }.isEmpty())
        assertEquals(future.deadline, refresh(cleared, future.copy(timestamp = 14)).single().deadline)
    }

    @Test
    fun realTodoReplacesFallbackAndLegacyDeadlinesKeepTheirPriority() {
        val real = "2026-12-08T02:00:00Z"
        val message = notice(1, "2026-12-08T01:00:00Z")
        val fallback = LmsDueCollector.merge(listOf(todo(7, null)), emptyList(), now, listOf(message))
        val confirmed = roundTrip(LmsDueCollector.merge(listOf(todo(7, real)), fallback, now))
        assertEquals(null, confirmed.single().deadlineNotificationAt)
        val legacy = AppJson.decodeFromString<List<LmsDue>>(
            """[{"courseId":1,"activityId":7,"deadline":"$real"}]""",
        )
        for (old in listOf(confirmed, legacy)) {
            val result = LmsDueCollector.merge(listOf(todo(7, null)), old, now, listOf(message.copy(timestamp = 2)))
            assertEquals(real, result.single().deadline)
            assertEquals(null, result.single().deadlineNotificationAt)
        }
    }

    @Test
    fun onlyFreshTodoDeadlineAdvancesObservationTime() {
        val real = "2026-12-08T02:00:00Z"
        val old = listOf(due(7, real).copy(fetchedAt = 9))
        for (todos in listOf(emptyList(), listOf(todo(7, null)))) {
            val refreshed = LmsDueCollector.merge(todos, old, now).single()
            assertEquals(now.toEpochMilli(), refreshed.fetchedAt)
            assertEquals(9L, refreshed.confirmedAt)
        }
        val observed = LmsDueCollector.merge(listOf(todo(7, real)), old, now).single()
        assertEquals(now.toEpochMilli(), observed.confirmedAt)
    }
}
