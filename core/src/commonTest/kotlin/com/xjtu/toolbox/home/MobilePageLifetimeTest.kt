package com.xjtu.toolbox.home

import androidx.compose.runtime.*
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.demo.AccountPageScope
import com.xjtu.toolbox.main.rememberMobilePageOwner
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
        var data = MobileDashboard()
        var owner: String? = "A"
        suspend fun render(id: String?) {
            repeat(8) {
                composition.setContent {
                    CompositionLocalProvider(LocalLifecycleOwner provides window) {
                        data = rememberMobileDashboard(
                            owner = id, accountId = id, now = LocalDateTime(2026, 3, 2, 10, 0),
                            revision = 0, calendarRevision = 0, io = Dispatchers.Unconfined,
                            cache = { id?.let { cache } }, custom = { error("no term") },
                            calendar = { _, _ -> error("no calendar") }, holidays = { emptyMap() },
                            snapshot = { null }, notices = { emptyList() },
                            shelf = {
                                reads += checkNotNull(id)
                                if (id == "no-shelf") kotlinx.coroutines.flow.emptyFlow()
                                else shelves.getOrPut(id) { MutableStateFlow(emptyList()) }
                            },
                            publicStats = public, current = { owner == id },
                        )
                    }
                }
                yield()
            }
        }
        fun book(title: String) = Jiaocai1ShelfRecord(title, title, "", "", 0, 0, 0, 0)
        try {
            render("A")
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
            assertEquals(listOf("A", "B", "no-shelf"), reads)
            assertEquals(0, shelves.getValue("B").subscriptionCount.value)
        } finally {
            composition.dispose()
            window.lifecycle.currentState = Lifecycle.State.DESTROYED
            host.cancel()
        }
    }
}
