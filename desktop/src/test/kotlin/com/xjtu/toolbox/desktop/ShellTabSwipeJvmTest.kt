package com.xjtu.toolbox.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.main.BarTab
import com.xjtu.toolbox.main.isDemoTabAvailable
import com.xjtu.toolbox.main.mobileShellTabs
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.shell.ShellNavState
import com.xjtu.toolbox.shell.ShellTab
import com.xjtu.toolbox.shell.ShellTabHost
import com.xjtu.toolbox.shell.ShellTabs
import io.github.dzhz.ui.page.LocalPageVisible
import io.github.dzhz.ui.page.ownsHorizontalDrag
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher

/** 真正的底栏页宿主上左右滑换页（400×800）：第 2 格里有能横滑的内页，第 3 格顶上有一条自己要横拖的。 */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalCoroutinesApi::class)
class ShellTabSwipeJvmTest {
    private val tabs = desktopTabs()
    private var at by mutableStateOf(0)
    private val inner = PagerState(1) { 3 }
    private val seen = mutableMapOf<String, Boolean>()

    @Test
    fun `空白处一滑就换页，新页到位后才算可见`() = scene {
        swipe(300f, 60f)
        assertEquals(1, at)
        assertEquals(true, seen[tabs.tabs[1].id])
        assertEquals(false, seen[tabs.tabs[0].id])
        swipe(20f, 340f)
        assertEquals(0, at)
        assertEquals(true, seen[tabs.tabs[0].id])
    }

    @Test
    fun `滑一小段又停住，回到原页`() = scene {
        swipe(300f, 230f, steps = 40)
        assertEquals(0, at)
        assertEquals(true, seen[tabs.tabs[0].id])
    }

    @Test
    fun `演示账号横滑到场馆只拒绝一次，首页恢复可见且还能滑动`() {
        val bar = BarTab.barOf(listOf("HOME", AppRoute.Venue.id, "COURSES", "PROFILE"))
        val checked = mutableListOf<String>()
        var demo = true
        scene(mobileShellTabs(bar), canSelect = { tab ->
            checked += tab.id
            !demo || isDemoTabAvailable(bar.first { it.id == tab.id })
        }) {
            swipe(300f, 230f, steps = 40)
            assertEquals(emptyList(), checked)

            swipe(360f, 40f)
            assertEquals(listOf(AppRoute.Venue.id), checked)
            assertEquals(0, at)
            assertEquals(true, seen["HOME"])

            demo = false
            swipe(360f, 40f)
            assertEquals(listOf(AppRoute.Venue.id, AppRoute.Venue.id), checked)
            assertEquals(1, at)
            assertEquals(true, seen[AppRoute.Venue.id])
        }
    }

    @Test
    fun `内页在中间优先，靠屏幕边归换页`() = scene {
        at = 1
        advance(900)
        swipe(320f, 60f)
        assertEquals(1, at)
        assertEquals(2, inner.currentPage)
        swipe(380f, 100f)
        assertEquals(2, at)
    }

    @Test
    fun `自己要横拖的那一条，靠边起手也不换页`() = scene {
        at = 2
        advance(900)
        swipe(380f, 100f, y = 30f)
        assertEquals(2, at)
    }

    private inner class Rig(private val scene: ImageComposeScene, private val clock: kotlinx.coroutines.test.TestDispatcher) {
        private var now = 0L

        fun advance(ms: Long) = repeat((ms / 16).toInt() + 1) {
            clock.scheduler.advanceTimeBy(16)
            now += 16
            scene.render(now * 1_000_000)
            clock.scheduler.runCurrent()
        }

        fun swipe(from: Float, to: Float, y: Float = 500f, steps: Int = 12) {
            send(PointerEventType.Press, Offset(from, y))
            for (i in 1..steps) send(PointerEventType.Move, Offset(from + (to - from) * i / steps, y))
            repeat(6) { send(PointerEventType.Move, Offset(to, y)) }
            send(PointerEventType.Release, Offset(to, y))
            advance(1200)
        }

        private fun send(type: PointerEventType, at: Offset) {
            scene.sendPointerEvent(type, at, timeMillis = now, type = PointerType.Touch)
            advance(1)
        }
    }

    private fun scene(
        tabs: ShellTabs = this.tabs,
        canSelect: (ShellTab) -> Boolean = { true },
        test: Rig.() -> Unit,
    ) {
        val clock = StandardTestDispatcher()
        val scene = ImageComposeScene(400, 800, Density(1f), coroutineContext = clock) {
            XJTUToolBoxTheme {
                ShellTabHost(
                    ShellNavState(tabs, { tabs.tabs[at].target }, { at = tabs.indexOf(it.id) }, canSelect = canSelect),
                ) { page ->
                    val id = page.tab!!.id
                    seen[id] = LocalPageVisible.current.value
                    when (tabs.indexOf(id)) {
                        1 -> HorizontalPager(inner, Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize()) }
                        2 -> Box(Modifier.fillMaxSize()) { Box(Modifier.fillMaxWidth().height(60.dp).ownsHorizontalDrag()) }
                        else -> Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        try {
            Rig(scene, clock).apply { advance(600); test() }
        } finally {
            scene.close()
        }
    }
}
