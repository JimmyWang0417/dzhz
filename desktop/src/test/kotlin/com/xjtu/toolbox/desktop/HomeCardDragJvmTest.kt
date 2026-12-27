package com.xjtu.toolbox.desktop

import androidx.compose.foundation.ScrollState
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
import androidx.compose.ui.unit.toSize
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.home.HomeCard
import com.xjtu.toolbox.home.HomeCardGroupScreen
import io.github.dzhz.ui.board.BoardGroup
import com.xjtu.toolbox.home.HomeHost
import io.github.dzhz.ui.board.BoardLayout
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
    private fun home(saved: ((HomeLayoutStore) -> BoardLayout)? = null, block: Page.() -> Unit): HomeLayoutStore {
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

    /**
     * 手机大小的首页，上面放一组空的（只在编辑态显示）和一组没名字的（编辑态才有标题行）：进出编辑态时它们在眼前的卡片上面一增一减。
     * 从 [from] 处进编辑态再保存退出，逐帧看 [title] 这张卡：不许跳，回来后在原处。
     */
    private fun switchEditing(from: Int, title: String, slides: Boolean = false) {
        val scroll = ScrollState(0)
        val previousRoot = keyValueStoreRootOverride
        keyValueStoreRootOverride = temp.newFolder()
        try {
            val store = HomeLayoutStore()
            val current = store.current()
            store.save(current.copy(groups = listOf(BoardGroup(id = "empty", title = "", tiles = emptyList())) + current.groups.mapIndexed { i, g -> if (i == 0) g.copy(title = "") else g }))
            SwingUtilities.invokeAndWait {
                val clock = StandardTestDispatcher()
                var timeout = 0L
                var now = 0L
                val scene = ImageComposeScene(400, 800, Density(1f), coroutineContext = clock) {
                    XJTUToolBoxTheme {
                        timeout = LocalViewConfiguration.current.longPressTimeoutMillis
                        HomeCardGroupScreen(host, scrollState = scroll)
                    }
                }
                fun frame() {
                    clock.scheduler.advanceTimeBy(16)
                    now += 16
                    scene.render(now * 1_000_000)
                    clock.scheduler.runCurrent()
                }
                fun find(label: String): Rect? {
                    fun SemanticsNode.look(): SemanticsNode? =
                        if (config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label } ||
                            label in config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                        ) this else children.firstNotNullOfOrNull { it.look() }
                    // 滚出屏幕的部分会被裁掉，按没裁过的位置看
                    return scene.semanticsOwners.first().rootSemanticsNode.look()?.let { Rect(it.positionInRoot, it.size.toSize()) }
                }
                fun y() = requireNotNull(find(title)) { title }.top
                /** 走完 [frames] 帧，返回一帧里最多挪了多少。 */
                fun watch(frames: Int): Float {
                    var most = 0f
                    var last = y()
                    repeat(frames) { frame(); val at = y(); most = maxOf(most, kotlin.math.abs(at - last)); last = at }
                    return most
                }
                try {
                    repeat(60) { frame() }
                    scroll.dispatchRawDelta(from.toFloat())
                    repeat(10) { frame() }
                    val start = scroll.value
                    val rest = y()
                    val blank = Offset(5f, 400f)
                    scene.sendPointerEvent(PointerEventType.Press, blank, timeMillis = now, type = PointerType.Touch)
                    repeat((timeout / 16 + 3).toInt()) { frame() }
                    scene.sendPointerEvent(PointerEventType.Release, blank, timeMillis = now, type = PointerType.Touch)
                    val entering = watch(120)
                    val save = requireNotNull(find("保存布局")) { "没进编辑态" }.center
                    scene.sendPointerEvent(PointerEventType.Press, save, timeMillis = now, type = PointerType.Touch)
                    frame()
                    scene.sendPointerEvent(PointerEventType.Release, save, timeMillis = now, type = PointerType.Touch)
                    val leaving = watch(120)
                    println("从 $from（实际 $start）进出：进 $entering 出 $leaving，滚动 $start → ${scroll.value}，$title $rest → ${y()}")
                    // 整页收拢本身会挪一点，一帧不超过十来个像素；空组和标题行加起来有上百，跳一下就超
                    assertTrue(entering < 24f, "进编辑态跳了 $entering")
                    assertTrue(leaving < if (slides) 48f else 24f, "出编辑态跳了 $leaving")
                    assertNull(find("保存布局"))
                    if (!slides) {
                        assertEquals(rest, y(), 1.5f, "回来后不在原处")
                        assertEquals(start.toFloat(), scroll.value.toFloat(), 1.5f)
                    }
                } finally {
                    scene.close()
                }
            }
        } finally {
            keyValueStoreRootOverride = previousRoot
        }
    }

    @Test fun editingKeepsThePlaceInTheMiddle() = switchEditing(700, "成绩单")

    @Test fun editingKeepsThePlaceAtTheTop() = switchEditing(0, "成绩单")

    @Test fun editingAtTheBottomDoesNotJump() = switchEditing(100_000, "成绩单", slides = true)
}
