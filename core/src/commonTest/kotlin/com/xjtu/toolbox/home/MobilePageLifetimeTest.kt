package com.xjtu.toolbox.home

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import com.xjtu.toolbox.ui.components.LocalPageVisible
import com.xjtu.toolbox.ui.components.PageSignal
import kotlinx.coroutines.test.*
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.demo.AccountPageScope
import com.xjtu.toolbox.main.rememberMobilePageOwner
import com.xjtu.toolbox.main.MobileLoginSession
import com.xjtu.toolbox.main.MobileRouteContent
import com.xjtu.toolbox.main.MobileAgentPage
import com.xjtu.toolbox.main.AgentPageHeader
import com.xjtu.toolbox.ui.glass.CouiTopBarScrollBehavior
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import com.xjtu.toolbox.jiaocai1.Jiaocai1ShelfRecord
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.KeyValueScheduleCacheStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.yield
import kotlinx.datetime.LocalDateTime
import kotlin.test.*

class MobilePageLifetimeTest {
    private class Probe : ViewModel() {
        var releases = 0
        override fun onCleared() { releases++ }
    }

    private class EmptyTree : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(index: Int, instance: Unit) {}
        override fun insertBottomUp(index: Int, instance: Unit) {}
        override fun remove(index: Int, count: Int) {}
        override fun move(from: Int, to: Int, count: Int) {}
        override fun onClear() {}
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun retainedHomeReadsTheQuickActionsSwitchWhenReturningFromSettings() = runTest {
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this)
        }
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        val host = Recomposer(coroutineContext)
        val composition = Composition(EmptyTree(), host)
        val visible = mutableStateOf(true)
        var enabled = true
        lateinit var setting: State<Boolean>
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            composition.setContent {
                CompositionLocalProvider(
                    LocalLifecycleOwner provides owner,
                    LocalPageVisible provides PageSignal { visible.value },
                ) {
                    setting = rememberQuickActionsEnabled(null) { enabled }
                }
            }
            runCurrent()
            assertTrue(setting.value)
            visible.value = false
            Snapshot.sendApplyNotifications()
            runCurrent()
            enabled = false
            assertTrue(setting.value)
            visible.value = true
            Snapshot.sendApplyNotifications()
            runCurrent()
            assertFalse(setting.value)
            owner.lifecycle.currentState = Lifecycle.State.CREATED
            runCurrent()
            enabled = true
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            runCurrent()
            assertTrue(setting.value)
            composition.setContent {
                setting = rememberQuickActionsEnabled(false) { error("explicit setting must win") }
            }
            assertFalse(setting.value)
        } finally {
            composition.dispose()
            host.cancel()
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test fun chatTabUsesItsHostInsetAndNeverSharesActionsWithAnotherOwner() = runBlocking {
        val host = Recomposer(coroutineContext)
        val composition = Composition(EmptyTree(), host)
        val scroll = object : CouiTopBarScrollBehavior {
            override val nestedScrollConnection = object : NestedScrollConnection {}
        }
        val first = AgentPageHeader()
        val second = AgentPageHeader()
        fun render(header: AgentPageHeader) {
            composition.setContent {
                MobileAgentPage(scroll, { error("An embedded tab cannot pop the stack") },
                    tabHeader = header, tabTopPadding = 47.dp,
                ) { actual, padding ->
                    assertSame(header, actual)
                    assertEquals(47.dp, padding)
                    DisposableEffect(actual) {
                        actual.onNavIconChange { }
                        actual.onActionsChange { }
                        onDispose {
                            actual.onNavIconChange(null)
                            actual.onActionsChange(null)
                        }
                    }
                }
            }
        }
        try {
            render(first)
            first.onTitleChange("first")
            assertNotNull(first.navIcon)
            assertNotNull(first.actions)
            render(second)
            assertNull(first.actions)
            assertNull(first.navIcon)
            assertEquals("", second.title)
            assertNotSame(first.overlays, second.overlays)
            assertNotNull(second.actions)
        } finally {
            composition.dispose()
            host.cancel()
        }
        assertNull(second.navIcon)
        assertNull(second.actions)
    }

    @Test fun ungatedEntriesNeverReadAccountsOrProbeNetwork() = runBlocking {
        val host = Recomposer(coroutineContext)
        val composition = Composition(EmptyTree(), host)
        val rendered = mutableListOf<AppRoute?>()
        fun render(route: AppRoute?, demo: Boolean = false, native: Boolean = false) {
            composition.setContent {
                MobileRouteContent(
                    route, demo, nativeTab = native,
                    session = { error("Unexpected session read for $route") },
                    online = { error("Unexpected network read for $route") },
                ) { SideEffect { rendered += route } }
            }
        }
        try {
            render(null)
            render(AppRoute.Main)
            render(AppRoute.Library, demo = true)
            render(AppRoute.Schedule, native = true)
            render(AppRoute.Lms())
            assertEquals(
                listOf(null, AppRoute.Main, AppRoute.Library, AppRoute.Schedule, AppRoute.Lms()),
                rendered,
            )
        } finally {
            composition.dispose()
            host.cancel()
        }
    }

    @Test fun cachedPageRestartsItsWaitWhenTheSameAccountGetsANewSession() = runBlocking {
        val host = Recomposer(coroutineContext)
        val composition = Composition(EmptyTree(), host)
        val started = mutableListOf<Int>()
        val cancelled = mutableListOf<Int>()
        var rendered = 0
        fun render(epoch: Int, native: Boolean = false, route: AppRoute = AppRoute.Schedule) {
            composition.setContent {
                MobileRouteContent(
                    route, demo = false, nativeTab = native,
                    session = {
                        check(!native)
                        MobileLoginSession(epoch, "same", { true }, { false }, MutableStateFlow(false)) { type ->
                            assertEquals(route.loginType, type)
                            started += epoch
                            val wait: suspend () -> Nothing = {
                                try { awaitCancellation() } finally { cancelled += epoch }
                            }
                            wait
                        }
                    },
                    online = { error("Schedule does not require a network lookup") },
                    onBack = { error("No navigation expected") },
                ) { SideEffect { rendered++ } }
            }
        }
        try {
            render(1)
            yield()
            assertEquals(listOf(1), started)
            assertTrue(rendered > 0)
            render(1)
            yield()
            assertEquals(listOf(1), started)
            render(2)
            yield()
            assertEquals(listOf(1, 2), started)
            assertEquals(listOf(1), cancelled)
            render(2, route = AppRoute.JwappScore)
            yield()
            assertEquals(listOf(1, 2, 2), started)
            assertEquals(listOf(1, 2), cancelled)
            render(2, native = true)
            yield()
            assertEquals(listOf(1, 2, 2), cancelled)
        } finally {
            composition.dispose()
            host.cancel()
        }
    }

    @Test fun accountChangeDropsEveryStoreButTabChangesKeepSiblings() = runBlocking {
        val window = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this)
        }
        window.lifecycle.currentState = Lifecycle.State.RESUMED
        val host = Recomposer(coroutineContext)
        val composition = Composition(EmptyTree(), host)
        var account: Probe? = null
        val pages = mutableMapOf<String, Probe>()
        fun render(session: Pair<Int, String>, tabs: List<String>) {
            composition.setContent {
                CompositionLocalProvider(LocalLifecycleOwner provides window) {
                    AccountPageScope(session, demo = false) {
                        account = viewModel(viewModelStoreOwner = checkNotNull(LocalViewModelStoreOwner.current)) { Probe() }
                        for (tab in tabs) key(tab) {
                            pages[tab] = viewModel(viewModelStoreOwner = rememberMobilePageOwner()) { Probe() }
                        }
                    }
                }
            }
        }
        try {
            render(1 to "A", listOf("one", "two"))
            val root = assertNotNull(account)
            val one = pages.getValue("one")
            val two = pages.getValue("two")
            assertNotSame(one, two)
            assertNotSame(root, one)
            render(1 to "A", listOf("two", "one"))
            assertSame(root, account)
            assertSame(one, pages["one"])
            assertSame(two, pages["two"])
            render(1 to "A", listOf("one"))
            assertEquals(1, two.releases)
            assertEquals(0, one.releases)
            render(1 to "B", listOf("one"))
            assertEquals(1, one.releases)
            assertEquals(1, root.releases)
            val b = pages.getValue("one")
            assertNotSame(one, b)
            render(2 to "B", listOf("one"))
            assertEquals(1, b.releases)
            assertNotSame(b, pages["one"])
        } finally {
            composition.dispose()
            window.lifecycle.currentState = Lifecycle.State.DESTROYED
            host.cancel()
        }
        assertEquals(1, pages.getValue("one").releases)
        assertEquals(1, account?.releases)
    }

    @Test fun dashboardDropsLateShelfEventsAndDoesNotOpenPrivateStoresForGuests() = runBlocking {
        val window = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this)
        }
        window.lifecycle.currentState = Lifecycle.State.RESUMED
        val host = Recomposer(coroutineContext)
        val composition = Composition(EmptyTree(), host)
        val shelves = mutableMapOf<String, MutableStateFlow<List<Jiaocai1ShelfRecord>>>()
        val reads = mutableListOf<String>()
        val cache = KeyValueScheduleCacheStore(keyValueStore("test_home_lifetime")) { 1L }
        val public = mapOf(AppRoute.Notification.id to HomeStat("公开", null))
        var preview by mutableStateOf(emptyMap<String, HomeStat>())
        var data = MobileDashboard()
        var owner: String? = "pending"
        suspend fun render(id: String?) {
            repeat(8) {
                composition.setContent {
                    CompositionLocalProvider(LocalLifecycleOwner provides window) {
                        data = rememberMobileDashboard(
                            owner = id, accountId = id, now = LocalDateTime(2026, 3, 2, 10, 0),
                            revision = owner, calendarRevision = 0, io = Dispatchers.Unconfined,
                            cache = { id?.let { cache } }, custom = { error("no term") },
                            calendar = { _, _ -> error("no calendar") }, holidays = { emptyMap() },
                            snapshot = { null }, notices = { emptyList() },
                            shelf = {
                                reads += checkNotNull(id)
                                if (id == "pending") kotlinx.coroutines.flow.flow { awaitCancellation() }
                                else if (id == "no-shelf") kotlinx.coroutines.flow.emptyFlow()
                                else shelves.getOrPut(id) { MutableStateFlow(emptyList()) }
                            },
                            initialStats = { preview }, publicStats = public, current = { owner == id },
                        )
                    }
                }
                yield()
            }
        }
        fun book(title: String) = Jiaocai1ShelfRecord(title, title, "", "", 0, 0, 0, 0)
        try {
            render(owner)
            assertNull(data.stats[EXAM_KEY])
            preview = mapOf(EXAM_KEY to HomeStat("考试预读"))
            Snapshot.sendApplyNotifications()
            render(owner)
            assertEquals(preview[EXAM_KEY], data.stats[EXAM_KEY])
            owner = "A"
            render("A")
            assertNull(data.stats[EXAM_KEY])
            val a = shelves.getValue("A")
            a.value = listOf(book("A 的书"))
            render("A")
            assertEquals("A 的书", data.stats.getValue(AppRoute.Jiaocai.id).lines.single().text)
            owner = "B"
            render("B")
            assertEquals(0, a.subscriptionCount.value)
            a.value = listOf(book("迟到的书"))
            render("B")
            assertNull(data.stats[AppRoute.Jiaocai.id])
            owner = "no-shelf"
            render(owner)
            assertEquals("公开", data.stats[AppRoute.Notification.id]?.value)
            owner = null
            render(null)
            assertEquals("公开", data.stats[AppRoute.Notification.id]?.value)
            assertEquals("3月2日", data.stats[AppRoute.SchoolCalendar.id]?.value)
            assertNull(data.stats[AppRoute.Jiaocai.id])
            owner = "B"
            render(null)
            assertTrue(data.stats.isEmpty())
            assertEquals(listOf("pending", "A", "B", "no-shelf"), reads)
            assertEquals(0, shelves.getValue("B").subscriptionCount.value)
        } finally {
            composition.dispose()
            window.lifecycle.currentState = Lifecycle.State.DESTROYED
            host.cancel()
        }
    }
}
