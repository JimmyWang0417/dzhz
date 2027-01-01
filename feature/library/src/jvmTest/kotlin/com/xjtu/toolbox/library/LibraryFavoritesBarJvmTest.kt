@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.xjtu.toolbox.library

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.lifecycle.viewModelScope
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import com.xjtu.toolbox.demo.DemoLibrarySource
import com.xjtu.toolbox.library.l10n.LibraryStrings
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import io.github.dzhz.ui.glass.LocalTabRoot
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlinx.coroutines.cancel

class LibraryFavoritesBarJvmTest {
    @Test
    fun `快捷座位和分类条在顶栏里，不和列表一起被模糊`() = SwingUtilities.invokeAndWait {
        val prefs = keyValueStore("library_favorites_demo")
        val shortcut = "xingqing3floor-东区|A02"
        val listed = "xingqing4floor-西区|B09"
        try {
            prefs.putStringSet("favorite_seats", setOf(shortcut, listed))
            LibraryFavorites.update(true) { it.arrangement.copy(categories = listOf("靠窗"), shortcuts = listOf(shortcut)) }
            for (tabRoot in listOf(true, false)) check(tabRoot)
        } finally {
            prefs.clear()
        }
    }

    private fun check(tabRoot: Boolean) {
        val strings = LibraryStrings.current
        val vm = LibraryViewModel(DemoLibrarySource(Clock.System), demo = true)
        val owner = object : NavigationEventDispatcherOwner {
            override val navigationEventDispatcher = NavigationEventDispatcher()
        }
        val scene = ImageComposeScene(412, 915, Density(1f)) {
            CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides owner, LocalTabRoot provides tabRoot) {
                XJTUToolBoxTheme(darkModeOverride = "light") { LibraryFavoritesPage(vm, onBack = {}, onPick = {}, open = true) }
            }
        }
        try {
            repeat(10) { scene.render(it * 16_000_000L).close() }
            fun tree(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::tree)
            val nodes = scene.semanticsOwners.flatMap { tree(it.unmergedRootSemanticsNode) }
            fun above(text: String): List<LayoutInfo> {
                val node = nodes.firstOrNull { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text } }
                return generateSequence<LayoutInfo>(assertNotNull(node, "没有找到「$text」").layoutInfo) { it.parentInfo }.toList()
            }
            // 标题和快捷座位共同所在的最小一块就是顶栏
            val title = above(strings.favoriteSeatsTitle)
            val bar = above(strings.shortcutSeats).first { it in title }
            assertTrue(bar in above("靠窗"))
            assertFalse(bar in above(strings.favoriteSeatNumber("B09")), "收藏列表应排在顶栏后面")
        } finally {
            scene.close()
            vm.viewModelScope.cancel()
        }
    }
}
