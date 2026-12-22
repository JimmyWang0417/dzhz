package com.xjtu.toolbox.community

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.xjtu.toolbox.ui.components.LocalPageWallpaper
import com.xjtu.toolbox.ui.components.PageWallpaper
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import java.io.File
import javax.swing.SwingUtilities
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.skia.Bitmap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import top.yukonga.miuix.kmp.theme.MiuixTheme

@OptIn(ExperimentalComposeUiApi::class)
class CommunityNavigationJvmTest {
    private val chat = category(DiscussionSection.CHAT.categoryIds[0], "校园闲聊")
    private val notice = category(DiscussionSection.PLUGINS.categoryIds[0], "插件公告")
    private val publish = category(DiscussionSection.PLUGINS.categoryIds[1], "插件开发与发布")
    private val request = category(DiscussionSection.PLUGINS.categoryIds[2], "插件请求")
    private val help = category(DiscussionSection.FEEDBACK.categoryIds[1], "求助与反馈")

    @Test
    fun toolbarOpensTheOriginalPostExternallyWhileBodyLinksStayInTheForum() {
        val browser = mutableListOf<String>()
        val followed = mutableListOf<Int>()
        val links = CommunityPostLinks({ true }, browser::add) { number, _ -> followed.add(number) }
        val post = "${CommunityRepo.WEB_URL}/42"
        links.openInBrowser(post)
        assertEquals(listOf(post), browser)
        assertTrue(followed.isEmpty())
        links.openUri(post)
        val anchored = "$post#discussioncomment-100"
        val other = "https://github.com/other/project/discussions/42"
        links.openUri(anchored)
        links.openUri(other)
        assertEquals(listOf(42), followed)
        assertEquals(listOf(post, anchored, other), browser)
    }

    @Test
    fun leavingThePostSuppressesLateBrowserFallbackAndToolbarActions() {
        var current = true
        var fallback: (() -> Unit)? = null
        val browser = mutableListOf<String>()
        val links = CommunityPostLinks({ current }, browser::add) { _, failure -> fallback = failure }
        val post = "${CommunityRepo.WEB_URL}/42"
        links.openUri(post)
        assertNotNull(fallback).invoke()
        assertEquals(listOf(post), browser)
        links.openUri(post)
        current = false
        assertNotNull(fallback).invoke()
        links.openInBrowser(post)
        links.openUri("$post#discussioncomment-100")
        assertEquals(listOf(post), browser)
    }

    @Test
    fun returningToAPostRestoresOnlyItsNumberAndCorrectBackDestination() = runTest {
        val first = post(chat, "first")
        val second = post(chat, "second").copy(number = 2)
        var exits = 0
        val posts = CommunityPosts(1)
        posts.restore({ Result.success(first) }) { error("missing post") }
        assertTrue(posts.fetched)
        posts.follow(first.id, 2, { Result.success(second) }) { error("missing linked post") }
        posts.close(first.id) { exits++ }
        assertEquals(second, posts.open)
        val restored = CommunityPosts.restored(posts.snapshot())
        val refreshed = second.copy(title = "new title", canEdit = false)
        restored.restore({ number -> assertEquals(2, number); Result.success(refreshed) }) { error("missing") }
        assertEquals(refreshed, restored.open)
        restored.close(second.id) { exits++ }
        assertEquals(1, exits)

        val fallback = CommunityPosts(42)
        fallback.restore({ Result.failure(IllegalArgumentException()) }) {}
        fallback.select(second)
        val fromList = CommunityPosts.restored(fallback.snapshot())
        fromList.restore({ Result.success(second) }) { error("missing post") }
        fromList.close(second.id) { exits++ }
        assertEquals(null, fromList.open)
        assertEquals(1, exits)
    }

    @Test
    fun switchingGithubAccountDoesNotLaunchTheOldPostLinkInABrowser() = runTest {
        val first = post(chat, "first")
        val posts = CommunityPosts(null)
        posts.select(first)
        posts.follow(first.id, 2, { Result.failure(GithubSignedOutException()) }) { error("stale external fallback") }
        assertEquals(first, posts.open)
        var fallback = false
        posts.follow(first.id, 2, { Result.failure(IllegalStateException()) }) { fallback = true }
        assertTrue(fallback)
    }

    @Test
    fun lateEntryOrLinkResultCannotReplaceNewerNavigation() = runTest {
        val first = post(chat, "first")
        val second = post(chat, "second").copy(number = 2)
        val posts = CommunityPosts(1)
        val launchResult = CompletableDeferred<Result<GithubDiscussion>>()
        val initial = launch(start = CoroutineStart.UNDISPATCHED) {
            posts.restore({ launchResult.await() }) { error("stale failure") }
        }
        posts.select(second)
        launchResult.complete(Result.success(first))
        initial.join()
        assertEquals(second, posts.open)
        val linkResult = CompletableDeferred<Result<GithubDiscussion>>()
        val link = launch(start = CoroutineStart.UNDISPATCHED) {
            posts.follow(second.id, 1, { linkResult.await() }) { error("stale external fallback") }
        }
        posts.close(second.id) { error("manual selection should return to the list") }
        linkResult.complete(Result.failure(IllegalArgumentException()))
        link.join()
        assertEquals(null, posts.open)
    }

    @Test
    fun sectionsFollowGitHubOrderAndRetainUnknownCategories() {
        val renamedNotice = notice.copy(name = "插件通知", slug = "plugin-notice")
        val unknown = category("new", "新分类")
        val sections = discussionSections(listOf(request, unknown, renamedNotice, chat, publish))
        assertEquals(listOf(DiscussionSection.CHAT, DiscussionSection.PLUGINS, DiscussionSection.OTHER), sections.keys.toList())
        assertEquals(listOf(renamedNotice, publish, request), sections[DiscussionSection.PLUGINS])
        assertEquals(listOf(unknown), sections[DiscussionSection.OTHER])
    }

    @Test
    fun narrowSectionChipsRenderBeforeCategoriesLoad() {
        SwingUtilities.invokeAndWait {
            val scene = ImageComposeScene(390, 780, Density(1f)) {
                XJTUToolBoxTheme(darkModeOverride = "light") {
                    Box(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface)) {
                        DiscussionsScreen(
                            state = DiscussionsUiState(categories = emptyList(), loading = true),
                            onBack = {}, onRefresh = {}, onLoadMore = {}, onCreate = {}, onOpen = {},
                            onFilter = {}, onRetryCategories = {}, onSections = {},
                            onState = {}, onSort = {}, onAuthor = {}, me = "fixture", onAccount = {},
                        )
                    }
                }
            }
            try {
                scene.render(0L)
                val labels = scene.semanticsOwners.flatMap { allNodes(it.rootSemanticsNode) }.flatMap { it.labels() }
                assertTrue("全部" in labels && "闲聊" in labels && "建议与反馈" in labels && "插件分享" in labels)
            } finally {
                scene.close()
            }
        }
    }

    private val signedOutSession = object : GithubSession {
        override val login = MutableStateFlow<String?>(null)
        override val repository: GithubDiscussionsRepository get() = error("No session")
        override suspend fun signIn(accessToken: GithubDeviceAccessToken): Result<String> =
            error("Unexpected sign-in")
        override fun signOut() = Unit
    }

    @Test
    fun manualLoginClassifiesApiErrorsWithoutEchoingExceptionDetails() {
        assertTrue("无效" in githubTokenFailure(GithubApiException(401)))
        assertTrue("权限" in githubTokenFailure(GithubApiException(403)))
        assertTrue("频繁" in githubTokenFailure(GithubApiException(403, rateLimited = true)))
        assertTrue("频繁" in githubTokenFailure(GithubApiException(429)))
        assertTrue("网络" in githubTokenFailure(java.net.UnknownHostException()))
        assertEquals("GitHub 登录失败，请稍后重试。", githubTokenFailure(IllegalStateException("401 fixture")))
    }

    @Test
    fun tokenFieldIsMaskedAndLoginMethodCannotChangeDuringDeviceCodeRequest() {
        SwingUtilities.invokeAndWait {
            for (web in listOf(false, true)) {
                val auth = object : GithubDeviceAuthRepository {
                    override val isConfigured = !web
                    override val supportsManualToken = web
                    override suspend fun start(): Result<GithubDeviceAuthorization> = kotlinx.coroutines.awaitCancellation()
                    override suspend fun poll(deviceCode: String): Result<GithubDevicePollResult> = error("Unexpected poll")
                }
                val scene = ImageComposeScene(390, 780, Density(1f)) {
                    XJTUToolBoxTheme(darkModeOverride = "light") {
                        CommunityScreen(signedOutSession, auth, onBack = {})
                    }
                }
                try {
                    var time = 0L
                    fun render() {
                        repeat(4) {
                            scene.render(time)
                            time += 40_000_000L
                        }
                    }
                    fun nodes() = scene.semanticsOwners.flatMap { allNodes(it.rootSemanticsNode) }
                    fun button(label: String) = nodes().first {
                        label in it.labels() && it.config.getOrNull(SemanticsActions.OnClick) != null
                    }
                    fun click(label: String) {
                        assertTrue(assertNotNull(button(label).config.getOrNull(SemanticsActions.OnClick)?.action).invoke())
                        render()
                    }
                    render()
                    if (!web) click("手动输入token登录")
                    val location = if (web) "当前浏览器" else "本机的安全存储"
                    assertTrue(nodes().flatMap { it.labels() }.any { location in it })
                    assertTrue(nodes().any { it.config.getOrNull(SemanticsProperties.Password) != null })
                    if (!web) {
                        click("改用设备码登录")
                        click("用 GitHub 登录")
                        assertNotNull(button("手动输入token登录").config.getOrNull(SemanticsProperties.Disabled))
                    }
                } finally {
                    scene.close()
                }
            }
        }
    }

    @Test
    fun communityScaffoldRevealsSharedWallpaperAndUsesThemeSurfaceWhenDisabled() {
        SwingUtilities.invokeAndWait {
            val wallpaper = mutableStateOf<PageWallpaper?>(PageWallpaper(image = "fixture", blur = 0))
            val wallpaperColor = Color(0xFF376DA8)
            val auth = object : GithubDeviceAuthRepository {
                override val isConfigured = false
                override suspend fun start(): Result<GithubDeviceAuthorization> = error("Unexpected device flow")
                override suspend fun poll(deviceCode: String): Result<GithubDevicePollResult> =
                    error("Unexpected device flow")
            }
            var surfaceArgb = 0
            val scene = ImageComposeScene(390, 780, Density(1f)) {
                XJTUToolBoxTheme(darkModeOverride = "light") {
                    surfaceArgb = MiuixTheme.colorScheme.surface.toArgb()
                    // 模拟宿主在 Scaffold 后面画的壁纸，不依赖平台图片加载。
                    Box(Modifier.fillMaxSize().background(wallpaperColor)) {
                        CompositionLocalProvider(LocalPageWallpaper provides wallpaper.value) {
                            CommunityScreen(signedOutSession, auth, onBack = {})
                        }
                    }
                }
            }
            try {
                fun pageBottomColor(time: Long): Int = Bitmap.makeFromImage(scene.render(time)).use {
                    it.getColor(20, 740)
                }

                assertEquals(wallpaperColor.toArgb(), pageBottomColor(0L))
                wallpaper.value = null
                assertEquals(surfaceArgb, pageBottomColor(16_000_000L))
            } finally {
                scene.close()
            }
        }
    }

    @Test
    fun extractDiscussionImagesSkipsCodeBlocksAndDeduplicates() {
        val body = """
            看图 ![樱花](https://example.com/a.jpg) 和 <img src="https://example.com/b.png" width="300" />
            ```markdown
            ![代码里的图](https://example.com/code.jpg)
            ```
            再来一张重复的 ![重复](https://example.com/a.jpg) 与 ![第三张](<https://example.com/c.webp> "说明")
        """.trimIndent()
        assertEquals(
            listOf("https://example.com/a.jpg", "https://example.com/b.png", "https://example.com/c.webp"),
            extractDiscussionImages(body),
        )
    }

    @Test
    fun thumbnailsSkipUnsupportedSourcesBeforeChoosingThreeAndKeepOverflow() {
        val allowed = (1..4).map { "https://raw.githubusercontent.com/a/b/main/p($it).png" }
        val urls = listOf("https://example.org/outside.png") + allowed
        val body = urls.joinToString("") { communityImageMarkdown(it) }
        val thumbnails = extractDiscussionImages(body) { it.startsWith("https://raw.githubusercontent.com/") }
        assertEquals(allowed, thumbnails)
        assertEquals(allowed.take(3), thumbnails.take(3))
        assertEquals(emptyList<String>(), extractDiscussionImages(body) { false })
        assertEquals(urls, communityImageUrls(body))
    }

    @Test
    fun wideSidebarSwitchesSections() = verifyNavigation(width = 900)

    @Test
    fun narrowSectionChipsSwitchDirectlyAndToolbarHasOnlyTwoActions() = verifyNavigation(width = 390)

    private fun verifyNavigation(width: Int) {
        SwingUtilities.invokeAndWait {
            val filter = mutableStateOf<String?>(null)
            val sections = mutableStateOf(emptySet<DiscussionSection>())
            var opened: GithubDiscussion? = null
            var accountClicked = false
            val pinned = post(notice, "置顶使用说明").copy(pinned = true)
            val pinned2 = post(notice, "社区发帖规范").copy(pinned = true)
            val pinned3 = post(notice, "历史版本归档").copy(pinned = true)
            val categories = listOf(
                chat, category(DiscussionSection.ANNOUNCEMENTS.categoryIds[0], "用户反馈"),
                category(DiscussionSection.ANNOUNCEMENTS.categoryIds[1], "通知公告"),
                category(DiscussionSection.FEEDBACK.categoryIds[0], "功能建议"), help,
                category(DiscussionSection.DEVELOPMENT.categoryIds[0], "加入我们"),
                category(DiscussionSection.DEVELOPMENT.categoryIds[1], "开发讨论"), notice, publish, request,
            )
            val posts = listOf(
                pinned,
                pinned2,
                pinned3,
                post(help, "怎么查看新版社区"),
                post(notice, "插件发布与反馈说明"),
                post(notice, "近期插件更新汇总"),
                post(publish, "课表工具插件"),
                post(request, "希望加一个图书馆查询插件"),
            )
            val scene = ImageComposeScene(width, 780, Density(1f)) {
                XJTUToolBoxTheme(darkModeOverride = "light") {
                    Box(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface)) {
                        DiscussionsScreen(
                            state = DiscussionsUiState(
                                categories = categories,
                                sections = sections.value,
                                filter = filter.value,
                            ).let { state ->
                                val scope = state.scope()
                                state.copy(items = posts.filter { scope.isEmpty() || it.category in scope })
                            },
                            onBack = {}, onRefresh = {}, onLoadMore = {}, onCreate = {}, onOpen = { opened = it },
                            onFilter = { filter.value = it }, onRetryCategories = {},
                            onSections = { sections.value = it; filter.value = null },
                            onState = {}, onSort = {}, onAuthor = {}, me = "fixture",
                            onAccount = { accountClicked = true },
                        )
                    }
                }
            }
            try {
                var time = 0L
                fun render(screenshot: String? = null) {
                    repeat(5) {
                        scene.render(time)
                        time += 40_000_000L
                    }
                    if (screenshot != null) {
                        val image = scene.render(time)
                        val file = File("build/reports/layout/$screenshot")
                        file.parentFile.mkdirs()
                        file.writeBytes(assertNotNull(image.encodeToData()).bytes)
                    }
                }
                fun nodes() = scene.semanticsOwners.flatMap { allNodes(it.rootSemanticsNode) }
                fun contains(text: String) = nodes().any { text in it.labels() }
                fun click(text: String) {
                    val action = nodes().firstNotNullOfOrNull { node ->
                        node.config.getOrNull(SemanticsActions.OnClick)?.action?.takeIf { text in node.labels() }
                    }
                    assertTrue(assertNotNull(action, "找不到可点击的「$text」").invoke())
                }

                val wide = width >= 600
                render()
                // 顶栏只保留「发帖」与「更多」，不再有独立的「打开社区分区」和「GitHub 账号」按钮
                assertTrue(contains("发帖") && contains("更多"))
                assertEquals(false, contains("打开社区分区"))
                assertEquals(false, contains("GitHub 账号"))

                // 公告式置顶栏：默认露出前 2 条置顶，超出 2 条可展开/收起
                assertTrue(contains(pinned.title) && contains(pinned2.title) && contains("最近更新") && contains("怎么查看新版社区"))
                assertEquals(false, contains(pinned3.title))
                click(pinned.title)
                assertEquals(pinned, opened)
                click("查看全部 3 条置顶")
                render()
                assertTrue(contains(pinned3.title))
                click("收起置顶")
                render()
                assertEquals(false, contains(pinned3.title))

                if (wide) {
                    assertTrue(contains("全部讨论"))
                    click("插件分享")
                    render()
                    assertEquals(setOf(DiscussionSection.PLUGINS), sections.value)
                    assertTrue(contains("插件发布与反馈说明"))
                    assertEquals(false, contains("怎么查看新版社区"))

                    click("建议与反馈")
                    render("community-wide.png")
                    assertEquals(setOf(DiscussionSection.PLUGINS, DiscussionSection.FEEDBACK), sections.value)
                    assertTrue(contains("插件发布与反馈说明") && contains("怎么查看新版社区"))

                    click("全部讨论")
                    render()
                    assertEquals(emptySet(), sections.value)
                } else {
                    assertEquals(false, contains("全部讨论"))
                    assertTrue(contains("全部") && contains("闲聊") && contains("建议与反馈") && contains("插件分享"))
                    click("插件分享")
                    render("community-mobile.png")
                    assertEquals(setOf(DiscussionSection.PLUGINS), sections.value)
                    assertTrue(contains("插件发布与反馈说明"))
                    assertEquals(false, contains("怎么查看新版社区"))

                    click("建议与反馈")
                    render()
                    assertEquals(setOf(DiscussionSection.FEEDBACK), sections.value)
                    assertTrue(contains("怎么查看新版社区"))

                    click("全部")
                    render()
                    assertEquals(emptySet(), sections.value)
                }

                // 「更多」菜单里包含「GitHub 账号」入口
                click("更多")
                render()
                assertTrue(contains("GitHub 账号"))
                click("GitHub 账号")
                render()
                assertTrue(accountClicked)
            } finally {
                scene.close()
            }
        }
    }

    private fun category(id: String, name: String) = GithubDiscussionCategory(id, name, false, slug = name)

    private fun post(category: GithubDiscussionCategory, title: String) = GithubDiscussion(
        id = title, number = 1, title = title, body = "欢迎在讨论里补充使用体验和建议。", url = "",
        author = "示例用户", category = category, comments = 2, answered = false,
    )

    private fun allNodes(root: SemanticsNode): List<SemanticsNode> =
        listOf(root) + root.children.flatMap(::allNodes)

    private fun SemanticsNode.labels() =
        config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
}
