package com.xjtu.toolbox.community

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.xjtu.toolbox.ui.glass.rememberReportedScrollState
import com.xjtu.toolbox.ui.glass.tabContentBottomPadding
import com.xjtu.toolbox.platform.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.AppPageScaffold
import com.xjtu.toolbox.ui.components.TextLink
import com.xjtu.toolbox.ui.components.TextLinkDefaults
import com.xjtu.toolbox.ui.components.sharedPage
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import androidx.compose.ui.text.style.TextDecoration
import com.xjtu.toolbox.ui.sensitive
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.ui.markdown.LocalIssueRefs
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.xjtu.toolbox.platform.classifyNetworkFailure
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
* 社区：本仓库的 GitHub Discussions。必须登录 GitHub 才能看，App 里不内置任何 token。
*
* 列表 / 详情 / 发帖 / 登录都在这一个路由里切换，返回键逐层退回。
*/
@Composable
fun CommunityScreen(
    session: GithubSession,
    /** 设备码登录的实现。由导航层注入，界面不再自己造。 */
    deviceAuth: GithubDeviceAuthRepository,
    onBack: () -> Unit,
    /** 非空时直接打开这一帖，从帖子返回即退出社区。 */
    discussionNumber: Int? = null,
) {
    // MIUIX 的 OverlayDialog 只在某个 Scaffold 底下才渲染得出来：账号弹窗、删除确认、放弃编辑这些
    // 都写在各页 Scaffold 的外面，这一层外壳让弹窗铺满全屏，同时沿用全局壁纸的底色规则。
    AppPageScaffold { CommunityContent(session, deviceAuth, onBack, discussionNumber) }
}

@Composable
private fun CommunityContent(
    session: GithubSession,
    deviceAuth: GithubDeviceAuthRepository,
    onBack: () -> Unit,
    discussionNumber: Int?,
) {
    val bound = session.viewer
    val login = if (bound == null) {
        session.login.collectAsStateWithLifecycle().value?.let { GithubViewer(it) }
    } else bound.collectAsStateWithLifecycle().value
    // 登录 / 退出时两套界面淡入淡出地换
    Crossfade(targetState = login, animationSpec = tween(300), label = "communityLogin") { signedIn ->
        if (signedIn == null) {
            GithubLoginScreen(
                account = session,
                auth = deviceAuth,
                onBack = onBack,
                title = "社区",
                heading = "岱宗盒子社区",
                intro = "提建议、报问题、交流心得。社区搭在 GitHub 上，看帖发帖需登录 GitHub。",
                root = true,
            )
        } else {
            key(signedIn, discussionNumber) { CommunityForum(session, signedIn, onBack, discussionNumber) }
        }
    }
}

/** 社区里的三种页面；层级决定转场方向。 */
private sealed interface ForumPage {
    val depth: Int
    data object Home : ForumPage { override val depth = 0 }
    data object Compose : ForumPage { override val depth = 1 }
    data class Detail(val discussion: GithubDiscussion, val fetched: Boolean) : ForumPage { override val depth = 1 }
}

/** 同一篇帖子的内容更新（点赞数之类）还是同一页：不重播转场、不换存档。 */
private fun pageKey(page: ForumPage): String =
    if (page is ForumPage.Detail) "detail:${page.discussion.id}" else page.toString()

/** 正文里本仓库的帖子链接走站内跳转。顶栏指定浏览器时直接交还平台。 */
internal class CommunityPostLinks(
    private val current: () -> Boolean,
    private val external: (String) -> Unit,
    private val follow: (Int, () -> Unit) -> Unit,
) : androidx.compose.ui.platform.UriHandler {
    fun openInBrowser(uri: String) {
        if (current()) external(uri)
    }

    override fun openUri(uri: String) {
        if (!current()) return
        val number = discussionNumberOf(uri)
        // 保留原链接里的评论锚点、查询参数和其他仓库地址。
        if (number != null && uri == "${CommunityRepo.WEB_URL}/$number") {
            follow(number) { openInBrowser(uri) }
        } else openInBrowser(uri)
    }
}

/** Only the discussion number and return destination survive restoration. Reload viewer-specific data. */
internal class CommunityPosts(private var number: Int?, private var direct: Boolean = number != null) {
    var open by mutableStateOf<GithubDiscussion?>(null)
        private set
    var fetched by mutableStateOf(false)
        private set
    private var pending: Any? = null

    fun snapshot() = listOf(number ?: 0, if (direct) 1 else 0)

    fun select(post: GithubDiscussion?) {
        pending = null
        number = post?.number
        fetched = false
        open = post
        direct = false
    }

    suspend fun restore(fetch: suspend (Int) -> Result<GithubDiscussion>, failed: () -> Unit) {
        val target = number ?: return
        request(target, fetch) {
            select(null)
            failed()
        }
    }

    suspend fun follow(from: String, target: Int, fetch: suspend (Int) -> Result<GithubDiscussion>, failed: () -> Unit) {
        if (open?.id == from) request(target, fetch, failed)
    }

    private suspend fun request(target: Int, fetch: suspend (Int) -> Result<GithubDiscussion>, failed: () -> Unit) {
        val ticket = Any()
        pending = ticket
        val result = fetch(target)
        if (pending !== ticket) return
        pending = null
        // Switching GitHub accounts ends this page's request, not a reason to open a browser.
        if (result.exceptionOrNull() is GithubSignedOutException) return
        val post = result.getOrNull()
        if (post == null || post.number != target) return failed()
        number = target
        fetched = true
        open = post
    }

    fun close(id: String, exit: () -> Unit) {
        if (open?.id != id) return
        val leave = direct
        select(null)
        if (leave) exit()
    }

    companion object {
        fun restored(saved: List<Int>) = CommunityPosts(saved[0].takeIf { it > 0 }, saved[1] == 1)
        val saver = listSaver<CommunityPosts, Int>(save = { it.snapshot() }, restore = ::restored)
    }
}

@Composable
private fun CommunityForum(
    session: GithubSession,
    owner: GithubViewer,
    onBack: () -> Unit,
    discussionNumber: Int?,
) {
    val signedIn = owner.login
    val repo = remember(session, owner) { session.repositoryFor(owner) }
    val vm: DiscussionsViewModel = viewModel(key = "community-$signedIn:${owner.generation}") {
        // miuix-nav 的页面没有 SavedStateRegistryOwner，不能 createSavedStateHandle()（会直接崩），草稿只放内存
        DiscussionsViewModel(
            owner = CommunityRepo.OWNER,
            name = CommunityRepo.NAME,
            repository = repo,
            categoryCache = KeyValueDiscussionCategoryCache(),
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val posts = rememberSaveable(saver = CommunityPosts.saver) { CommunityPosts(discussionNumber) }
    val open = posts.open
    suspend fun fetch(number: Int): Result<GithubDiscussion> {
        if (!session.isCurrent(owner)) return Result.failure(GithubSignedOutException())
        val result = repo.detail(CommunityRepo.OWNER, CommunityRepo.NAME, number)
        return if (session.isCurrent(owner)) result else Result.failure(GithubSignedOutException())
    }
    // 各页在 AnimatedContent 里，换页时会被销毁：页内 rememberSaveable 的状态（滚动位置、大标题折叠）按页存在这里，回来原样恢复
    val saved = rememberSaveableStateHolder()
    var accountDialog by remember { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    // `#编号` 的类型缓存挂在社区这一层：以前建在帖子页里，每开一帖从空查起，正文总是先白字、查回来才变色。
    // 列表里各帖的正文本来就拉下来了，顺手先查好
    val refScope = rememberCoroutineScope()
    val refs = remember(repo) { IssueRefResolver(repo, refScope) }
    LaunchedEffect(refs, state.items) { refs.prefetch(state.items.map(GithubDiscussion::body)) }
    // 发帖成功直接进新帖
    LaunchedEffect(state.created) {
        state.created?.let { posts.select(it); vm.consumeCreated() }
    }
    LaunchedEffect(posts) {
        if (posts.open == null) posts.restore(::fetch) { showBriefMessage("帖子加载失败，已打开社区列表") }
    }

    val page: ForumPage = when {
        open != null -> ForumPage.Detail(open, posts.fetched)
        state.composing -> ForumPage.Compose
        else -> ForumPage.Home
    }
    // 列表 ↔ 帖子做一镜到底：帖子卡长成整个帖子页（键见 PostShared），这一对只淡入淡出——飞的是那张卡，
    // 整页再横滑就乱了。发帖页、帖子里点链接跳另一帖照旧横滑
    com.xjtu.toolbox.ui.components.SharedAnimatedContent(
        targetState = page,
        contentKey = ::pageKey,
        transitionSpec = {
            val sharedPair = (initialState is ForumPage.Home && targetState is ForumPage.Detail) ||
                (initialState is ForumPage.Detail && targetState is ForumPage.Home)
            if (sharedPair) com.xjtu.toolbox.ui.components.sharedFade()
            else communitySlide(forward = targetState.depth >= initialState.depth)
        },
        label = "communityPage",
    ) { shown ->
        saved.SaveableStateProvider(pageKey(shown)) {
        when (shown) {
            is ForumPage.Detail -> {
                val closeDetail = {
                    saved.removeState(pageKey(shown))
                    posts.close(shown.discussion.id) { if (session.isCurrent(owner)) onBack() }
                }
                BackHandler(onBack = closeDetail)
                val linkScope = androidx.compose.runtime.rememberCoroutineScope()
                val links = remember(uriHandler, posts, shown.discussion.id, session, owner) {
                    CommunityPostLinks(
                        current = { posts.open?.id == shown.discussion.id && session.isCurrent(owner) },
                        external = uriHandler::openUri,
                    ) { number, fallback ->
                        linkScope.launch { posts.follow(shown.discussion.id, number, ::fetch, fallback) }
                    }
                }
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalIssueRefs provides refs,
                    LocalUriHandler provides links,
                ) {
                    Box(Modifier.fillMaxSize().sharedPage(PostShared.card(shown.discussion.id), 16.dp)) {
                        DiscussionDetailScreen(
                            initial = shown.discussion,
                            fetched = shown.fetched,
                            viewer = owner,
                            repo = repo,
                            current = { session.isCurrent(owner) },
                            onChanged = vm::replace,
                            onRemoved = vm::remove,
                            onOpenInBrowser = links::openInBrowser,
                            onDeleted = closeDetail,
                            onBack = closeDetail,
                        )
                    }
                }
            }
            ForumPage.Compose -> {
                BackHandler { if (!state.submitting) vm.setComposing(false) }
                DiscussionComposer(
                    state = state,
                    onEdit = vm::edit,
                    onSubmit = vm::create,
                    onBack = { vm.setComposing(false) },
                    onRetryCategories = vm::loadCategories,
                )
            }
            ForumPage.Home -> DiscussionsScreen(
                state = state,
                onBack = onBack,
                onRefresh = { vm.load(); vm.loadCategories() },
                onLoadMore = { vm.load(more = true) },
                onCreate = { posts.select(null); vm.setComposing(true) },
                onOpen = { posts.select(it) },
                onToggleLike = vm::toggleLike,
                onFilter = vm::selectFilter,
                onSections = vm::selectSections,
                onRetryCategories = vm::loadCategories,
                onState = vm::selectState,
                onSort = vm::selectSort,
                onAuthor = vm::selectAuthor,
                me = signedIn,
                onAccount = { posts.select(null); accountDialog = true },
            )
        }
        }
    }

    if (accountDialog) {
        OverlayDialog(
            show = true,
            title = "GitHub 账号",
            summary = "@$signedIn",
            onDismissRequest = { accountDialog = false },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(
                    text = "在浏览器打开讨论区",
                    onClick = { accountDialog = false; uriHandler.openUri(CommunityRepo.WEB_URL) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth()) {
                    TextButton(text = "取消", onClick = { accountDialog = false }, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(20.dp))
                    TextButton(
                        text = "退出登录",
                        onClick = {
                            try {
                                session.signOutIfCurrent(owner)
                                accountDialog = false
                            } catch (_: IllegalStateException) {
                                showBriefMessage("无法清除 GitHub 登录信息，请解锁设备后重试")
                            }
                        },
                        modifier = Modifier.weight(1f),
                        colors = com.xjtu.toolbox.ui.components.appDangerTextButtonColors(),
                    )
                }
            }
        }
    }
}
