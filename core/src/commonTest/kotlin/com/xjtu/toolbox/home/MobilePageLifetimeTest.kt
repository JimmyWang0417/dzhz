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
}
