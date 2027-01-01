@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.xjtu.toolbox.jiaocai

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import com.xjtu.toolbox.jiaocai1.Jiaocai1Book
import com.xjtu.toolbox.jiaocai1.Jiaocai1BookHandle
import com.xjtu.toolbox.jiaocai1.Jiaocai1BrowseContent
import com.xjtu.toolbox.jiaocai1.Jiaocai1Category
import com.xjtu.toolbox.jiaocai1.Jiaocai1Page
import com.xjtu.toolbox.jiaocai1.Jiaocai1PageImages
import com.xjtu.toolbox.jiaocai1.Jiaocai1SearchField
import com.xjtu.toolbox.jiaocai1.Jiaocai1SearchResult
import com.xjtu.toolbox.jiaocai1.Jiaocai1ShelfRecord
import com.xjtu.toolbox.jiaocai1.Jiaocai1ShelfStore
import com.xjtu.toolbox.jiaocai1.Jiaocai1Source
import com.xjtu.toolbox.jiaocai1.Jiaocai1ViewModel
import io.github.dzhz.ui.adaptive.AdaptiveCardGrid
import io.github.dzhz.ui.glass.LocalGlassScrollReporter
import io.github.dzhz.ui.glass.backgroundAlphaState
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import io.github.dzhz.ui.theme.DzhzTheme
import javax.swing.SwingUtilities
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/** 查教材、全文库两栏的检索框固定在顶栏下面，列表到不了顶栏后面，滚动时顶栏不该起雾盖住检索框。 */
class TextbookSearchBarTest {
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `查教材往下滚，顶栏不起雾`() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val vm = JiaocaiViewModel()
        vm.bind(Catalog)
        vm.searchWith("数学")
        assertEquals(0f, fogAfterScroll { JiaocaiSearchContent(Catalog, NoTextbooks, null, vm, { _, _ -> }) })
    }

    @Test
    fun `全文库往下滚，顶栏不起雾`() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val vm = Jiaocai1ViewModel(Library, EmptyShelf)
        vm.keyword = "数学"
        vm.search(1)
        val images = Jiaocai1PageImages(Library)
        assertEquals(0f, fogAfterScroll { Jiaocai1BrowseContent(vm, images, active = true, onOpenBook = { _, _ -> }) })
    }

    @Test
    fun `能滚到顶栏后面的列表照常起雾`() {
        assertTrue(fogAfterScroll { AdaptiveCardGrid(Modifier.fillMaxSize()) { items(40) { Box(Modifier.fillMaxWidth().height(80.dp)) } } } > 0.9f)
    }

    /** 列表往下滚 400 以后顶栏底色有多浓。 */
    private fun fogAfterScroll(content: @Composable () -> Unit): Float {
        var fog = -1f
        SwingUtilities.invokeAndWait {
            val owner = object : NavigationEventDispatcherOwner {
                override val navigationEventDispatcher = NavigationEventDispatcher()
            }
            val scene = ImageComposeScene(412, 700, Density(1f)) {
                val bar = rememberGlassTopAppBarScrollBehavior()
                val alpha by bar.backgroundAlphaState()
                val now = alpha
                SideEffect { fog = now }
                DzhzTheme(dark = false, applySystemBars = false) {
                    CompositionLocalProvider(
                        LocalNavigationEventDispatcherOwner provides owner,
                        LocalGlassScrollReporter provides bar,
                        content = content,
                    )
                }
            }
            var time = 0L
            fun frames() = repeat(90) {
                time += 16_000_000L
                scene.render(time).close()
            }
            fun tree(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::tree)
            fun list() = scene.semanticsOwners.flatMap { tree(it.rootSemanticsNode) }
                .first { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null }
            try {
                frames()
                list().config[SemanticsActions.ScrollBy].action!!(0f, 400f)
                frames()
                assertTrue(list().config[SemanticsProperties.VerticalScrollAxisRange].value() > 0f, "列表没有滚动")
            } finally {
                scene.close()
            }
        }
        return fog
    }

    private object Catalog : JiaocaiSource {
        override suspend fun search(keyword: String) = List(40) { JiaocaiBook(id = "$it", title = "$keyword $it") }
        override suspend fun fetchSsno(book: JiaocaiBook): String? = null
    }

    private object NoTextbooks : JiaocaiTermTextbooks {
        override suspend fun currentTerm() = emptyList<JiaocaiTermTextbook>()
    }

    private object Library : Jiaocai1Source {
        override suspend fun classifyTree() = emptyList<Jiaocai1Category>()
        override suspend fun search(keyword: String, field: Jiaocai1SearchField, cls: String, page: Int) =
            Jiaocai1SearchResult(List(40) { Jiaocai1Book(ssno = "$it", title = "$keyword $it") }, totalRows = 40)
        override suspend fun openBook(ssno: String): Jiaocai1BookHandle? = null
        override suspend fun pageBytes(handle: Jiaocai1BookHandle, page: Jiaocai1Page): ByteArray? = null
        override suspend fun coverBytes(url: String): ByteArray? = null
        override fun prefetchWindow(handle: Jiaocai1BookHandle, center: Int) = Unit
        override suspend fun evictBook(ssno: String) = Unit
        override fun closePages() = Unit
    }

    private object EmptyShelf : Jiaocai1ShelfStore {
        override fun observeAll(): Flow<List<Jiaocai1ShelfRecord>> = flowOf(emptyList())
        override suspend fun get(ssno: String): Jiaocai1ShelfRecord? = null
        override suspend fun upsert(row: Jiaocai1ShelfRecord) = Unit
        override suspend fun updateProgress(ssno: String, index: Int, at: Long, totalPages: Int) = Unit
        override suspend fun delete(ssno: String) = Unit
        override fun saveProgressOnLeave(ssno: String, index: Int, at: Long, totalPages: Int) = Unit
    }
}
