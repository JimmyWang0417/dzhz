package com.xjtu.toolbox.notification

import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.ViewModelStore
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.keyValueStoreRootOverride
import java.io.File
import kotlinx.datetime.LocalDate
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    private lateinit var preferences: KeyValueStore
    private var previousRoot: File? = null

    @BeforeTest fun setup() {
        Dispatchers.setMain(dispatcher)
        previousRoot = keyValueStoreRootOverride
        val root = Files.createTempDirectory("notice-selection-").toFile()
        keyValueStoreRootOverride = root
        preferences = keyValueStore(root.name)
    }
    @AfterTest fun teardown() {
        store.clear()
        keyValueStoreRootOverride = previousRoot
        Dispatchers.resetMain()
    }

    @Test fun selectedSourcesDriveBothTheFeedAndSearch() = runTest(dispatcher) {
        val source = FakeNotices()
        val vm = NotificationViewModel(source, preferences).also { store.put("notices", it) }
        runCurrent()
        assertEquals(listOf(setOf(NotificationSource.JWC)), source.feedCalls)

        val selected = setOf(NotificationSource.GS, NotificationSource.EE)
        vm.selectSources(selected)
        Snapshot.sendApplyNotifications()
        runCurrent()
        assertEquals(selected, source.feedCalls.last())
        assertEquals(selected, vm.notifications.map { it.source }.toSet())

        vm.searchQuery = "培养"
        Snapshot.sendApplyNotifications()
        runCurrent()
        advanceTimeBy(501)
        runCurrent()
        assertEquals(selected to "培养", source.searchCalls.single())
    }

    @Test fun emptySelectionDoesNotReplaceTheCurrentFeed() = runTest(dispatcher) {
        val source = FakeNotices()
        val vm = NotificationViewModel(source, preferences).also { store.put("notices", it) }
        runCurrent()
        vm.selectSources(emptySet())
        Snapshot.sendApplyNotifications()
        runCurrent()
        assertEquals(setOf(NotificationSource.JWC), vm.selectedSources)
        assertEquals(1, source.feedCalls.size)
    }

    @Test fun quickBlockAndUndoApplyToTheFeedAndRemoteSearchForJustOneSource() = runTest(dispatcher) {
        val matches = listOf(NotificationSource.JWC, NotificationSource.GS).map {
            Notification("培养通知", "https://example.invalid/search/${it.name}", it)
        }
        val api = FakeNotices(searchItems = matches)
        val vm = NotificationViewModel(api, preferences).also { store.put("notices", it) }
        runCurrent()
        vm.selectSources(matches.map { it.source }.toSet())
        Snapshot.sendApplyNotifications()
        runCurrent()
        vm.searchQuery = "培养"
        Snapshot.sendApplyNotifications()
        runCurrent()
        advanceTimeBy(501)
        runCurrent()

        val addition = assertNotNull(vm.blockWords(NotificationSource.JWC, listOf("培养", "教师")))
        assertEquals(listOf(NotificationSource.GS), vm.notifications.filter(vm::visibleInList).map { it.source })
        assertEquals(listOf(NotificationSource.GS), vm.searchResults.orEmpty().filter(vm::passesRules).map { it.source })
        assertEquals(listOf("培养", "教师"), NoticeRuleStore(preferences).load()[NotificationSource.JWC]?.blockWords)
        assertEquals(1, api.searchCalls.size)

        vm.undoBlockedWords(addition)
        assertEquals(matches.map { it.source }.toSet(), vm.notifications.filter(vm::visibleInList).map { it.source }.toSet())
        assertEquals(matches, vm.searchResults.orEmpty().filter(vm::passesRules))
        assertEquals(emptyMap(), NoticeRuleStore(preferences).load())
    }

    @Test fun failedSourceIsReportedInsteadOfAnEmptyFeed() = runTest(dispatcher) {
        val vm = NotificationViewModel(FakeNotices(fail = true), preferences).also { store.put("notices", it) }
        runCurrent()
        assertNotNull(vm.errorMessage)
    }

    @Test fun reopeningRestoresTheLastConfirmedSources() = runTest(dispatcher) {
        val first = NotificationViewModel(FakeNotices(), preferences).also { store.put("notices", it) }
        runCurrent()
        val selected = setOf(NotificationSource.GS, NotificationSource.EE)
        first.selectSources(selected)
        store.clear()
        val source = FakeNotices()
        val restored = NotificationViewModel(source, preferences).also { store.put("notices", it) }
        runCurrent()
        assertEquals(selected, restored.selectedSources)
        assertEquals(listOf(selected), source.feedCalls)
        restored.selectSources(emptySet())
        assertEquals(selected.map { it.name }.toSet(), preferences.getStringSet("sources"))
    }

    @Test fun unknownSavedSourcesAreIgnored() = runTest(dispatcher) {
        preferences.putStringSet("sources", setOf("removed-source", NotificationSource.EE.name))
        val vm = NotificationViewModel(FakeNotices(), preferences).also { store.put("notices", it) }
        assertEquals(setOf(NotificationSource.EE), vm.selectedSources)
    }

    private class FakeNotices(
        val fail: Boolean = false,
        val searchItems: List<Notification> = emptyList(),
    ) : NoticeSource {
        val feedCalls = mutableListOf<Set<NotificationSource>>()
        val searchCalls = mutableListOf<Pair<Set<NotificationSource>, String>>()
        override suspend fun page(source: NotificationSource, page: Int): NotificationPage = error("Use selected sources")
        override suspend fun merged(sources: List<NotificationSource>, page: Int): MergedNotificationPage {
            feedCalls += sources.toSet()
            if (fail) error("网络断开")
            return MergedNotificationPage(sources.map { Notification("培养通知", "https://example.invalid/${it.name}", it) }, emptySet(), false)
        }
        override suspend fun search(sources: List<NotificationSource>, keyword: String): MergedNotificationPage {
            searchCalls += sources.toSet() to keyword
            return MergedNotificationPage(searchItems, emptySet(), false)
        }
    }

    /** 换来源后还没读到本机那份时，屏上是上一组的：这时滑到底不翻页，两组不混。 */
    @Test fun switchingSourcesDoesNotPageTheOldList() = runTest(dispatcher) {
        val source = FakeNotices()
        val vm = NotificationViewModel(source, preferences, pages = com.xjtu.toolbox.cache.SavedPages(MemoryCache(), dispatcher = dispatcher))
            .also { store.put("notices", it) }
        runCurrent()
        vm.selectSources(setOf(NotificationSource.EE))
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        repeat(20) { vm.loadMore(); dispatcher.scheduler.runCurrent() }
        assertEquals(setOf(NotificationSource.EE), vm.notifications.map { it.source }.toSet())
    }

    /** 断网重试几次，显示的还是本机存的那份：时间一直标着，也不接着翻页。 */
    @Test fun savedNoticesKeepTheirTimeAcrossFailedRetries() = runTest(dispatcher) {
        val pages = com.xjtu.toolbox.cache.SavedPages(MemoryCache(), dispatcher = dispatcher)
        NotificationViewModel(FakeNotices(), preferences, pages = pages).also { store.put("notices", it) }
        runCurrent()
        store.clear()
        val vm = NotificationViewModel(FakeNotices(fail = true), preferences, pages = pages).also { store.put("notices", it) }
        repeat(3) {
            runCurrent()
            assertEquals(1, vm.notifications.size)
            assertNotNull(vm.savedAt)
            assertNotNull(vm.errorMessage)
            vm.refresh()
        }
    }

    private class MemoryCache : com.xjtu.toolbox.schedule.ScheduleCacheStore {
        private val values = java.util.concurrent.ConcurrentHashMap<String, String>()
        override fun readJson(key: String, ttlMs: Long) = values[key]
        override fun writeJson(key: String, json: String) { values[key] = json }
        override fun readJsonStale(key: String) = values[key]
        override fun dropJson(key: String) { values.remove(key) }
        override fun ageMsOfJson(key: String): Long? = if (values.containsKey(key)) 60_000L else null
    }

    @Test fun failedNextPageCanBeRetried() = runTest(dispatcher) {
        var offline = false
        val source = object : NoticeSource {
            override suspend fun page(source: NotificationSource, page: Int): NotificationPage = error("用不到")
            override suspend fun merged(sources: List<NotificationSource>, page: Int) =
                if (offline) MergedNotificationPage(emptyList(), sources.toSet(), false)
                else MergedNotificationPage(listOf(Notification("第 $page 页", "https://example.invalid/$page", sources.first())), emptySet(), true)
            override suspend fun search(sources: List<NotificationSource>, keyword: String) = MergedNotificationPage(emptyList(), emptySet(), false)
        }
        val vm = NotificationViewModel(source, preferences).also { store.put("notices", it) }
        runCurrent()
        offline = true
        vm.loadMore()
        runCurrent()
        assertEquals(true, vm.loadMoreFailed)
        assertEquals(true, vm.hasMorePages)
        assertEquals(1, vm.notifications.size)

        offline = false
        vm.retryLoadMore()
        runCurrent()
        assertEquals(listOf("第 1 页", "第 2 页"), vm.notifications.map { it.title })
    }

    /** 按页给出定好的内容，翻过头就是空页。 */
    private class PagedNotices(private val pages: List<MergedNotificationPage>) : NoticeSource {
        var loaded = 0
        override suspend fun page(source: NotificationSource, page: Int): NotificationPage = error("用不到")
        override suspend fun merged(sources: List<NotificationSource>, page: Int): MergedNotificationPage {
            loaded = page
            return pages[page - 1]
        }
        override suspend fun search(sources: List<NotificationSource>, keyword: String) = MergedNotificationPage(emptyList(), emptySet(), false)
    }

    private fun on(source: NotificationSource, vararg dates: String) =
        dates.map { Notification("$source $it", "https://example.invalid/$source/$it", source, date = LocalDate.parse(it)) }

    private fun NotificationViewModel.shown() = settled.map { it.title }

    /** 电气更新慢，一页就到去年；教务后面几页全比它新，也只接在末尾。教务翻完后，压着的旧通知放出来。没写日期的跟着相邻那条，不压。 */
    @Test fun laterPagesOnlyExtendTheEnd() = runTest(dispatcher) {
        val jwc = NotificationSource.JWC
        val ee = NotificationSource.EE
        fun day(text: String) = LocalDate.parse(text)
        val undated = Notification("没写日期", "https://example.invalid/undated", ee, date = day("2026-12-08"), dated = false)
        val api = PagedNotices(
            listOf(
                MergedNotificationPage(
                    on(jwc, "2026-12-10", "2026-12-08") + on(ee, "2026-12-09", "2025-11-01") + undated, emptySet(), true,
                    mapOf(jwc to day("2026-12-08"), ee to day("2025-11-01")),
                ),
                MergedNotificationPage(on(jwc, "2026-12-07", "2026-12-05"), setOf(ee), true, mapOf(jwc to day("2026-12-05"))),
                MergedNotificationPage(on(jwc, "2026-12-02"), emptySet(), false),
            ),
        )
        preferences.putStringSet("sources", setOf(jwc.name, ee.name))
        val vm = NotificationViewModel(api, preferences).also { store.put("notices", it) }
        runCurrent()
        val first = listOf("JWC 2026-12-10", "EE 2026-12-09", "JWC 2026-12-08", "没写日期")
        assertEquals(first, vm.shown())
        vm.loadMore()
        runCurrent()
        val second = first + listOf("JWC 2026-12-07", "JWC 2026-12-05")
        assertEquals(second, vm.shown())
        vm.loadMore()
        runCurrent()
        assertEquals(second + listOf("JWC 2026-12-02", "EE 2025-11-01"), vm.shown())
    }

    /** 先翻完的来源不再压着别的。 */
    @Test fun aFinishedSourceStopsHoldingTheOthersBack() = runTest(dispatcher) {
        val jwc = NotificationSource.JWC
        val ee = NotificationSource.EE
        val api = PagedNotices(
            listOf(
                MergedNotificationPage(on(jwc, "2026-12-10") + on(ee, "2026-12-09", "2026-06-01"), emptySet(), true),
                MergedNotificationPage(on(jwc, "2026-12-01") + on(ee, "2026-03-01"), emptySet(), true, mapOf(ee to LocalDate.parse("2026-03-01"))),
            ),
        )
        preferences.putStringSet("sources", setOf(jwc.name, ee.name))
        val vm = NotificationViewModel(api, preferences).also { store.put("notices", it) }
        runCurrent()
        assertEquals(listOf("JWC 2026-12-10"), vm.shown())
        vm.loadMore()
        runCurrent()
        assertEquals(listOf("JWC 2026-12-10", "EE 2026-12-09", "JWC 2026-12-01", "EE 2026-06-01", "EE 2026-03-01"), vm.shown())
    }

    /** 分不清翻到哪天、新来的又都排在末尾之前：翻几页就停下，由用户决定要不要继续。 */
    @Test fun pagingStopsWhenTheEndOfTheListDoesNotGrow() = runTest(dispatcher) {
        val jwc = NotificationSource.JWC
        val pages = listOf(on(jwc, "2020-01-01")) + (1..20).map { on(jwc, "2026-11-${it.toString().padStart(2, '0')}") }
        val api = PagedNotices(pages.map { MergedNotificationPage(it, emptySet(), true, reached = emptyMap()) })
        val vm = NotificationViewModel(api, preferences).also { store.put("notices", it) }
        runCurrent()
        repeat(15) { vm.loadMore(); runCurrent() }
        val stopped = api.loaded
        assertTrue(stopped < 15)
        assertFalse(vm.autoLoad)
        vm.keepLooking()
        vm.loadMore()
        runCurrent()
        assertEquals(stopped + 1, api.loaded)
    }

    /** 刷新以后重新数，不因为上一轮停过就不再自动翻页。 */
    @Test fun refreshingLetsPagingStartAgain() = runTest(dispatcher) {
        val page = MergedNotificationPage(emptyList(), emptySet(), true, emptyMap())
        val days = (1..9).map { page.copy(items = on(NotificationSource.JWC, "2026-11-0$it")) }
        val api = PagedNotices(listOf(page.copy(items = on(NotificationSource.JWC, "2020-01-01"))) + days)
        val vm = NotificationViewModel(api, preferences).also { store.put("notices", it) }
        runCurrent()
        repeat(8) { vm.loadMore(); runCurrent() }
        assertFalse(vm.autoLoad)
        vm.refresh()
        runCurrent()
        assertTrue(vm.autoLoad)
    }

    /** 只有一个来源时没有别的要等：没写日期的和置顶的旧通知第一页就在，后面的页接在置顶旧通知之前，照样自动翻。 */
    @Test fun aSingleSourceShowsEverythingItLoaded() = runTest(dispatcher) {
        val jwc = NotificationSource.JWC
        fun day(text: String) = LocalDate.parse(text)
        val undated = Notification("没写日期", "https://example.invalid/undated", jwc, date = day("2026-12-10"), dated = false)
        val first = MergedNotificationPage(on(jwc, "2026-12-10") + undated + on(jwc, "2026-12-02", "2024-03-01"), emptySet(), true, mapOf(jwc to day("2026-12-02")))
        val later = (1..8).map { n -> "2026-11-${(20 - n)}".let { MergedNotificationPage(on(jwc, it), emptySet(), true, mapOf(jwc to day(it))) } }
        val vm = NotificationViewModel(PagedNotices(listOf(first) + later), preferences).also { store.put("notices", it) }
        runCurrent()
        assertEquals(listOf("JWC 2026-12-10", "没写日期", "JWC 2026-12-02", "JWC 2024-03-01"), vm.shown())
        repeat(8) { vm.loadMore(); runCurrent() }
        assertTrue(vm.autoLoad)
        assertEquals(listOf("JWC 2026-11-12", "JWC 2024-03-01"), vm.shown().takeLast(2))
    }

    /** 电气这边整个来源都没写日期：不压，也不冒充今天的，单独放在最后一组。点中一个来源时，它被压着的也都显示。 */
    @Test fun undatedSourcesComeLastAndFocusingASourceShowsAllOfIt() = runTest(dispatcher) {
        val jwc = NotificationSource.JWC
        val ee = NotificationSource.EE
        val gs = NotificationSource.GS
        val undated = Notification("没写日期", "https://example.invalid/undated", ee, dated = false)
        val page = MergedNotificationPage(listOf(undated) + on(jwc, "2026-12-10") + on(gs, "2026-12-09", "2025-11-01"), emptySet(), true)
        preferences.putStringSet("sources", setOf(jwc.name, ee.name, gs.name))
        val vm = NotificationViewModel(PagedNotices(listOf(page)), preferences).also { store.put("notices", it) }
        runCurrent()
        assertEquals(listOf("JWC 2026-12-10", "没写日期"), vm.shown())
        assertEquals(NoticePeriod.Undated, groupNotices(vm.settled, LocalDate.parse("2026-12-11")).last().period)
        vm.focusSource(gs)
        assertEquals(listOf("GS 2026-12-09", "GS 2025-11-01"), vm.shown())
    }

    /** 电气有一页没取到，教务又正好翻完：不算翻到底，也先不放出更早的；再一次没取到才不等它。 */
    @Test fun aSourceThatMissesTwoPagesIsNoLongerWaitedFor() = runTest(dispatcher) {
        val jwc = NotificationSource.JWC
        val ee = NotificationSource.EE
        val api = PagedNotices(
            listOf(
                MergedNotificationPage(on(jwc, "2026-12-10", "2026-11-01") + on(ee, "2026-12-09"), emptySet(), true),
                MergedNotificationPage(on(jwc, "2026-10-01"), setOf(ee), false),
                MergedNotificationPage(emptyList(), setOf(ee), false),
            ),
        )
        preferences.putStringSet("sources", setOf(jwc.name, ee.name))
        val vm = NotificationViewModel(api, preferences).also { store.put("notices", it) }
        runCurrent()
        val held = listOf("JWC 2026-12-10", "EE 2026-12-09")
        assertEquals(held, vm.shown())
        vm.loadMore()
        runCurrent()
        assertEquals(held, vm.shown())
        assertTrue(vm.hasMorePages)
        vm.loadMore()
        runCurrent()
        assertEquals(held + listOf("JWC 2026-11-01", "JWC 2026-10-01"), vm.shown())
    }

    /** 断网时点了两次重试，恢复后更早的仍等翻到了再放，新来的接在末尾。 */
    @Test fun retryingOfflineKeepsOlderNoticesHeld() = runTest(dispatcher) {
        val jwc = NotificationSource.JWC
        val ee = NotificationSource.EE
        var offline = false
        val api = object : NoticeSource {
            override suspend fun page(source: NotificationSource, page: Int): NotificationPage = error("用不到")
            override suspend fun merged(sources: List<NotificationSource>, page: Int) = when {
                offline -> MergedNotificationPage(emptyList(), sources.toSet(), false)
                page == 1 -> MergedNotificationPage(on(jwc, "2026-12-10") + on(ee, "2026-12-09", "2025-11-01"), emptySet(), true)
                else -> MergedNotificationPage(on(jwc, "2026-12-05") + on(ee, "2025-10-01"), emptySet(), true)
            }
            override suspend fun search(sources: List<NotificationSource>, keyword: String) = MergedNotificationPage(emptyList(), emptySet(), false)
        }
        preferences.putStringSet("sources", setOf(jwc.name, ee.name))
        val vm = NotificationViewModel(api, preferences).also { store.put("notices", it) }
        runCurrent()
        val held = listOf("JWC 2026-12-10")
        assertEquals(held, vm.shown())
        offline = true
        vm.loadMore()
        runCurrent()
        repeat(2) { vm.retryLoadMore(); runCurrent() }
        assertTrue(vm.loadMoreFailed)
        assertEquals(held, vm.shown())
        offline = false
        vm.retryLoadMore()
        runCurrent()
        assertEquals(held + listOf("EE 2026-12-09", "JWC 2026-12-05"), vm.shown())
    }

    /** 偏好写不进去（磁盘满、目录不可写）时，通知页照样能开，点通知也不出错。 */
    @Test fun failingToSaveReadStateDoesNotBreakOpening() = runTest(dispatcher) {
        val readOnly = object : KeyValueStore by preferences {
            override fun putString(key: String, value: String?): Unit = error("磁盘满了")
            override fun putStringSet(key: String, value: Set<String>): Unit = error("磁盘满了")
        }
        val vm = NotificationViewModel(FakeNotices(), readOnly).also { store.put("notices", it) }
        runCurrent()
        vm.markRead(vm.settled.single())
        vm.markRead("https://example.invalid/picked")
    }

    @Test fun addingASourceRecordsTheDayItWasAdded() = runTest(dispatcher) {
        val vm = NotificationViewModel(FakeNotices(), preferences).also { store.put("notices", it) }
        runCurrent()
        vm.selectSources(setOf(NotificationSource.JWC, NotificationSource.EE))
        assertEquals(setOf(NotificationSource.EE), vm.reads.joined.keys)
    }

    /** 通知页开着时从推送、小组件打开一条，圆点跟着消失；别的网页不记。 */
    @Test fun noticesOpenedElsewhereAreMarkedRead() = runTest(dispatcher) {
        val previous = AccountContext.activeAccountId
        AccountContext.activeAccountId = "noticeOpenedElsewhere"
        try {
            val vm = NotificationViewModel(FakeNotices()).also { store.put("notices", it) }
            val notice = Notification("培养通知", "https://dean.xjtu.edu.cn/info/1/2.htm", NotificationSource.JWC)
            assertTrue(vm.reads.isUnread(notice))
            recordNoticeOpened(notice.link)
            recordNoticeOpened("https://example.invalid/other")
            assertFalse(vm.reads.isUnread(notice))
            assertEquals(setOf(notice.link), vm.reads.opened.keys)
        } finally {
            AccountContext.activeAccountId = previous
        }
    }
}
