package com.xjtu.toolbox.community

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.Uri
import coil3.annotation.DelicateCoilApi
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.request.Options
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import io.github.dzhz.ui.input.InputProfile
import io.github.dzhz.ui.motion.SharedAnimatedContent
import io.github.dzhz.ui.motion.sharedFade
import io.github.dzhz.ui.motion.sharedPage
import java.io.IOException
import javax.swing.SwingUtilities
import kotlin.math.abs
import kotlin.math.sign
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.jetbrains.skia.Bitmap

/** 正文图片加载慢、失败、重试时，帖子页的高度最多变一次，不来回跳（#1397）。 */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalCoroutinesApi::class, DelicateCoilApi::class)
class DiscussionImageLayoutJvmTest {
    /** 每次请求交一份结果：图片大小，null 是失败。 */
    private var image = CompletableDeferred<Pair<Int, Int>?>()

    /** 每条测试用不同的地址：见过的图会记住大小，共用一个地址就测不到第一次加载。 */
    private val url = "https://github.com/user-attachments/assets/${++serial}"

    /** 文字和截图写在同一行，和 #1397 的原帖一样。 */
    private val sameLine = "1.扇形图很奇怪![Screenshot.jpg]($url)\n\n\n2.点赞不会实时取消\n\n$LAST_LINE"

    @Test
    fun `转场途中加载出截图：之后不来回跳，按钮不压正文`() = post(sameLine) {
        frames(10)
        image.complete(SCREENSHOT)
        frames(300)
        assertSettledOnce(from = 0)
    }

    @Test
    fun `截图加载很慢：等的时候不动，出来后只变一次`() = post(sameLine) {
        frames(120)
        val before = headers.last()
        frames(120)
        assertEquals(before, headers.last(), 1f, "图片还没回来，页面不应当动")
        image.complete(SCREENSHOT)
        val start = headers.size
        frames(150)
        assertSettledOnce(from = start)
    }

    @Test
    fun `截图加载失败：高度不变，能重试，重试成功后只变一次`() = post(sameLine) {
        frames(120)
        val before = headers.last()
        image.complete(null)
        frames(60)
        assertEquals(before, headers.last(), 1f, "加载失败不应改变高度")

        image = CompletableDeferred()
        click(assertNotNull(find("图片加载失败"), "应当说明加载失败"))
        frames(60)
        assertEquals(before, headers.last(), 1f, "重试时不应改变高度")
        image.complete(SCREENSHOT)
        val start = headers.size
        frames(150)
        assertSettledOnce(from = start)
    }

    @Test
    fun `列表项里的截图：同样只变一次，留在那一项下面`() = post("- 第一条说明![a]($url)\n- 第二条说明") {
        frames(120)
        image.complete(SCREENSHOT)
        val start = headers.size
        frames(150)
        assertSettledOnce(from = start)
        val first = assertNotNull(find("第一条说明")).boundsInRoot
        val second = assertNotNull(find("第二条说明")).boundsInRoot
        assertTrue(second.top - first.bottom > 300f, "截图应当在两条之间：$first $second")
    }

    @Test
    fun `引用里的截图：同样只变一次`() = post("> 引用的话![a]($url)\n\n正文") {
        frames(120)
        image.complete(SCREENSHOT)
        val start = headers.size
        frames(150)
        assertSettledOnce(from = start)
    }

    @Test
    fun `表格里文字后面的截图：能看到，只变一次`() = post("| 修复前 | 修复后 |\n|---|---|\n| 说明文字![截图]($url) | 没有图 |") {
        frames(120)
        image.complete(SCREENSHOT)
        val start = headers.size
        frames(150)
        assertSettledOnce(from = start)
        val words = assertNotNull(find("说明文字")).boundsInRoot
        val picture = assertNotNull(findDescribed("截图"), "表格里应当有图").boundsInRoot
        assertTrue(picture.height > 100f && picture.top >= words.bottom, "图应当完整显示在文字下面：$words $picture")
    }

    @Test
    fun `表头里并排的截图：能看到，只变一次`() = post("| 说明![截图]($url) | 右边 |\n|---|---|\n| 前 | 后 |") {
        frames(120)
        image.complete(SCREENSHOT)
        val start = headers.size
        frames(150)
        assertSettledOnce(from = start)
        assertTrue(assertNotNull(findDescribed("截图"), "表头里应当有图").boundsInRoot.height > 100f)
    }

    private inner class Page(private val clock: FrameClock, private val scene: ImageComposeScene) {
        /** 每一帧「评论」标题的位置：正文、图片、按钮的高度一变，它就跟着动。 */
        val headers = mutableListOf<Float>()

        fun frames(count: Int) = repeat(count) {
            clock.advance { scene.render(it).close() }
            val header = find("评论")?.boundsInRoot ?: return@repeat
            headers += header.top
            // 途中任何一帧都不能压住
            val actions = findDescribed("加表情")?.boundsInRoot ?: return@repeat
            assertTrue(actions.bottom < header.top, "第 ${headers.size} 帧评论标题压住了按钮：$actions $header")
            val body = find(LAST_LINE)?.boundsInRoot ?: return@repeat
            assertTrue(body.bottom <= actions.top, "第 ${headers.size} 帧按钮压住了正文：$body $actions")
        }

        private fun nodes(): Sequence<SemanticsNode> =
            scene.semanticsOwners.asSequence().flatMap { it.rootSemanticsNode.descendants() }

        fun find(prefix: String): SemanticsNode? = nodes().firstOrNull { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text.startsWith(prefix) }
        }

        fun findDescribed(text: String): SemanticsNode? =
            nodes().firstOrNull { text in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }

        fun click(node: SemanticsNode) {
            val target = generateSequence(node) { it.parent }.first { it.config.getOrNull(SemanticsActions.OnClick) != null }
            assertTrue(assertNotNull(target.config[SemanticsActions.OnClick].action).invoke())
        }

        /** 从第 [from] 帧起，标题只挪一次：只朝一个方向，中间不停下，最后停住。 */
        fun assertSettledOnce(from: Int) {
            val moves = headers.drop(from).zipWithNext { a, b -> b - a }.filter { abs(it) > 0.5f }
            val turns = moves.map { sign(it) }.zipWithNext().count { (a, b) -> a != b }
            // 打开时整张卡片展开本身会让标题动一下，图片再变一次，最多换一次方向
            assertTrue(turns <= if (from == 0) 1 else 0, "来回跳了 $turns 次：${headers.drop(from).map { it.toInt() }}")
            if (from > 0) {
                val moving = headers.drop(from).zipWithNext { a, b -> abs(b - a) > 0.5f }
                    .mapIndexedNotNull { i, moved -> i.takeIf { moved } }
                assertTrue(moving.isNotEmpty(), "图片出来后页面应当变高")
                // 位置按整像素取，动画收尾时会停一两帧；停得更久才是又变了一次
                val pauses = moving.zipWithNext().count { (a, b) -> b - a > 5 }
                assertEquals(0, pauses, "分成了几次变：${headers.drop(from).map { it.toInt() }}")
            }
            val tail = headers.takeLast(60)
            assertTrue(tail.max() - tail.min() < 1f, "最后没有停住：${tail.map { it.toInt() }}")
        }
    }

    /** 从列表点开一篇帖子，[check] 从点开那一帧开始推。图片由 [image] 决定何时回来。 */
    private fun post(body: String, check: Page.() -> Unit) = SwingUtilities.invokeAndWait {
        val post = GithubDiscussion(
            "p", 1357, "帖子标题", body, "", "Demo",
            GithubDiscussionCategory("category", "开发讨论", false), 1, false, canReact = true,
        )
        val home = DiscussionsUiState(items = listOf(post), categories = listOf(post.category), loaded = true)
        val repo = object : GithubDiscussionsRepository by GraphQlGithubDiscussionsRepository(
            token = { null }, transport = GithubHttpTransport { _, _, _ -> error("Unexpected request") },
        ) {
            override suspend fun detail(owner: String, name: String, number: Int) = Result.success(post)
            override suspend fun comments(id: String, cursor: String?): Result<GithubDiscussionComments> {
                delay(1040)
                return Result.success(GithubDiscussionComments(listOf(GithubDiscussionComment("c", "延迟回复", "User", false)), null))
            }
        }
        val owner = object : LifecycleOwner, ViewModelStoreOwner, NavigationEventDispatcherOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
            override val viewModelStore = ViewModelStore()
            override val navigationEventDispatcher = NavigationEventDispatcher()
        }
        val dispatcher = StandardTestDispatcher()
        val clock = FrameClock { frame ->
            dispatcher.scheduler.advanceTimeBy(16L)
            frame()
            dispatcher.scheduler.runCurrent()
        }
        val previous = SingletonImageLoader.get(PlatformContext.INSTANCE)
        val loader = ImageLoader.Builder(PlatformContext.INSTANCE).coroutineContext(dispatcher).components {
            add(object : Fetcher.Factory<Uri> {
                override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher = Fetcher {
                    val (width, height) = image.await() ?: throw IOException("加载失败")
                    val bitmap = Bitmap().apply { allocN32Pixels(width, height) }
                    ImageFetchResult(bitmap.asImage(), isSampled = false, dataSource = DataSource.NETWORK)
                }
            })
        }.build()
        val opened = mutableStateOf(false)
        Dispatchers.setMain(dispatcher)
        SingletonImageLoader.setUnsafe(loader)
        try {
            // 窗口开高一些，整篇正文和评论标题始终都在画面里
            val scene = ImageComposeScene(360, 1600, Density(1f), coroutineContext = dispatcher) {
                CompositionLocalProvider(
                    LocalLifecycleOwner provides owner,
                    LocalViewModelStoreOwner provides owner,
                    LocalNavigationEventDispatcherOwner provides owner,
                ) {
                    XJTUToolBoxTheme(darkModeOverride = "light", inputProfile = InputProfile.Touch) {
                        SharedAnimatedContent(
                            targetState = opened.value, contentKey = { it }, transitionSpec = { sharedFade() }, label = "post",
                        ) { detail ->
                            if (detail) {
                                Box(Modifier.fillMaxSize().sharedPage(PostShared.card(post.id), 16.dp)) {
                                    DiscussionDetailScreen(post, repo, {}, {}, {})
                                }
                            } else DiscussionsScreen(
                                home, {}, {}, {}, {}, { opened.value = true }, onFilter = {}, onSections = {},
                                onRetryCategories = {}, onState = {}, onSort = {}, onAuthor = {}, me = "Demo", onAccount = {},
                            )
                        }
                    }
                }
            }
            try {
                val page = Page(clock, scene)
                page.frames(30)
                opened.value = true
                page.headers.clear()
                page.check()
            } finally {
                scene.close()
            }
        } finally {
            owner.viewModelStore.clear()
            SingletonImageLoader.setUnsafe(previous)
            loader.shutdown()
            Dispatchers.resetMain()
        }
    }

    /** 协程和画面共用一个虚拟时钟，不看真实时间。 */
    private class FrameClock(private val step: (frame: () -> Unit) -> Unit) {
        private var now = 0L
        fun advance(render: (Long) -> Unit) = step {
            now += 16_000_000L
            render(now)
        }
    }

    private fun SemanticsNode.descendants(): Sequence<SemanticsNode> = sequence {
        yield(this@descendants)
        children.forEach { yieldAll(it.descendants()) }
    }

    private companion object {
        const val LAST_LINE = "3.整体太圆润"
        var serial = 0
        val SCREENSHOT = 1080 to 1600
    }
}
