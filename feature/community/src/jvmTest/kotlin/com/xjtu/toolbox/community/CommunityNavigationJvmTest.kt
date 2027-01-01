package com.xjtu.toolbox.community

import io.github.dzhz.ui.theme.DzhzTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import io.github.dzhz.ui.background.LocalPageWallpaper
import io.github.dzhz.ui.background.PageWallpaper
import io.github.dzhz.ui.input.InputProfile
import io.github.dzhz.ui.overlay.OverlayHost
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import java.io.File
import javax.swing.SwingUtilities
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import org.jetbrains.skia.Bitmap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class CommunityNavigationJvmTest {
    private val chat = category(DiscussionSection.CHAT.categoryIds[0], "校园闲聊")
    private val notice = category(DiscussionSection.PLUGINS.categoryIds[0], "插件公告")
    private val publish = category(DiscussionSection.PLUGINS.categoryIds[1], "插件开发与发布")
    private val request = category(DiscussionSection.PLUGINS.categoryIds[2], "插件请求")
    private val help = category(DiscussionSection.FEEDBACK.categoryIds[1], "求助与反馈")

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
                    Box(Modifier.fillMaxSize().background(DzhzTheme.colors.page)) {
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

    @Test
    fun communityScaffoldRevealsSharedWallpaperAndUsesThemeSurfaceWhenDisabled() {
        SwingUtilities.invokeAndWait {
            val wallpaper = mutableStateOf<PageWallpaper?>(PageWallpaper(image = "fixture", blur = 0))
            val wallpaperColor = Color(0xFF376DA8)
            val session = object : GithubSession {
                override val login = MutableStateFlow<String?>(null)
                override val repository: GithubDiscussionsRepository get() = error("No session")
                override suspend fun signIn(accessToken: GithubDeviceAccessToken): Result<String> =
                    error("Unexpected sign-in")
                override fun signOut() = Unit
                override suspend fun get(path: String): GithubHttpResponse = error("Unexpected request")
            }
            val auth = object : GithubDeviceAuthRepository {
                override val isConfigured = false
                override suspend fun start(): Result<GithubDeviceAuthorization> = error("Unexpected device flow")
                override suspend fun poll(deviceCode: String): Result<GithubDevicePollResult> =
                    error("Unexpected device flow")
            }
            var surfaceArgb = 0
            val scene = ImageComposeScene(390, 780, Density(1f)) {
                XJTUToolBoxTheme(darkModeOverride = "light") {
                    surfaceArgb = DzhzTheme.colors.page.toArgb()
                    // 模拟宿主在 Scaffold 后面画的壁纸，不依赖平台图片加载。
                    Box(Modifier.fillMaxSize().background(wallpaperColor)) {
                        CompositionLocalProvider(LocalPageWallpaper provides wallpaper.value) {
                            CommunityScreen(session, auth, onBack = {})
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
    @OptIn(ExperimentalCoroutinesApi::class)
    fun cancellingImageDialogDoesNotTapThroughAndReopensEmpty() {
        SwingUtilities.invokeAndWait {
            val clock = StandardTestDispatcher()
            var tapsBehind = 0
            val scene = ImageComposeScene(400, 800, Density(1f), coroutineContext = clock) {
                DzhzTheme(dark = false, inputProfile = InputProfile.Touch) {
                    OverlayHost {
                        Box(Modifier.fillMaxSize().clickable { tapsBehind++ })
                        CommunityImageActions(enabled = true, onInsert = { error("取消后不应插入图片") })
                    }
                }
            }
            try {
                fun frame() {
                    clock.scheduler.advanceTimeBy(16)
                    scene.render(clock.scheduler.currentTime * 1_000_000).close()
                    clock.scheduler.runCurrent()
                }
                fun nodes() = scene.semanticsOwners.flatMap { allNodes(it.rootSemanticsNode) }
                fun center(label: String) = nodes().first { label in it.labels() }.boundsInRoot.center
                fun field() = nodes().first { it.config.getOrNull(SemanticsActions.SetText) != null }
                fun enterUrl() {
                    val url = "https://example.org/picture.png"
                    val setText = assertNotNull(field().config[SemanticsActions.SetText].action)
                    assertTrue(setText(AnnotatedString(url)))
                    repeat(4) { frame() }
                    assertEquals(url, field().config[SemanticsProperties.EditableText].text)
                }
                fun tap(at: Offset) {
                    for (event in listOf(PointerEventType.Press, PointerEventType.Release)) {
                        scene.sendPointerEvent(
                            event, at, timeMillis = clock.scheduler.currentTime, type = PointerType.Touch,
                            buttons = PointerButtons(isPrimaryPressed = event == PointerEventType.Press),
                            button = PointerButton.Primary,
                        )
                        frame()
                    }
                }
                repeat(8) { frame() }
                val insertImage = center("插入图片")
                tap(insertImage)
                repeat(50) { frame() }
                enterUrl()

                // 收起第一帧，原位置仍画着“取消”。第二击不应由底下的页面接收。
                val cancel = center("取消")
                tap(cancel)
                frame()
                tap(cancel)
                repeat(50) { frame() }
                assertEquals(0, tapsBehind)
                tap(cancel)
                assertEquals(1, tapsBehind)
                tap(insertImage)
                repeat(50) { frame() }
                assertEquals("", field().config[SemanticsProperties.EditableText].text)

                // 关闭动画还没结束就再次点工具栏，不能把前一次编辑的链接带回来。
                enterUrl()
                tap(center("取消"))
                repeat(4) { frame() }
                tap(insertImage)
                repeat(50) { frame() }
                assertEquals("", field().config[SemanticsProperties.EditableText].text)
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
    fun imageExamplesInsideInlineCodeKeepTextOnlyMotion() {
        val image = "![x](https://h.example/x.png)"
        assertEquals(emptyList<String>(), extractDiscussionImages("`$image`"))
        val body = """
            ``one ` $image`` and `<img src="https://h.example/hidden.png">`
            before ```two `` $image``` ![ok](https://h.example/real.png)
            unmatched ` $image
        """.trimIndent()
        assertEquals(listOf("https://h.example/real.png", "https://h.example/x.png"), extractDiscussionImages(body))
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
                    Box(Modifier.fillMaxSize().background(DzhzTheme.colors.page)) {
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

                // 「更多」菜单里有账号入口
                click("更多")
                render()
                assertTrue(contains("退出 GitHub 账号"))
                click("退出 GitHub 账号")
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
