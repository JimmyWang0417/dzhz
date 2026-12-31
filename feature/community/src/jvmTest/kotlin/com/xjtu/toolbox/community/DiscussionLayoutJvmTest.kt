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
import com.xjtu.toolbox.platform.keyValueStoreRootOverride
import kotlinx.coroutines.flow.MutableStateFlow
import java.nio.file.Files
import java.io.File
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
import coil3.asImage
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.Uri
import coil3.annotation.DelicateCoilApi
import coil3.decode.DataSource
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.request.Options
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import io.github.dzhz.ui.input.InputProfile
import io.github.dzhz.ui.motion.SharedAnimatedContent
import io.github.dzhz.ui.motion.sharedFade
import io.github.dzhz.ui.motion.sharedPage
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.math.abs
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

@OptIn(ExperimentalComposeUiApi::class, ExperimentalCoroutinesApi::class, DelicateCoilApi::class)
class DiscussionLayoutJvmTest {
    @Test
    fun inlineImageDuringCardTransitionKeepsActionsAndCommentsBelowBody() = SwingUtilities.invokeAndWait {
        val url = "https://github.com/user-attachments/assets/sample.png"
        val post = GithubDiscussion(
            "p", 1357, "帖子标题", "1.第一段![截图]($url)\n\n2.第二段\n3.第三段", "", "Demo",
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
        val clock = StandardTestDispatcher()
        val imageReady = CompletableDeferred<Unit>()
        // 让缩略图和行内图在转场途中同一帧返回，避免依赖网络、线程调度或真实时间。
        val previous = SingletonImageLoader.get(PlatformContext.INSTANCE)
        val loader = ImageLoader.Builder(PlatformContext.INSTANCE).coroutineContext(clock).components {
            add(object : Fetcher.Factory<Uri> {
                override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher = Fetcher {
                    imageReady.await()
                    val image = Bitmap().apply { allocN32Pixels(24, 24) }
                    ImageFetchResult(image.asImage(), isSampled = false, dataSource = DataSource.MEMORY)
                }
            })
        }.build()
        val detail = mutableStateOf(false)
        Dispatchers.setMain(clock)
        SingletonImageLoader.setUnsafe(loader)
        try {
            val scene = ImageComposeScene(360, 800, Density(1f), coroutineContext = clock) {
                CompositionLocalProvider(
                    LocalLifecycleOwner provides owner,
                    LocalViewModelStoreOwner provides owner,
                    LocalNavigationEventDispatcherOwner provides owner,
                ) {
                    XJTUToolBoxTheme(darkModeOverride = "light", inputProfile = InputProfile.Touch) {
                        SharedAnimatedContent(
                            targetState = detail.value, contentKey = { it }, transitionSpec = { sharedFade() }, label = "post",
                        ) { opened ->
                            if (opened) {
                                Box(Modifier.fillMaxSize().sharedPage(PostShared.card(post.id), 16.dp)) {
                                    DiscussionDetailScreen(post, repo, {}, {}, {})
                                }
                            } else DiscussionsScreen(
                                home, {}, {}, {}, {}, { detail.value = true }, onFilter = {}, onSections = {},
                                onRetryCategories = {}, onState = {}, onSort = {}, onAuthor = {}, me = "Demo", onAccount = {},
                            )
                        }
                    }
                }
            }
            try {
                var previousHeader: Float? = null
                var settled: Float? = null
                var initialTop = 0f
                var replyVisible = false
                for (frame in -30..110) {
                    if (frame == 0) detail.value = true
                    // 160 ms 时返回图片，1040 ms 时评论到达。
                    if (frame == 10) imageReady.complete(Unit)
                    clock.scheduler.advanceTimeBy(16L)
                    scene.render((frame + 31) * 16_000_000L).close()
                    clock.scheduler.runCurrent()
                    if (frame < 0) continue
                    val nodes = scene.semanticsOwners.flatMap { it.rootSemanticsNode.descendants() }
                    fun text(prefix: String) = nodes.firstOrNull { node ->
                        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text.startsWith(prefix) }
                    }?.boundsInRoot
                    val body = assertNotNull(text("2.第二段"))
                    if (frame == 10) initialTop = body.top
                    if (frame == 60) assertTrue(body.top < initialTop - 100f, "Image placeholder did not shrink")
                    val actions = assertNotNull(nodes.firstOrNull { node ->
                        "加表情" in node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                    }).boundsInRoot
                    val header = assertNotNull(text("评论")).top
                    assertTrue(
                        body.height > 0 && body.bottom <= actions.top && actions.bottom < header,
                        "Frame $frame: body=$body, actions=$actions, header=$header",
                    )
                    // 16 ms 内不应跳过两行正文；进入稳定期后，加载首条评论也不应移动标题。
                    previousHeader?.let { previous ->
                        assertTrue(abs(header - previous) < 48f, "Frame $frame: header jumped from $previous to $header")
                    }
                    previousHeader = header
                    if (frame == 60) settled = header
                    settled?.let { assertTrue(abs(it - header) < 1f, "Frame $frame: header moved after settling") }
                    if (text("延迟回复") != null) replyVisible = true
                }
                assertTrue(replyVisible, "Expected the delayed reply")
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

    @Test
    fun openingCardBeforeLikeCompletesKeepsTheSameCount() = SwingUtilities.invokeAndWait {
        val post = GithubDiscussion(
            "fixture", 42, "图书馆周末开放时间", "周末去图书馆，记得提前预约座位。", "", "Demo",
            GithubDiscussionCategory(DiscussionSection.CHAT.categoryIds.first(), "校园闲聊", false),
            0, false, canReact = true, reactions = listOf(GithubReaction(LIKE, 6, false)),
        )
        val pending = CompletableDeferred<Result<Unit>>()
        val session = object : GithubSession {
            override val login = MutableStateFlow<String?>("Demo")
            override suspend fun signIn(accessToken: GithubDeviceAccessToken) = error("offline")
            override fun signOut() = error("offline")
            override suspend fun get(path: String) = error("offline")
            override val repository = object : GithubDiscussionsRepository by GraphQlGithubDiscussionsRepository(
                token = { null }, transport = GithubHttpTransport { _, _, _ -> error("offline") },
            ) {
                override suspend fun categories(owner: String, name: String) = Result.success(listOf(post.category))
                override suspend fun list(owner: String, name: String, cursor: String?, query: DiscussionQuery) =
                    Result.success(GithubDiscussionPage("repo", listOf(post), null))
                override suspend fun detail(owner: String, name: String, number: Int) = Result.success(post)
                override suspend fun comments(id: String, cursor: String?) =
                    Result.success(GithubDiscussionComments(emptyList(), null))
                override suspend fun react(subjectId: String, content: String, add: Boolean) = pending.await()
            }
        }
        val auth = object : GithubDeviceAuthRepository {
            override val isConfigured = false
            override suspend fun start() = error("offline")
            override suspend fun poll(deviceCode: String) = error("offline")
        }
        val owner = object : LifecycleOwner, ViewModelStoreOwner, NavigationEventDispatcherOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
            override val viewModelStore = ViewModelStore()
            override val navigationEventDispatcher = NavigationEventDispatcher()
        }
        val clock = StandardTestDispatcher()
        val previousRoot = keyValueStoreRootOverride
        val root = Files.createTempDirectory("community-like").toFile()
        keyValueStoreRootOverride = root
        Dispatchers.setMain(clock)
        try {
            val scene = ImageComposeScene(390, 780, Density(1f), coroutineContext = clock) {
                CompositionLocalProvider(
                    LocalLifecycleOwner provides owner,
                    LocalViewModelStoreOwner provides owner,
                    LocalNavigationEventDispatcherOwner provides owner,
                ) {
                    XJTUToolBoxTheme(darkModeOverride = "light", inputProfile = InputProfile.Touch) {
                        CommunityScreen(session, auth, {})
                    }
                }
            }
            try {
                fun render(name: String) {
                    repeat(50) {
                        clock.scheduler.advanceTimeBy(16)
                        scene.render(clock.scheduler.currentTime * 1_000_000).close()
                        clock.scheduler.runCurrent()
                    }
                    val file = File("build/reports/layout/community-$name.png")
                    file.parentFile.mkdirs()
                    scene.render(clock.scheduler.currentTime * 1_000_000).use {
                        file.writeBytes(assertNotNull(it.encodeToData()).bytes)
                    }
                }
                fun nodes() = scene.semanticsOwners.flatMap { it.rootSemanticsNode.descendants() }
                fun SemanticsNode.hasText(value: String) = descendants().any { node ->
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == value }
                }
                fun click(node: SemanticsNode) = assertTrue(assertNotNull(node.config[SemanticsActions.OnClick].action).invoke())
                // 点赞按钮整个读作「赞 6」，数字不单独露出来
                fun likeButtons(count: Int) = nodes().filter {
                    it.config.getOrNull(SemanticsActions.OnClick) != null &&
                        "赞 $count" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                }
                render("before")
                click(likeButtons(6).last())
                render("liked")
                assertTrue(likeButtons(7).isNotEmpty())
                click(nodes().last { it.hasText(post.title) && it.config.getOrNull(SemanticsActions.OnClick) != null })
                render("detail")
                assertTrue(nodes().any { "加表情" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() })
                assertTrue(likeButtons(7).isNotEmpty())
                pending.complete(Result.success(Unit))
                render("confirmed")
                kotlin.test.assertEquals(2, likeButtons(7).size, "主帖和底栏都应显示已点赞")
                click(likeButtons(7).last())
                render("unliked")
                kotlin.test.assertEquals(2, likeButtons(6).size, "底栏取消后主帖也应恢复")
            } finally {
                scene.close()
            }
        } finally {
            owner.viewModelStore.clear()
            Dispatchers.resetMain()
            keyValueStoreRootOverride = previousRoot
            root.deleteRecursively()
        }
    }

    private fun SemanticsNode.descendants(): Sequence<SemanticsNode> = sequence {
        yield(this@descendants)
        children.forEach { yieldAll(it.descendants()) }
    }
}
