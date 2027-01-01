package com.xjtu.toolbox.lms

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.platform.CollectionRows
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.keyValueStoreRootOverride
import com.xjtu.toolbox.util.AppJson
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertNotNull
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import java.time.Instant

/**
 * LmsDueStore 合并规则的契约单测：新旧覆盖按 fetchedAt，
 * 过期（截止早于「现在减 8 天」）的条目丢弃。
 */
class LmsDueStoreJvmTest {

    private val now = kotlin.time.Instant.parse("2027-01-10T00:00:00Z")

    private fun due(
        courseId: Int = 1,
        activityId: Int = 1,
        deadline: String = "2027-01-12T16:00:00Z",
        submitted: Boolean = false,
        fetchedAt: Long = 0L,
        title: String = "作业",
    ) = LmsDue(
        courseId = courseId, courseName = "课程$courseId",
        activityId = activityId, title = title,
        deadline = deadline, submitted = submitted, fetchedAt = fetchedAt,
    )

    @Test
    fun 同一条以fetchedAt较新的为准() {
        val old = due(fetchedAt = 1, submitted = false)
        val fresh = due(fetchedAt = 2, submitted = true)
        val merged = LmsDueStore.mergeDue(listOf(old), listOf(fresh), now)
        assertEquals(1, merged.size)
        assertTrue(merged[0].submitted)
    }

    @Test
    fun 不同课程或活动都保留() {
        val a = due(courseId = 1, activityId = 1)
        val b = due(courseId = 1, activityId = 2)
        val c = due(courseId = 2, activityId = 1)
        val merged = LmsDueStore.mergeDue(listOf(a), listOf(b, c), now)
        assertEquals(3, merged.size)
    }

    @Test
    fun 测试和作业id相同也各留各的() {
        val hw = due(courseId = 1, activityId = 7)
        val exam = due(courseId = 1, activityId = 7, title = "期中测试").copy(exam = true)
        val merged = LmsDueStore.mergeDue(listOf(hw), listOf(exam), now)
        assertEquals(2, merged.size)
        val todos = com.xjtu.toolbox.inbox.OwnInbox.lmsTodos(merged)
        assertEquals(listOf("lms:1:7", "lms:exam:1:7"), todos.map { it.id })
        assertEquals("测试 · 期中测试", todos[1].title)
    }

    @Test
    fun 截止早于现在减八天的被丢弃_周报要往回看一周() {
        val expired = due(deadline = "2027-01-01T00:00:00Z") // 早于 now-8day (01-02)
        val stillValid = due(activityId = 2, deadline = "2027-01-03T12:00:00Z") // 晚于 cutoff：一周内截止的周报还要数
        val merged = LmsDueStore.mergeDue(emptyList(), listOf(expired, stillValid), now)
        assertEquals(listOf(2), merged.map { it.activityId })
    }

    @Test
    fun 多门课的作业合并后一个都不丢() {
        val existing = listOf(due(courseId = 1, activityId = 1), due(courseId = 2, activityId = 2))
        val incoming = (1..11).map { due(courseId = it, activityId = 100 + it, fetchedAt = 5) }
        val merged = LmsDueStore.mergeDue(existing, incoming, now)
        assertEquals(13, merged.size)
    }

    @Test
    fun 截止时间解析不了的保留_宁可多显示不漏提醒() {
        val bad = due(deadline = "not-a-date")
        val merged = LmsDueStore.mergeDue(emptyList(), listOf(bad), now)
        assertEquals(1, merged.size)
    }

    @Test
    fun equalCollectionTimeUsesIncomingRecord() {
        val old = due(fetchedAt = 5)
        val incoming = old.copy(title = "更正", submitted = true)
        assertEquals(incoming, LmsDueStore.mergeDue(listOf(old), listOf(incoming), now).single())
    }

    @Test
    fun concurrentRefreshRetainsLatestNotificationInEitherWriteOrder() {
        val home = due(fetchedAt = 5, submitted = true).copy(deadlineNotificationAt = 1)
        val correction = due(fetchedAt = 4, deadline = "2027-01-14T00:00:00Z").copy(deadlineNotificationAt = 2)
        for (updated in listOf(correction, correction.copy(deadline = ""))) {
            val expected = home.copy(deadline = updated.deadline, deadlineNotificationAt = 2)
            for ((a, b) in listOf(home to updated, updated to home)) {
                assertEquals(expected, LmsDueStore.mergeDue(listOf(a), listOf(b), now).single())
            }
        }
        val confirmed = due(fetchedAt = 3)
        assertEquals(confirmed.copy(fetchedAt = 4, deadlineConfirmedAt = 3), LmsDueStore.mergeDue(listOf(confirmed), listOf(correction), now).single())
        val missing = due(fetchedAt = 6, deadline = "")
        assertEquals(correction.copy(fetchedAt = 6), LmsDueStore.mergeDue(listOf(correction), listOf(missing), now).single())
    }

    @Test
    fun delayedConfirmationWinsOverOlderDeadlineCarriedByNewerStatus() {
        val first = due(fetchedAt = 1)
        val correction = due(fetchedAt = 2, deadline = "2027-01-15T00:00:00Z")
        val notification = due(fetchedAt = 3, title = "最新状态").copy(deadlineNotificationAt = 12)
        val saved = LmsDueStore.mergeDue(listOf(first), listOf(notification), now)
        val cached = AppJson.decodeFromString<List<LmsDue>>(AppJson.encodeToString(saved))
        for (snapshot in listOf(cached, listOf(notification))) {
            for ((a, b) in listOf(snapshot to listOf(correction), listOf(correction) to snapshot)) {
                val merged = LmsDueStore.mergeDue(a, b, now).single()
                assertEquals("最新状态", merged.title)
                assertEquals(3, merged.fetchedAt)
                assertEquals(correction.deadline, merged.deadline)
                assertEquals(2, merged.deadlineConfirmedAt)
                assertEquals(null, merged.deadlineNotificationAt)
            }
        }
    }

    @Test
    fun repeatedConfirmationRejectsAnOlderPendingResponseWithoutChangingTheDeadlineSource() {
        for (item in listOf(due(submitted = true, fetchedAt = 10), due(submitted = true, fetchedAt = 10).copy(deadlineNotificationAt = 5))) {
            val updated = LmsDueStore.confirmSubmitted(listOf(item), 1, 1, 30)
            val expected = item.copy(fetchedAt = 30, deadlineConfirmedAt = item.confirmedAt)
            assertEquals(expected, updated.single())
            val pending = item.copy(submitted = false, fetchedAt = 20, deadline = "", deadlineNotificationAt = null)
            assertEquals(expected, LmsDueStore.mergeDue(updated, listOf(pending), now).single())
            val returned = pending.copy(fetchedAt = 40)
            assertEquals(returned, LmsDueStore.confirmSubmitted(listOf(returned), 1, 1, 30).single())
        }
    }

    @Test
    fun confirmationBeforeFirstCollectionOnlyAppliesToTheSameAccountsHomework() = withSubmissionStore { _, account ->
        val item = due(deadline = Instant.now().plusSeconds(3600).toString(), fetchedAt = 10)
        LmsDueStore.confirmSubmitted(account, 1, 1)
        assertTrue(LmsDueStore.load(account).isEmpty())
        assertEquals(listOf(item), LmsDueStore.save(listOf(item), account + "Other"))
        val others = listOf(item.copy(courseId = 2), item.copy(activityId = 2), item.copy(exam = true))
        assertEquals(others, LmsDueStore.save(others, account))
        val saved = LmsDueStore.save(listOf(item), account)
        val confirmed = saved.last()
        assertTrue(confirmed.fetchedAt > item.fetchedAt)
        assertEquals(item.copy(submitted = true, fetchedAt = confirmed.fetchedAt, deadlineConfirmedAt = 10), confirmed)
        assertEquals(others, saved.dropLast(1))
        assertEquals(setOf("lms:2:1", "lms:1:2", "lms:exam:1:1"),
            InboxStore.load(account).todos.getValue(InboxCategories.LMS).map { it.id }.toSet())
        // 确认后的新请求看到退回重交，仍须恢复待办。
        val returned = item.copy(fetchedAt = confirmed.fetchedAt + 1)
        assertEquals(returned, LmsDueStore.save(listOf(returned), account).last())
    }

    @Test
    fun confirmingAgainRepairsAPartialInboxWrite() = withSubmissionStore { root, account ->
        val item = due(deadline = Instant.now().plusSeconds(3600).toString())
        LmsDueStore.save(listOf(item), account)
        val target = root.resolve("${InboxStore.accountStoreName(account)}.properties")
        assertTrue(target.delete())
        assertTrue(target.mkdir())
        kotlin.test.assertFailsWith<java.io.IOException> { LmsDueStore.confirmSubmitted(account, 1, 1) }
        assertTrue(LmsDueStore.load(account).single().submitted)
        assertEquals(item.title, InboxStore.load(account).todos.getValue(InboxCategories.LMS).single().title)
        assertTrue(target.delete())
        LmsDueStore.confirmSubmitted(account, 1, 1)
        assertTrue(InboxStore.load(account).todos[InboxCategories.LMS].isNullOrEmpty())
    }

    @Test
    fun 有没交的作业才重查_新布置或改了截止才算有变化() = withSubmissionStore { _, account ->
        LmsDueCollector.resetRefreshClock()
        var asked = 0
        // 这次查询期间，学校那边的变化已经写进本机
        var found: () -> Unit = {}
        suspend fun requery() = LmsDueCollector.requeryPending(
            account,
            todos = {
                asked++
                found()
                error("学堂登不上")
            },
            ttl = kotlin.time.Duration.ZERO,
            isCurrent = { true },
        )
        runTest {
            val later = Instant.now().plusSeconds(3600).toString()
            val extended = Instant.now().plusSeconds(7200).toString()
            val earlier = Instant.now().minusSeconds(3600).toString()
            LmsDueStore.save(listOf(due(activityId = 2, deadline = later, submitted = true), due(activityId = 3, deadline = earlier)), account)
            assertEquals(false, requery())
            assertEquals(0, asked, "都交了或已截止就不打扰学堂")

            LmsDueStore.save(listOf(due(activityId = 1, deadline = later), due(activityId = 4, deadline = later)), account)
            found = { LmsDueStore.confirmSubmitted(account, 1, 1) }
            assertEquals(false, requery(), "在别处交掉一份，首页那张卡不用重取")
            found = { LmsDueStore.save(listOf(due(activityId = 4, deadline = extended)), account) }
            assertEquals(true, requery(), "截止改了")
            found = { LmsDueStore.save(listOf(due(activityId = 5, deadline = later)), account) }
            assertEquals(true, requery(), "新布置了一份")
            assertEquals(3, asked)
        }
        LmsDueCollector.resetRefreshClock()
    }

    @Test fun corruptRowsDoNotBlockSavingOrDiscardValidUnknownFields() = withSubmissionStore { _, _ ->
        val backing = keyValueStore("due-cache")
        val store = object : KeyValueStore by backing, CollectionRows.Store {
            override fun supportsRows(key: String) = key == "lms_due_items_v2"
            override fun <T> editRows(key: String, block: CollectionRows.Editor.() -> T): T = error("Unexpected edit")
        }
        val key = "lms_due_items_v2"
        val fresh = due(activityId = 7)
        for (bad in listOf("[", "{}")) {
            backing.putString(key, bad)
            assertEquals(listOf(fresh), LmsDueStore.saveTo(store, listOf(fresh), now))
        }
        val valid = AppJson.encodeToString(due(activityId = 8)).dropLast(1) + ""","future":42}"""
        backing.putString(key, """[null,{"courseId":[]},$valid]""")
        val saved = LmsDueStore.saveTo(store, listOf(fresh), now)
        assertEquals(setOf(7, 8), saved.map { it.activityId }.toSet())
        assertTrue("future" in backing.getString(key).orEmpty())
    }

    private fun withSubmissionStore(test: (java.io.File, String) -> Unit) {
        val priorRoot = keyValueStoreRootOverride
        val root = kotlin.io.path.createTempDirectory("lms-submission").toFile()
        try {
            keyValueStoreRootOverride = root
            test(root, root.name)
        } finally {
            keyValueStoreRootOverride = priorRoot
            root.deleteRecursively()
        }
    }

    @Test
    fun reminderUsesCorrectionSavedInsidePublishWindow() {
        val priorRoot = keyValueStoreRootOverride
        val root = kotlin.io.path.createTempDirectory("lms-publish").toFile()
        try {
            keyValueStoreRootOverride = root
            val account = "race"
            val stale = due(fetchedAt = 4, deadline = Instant.now().plusSeconds(3600).toString())
                .copy(deadlineNotificationAt = 1)
            val corrected = stale.copy(fetchedAt = 3, deadline = Instant.now().plusSeconds(7200).toString(), deadlineNotificationAt = 2)
            val batch = listOf(stale, stale.copy(exam = true))
            val result = LmsDueCollector.publishHomework(batch, account, { write ->
                LmsDueStore.save(listOf(corrected), account)
                write()
            }) { true }
            assertEquals(listOf(corrected.copy(fetchedAt = 4)), result)
            assertEquals(LmsDueStore.load(account).filterNot { it.exam }, result)
            // 查到已交之后，另一轮刚取回退回重交的记录，旧证据不能压掉它。
            val returned = corrected.copy(fetchedAt = 5)
            val refreshed = LmsDueCollector.publishHomework(result, account, { write ->
                LmsDueStore.save(listOf(returned), account)
                write()
            }, completed = result.toSet()) { true }
            assertEquals(listOf(returned), refreshed)
            assertTrue(LmsDueCollector.publishHomework(batch, account, { }) { true }.isEmpty())
            assertTrue(LmsDueCollector.publishHomework(batch, account, { it() }) { false }.isEmpty())
        } finally {
            keyValueStoreRootOverride = priorRoot
            root.deleteRecursively()
        }
    }

    @Test
    fun incompletePublicationRetriesUntilBothStoresAreUpdated() = runTest {
        val priorRoot = keyValueStoreRootOverride
        val root = kotlin.io.path.createTempDirectory("lms-home-publish").toFile()
        try {
            keyValueStoreRootOverride = root
            val account = root.name
            val item = due(deadline = Instant.now().plusSeconds(3600).toString())
            suspend fun refresh() = assertNotNull(loadLmsHome(
                { listOf(LmsCourseSummary(id = 1, name = "课程")) }, { emptyList() }, { true },
            ) {
                LmsDueCollector.publishHomework(listOf(item), account, { it() }) { true }
            })
            // 先打开存储再用目录挡住原子替换，模拟两次写入分别失败。
            for (name in listOf("lms_due" + AccountContext.suffixFor(account), InboxStore.accountStoreName(account))) {
                keyValueStore(name)
                val target = root.resolve("$name.properties")
                assertTrue(target.mkdir())
                val stat = refresh()
                assertTrue(stat.needsRetry)
                assertEquals("待办未同步", stat.detail)
                assertTrue(InboxStore.load(account).todos[InboxCategories.LMS].isNullOrEmpty())
                assertTrue(target.delete())
            }
            assertEquals(listOf(item), LmsDueStore.load(account))
            assertEquals(false, refresh().needsRetry)
            assertEquals(item.title, InboxStore.load(account).todos.getValue(InboxCategories.LMS).single().title)
        } finally {
            keyValueStoreRootOverride = priorRoot
            root.deleteRecursively()
        }
    }

    @Test
    fun legacyRewriteCannotStripDeadlineSource() {
        val priorRoot = keyValueStoreRootOverride
        val root = kotlin.io.path.createTempDirectory("lms-due-upgrade").toFile()
        try {
            keyValueStoreRootOverride = root
            val account = "upgrade"
            val store = keyValueStore("lms_due" + AccountContext.suffixFor(account))
            val legacy = due(deadline = "", fetchedAt = 1)
            store.putString(LmsDueStore.KEY, AppJson.encodeToString(listOf(legacy)))
            assertEquals(listOf(legacy), LmsDueStore.load(account))
            val fallback = due(deadline = Instant.now().plusSeconds(3600).toString(), fetchedAt = 2)
                .copy(deadlineNotificationAt = 42)
            LmsDueStore.save(listOf(fallback), account)
            val downgraded = fallback.copy(fetchedAt = 3, deadlineNotificationAt = null)
            store.putString(LmsDueStore.KEY, AppJson.encodeToString(listOf(downgraded)))
            assertEquals(listOf(fallback), LmsDueStore.load(account))
        } finally {
            keyValueStoreRootOverride = priorRoot
            root.deleteRecursively()
        }
    }
}
