@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.xjtu.toolbox.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.xjtu.toolbox.home.l10n.HomeStrings
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.theme.DzhzTheme
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred

/** 首页搜索的结果从哪儿看起：换了词从顶部开始，同一个词的结果晚到时按用户滑没滑动过定。 */
class SearchPositionTest {
    private val agent get() = HomeStrings.current.searchAgentTitle
    private val features get() = HomeStrings.current.searchSectionFeatures

    private class Places(val find: suspend (String) -> String?) : SearchDirectory {
        override val owner = AppRoute.CampusMap()
        override val title = PLACES
        override suspend fun find(subject: String) = listOfNotNull(find.invoke(subject)?.let { DirectoryHit(it, "", owner) })
    }

    @Test
    fun `改词后多出来的功能和地点从顶部排起，中间不闪到别处`() = search(400, Places { it.takeIf { it == "图书馆" } }) {
        val top = assertNotNull(y(agent))
        assertNull(y(features), "这个词应当只有问小岱一组")

        query = "图书馆"
        repeat(10) {
            frame()
            if (y("图书馆") != null) assertEquals(top, y(features))
        }
        assertEquals(top, y(features))
        assertTrue(assertNotNull(y(PLACES)) > top)
    }

    @Test
    fun `没滑动过时，晚到的结果露在顶部`() {
        val late = CompletableDeferred<String>()
        search(80, Places { late.await() }) {
            val top = assertNotNull(y(agent))
            late.complete("涵英楼")
            repeat(10) { frame() }
            assertEquals(top, y(PLACES))
        }
    }

    @Test
    fun `滑动过以后，晚到的结果不挪动正在看的位置`() {
        val late = CompletableDeferred<String>()
        search(80, Places { late.await() }) {
            val top = assertNotNull(y(agent))
            nodes().firstNotNullOf { it.config.getOrNull(SemanticsActions.ScrollBy) }.action!!(0f, 20f)
            repeat(60) { frame() }
            val scrolled = assertNotNull(y(agent))
            assertTrue(scrolled < top)
            late.complete("涵英楼")
            repeat(10) { frame() }
            assertEquals(scrolled, y(agent))
            assertNull(y(PLACES))
        }
    }

    private class Screen(val scene: ImageComposeScene, private val onQuery: (String) -> Unit) {
        private var time = 0L

        var query: String = ONLY_AGENT
            set(value) {
                field = value
                onQuery(value)
            }

        fun frame() {
            Snapshot.sendApplyNotifications()
            time += 16_000_000L
            scene.render(time).close()
        }

        fun nodes(): List<SemanticsNode> {
            fun tree(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::tree)
            return scene.semanticsOwners.flatMap { tree(it.unmergedRootSemanticsNode) }
        }

        /** 看得见的这段文字的纵坐标。 */
        fun y(text: String): Float? = nodes().firstOrNull { node ->
            node.boundsInRoot.height > 0f && node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text }
        }?.positionInRoot?.y
    }

    /** 键盘占着下半屏，所以只给 [height] 高。一开始的词只有「问小岱」一组。 */
    private fun search(height: Int, places: Places, check: Screen.() -> Unit) = SwingUtilities.invokeAndWait {
        var shown by mutableStateOf(ONLY_AGENT)
        val directories = listOf(places)
        val scene = ImageComposeScene(360, height, Density(1f)) {
            DzhzTheme(dark = false, applySystemBars = false) {
                ServiceSearchContent(query = shown, onQueryChange = {}, onRoute = {}, directories = directories, onAskAgent = {})
            }
        }
        try {
            val screen = Screen(scene) { shown = it }
            repeat(4) { screen.frame() }
            screen.check()
        } finally {
            scene.close()
        }
    }

    private companion object {
        const val PLACES = "测试地点"
        const val ONLY_AGENT = "馆zzzz"
    }
}
