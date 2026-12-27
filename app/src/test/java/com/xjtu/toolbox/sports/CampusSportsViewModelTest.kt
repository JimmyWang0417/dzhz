package com.xjtu.toolbox.sports

import android.app.Application
import android.os.Looper
import com.xjtu.toolbox.fitness.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.datetime.LocalDate
import com.xjtu.toolbox.platform.BriefMessages
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class CampusSportsViewModelTest {
    private val briefs = mutableListOf<String>()
    @Before fun captureBriefs() { BriefMessages.sink = { briefs += it.text } }
    @After fun releaseBriefs() { BriefMessages.sink = null }

    private fun until(check: () -> Boolean) {
        repeat(500) {
            shadowOf(Looper.getMainLooper()).idle()
            if (check()) return
            Thread.sleep(5)
        }
        assertTrue("异步操作没有完成", check())
    }

    @Test fun switchingSectionsUsesCacheAndRefreshKeepsVisibleData() {
        val source = FakeSource()
        val vm = CampusSportsViewModel(source)
        val target = SportsDestination.Courses()
        vm.open(target)
        until { vm.state.data != null }
        val first = vm.state.data
        vm.open(SportsDestination.Run())
        until { !vm.state.loading }
        vm.back { fail("不应退出") }
        assertEquals(first, vm.state.data)
        assertEquals(1, source.courseLoads)
        source.courseWait = CompletableDeferred()
        vm.load(refresh = true)
        until { vm.state.loading }
        assertEquals(first, vm.state.data)
        source.courseWait!!.complete(Unit)
        until { !vm.state.loading }
        assertEquals(2, source.courseLoads)
    }

    @Test fun directoryEntriesAlwaysStartAtTheFirstTabAndReuseLoadedData() {
        val source = FakeSource()
        val vm = CampusSportsViewModel(source)
        vm.enter(SportsDestination.Courses(list = SportsCourseList.FAVORITES))
        assertEquals(SportsDestination.Courses(), vm.destination)
        until { vm.state.data != null }
        vm.open(SportsDestination.Courses("term", SportsCourseList.FAVORITES), replace = true)
        until { !vm.state.loading }
        vm.open(SportsDestination.Course("course", "term"))
        until { !vm.state.loading }
        vm.back { fail("详情应返回原标签") }
        assertEquals(SportsCourseList.FAVORITES, (vm.destination as SportsDestination.Courses).list)
        vm.back {}
        val firstVisit = vm.moduleVisit
        vm.enter(SportsDestination.Courses(list = SportsCourseList.AVAILABLE))
        assertEquals(SportsDestination.Courses(), vm.destination)
        assertEquals(firstVisit + 1, vm.moduleVisit)
        assertNotNull(vm.state.data)
        assertEquals(2, source.courseLoads)
        vm.back {}
        vm.enter(SportsDestination.Run(records = true))
        assertEquals(SportsDestination.Run(), vm.destination)
        until { !vm.state.loading }
    }

    @Test fun runTabsShareOneSnapshotAndRefreshAndPagingUpdateBothTabs() {
        val source = FakeSource()
        val vm = CampusSportsViewModel(source)
        vm.open(SportsDestination.Run())
        until { vm.state.data != null }
        val first = vm.state.data
        vm.open(SportsDestination.Run("term", records = true), replace = true)
        assertSame(first, vm.state.data)
        assertFalse(vm.state.loading)
        assertEquals(1, source.runLoads)
        assertEquals(1, source.recordLoads)
        vm.moreRecords()
        until { !vm.state.loading }
        vm.open(SportsDestination.Run("term"), replace = true)
        assertEquals(2, (vm.state.data as SportsPage.Run).records?.page)
        assertEquals(1, source.runLoads)
        vm.load(refresh = true)
        until { !vm.state.loading }
        vm.open(SportsDestination.Run("term", records = true), replace = true)
        assertEquals(2, source.runLoads)
        assertEquals(3, source.recordLoads)
        assertEquals(1, (vm.state.data as SportsPage.Run).records?.page)
        vm.open(SportsDestination.Run("past", records = true), replace = true)
        until { !vm.state.loading }
        assertEquals("past", (vm.state.data as SportsPage.Run).term)
        assertEquals(3, source.runLoads)
    }

    @Test fun failedRefreshKeepsCacheAndReportsFailure() {
        val source = FakeSource()
        val vm = CampusSportsViewModel(source)
        vm.open(SportsDestination.Courses())
        until { vm.state.data != null }
        val first = vm.state.data
        source.failRead = true
        vm.load(refresh = true)
        until { !vm.state.loading }
        assertEquals(first, vm.state.data)
        assertNotNull(vm.state.error)
    }

    @Test fun readStartedBeforeWriteCannotRepopulateStaleCache() {
        val source = FakeSource()
        val vm = CampusSportsViewModel(source)
        source.courseWait = CompletableDeferred()
        vm.open(SportsDestination.Courses())
        until { vm.state.loading && source.courseLoads == 1 }
        vm.open(SportsDestination.Course("course", "term"))
        until { vm.state.data is SportsPage.Course }
        vm.confirmCourse(source.detail, SportsCourseAction.FAVORITE)
        vm.submit()
        until { !vm.busy && vm.state.data is SportsPage.Course }
        source.courseWait!!.complete(Unit)
        shadowOf(Looper.getMainLooper()).idle()
        vm.back { fail("不应退出") }
        // The in-flight pre-write response is discarded, so going back loads again.
        until { vm.state.data != null }
        assertEquals(2, source.courseLoads)
    }

    @Test fun confirmationAndRepeatedClicksDoNotWriteUntilExplicitSubmit() {
        val source = FakeSource()
        val vm = CampusSportsViewModel(source)
        vm.open(SportsDestination.Course("course", "term"))
        until { vm.state.data != null }
        vm.confirmCourse(source.detail, SportsCourseAction.ENROLLMENT)
        assertEquals(0, source.writes)
        source.writeWait = CompletableDeferred()
        vm.submit("口令")
        vm.submit("口令")
        vm.dismissConfirmation()
        until { source.writes == 1 }
        assertTrue(vm.busy)
        assertNotNull(vm.confirmation)
        source.writeWait!!.complete(Unit)
        until { !vm.busy }
        assertEquals(1, source.writes)
        assertNull(vm.confirmation)
    }

    @Test fun uncertainWriteBlocksAnotherWriteUntilAffectedDetailRefresh() {
        val source = FakeSource().apply { enrolled = false }
        val vm = CampusSportsViewModel(source)
        val target = SportsDestination.Course("course", "term")
        vm.open(target)
        until { vm.state.data != null }
        source.failWrite = true
        vm.confirmCourse(source.detail, SportsCourseAction.ENROLLMENT)
        vm.submit()
        until { !vm.busy && vm.writeUncertain }
        vm.confirmReviewedWrite()
        assertTrue(vm.writeUncertain)
        vm.confirmCourse(source.detail, SportsCourseAction.ENROLLMENT)
        vm.submit()
        assertEquals(1, source.writes)
        vm.open(SportsDestination.RunRules)
        until { vm.state.data != null }
        vm.load(refresh = true)
        until { !vm.state.loading }
        assertTrue(vm.writeUncertain)
        assertFalse(vm.canConfirmWriteReview)
        vm.back {}
        vm.load(refresh = true)
        until { !vm.state.loading }
        assertTrue("An unchanged school record must not acknowledge a write", vm.writeUncertain)
        assertTrue(vm.canConfirmWriteReview)
        source.enrolled = true
        vm.load(refresh = true)
        until { !vm.state.loading }
        assertTrue("A matching read is not proof the request finished", vm.writeUncertain)
        vm.confirmReviewedWrite()
        assertFalse(vm.writeUncertain)
        assertNull(vm.confirmation)
    }

    @Test fun anotherPageCannotReviewOrResubmitWhileTheOriginalRequestIsExecuting() {
        val source = FakeSource().apply { failWrite = true; writeWait = CompletableDeferred() }
        val journal = SportsWriteJournal()
        val first = CampusSportsViewModel(source, SportsWriteStore(journal))
        val target = SportsDestination.Course("course", "term")
        first.open(target)
        until { first.state.data != null }
        first.confirmCourse(source.detail, SportsCourseAction.FAVORITE)
        first.submit()
        until { source.writes == 1 }
        val second = CampusSportsViewModel(source, SportsWriteStore(journal))
        second.open(target)
        until { second.state.data != null }
        second.load(refresh = true)
        until { !second.state.loading }
        assertFalse(second.canConfirmWriteReview)
        source.detail = source.detail.copy(favorite = !source.detail.favorite)
        second.load(refresh = true)
        until { !second.state.loading }
        assertTrue(second.writeUncertain)
        source.detail = source.detail.copy(favorite = !source.detail.favorite)
        second.confirmReviewedWrite()
        second.confirmCourse(source.detail, SportsCourseAction.FAVORITE)
        second.submit()
        assertEquals(1, source.writes)
        assertNotNull(SportsWriteStore(journal).read())
        source.writeWait!!.complete(Unit)
        until { !first.busy && first.writeUncertain }
        assertFalse(second.canConfirmWriteReview)
        second.load(refresh = true)
        until { !second.state.loading }
        assertTrue(second.canConfirmWriteReview)
        second.confirmReviewedWrite()
        assertNull(SportsWriteStore(journal).read())
        assertEquals(1, source.writes)
    }

    @Test fun anExplicitReviewOfFreshRelevantRecordsCanRecoverAnUnappliedWriteWithoutReplayingIt() {
        val source = FakeSource().apply { failWrite = true }
        val vm = CampusSportsViewModel(source)
        vm.open(SportsDestination.Course("course", "term"))
        until { vm.state.data != null }
        vm.confirmCourse(source.detail, SportsCourseAction.FAVORITE)
        vm.submit()
        until { !vm.busy && vm.writeUncertain }
        assertFalse(vm.canConfirmWriteReview)
        vm.load(refresh = true)
        until { !vm.state.loading }
        assertTrue(vm.writeUncertain)
        assertTrue(vm.canConfirmWriteReview)
        vm.confirmReviewedWrite()
        assertFalse(vm.writeUncertain)
        assertEquals(1, source.writes)
    }

    @Test fun refreshStartedBeforeUncertainWriteCannotUnlockOrLeaveLoadingStuck() {
        val source = FakeSource()
        val delayed = CompletableDeferred<Unit>()
        var hold = false
        val api = object : CampusSportsSource by source {
            override suspend fun course(id: String, termId: String): SportsCourseDetail {
                if (hold) delayed.await()
                return source.detail
            }
        }
        val vm = CampusSportsViewModel(api)
        vm.open(SportsDestination.Course("course", "term"))
        until { vm.state.data != null }
        hold = true
        vm.load(refresh = true)
        until { vm.state.loading }
        source.failWrite = true
        vm.confirmCourse(source.detail, SportsCourseAction.FAVORITE)
        vm.submit()
        until { !vm.busy && vm.writeUncertain }
        hold = false
        delayed.complete(Unit)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(vm.writeUncertain)
        assertFalse(vm.state.loading)
        source.detail = source.detail.copy(favorite = !source.detail.favorite)
        vm.load(refresh = true)
        until { !vm.state.loading }
        assertTrue(vm.writeUncertain)
        vm.confirmReviewedWrite()
        assertFalse(vm.writeUncertain)
    }

    @Test fun expiredReadsFromBeforeAWriteCannotTriggerReauthentication() {
        val source = FakeSource().apply { failWrite = true }
        val delayed = CompletableDeferred<Unit>()
        var staleRead = false
        val api = object : CampusSportsSource by source {
            override suspend fun course(id: String, termId: String): SportsCourseDetail {
                if (staleRead) {
                    delayed.await()
                    throw com.xjtu.toolbox.auth.SessionExpiredException()
                }
                return source.detail
            }
        }
        val vm = CampusSportsViewModel(api)
        vm.open(SportsDestination.Course("course", "term"))
        until { vm.state.data != null }
        staleRead = true
        vm.load(refresh = true)
        until { vm.state.loading }
        vm.confirmCourse(source.detail, SportsCourseAction.FAVORITE)
        vm.submit()
        until { !vm.busy && vm.writeUncertain }
        delayed.complete(Unit)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(vm.authExpired)
        assertTrue(vm.writeUncertain)
        assertFalse(vm.state.loading)
    }

    @Test fun aNewSessionSourceDiscardsExpiredOldPaginationAndKeepsThePendingJournal() {
        val old = FakeSource()
        val delayed = CompletableDeferred<Unit>()
        var paginationStarted = false
        val api = object : CampusSportsSource by old {
            override suspend fun runRecords(termId: String, page: Int): SportsRunRecords {
                if (page > 1) {
                    paginationStarted = true
                    delayed.await()
                    throw com.xjtu.toolbox.auth.SessionExpiredException()
                }
                return old.runRecords(termId, page)
            }
        }
        val store = SportsWriteStore().apply { save(PendingSportsWrite("favorite", "course", "term", before = "false")) }
        val vm = CampusSportsViewModel(api, store)
        vm.open(SportsDestination.Run())
        until { vm.state.data != null }
        vm.moreRecords()
        until { paginationStarted }
        val replacement = FakeSource()
        vm.updateSource(replacement)
        until { !vm.state.loading && replacement.recordLoads == 1 }
        delayed.complete(Unit)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(vm.authExpired)
        assertTrue(vm.writeUncertain)
        assertNotNull(store.read())
        vm.load(refresh = true)
        until { !vm.state.loading }
        assertEquals(2, replacement.recordLoads)
    }

    @Test fun aCorruptJournalCannotBeReleasedAfterAnUnrelatedListReview() {
        val journal = SportsWriteJournal().apply { write("corrupt synthetic journal") }
        val vm = CampusSportsViewModel(FakeSource(), SportsWriteStore(journal))
        assertTrue(vm.writeUncertain)
        assertTrue(vm.unknownWrite)
        vm.confirmReviewedWrite()
        assertTrue(vm.writeUncertain)
        vm.open(SportsDestination.RunRules)
        until { vm.state.data != null }
        vm.load(refresh = true)
        until { !vm.state.loading }
        assertFalse(vm.canConfirmWriteReview)
        vm.open(SportsDestination.Notices())
        until { vm.state.data != null }
        vm.load(refresh = true)
        until { !vm.state.loading }
        assertTrue(vm.writeUncertain)
        assertFalse(vm.canConfirmWriteReview)
        vm.confirmReviewedWrite()
        assertTrue(vm.writeUncertain)
        assertNotNull(SportsWriteStore(journal).read())
    }

    @Test fun explicitCorruptJournalRecoveryCannotReleaseAReplacementOrSendAnySchoolWrite() {
        val journal = SportsWriteJournal().apply { write("corrupt synthetic journal") }
        val source = FakeSource()
        val vm = CampusSportsViewModel(source, SportsWriteStore(journal))
        val old = requireNotNull(vm.writeReleaseCandidate)
        journal.write("replacement corrupt bytes")
        vm.confirmReviewedWrite(old, recoverUnknown = true)
        assertTrue(vm.writeUncertain)
        val replacement = requireNotNull(vm.writeReleaseCandidate)
        assertNotEquals(old, replacement)
        vm.confirmReviewedWrite(replacement, recoverUnknown = true)
        assertFalse(vm.writeUncertain)
        assertEquals(0, source.writes)
        assertNull(SportsWriteStore(journal).read())
    }

    @Test fun pendingWriteSurvivesNewPageAndStoreInstancesButIsAccountIsolated() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val account = "pending-test-${java.util.UUID.randomUUID()}"
        val source = FakeSource().apply { failWrite = true }
        val vm = CampusSportsViewModel(source, writeStore = SportsWriteStore.forAccount(context, account))
        vm.open(SportsDestination.Course("course", "term"))
        until { vm.state.data != null }
        vm.confirmCourse(source.detail, SportsCourseAction.FAVORITE)
        vm.submit()
        until { !vm.busy && vm.writeUncertain }
        val reopened = CampusSportsViewModel(source, writeStore = SportsWriteStore.forAccount(context, account))
        assertTrue(reopened.writeUncertain)
        reopened.confirmCourse(source.detail, SportsCourseAction.FAVORITE)
        assertNull(reopened.confirmation)
        assertFalse(CampusSportsViewModel(source, writeStore = SportsWriteStore.forAccount(context, "$account-other")).writeUncertain)
        reopened.open(SportsDestination.Course("course", "term"))
        until { reopened.state.data != null }
        reopened.load(refresh = true)
        until { !reopened.state.loading }
        assertTrue(reopened.writeUncertain)
        source.detail = source.detail.copy(favorite = !source.detail.favorite)
        reopened.load(refresh = true)
        until { !reopened.state.loading }
        assertTrue(reopened.writeUncertain)
        reopened.confirmReviewedWrite()
        assertFalse(reopened.writeUncertain)
        assertNull(SportsWriteStore.forAccount(context, account).read())
    }

    @Test fun reloginConsumesTheExpirySignalWithoutDiscardingPendingWrites() {
        val source = FakeSource()
        val store = SportsWriteStore().apply {
            save(PendingSportsWrite("favorite", "course", "term", before = source.detail.favorite.toString()))
        }
        var loggedIn = false
        val api = object : CampusSportsSource by source {
            override suspend fun course(id: String, termId: String): SportsCourseDetail {
                if (!loggedIn) throw com.xjtu.toolbox.auth.AuthExpiredException("校园体育")
                return source.detail
            }
        }
        val vm = CampusSportsViewModel(api, writeStore = store)
        vm.open(SportsDestination.Course("course", "term"))
        until { vm.authExpired }
        vm.consumeAuthExpiry()
        loggedIn = true
        vm.load(refresh = true)
        until { !vm.state.loading }
        assertFalse(vm.authExpired)
        assertTrue(vm.writeUncertain)
        assertNotNull(store.read())
    }

    @Test fun anotherPageClearingTheJournalIsObservedBeforeRefreshing() {
        val journal = SportsWriteJournal()
        val store = SportsWriteStore(journal)
        val pending = PendingSportsWrite("favorite", "course", "term", before = "false", attempt = "first")
        store.save(pending)
        val vm = CampusSportsViewModel(FakeSource(), SportsWriteStore(journal))
        vm.open(SportsDestination.Course("course", "term"))
        until { !vm.state.loading }
        assertTrue(vm.writeUncertain)
        assertTrue(store.clear(pending))
        vm.load(refresh = true)
        until { !vm.state.loading }
        assertFalse(vm.writeUncertain)
        assertFalse(vm.canConfirmWriteReview)
    }

    @Test fun aNewAttemptDuringReviewCannotBeAcknowledgedByAnOlderRefresh() {
        val journal = SportsWriteJournal()
        val store = SportsWriteStore(journal)
        val first = PendingSportsWrite("favorite", "course", "term", before = "false", attempt = "first")
        val next = first.copy(attempt = "next")
        store.save(first)
        var wait: CompletableDeferred<Unit>? = null
        val source = object : CampusSportsSource by FakeSource() {
            override suspend fun course(id: String, termId: String): SportsCourseDetail {
                wait?.await()
                return FakeSource().detail
            }
        }
        val vm = CampusSportsViewModel(source, SportsWriteStore(journal))
        vm.open(SportsDestination.Course("course", "term"))
        until { !vm.state.loading }
        wait = CompletableDeferred()
        vm.load(refresh = true)
        until { vm.state.loading }
        assertTrue(store.clear(first))
        store.save(next)
        wait!!.complete(Unit)
        until { !vm.state.loading }
        vm.confirmReviewedWrite()
        assertTrue(vm.writeUncertain)
        assertFalse(vm.canConfirmWriteReview)
        assertEquals(next, store.read())
    }

    @Test fun homeShortcutsRecheckSchoolMessagesWhileStandardsRemainOffline() {
        val api = object : CampusSportsSource by FakeSource() {
            override suspend fun fitnessModules() = listOf(SportsFitnessModule("graduation", "毕业分数", "", "暂未开放"))
        }
        val vm = CampusSportsViewModel(api)
        sportsHomeGroups(vm).flatMap { it.services }.first { it.title == "毕业分数" }.onOpen()
        until { !vm.busy }
        assertEquals(SportsDestination.Home, vm.destination)
        assertEquals("暂未开放", briefs.last())
        vm.enterFitnessService("评分标准", SportsDestination.Standards)
        assertEquals(SportsDestination.Standards, vm.destination)
    }

    @Test fun repeatedRecordPagesStopPaginationWithoutDuplicatingRows() {
        val source = FakeSource()
        val vm = CampusSportsViewModel(source)
        vm.open(SportsDestination.Run(records = true))
        until { vm.state.data is SportsPage.Run }
        vm.moreRecords()
        until { !vm.state.loading }
        val records = (vm.state.data as SportsPage.Run).records!!
        assertEquals(1, records.items.size)
        assertFalse(records.hasMore)
        assertEquals(2, records.page)
        assertNotNull((vm.state.data as SportsPage.Run).recordsError)
    }

    @Test fun recordFailurePreservesScoreAndReportsSeparateError() {
        val source = FakeSource()
        source.failRecords = true
        val vm = CampusSportsViewModel(source)
        vm.open(SportsDestination.Run())
        until { !vm.state.loading && vm.state.data is SportsPage.Run }
        val page = vm.state.data as SportsPage.Run
        assertNotNull(page.score)
        assertNull(page.records)
        assertNotNull(page.recordsError)
        assertNull(vm.state.error)
    }

    @Test fun scoreFailureDoesNotPreventReadingTheRecordsTab() {
        val fake = FakeSource()
        val source = object : CampusSportsSource by fake {
            override suspend fun runScore(termId: String): SportsInformation = error("成绩暂不可用")
        }
        val vm = CampusSportsViewModel(source)
        vm.open(SportsDestination.Run())
        until { !vm.state.loading }
        val page = vm.state.data as SportsPage.Run
        assertNull(page.score)
        assertNotNull(page.scoreError)
        assertNotNull(page.records)
        assertNull(page.recordsError)
        vm.open(SportsDestination.Run("term", records = true), replace = true)
        assertSame(page, vm.state.data)
        assertEquals(1, fake.recordLoads)
    }

    @Test fun failedScoreRefreshPreservesTheWholeSnapshotUntilRecovery() {
        var failScore = false
        val fake = FakeSource()
        val source = object : CampusSportsSource by fake {
            override suspend fun runScore(termId: String): SportsInformation {
                if (failScore) error("成绩暂不可用")
                return SportsInformation("乐跑成绩", emptyList(), SportsRunCounts(1, 0))
            }
        }
        val vm = CampusSportsViewModel(source)
        vm.open(SportsDestination.Run())
        until { !vm.state.loading }
        val first = vm.state.data as SportsPage.Run
        failScore = true
        vm.load(refresh = true)
        until { !vm.state.loading }
        val stale = vm.state.data as SportsPage.Run
        assertSame(first.score, stale.score)
        assertSame(first.records, stale.records)
        assertNotNull(stale.scoreError)
        assertTrue(briefs.isEmpty())
        failScore = false
        vm.open(SportsDestination.Run("term", records = true), replace = true)
        vm.load(refresh = true)
        until { !vm.state.loading }
        assertNull((vm.state.data as SportsPage.Run).scoreError)
        assertEquals("已刷新学校数据", briefs.last())
    }

    /** 打开先显示上次的；成绩没更新到就还是上次那份，时间也留着，重试再失败也一样。 */
    @Test fun aPartialUpdateKeepsTheSavedRunAndItsTime() {
        val pages = com.xjtu.toolbox.cache.SavedPages(MemoryCache())
        var failScore = false
        val source = object : CampusSportsSource by FakeSource() {
            override suspend fun runScore(termId: String): SportsInformation {
                if (failScore) error("成绩暂不可用")
                return SportsInformation("乐跑成绩", emptyList(), SportsRunCounts(1, 0))
            }
        }
        val first = CampusSportsViewModel(source, savedPages = pages)
        first.open(SportsDestination.Run())
        until { !first.state.loading && kotlinx.coroutines.runBlocking { pages.read<kotlinx.serialization.json.JsonElement>("sports_run") } != null }
        failScore = true
        val vm = CampusSportsViewModel(source, savedPages = pages)
        vm.open(SportsDestination.Run())
        repeat(2) {
            until { !vm.state.loading }
            val page = vm.state.data as SportsPage.Run
            assertNotNull(page.score)
            assertNotNull(page.records)
            assertNotNull(page.scoreError)
            assertNotNull(vm.state.savedAt)
            vm.load(refresh = true)
        }
        until { !vm.state.loading }
        failScore = false
        vm.load(refresh = true)
        until { !vm.state.loading }
        assertNull(vm.state.savedAt)
    }

    private class MemoryCache : com.xjtu.toolbox.schedule.ScheduleCacheStore {
        private val values = java.util.concurrent.ConcurrentHashMap<String, String>()
        override fun readJson(key: String, ttlMs: Long) = values[key]
        override fun writeJson(key: String, json: String) { values[key] = json }
        override fun readJsonStale(key: String) = values[key]
        override fun dropJson(key: String) { values.remove(key) }
        override fun ageMsOfJson(key: String): Long? = if (values.containsKey(key)) 60_000L else null
    }

    @Test fun failedScoreRefreshStillUsesTheNewSuccessfulCalendarStart() {
        var failScore = false
        var termStart = LocalDate(2026, 9, 7)
        val source = object : CampusSportsSource by FakeSource() {
            override suspend fun runScore(termId: String): SportsInformation {
                if (failScore) error("成绩暂不可用")
                return SportsInformation("乐跑成绩", emptyList(), SportsRunCounts(1, 0))
            }
        }
        val vm = CampusSportsViewModel(source, termStart = { termStart })
        vm.open(SportsDestination.Run())
        until { !vm.state.loading && vm.state.data is SportsPage.Run }
        val first = vm.state.data as SportsPage.Run
        failScore = true
        termStart = LocalDate(2026, 9, 14)
        vm.load(refresh = true)
        until { !vm.state.loading }
        val stale = vm.state.data as SportsPage.Run
        assertSame(first.score, stale.score)
        assertSame(first.records, stale.records)
        assertEquals(termStart, stale.start)
        assertNull(stale.calendarError)
        assertNotNull(stale.scoreError)
    }

    @Test fun partialRecordsRemainVisibleWhenTheNextRefreshAlsoFails() {
        var failScore = true
        val fake = FakeSource()
        val source = object : CampusSportsSource by fake {
            override suspend fun runScore(termId: String): SportsInformation {
                if (failScore) error("成绩暂不可用")
                return SportsInformation("乐跑成绩", emptyList())
            }
        }
        val vm = CampusSportsViewModel(source)
        vm.open(SportsDestination.Run())
        until { !vm.state.loading }
        val first = vm.state.data as SportsPage.Run
        failScore = false
        fake.failRecords = true
        vm.load(refresh = true)
        until { !vm.state.loading }
        val stale = vm.state.data as SportsPage.Run
        assertSame(first.records, stale.records)
        assertNotNull(stale.scoreError)
        assertNotNull(stale.recordsError)
    }

    @Test fun aPartialOldSnapshotCannotHideNewlyRecoveredRecords() {
        val fake = FakeSource().apply { failRecords = true }
        var failScore = false
        val source = object : CampusSportsSource by fake {
            override suspend fun runScore(termId: String): SportsInformation {
                if (failScore) error("成绩暂不可用")
                return SportsInformation("乐跑成绩", emptyList(), SportsRunCounts(1, 0))
            }
        }
        val vm = CampusSportsViewModel(source)
        vm.open(SportsDestination.Run())
        until { !vm.state.loading }
        assertNull((vm.state.data as SportsPage.Run).records)
        fake.failRecords = false
        failScore = true
        vm.load(refresh = true)
        until { !vm.state.loading }
        val recovered = vm.state.data as SportsPage.Run
        assertNotNull(recovered.records)
        assertNull(recovered.recordsError)
        assertNull("Old score must not be paired with newer records", recovered.score)
        assertNotNull(recovered.scoreError)
    }

    @Test fun failedRecordRefreshKeepsTheSameTermSnapshotAndCanRecoverFromEitherTab() {
        val fake = FakeSource()
        var scoreCount = 1
        val source = object : CampusSportsSource by fake {
            override suspend fun runScore(termId: String) =
                SportsInformation("乐跑成绩", emptyList(), SportsRunCounts(scoreCount, 0))
        }
        val vm = CampusSportsViewModel(source)
        vm.open(SportsDestination.Courses())
        until { !vm.state.loading && vm.state.data is SportsPage.Courses }
        val courses = vm.state.data
        vm.open(SportsDestination.Run())
        until { !vm.state.loading && vm.state.data is SportsPage.Run }
        val first = vm.state.data as SportsPage.Run
        fake.failRecords = true
        scoreCount = 2
        vm.load(refresh = true)
        until { !vm.state.loading }
        val failed = vm.state.data as SportsPage.Run
        assertSame(first.records, failed.records)
        assertSame(first.score, failed.score)
        assertNotNull(failed.recordsError)
        assertTrue(briefs.isEmpty())
        assertSame(courses, vm.stateFor(SportsDestination.Courses()).data)
        vm.open(SportsDestination.Run("term", records = true), replace = true)
        assertSame(failed, vm.state.data)
        fake.failRecords = false
        vm.load(refresh = true)
        until { !vm.state.loading }
        val recovered = vm.state.data as SportsPage.Run
        assertEquals(2, recovered.score?.runCounts?.normal)
        assertNull(recovered.recordsError)
        vm.open(SportsDestination.Run("term"), replace = true)
        assertSame(recovered, vm.state.data)
    }

    @Test fun failedRecordLoadForAnotherTermDoesNotReuseThePreviousTermSnapshot() {
        val source = FakeSource()
        val vm = CampusSportsViewModel(source)
        vm.open(SportsDestination.Run())
        until { !vm.state.loading && vm.state.data is SportsPage.Run }
        source.failRecords = true
        vm.open(SportsDestination.Run("past"), replace = true)
        until { !vm.state.loading }
        val page = vm.state.data as SportsPage.Run
        assertEquals("past", page.term)
        assertNull(page.records)
        assertNotNull(page.recordsError)
    }

    @Test fun emptyRecordRefreshWithNonzeroScorePreservesTheLastSnapshot() {
        var empty = false
        val source = object : CampusSportsSource by FakeSource() {
            override suspend fun runScore(termId: String) =
                SportsInformation("乐跑成绩", emptyList(), SportsRunCounts(1, 0))
            override suspend fun runRecords(termId: String, page: Int) = SportsRunRecords(emptyList(),
                if (empty) emptyList() else listOf(SportsRunRecord("a", "", "", emptyList(), SportsRunKind.A,
                    dayLabel = "2026-09-07", count = 1, detailAvailable = false)), 1, false)
        }
        val vm = CampusSportsViewModel(source)
        vm.open(SportsDestination.Run())
        until { !vm.state.loading && vm.state.data is SportsPage.Run }
        val first = vm.state.data as SportsPage.Run
        empty = true
        vm.load(refresh = true)
        until { !vm.state.loading }
        val failed = vm.state.data as SportsPage.Run
        assertSame(first.records, failed.records)
        assertTrue(failed.recordsError.orEmpty().contains("未返回明细"))
    }

    @Test fun defaultTermRolloverDoesNotReuseTheOldTermOnRecordFailure() {
        val fake = FakeSource()
        var current = "term"
        val source = object : CampusSportsSource by fake {
            override suspend fun runTerms(records: Boolean) = listOf(SportsTerm(current, "测试学期", true))
        }
        val vm = CampusSportsViewModel(source)
        vm.open(SportsDestination.Run())
        until { !vm.state.loading && vm.state.data is SportsPage.Run }
        current = "new-term"
        fake.failRecords = true
        vm.load(refresh = true)
        until { !vm.state.loading }
        val page = vm.state.data as SportsPage.Run
        assertEquals("new-term", page.term)
        assertNull(page.records)
        assertNotNull(page.recordsError)
    }

    @Test fun nativeStandardsDoNotRequireSchoolRequests() {
        var reads = 0
        val source = object : CampusSportsSource by FakeSource() {
            override suspend fun fitnessModules(): List<SportsFitnessModule> {
                reads++
                error("Offline")
            }
        }
        val vm = CampusSportsViewModel(source)
        vm.open(SportsDestination.Standards)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, reads)
        assertFalse(vm.state.loading)
        assertNull(vm.state.error)
    }

    internal class FakeSource : CampusSportsSource {
        override suspend fun fitnessModules() = emptyList<SportsFitnessModule>()
        override suspend fun fitnessNotices(page: Int) = emptyList<SportsFitnessRecord>()
        override suspend fun fitnessNotice(id: String) = SportsFitnessDocument(SportsInformation("公告", emptyList()))
        override suspend fun graduationScore() = SportsInformation("毕业分数", emptyList())
        override suspend fun fitnessQrCode() = "test-student"
        override suspend fun fitnessItem(year: String, item: Int) = SportsInformation("分项", emptyList())
        override suspend fun fitnessModuleUrl(module: SportsFitnessModule) = error("Unexpected call")
        var courseLoads = 0
        var enrolled = true
        var runLoads = 0
        var recordLoads = 0
        var writes = 0
        var failRead = false
        var failWrite = false
        var failRecords = false
        var courseWait: CompletableDeferred<Unit>? = null
        var writeWait: CompletableDeferred<Unit>? = null
        private val course = SportsCourse("course", "篮球", "", "", "", "")
        var detail = SportsCourseDetail(course, "term", emptyList(), "加入课程", "确认加入", "221", true, true, false, true)
        override suspend fun courses(termId: String, list: SportsCourseList): SportsCourses {
            courseLoads++
            courseWait?.await()
            if (failRead) error("网络异常")
            return SportsCourses(listOf(SportsTerm("term", "当前学期", true)), "term", if (enrolled) listOf(course) else emptyList())
        }
        override suspend fun course(id: String, termId: String) = detail
        override suspend fun courseScore(id: String, termId: String) = SportsInformation("成绩", emptyList())
        override suspend fun courseAction(detail: SportsCourseDetail, action: SportsCourseAction, passCode: String) {
            writes++
            writeWait?.await()
            if (failWrite) throw SportsWriteUncertainException(java.io.IOException("timeout"))
        }
        override suspend fun runTerms(records: Boolean) = listOf(SportsTerm("term", "当前学期", true))
        override suspend fun runScore(termId: String): SportsInformation {
            runLoads++
            return SportsInformation("乐跑成绩", emptyList())
        }
        override suspend fun runRecords(termId: String, page: Int): SportsRunRecords {
            recordLoads++
            if (failRecords) error("记录读取失败")
            return SportsRunRecords(
                emptyList(), listOf(SportsRunRecord("record", "2026", "乐跑", emptyList())), page, true,
            )
        }
        override suspend fun runDetail(record: SportsRunRecord) = SportsInformation("乐跑记录", record.fields)
        override suspend fun runRules() = SportsInformation("乐跑规则", emptyList())
    }
}
