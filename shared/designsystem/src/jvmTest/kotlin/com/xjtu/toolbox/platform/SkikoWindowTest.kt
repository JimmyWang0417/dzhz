package com.xjtu.toolbox.platform

import androidx.compose.runtime.*
import androidx.compose.ui.unit.IntSize
import com.xjtu.toolbox.ui.theme.PlatformSystemBars
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.*

class SkikoWindowTest {
    @Test fun rotationOnlyChangesTheWidthOfResizableWindows() {
        for (size in listOf(IntSize(800, 390), IntSize(390, 800))) {
            assertEquals(390, size.layoutWidth(true))
            assertEquals(size.width, size.layoutWidth(false))
        }
        assertEquals(0, IntSize.Zero.layoutWidth(true))
        assertEquals(650, IntSize(900, 650).layoutWidth(true))
    }

    private class Window : SkikoWindow {
        override val useShortEdge = true
        val themes = mutableListOf<Boolean>()
        val leases = mutableSetOf<Int>()
        var count = 0
        override fun setSystemBars(darkTheme: Boolean) { themes.add(darkTheme) }
        override fun acquireScreenOn(): () -> Unit {
            val id = ++count
            leases.add(id)
            return { assertTrue(leases.remove(id)) }
        }
    }

    private class EmptyTree : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(index: Int, instance: Unit) {}
        override fun insertBottomUp(index: Int, instance: Unit) {}
        override fun remove(index: Int, count: Int) {}
        override fun move(from: Int, to: Int, count: Int) {}
        override fun onClear() {}
    }

    @Test fun independentOwnersReleaseOnDisableWindowReplacementAndDisposal() = runBlocking {
        val recomposer = Recomposer(coroutineContext)
        val composition = Composition(EmptyTree(), recomposer)
        val a = Window()
        val b = Window()
        suspend fun render(window: Window?, first: Boolean, dark: Boolean) {
            composition.setContent {
                CompositionLocalProvider(LocalSkikoWindow provides window) {
                    PlatformSystemBars(dark)
                    KeepScreenOn(first)
                    KeepScreenOn(true)
                }
            }
            yield()
        }
        try {
            render(null, true, true)
            render(a, true, false)
            render(a, true, false)
            assertEquals(setOf(1, 2), a.leases)
            assertEquals(listOf(false), a.themes)
            render(a, false, true)
            assertEquals(setOf(2), a.leases)
            assertEquals(listOf(false, true), a.themes)
            render(b, false, true)
            assertTrue(a.leases.isEmpty())
            assertEquals(setOf(1), b.leases)
            assertEquals(listOf(true), b.themes)
        } finally {
            composition.dispose()
            recomposer.cancel()
        }
        assertTrue(b.leases.isEmpty())
    }
}
