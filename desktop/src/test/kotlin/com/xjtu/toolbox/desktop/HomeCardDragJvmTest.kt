package com.xjtu.toolbox.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.home.HomeCard
import com.xjtu.toolbox.home.HomeCardGroupScreen
import com.xjtu.toolbox.home.HomeHost
import com.xjtu.toolbox.home.HomeLayout
import com.xjtu.toolbox.home.HomeLayoutDefaults
import com.xjtu.toolbox.home.HomeLayoutStore
import com.xjtu.toolbox.home.HomeQuickRoutes
import com.xjtu.toolbox.platform.keyValueStoreRootOverride
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, ExperimentalCoroutinesApi::class)
class HomeCardDragJvmTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val host = object : HomeHost {
        override val honoredCards = setOf(HomeCard.SERVICE_GRID, HomeCard.QUICK_ACTIONS)
        override val audience = AccountType.UNDERGRADUATE
        override val greetingName = ""
        override val dateLabel = ""
        override val weekNumber = 1
        override val openableRouteIds = DESKTOP_OPENABLE_ROUTE_IDS
        override val fitCardGroups = true
        override val quickRoutes = HomeQuickRoutes.resolve(HomeQuickRoutes.defaults(openableRouteIds), audience)
    }

    private fun HomeLayoutStore.current() = load(host.audience, host.quickRoutes, openableRouteIds = host.openableRouteIds)

    private inner class Page(private val scene: ImageComposeScene, private val clock: TestDispatcher, private val timeout: () -> Long) {
        fun frame() {
            clock.scheduler.runCurrent()
            scene.render(System.nanoTime())
            clock.scheduler.runCurrent()
        }

        fun card(title: String): Rect {
            fun SemanticsNode.find(): SemanticsNode? =
                if (config.getOrNull(SemanticsActions.OnClick) != null &&
                    config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == title }
                ) this else children.firstNotNullOfOrNull { it.find() }
            return requireNotNull(scene.semanticsOwners.first().rootSemanticsNode.find()).boundsInRoot
        }

        fun longPress(at: Offset, dragBy: Offset? = null) {
            scene.sendPointerEvent(PointerEventType.Press, at, type = PointerType.Touch)
            frame()
            clock.scheduler.advanceTimeBy(timeout() + 100L)
            frame()
            if (dragBy != null) {
                scene.sendPointerEvent(PointerEventType.Move, at + dragBy, type = PointerType.Touch)
                frame()
            }
            scene.sendPointerEvent(PointerEventType.Release, at + (dragBy ?: Offset.Zero), type = PointerType.Touch)
            frame()
        }
    }

    /** 以 [saved] 为存档打开 820 dp 宽的桌面首页，关掉页面后返回存储。 */
    private fun home(saved: ((HomeLayoutStore) -> HomeLayout)? = null, block: Page.() -> Unit): HomeLayoutStore {
        val previousRoot = keyValueStoreRootOverride
        keyValueStoreRootOverride = temp.newFolder()
        try {
            val store = HomeLayoutStore()
            saved?.let { store.save(it(store)) }
            SwingUtilities.invokeAndWait {
                val clock = StandardTestDispatcher()
                var timeout = 0L
                val scene = ImageComposeScene(820, 1650, Density(1f), coroutineContext = clock) {
                    XJTUToolBoxTheme {
                        timeout = LocalViewConfiguration.current.longPressTimeoutMillis
                        HomeCardGroupScreen(host)
                    }
                }
                try {
                    Page(scene, clock) { timeout }.run {
                        repeat(8) { frame() }
                        block()
                    }
                } finally {
                    scene.close()
                }
            }
            return store
        } finally {
            keyValueStoreRootOverride = previousRoot
        }
    }

    @Test
    fun idleDragDoesNotSaveFittedTiles() {
        val store = home { longPress(card("图书馆").center, dragBy = Offset(12f, 0f)) }
        val before = HomeLayoutDefaults.of(host.audience, host.quickRoutes, openableRouteIds = host.openableRouteIds)
        val after = store.saved ?: before
        for (group in before.groups) {
            for (tile in group.tiles) assertEquals(tile, after.tile(tile.id), tile.id)
        }
    }

    @Test
    fun onlyTheDefaultLayoutIsFitted() {
        var default = Rect.Zero
        var customized = Rect.Zero
        home { default = card("成绩单") }
        home(saved = { it.current() }) { customized = card("成绩单") }
        assertTrue(default.height > default.width * 1.5f, "默认布局应补成竖条：$default")
        assertEquals(customized.width, customized.height, 1f, "用户存过的 1×1 应保持方块")
    }

    @Test
    fun leavingEditModeWithoutChangesKeepsTheDefaultLayout() {
        // 长按两列之间的空白进编辑态，关页面时按草稿存盘
        val store = home { longPress(Offset(410f, card("图书馆").center.y)); repeat(8) { frame() } }
        assertNull(store.saved)
    }
}
