package com.xjtu.toolbox.notification

import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.ViewModelStore
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.keyValueStoreRootOverride
import java.io.File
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
}
