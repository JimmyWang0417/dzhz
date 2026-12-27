package com.xjtu.toolbox.home

import androidx.compose.runtime.snapshots.Snapshot
import com.xjtu.toolbox.attendance.AttendanceWaterRecord
import com.xjtu.toolbox.attendance.CourseAttendanceStat
import com.xjtu.toolbox.attendance.WaterType
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.InboxData
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.judge.JudgeStatus
import com.xjtu.toolbox.jwapp.JwappScoreCache
import com.xjtu.toolbox.jwapp.ScoreItem
import com.xjtu.toolbox.jwapp.StoreJwappScoreCache
import com.xjtu.toolbox.jwapp.TermScore
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.KeyValueScheduleCacheStore
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.util.beijingEpochMs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class HomeAcademicPreviewTest {
    private val owner = "academic-preview-owner"
    private val term = "2025-2026-2"
    private var tick = beijingEpochMs("2026-03-08 23:59:00")
    private val fixture = keyValueStore("academic-preview-fixture")
    private val store = KeyValueScheduleCacheStore(fixture) { tick }
    private val scores = StoreJwappScoreCache(store)
    private val grades = listOf(TermScore(term, "春季", listOf(ScoreItem(courseName = "数学", score = "85"))))
    private val attendance = AttendanceWaterRecord(termString = term, date = "2026-03-02", courseName = "数学", status = WaterType.NORMAL)
    private val weekly = listOf(CourseAttendanceStat("数学", "", 1, 0, 0, 0, 0, 1))

    @BeforeTest @AfterTest fun clear() {
        // JVM 键枚举隐藏时间戳。直接清空本测试专用的分区，避免上一用例的课表或课纲残留。
        fixture.clear()
        HomeRefreshState.clearAccount(owner)
        InboxStore.clearAccount(owner)
    }

    @Test fun judgePreviewUsesOnlyFreshVisibleTodosWithoutGuessingTotalsOrCopyingText() {
        JudgeStatus.publishTodo(2, owner)
        val data = InboxStore.load(owner)
        val category = InboxCategories.JUDGE
        val todo = data.todos.getValue(category).single().copy(time = tick, title = "不可复制", body = "个人信息")
        val inbox = data.copy(todos = mapOf(category to listOf(todo)))
        val preview = assertNotNull(cachedJudgeHome(inbox, tick))
        assertEquals(HomeStat("有课程待评", "上次查询 · 3月8日"), preview.stat)
        assertEquals(tick + JudgeStatus.TTL_MS - 1, preview.validThrough)
        assertNull(cachedJudgeHome(inbox, tick - 1))
        assertNull(cachedJudgeHome(inbox, preview.validThrough + 1))
        assertNull(cachedJudgeHome(inbox.copy(ignored = setOf(todo.id)), tick))
        assertNull(cachedJudgeHome(inbox.copy(off = setOf(category)), tick))
        assertNull(cachedJudgeHome(inbox.copy(todos = emptyMap()), tick))
    }

    @Test fun judgePreviewIsAccountBoundReadOnlyAndCannotDelayOrOverrideLiveResults() = runTest {
        JudgeStatus.publishTodo(2, owner)
        val before = InboxStore.load(owner)
        tick = before.todos.getValue(InboxCategories.JUDGE).single().time
        val version = store.revision.value
        var online = false
        var queries = 0
        val feed = HomeFeed(HomeFeedSpec.JUDGE) { queries++; null }
        val id = feed.route.id
        val state = HomeRefreshState(owner, clock = { tick }, learningCache = store)
        val round = PublicHomeRound(listOf(feed), { true }, { online }, { tick }, state)
        val other = HomeRefreshState("academic-preview-other", clock = { tick }, learningCache = store)
        other.restorePublic(listOf(feed))
        assertNull(other.stats[id])
        round.refresh(false)
        assertEquals("有课程待评", round.stats[id]?.value)
        assertEquals(before, InboxStore.load(owner))
        assertEquals(0, queries)
        assertEquals(version, store.revision.value)
        assertNull(state.last(id))
        assertEquals(0L, HomeRefreshState.visitCache(owner, false))
        JudgeStatus.publishTodo(0, owner)
        round.refresh(false)
        assertNull(round.stats[id])
        JudgeStatus.publishTodo(1, owner)
        tick = InboxStore.load(owner).todos.getValue(InboxCategories.JUDGE).single().time
        round.refresh(false)
        assertNotNull(round.stats[id])
        online = true
        round.refresh(false)
        assertEquals(1, queries)
        online = false
        round.refresh(false, feed.route)
        assertNull(round.stats[id])
    }

    @Test fun gradeNoticeUsesUnreadVisibilityAndNeverCopiesTheCourseOrInfersCounts() {
        fun gradeNotice(data: InboxData, now: Long) = cachedAcademicNotice(AppRoute.JwappScore.id, data, now)
        val news = OwnInbox.grade(2, 70, listOf("数学", "英语")).copy(time = tick)
        val inbox = InboxData(messages = listOf(news))
        val preview = assertNotNull(gradeNotice(inbox, tick))
        assertEquals(HomeStat("有新成绩提醒", "收纳未读 · 3月8日"), preview.stat)
        assertEquals(tick + MobileHomeSummaries.PUSHED_TTL_MS, preview.validThrough)
        assertNull(gradeNotice(inbox, preview.validThrough + 1))
        assertNull(gradeNotice(inbox, tick - 1))
        assertNull(gradeNotice(inbox.copy(readAt = mapOf(news.id to tick)), tick))
        assertNull(gradeNotice(inbox.copy(off = setOf(news.category)), tick))
        assertNull(gradeNotice(inbox.copy(cleared = setOf(news.id)), tick))
        assertNull(gradeNotice(inbox.copy(bubbled = setOf(news.id)), tick))
        assertNull(gradeNotice(InboxData(messages = listOf(news.copy(route = "other"))), tick))
        val short = InboxData(messages = listOf(news.copy(expiresAt = tick + 10)))
        assertEquals(tick + 9, gradeNotice(short, tick)?.validThrough)
        assertNull(gradeNotice(short, tick + 10))
    }

    @Test fun gradeNoticeIsAccountBoundAndReadOnlyAndYieldsToGrades() = runTest {
        val news = OwnInbox.grade(1, 55)
        InboxStore.post(news, owner)
        tick = news.time
        val before = InboxStore.load(owner)
        val version = store.revision.value
        val feed = HomeFeed(HomeFeedSpec.SCORES) { fail("offline") }
        val id = feed.route.id
        fun state(account: String) = HomeRefreshState(account, clock = { tick }, learningCache = store)
        val active = state(owner)
        val other = state("academic-preview-other")
        other.restorePublic(listOf(feed))
        assertNull(other.stats[id])
        active.restorePublic(listOf(feed))
        assertEquals("有新成绩提醒", active.stats[id]?.value)
        assertNull(active.last(id))
        assertEquals(before, InboxStore.load(owner))
        assertEquals(version, store.revision.value)
        assertEquals(0L, HomeRefreshState.visitCache(owner, false))
        InboxStore.markRead(listOf(news.id), owner)
        assertNull(active.stats[id])
        active.restorePublic(listOf(feed))
        assertNull(active.stats[id])
        InboxStore.post(OwnInbox.grade(1, 56).copy(time = tick), owner)
        active.restorePublic(listOf(feed))
        assertNotNull(active.stats[id])
        scores.write(grades)
        active.restorePublic(listOf(feed))
        assertEquals(scoreHomeStat(grades, null), active.stats[id])
        active.complete(feed, null, tick)
        active.restorePublic(listOf(feed))
        assertNull(active.stats[id])
    }

    @Test fun firstGradeNoticeAfterEmptyRestoreDoesNotRequireAnotherNetworkRound() = runTest {
        val news = OwnInbox.grade(1, 10)
        tick = news.time
        val feed = HomeFeed(HomeFeedSpec.SCORES) { fail("network") }
        var published: CompletableDeferred<Unit>? = null
        val state = HomeRefreshState(owner, publishIfCurrent = { commit ->
            commit()
            published?.complete(Unit)
        }, clock = { tick }, learningCache = store)
        state.restorePublic(listOf(feed))
        assertNull(state.stats[feed.route.id])
        val observer = launch(start = CoroutineStart.UNDISPATCHED) { state.observeAcademicNotices() }
        try {
            suspend fun change(edit: () -> Unit) {
                val next = CompletableDeferred<Unit>()
                published = next
                edit()
                Snapshot.sendApplyNotifications()
                next.await()
            }
            change { InboxStore.post(news, owner) }
            assertEquals("有新成绩提醒", state.stats[feed.route.id]?.value)
            change { InboxStore.markRead(listOf(news.id), owner) }
            assertNull(state.stats[feed.route.id])
            change { InboxStore.post(OwnInbox.grade(2, 12).copy(time = tick), owner) }
            assertEquals("有新成绩提醒", state.stats[feed.route.id]?.value)
            assertNull(state.last(feed.route.id))
        } finally { observer.cancelAndJoin() }
    }

    @Test fun gradeQueryFailureKeepsUnreadNoticeUntilConfirmedEmpty() = runTest {
        val news = OwnInbox.grade(1, 10)
        tick = news.time
        InboxStore.post(news, owner)
        val state = HomeRefreshState(owner, clock = { tick }, learningCache = store)
        var calls = 0
        val feed = HomeFeed(HomeFeedSpec.SCORES) {
            loadScoreHome(
                grades = { if (++calls == 1) error("retry") else emptyList() },
                currentTerm = { fail("no grades") }, cachedTerm = { fail("no grades") },
            ).publish(owner)
        }
        val round = PublicHomeRound(listOf(feed), { true }, { true }, { tick }, state)
        round.refresh(false)
        assertEquals("有新成绩提醒", round.stats[feed.route.id]?.value)
        tick += HomeRefreshPolicy.FAILURE_RETRY_MS
        round.refresh(false)
        assertEquals(2, calls)
        assertNull(round.stats[feed.route.id])
        assertTrue(InboxStore.load(owner).readAt.isEmpty())
    }

    @Test fun gradesUseTheCurrentTermWithoutRenewingOrDroppingTheSource() = runTest {
        scores.write(grades)
        ScheduleCache.writeCurrentTerm(store, term)
        val version = store.revision.value
        assertEquals(scoreHomeStat(grades, term), cachedScoreHome(store) { tick }?.stat)
        assertEquals(version, store.revision.value)
        ScheduleCache.writeCurrentTerm(store, "2026-2027-1")
        assertEquals("本学期成绩未出", cachedScoreHome(store) { tick }?.stat?.detail)
        tick += JwappScoreCache.DEFAULT_TTL_MS + 1
        assertNull(cachedScoreHome(store) { tick })
        assertEquals(grades, scores.read(Long.MAX_VALUE))
    }

    @Test fun attendanceNoticeUsesTheShorterOfCampusWeekAndSourceExpiry() {
        val id = AppRoute.Attendance.id
        val warning = OwnInbox.attendance("不可展示的课程名称").copy(time = tick)
        val inbox = InboxData(messages = listOf(warning))
        val preview = assertNotNull(cachedAcademicNotice(id, inbox, tick))
        assertEquals(HomeStat("有考勤提醒", "收纳未读 · 3月8日"), preview.stat)
        assertEquals(beijingEpochMs("2026-03-09 00:00:00") - 1, preview.validThrough)
        assertNull(cachedAcademicNotice(id, inbox, preview.validThrough + 1))
        assertNull(cachedAcademicNotice(id, inbox.copy(off = setOf(warning.category)), tick))
        assertNull(cachedAcademicNotice(id, inbox.copy(cleared = setOf(warning.id)), tick))
        assertNull(cachedAcademicNotice(AppRoute.JwappScore.id, inbox, tick))
        val monday = preview.validThrough + 1
        val next = InboxData(messages = listOf(warning.copy(time = monday)))
        val expiry = monday + HomeFeedSpec.ATTENDANCE.ttlMs
        assertEquals(expiry - 1, cachedAcademicNotice(id, next, monday)?.validThrough)
        assertNull(cachedAcademicNotice(id, next, expiry))
    }

    @Test fun attendanceNoticeRequiresTheOwnerAndYieldsToCompleteStatistics() = runTest {
        val warning = OwnInbox.attendance("课程名称")
        tick = warning.time
        InboxStore.post(warning, owner)
        val before = InboxStore.load(owner)
        val feeds = listOf(HomeFeed(HomeFeedSpec.ATTENDANCE) { fail("offline") })
        val id = AppRoute.Attendance.id
        val state = HomeRefreshState(owner, clock = { tick }, learningCache = store, cachedAttendance = { _, now ->
            CachedHomeStat(attendanceHomeStat(weekly), now + 500)
        })
        val other = HomeRefreshState("academic-preview-other", clock = { tick }, learningCache = store)
        other.restorePublic(feeds)
        assertNull(other.stats[id])
        state.restorePublic(feeds)
        assertEquals("有考勤提醒", state.stats[id]?.value)
        assertNull(state.last(id))
        assertEquals(before, InboxStore.load(owner))
        ScheduleCache.writeCurrentTerm(store, term)
        state.restorePublic(feeds)
        assertEquals(attendanceHomeStat(weekly), state.stats[id])
        InboxStore.markRead(listOf(warning.id), owner)
        assertEquals(attendanceHomeStat(weekly), state.stats[id])
        val cold = HomeRefreshState(owner, clock = { tick }, learningCache = store)
        cold.restorePublic(feeds)
        assertNull(cold.stats[id])
    }

    @Test fun attendanceUsesOnlyCurrentWeekAndExpiresAtCampusMonday() = runTest {
        val rows = listOf(attendance.copy(date = "2026-03-01"), attendance, attendance.copy(date = "2026-03-09"))
        val result = cachedAttendanceHome(term, tick, tick, tick, 7_200_000, rows) {
            assertEquals(listOf(attendance), it)
            weekly
        }
        assertEquals(attendanceHomeStat(weekly), result?.stat)
        assertEquals(beijingEpochMs("2026-03-09 00:00:00") - 1, result?.validThrough)
    }

    @Test fun mergedAttendanceKeepsTheFullWeeksRateWithoutRenewingTheFullScan() = runTest {
        val scan = beijingEpochMs("2026-03-05 10:00:00")
        val correction = beijingEpochMs("2026-03-05 10:30:00")
        val ttl = 7_200_000L
        val merged = listOf(attendance.copy(date = "2026-03-05", status = WaterType.LATE), attendance)
        val stats = listOf(weekly.single().copy(lateCount = 1, total = 2))
        val preview = assertNotNull(cachedAttendanceHome(term, correction, scan, correction, ttl, merged) {
            assertEquals(merged, it)
            stats
        })
        assertEquals(attendanceHomeStat(stats), preview.stat)
        assertEquals("50%", preview.stat.value)
        assertEquals(scan + ttl, preview.validThrough)
        assertNull(cachedAttendanceHome(term, scan + ttl + 1, scan, correction, ttl, merged) {
            fail("incremental data must not renew the full scan")
        })
        val monday = beijingEpochMs("2026-03-09 00:01:00")
        assertNull(cachedAttendanceHome(term, monday, tick, monday, ttl, listOf(attendance.copy(date = "2026-03-09"))) {
            fail("last week's scan cannot establish this week's total")
        })
    }

    @Test fun incompleteStaleOrUnknownAttendanceNeverClaimsNoAttendance() = runTest {
        suspend fun check(full: Long = tick, fetched: Long = tick, record: AttendanceWaterRecord = attendance) {
            assertNull(cachedAttendanceHome(term, tick, full, fetched, 1000, listOf(record)) { fail("invalid sample") })
        }
        check(full = 0)
        check(full = tick - 1001)
        check(fetched = tick - 1)
        check(fetched = tick + 1)
        check(tick - 1001, tick - 1001)
        check(tick + 1, tick + 1)
        check(record = attendance.copy(termString = "other"))
        check(record = attendance.copy(date = "2026-03-01"))
        check(record = attendance.copy(status = WaterType.UNKNOWN))
    }

    @Test fun previewsNeverPersistOrBlockLiveReadsAndCannotReviveAfterAnEmptyResult() = runTest {
        ScheduleCache.writeCurrentTerm(store, term)
        scores.write(grades)
        val version = store.revision.value
        var online = false
        val reads = mutableListOf<String>()
        val feeds = listOf(HomeFeedSpec.ATTENDANCE, HomeFeedSpec.SCORES).map { spec ->
            HomeFeed(spec) { reads += spec.route.id; null }
        }
        val saved = HomeRefreshState(owner, clock = { tick })
        feeds.forEach { saved.mark(it.route.id, tick) }
        val state = HomeRefreshState(owner, clock = { tick }, learningCache = store, cachedAttendance = { code, now ->
            assertEquals(term, code)
            CachedHomeStat(attendanceHomeStat(weekly), now + 500)
        })
        val round = PublicHomeRound(feeds, { true }, { online }, { tick }, state)
        round.refresh(false)
        assertTrue(reads.isEmpty())
        assertEquals(scoreHomeStat(grades, term), round.stats[AppRoute.JwappScore.id])
        assertEquals(attendanceHomeStat(weekly), round.stats[AppRoute.Attendance.id])
        assertEquals(0L, HomeRefreshState.visitCache(owner, false))
        assertEquals(version, store.revision.value)
        online = true
        round.refresh(false)
        assertEquals(feeds.map { it.route.id }, reads)
        online = false
        round.refresh(false)
        assertTrue(round.stats.isEmpty())
    }

    @Test fun attendanceCanRecoverAfterTermRestoreAndReloadOnlyOnDetailReturn() = runTest {
        var reads = 0
        var available = true
        val state = HomeRefreshState(owner, clock = { tick }, learningCache = store, cachedAttendance = { code, now ->
            assertEquals(term, code)
            reads++
            if (available) CachedHomeStat(attendanceHomeStat(weekly), now + 500) else null
        })
        val feed = HomeFeed(HomeFeedSpec.ATTENDANCE) { error("network") }
        val round = PublicHomeRound(listOf(feed), { true }, { false }, { tick }, state)
        round.refresh(false)
        assertEquals(0, reads)
        assertTrue(round.stats.isEmpty())
        ScheduleCache.writeCurrentTerm(store, term)
        round.refresh(false)
        assertEquals(attendanceHomeStat(weekly), round.stats[feed.route.id])
        round.refresh(false)
        assertEquals(1, reads)
        available = false
        round.refresh(false, feed.route)
        assertEquals(2, reads)
        assertTrue(round.stats.isEmpty())
        assertNull(state.last(feed.route.id))
    }

    @Test fun newerPushedSummariesBeatAnInFlightPreview() {
        val recent = HomeStat("实时结果")
        val routes = listOf(AppRoute.Attendance, AppRoute.JwappScore, AppRoute.Lms())
        routes.forEach { MobileHomeSummaries.publish(store, it, recent) }
        val stats = MobileHomeSummaries.dashboard(
            store, null, null, emptyList(), emptyList(), null, emptyMap(),
            com.xjtu.toolbox.util.campusDateTimeOf(tick), routes.associate { it.id to HomeStat("缓存") }, games = null,
        )
        routes.forEach { assertEquals(recent, stats[it.id]) }
    }

    @Test fun staleOwnerCancellationAndClearCannotLeakOrReviveData() = runTest {
        ScheduleCache.writeCurrentTerm(store, term)
        scores.write(grades)
        val feeds = listOf(HomeFeed(HomeFeedSpec.SCORES) { error("network") })
        val stale = HomeRefreshState(owner, publishIfCurrent = {}, clock = { tick }, learningCache = store)
        stale.restorePublic(feeds)
        assertTrue(stale.stats.isEmpty())
        val active = HomeRefreshState(owner, clock = { tick }, learningCache = store)
        active.restorePublic(feeds)
        assertNotNull(active.stats[AppRoute.JwappScore.id])
        HomeRefreshState.visitCache(owner, true)
        assertTrue(active.stats.isEmpty())
        active.restorePublic(feeds)
        assertTrue(active.stats.isEmpty())
        val cancelled = HomeRefreshState(owner, clock = { tick }, learningCache = store,
            cachedAttendance = { _, _ -> throw CancellationException() })
        assertFailsWith<CancellationException> {
            cancelled.restorePublic(listOf(HomeFeed(HomeFeedSpec.ATTENDANCE) { error("network") }))
        }
        Unit
    }
}
