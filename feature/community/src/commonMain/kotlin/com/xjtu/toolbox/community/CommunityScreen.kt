package com.xjtu.toolbox.community

import io.github.dzhz.ui.overlay.DialogButtons
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.dzhz.ui.platform.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.dzhz.ui.page.AppPageScaffold
import io.github.dzhz.ui.motion.sharedPage
import io.github.dzhz.ui.overlay.RoundDialog
import kotlinx.coroutines.launch
import com.xjtu.toolbox.community.l10n.CommunityStrings
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.ui.l10n.CommonStrings
import com.xjtu.toolbox.ui.markdown.LocalIssueRefs

/**
* 社区：本仓库的 GitHub Discussions。必须登录 GitHub 才能看，App 里不内置任何 token。
*
* 列表 / 详情 / 发帖 / 登录都在这一个路由里切换，返回键逐层退回。
*/
@Composable
fun CommunityScreen(
    session: GithubSession,
    /** 设备码登录的实现（okhttp，留在 :app）。由导航层注入，界面不再自己造。 */
    deviceAuth: GithubDeviceAuthRepository,
    onBack: () -> Unit,
    /** 非空时直接打开这一帖，从帖子返回即退出社区。 */
    discussionNumber: Int? = null,
) {
    AppPageScaffold { CommunityContent(session, deviceAuth, onBack, discussionNumber) }
}

@Composable
private fun CommunityContent(
    session: GithubSession,
    deviceAuth: GithubDeviceAuthRepository,
    onBack: () -> Unit,
    discussionNumber: Int?,
) {
    val viewers = session.viewer
    val viewer = if (viewers != null) viewers.collectAsStateWithLifecycle().value
        else session.login.collectAsStateWithLifecycle().value?.let { GithubViewer(it) }
    val strings = CommunityStrings.current
    // 登录 / 退出时两套界面淡入淡出地换
    Crossfade(targetState = viewer, animationSpec = tween(300), label = "communityLogin") { signedIn ->
        if (signedIn == null) {
            GithubLoginScreen(
                account = session,
                auth = deviceAuth,
                onBack = onBack,
                title = strings.communityTitle,
                heading = strings.communityHeading,
                intro = strings.communityIntro,
                root = true,
            )
        } else {
            CommunityForum(session, signedIn, onBack, discussionNumber)
        }
    }
}

/** 社区里的三种页面；层级决定转场方向。 */
private sealed interface ForumPage {
    val depth: Int
    data object Home : ForumPage { override val depth = 0 }
    data object Compose : ForumPage { override val depth = 1 }
    data class Detail(val discussion: GithubDiscussion) : ForumPage { override val depth = 1 }
}

/** 同一篇帖子的内容更新（点赞数之类）还是同一页：不重播转场、不换存档。 */
private fun pageKey(page: ForumPage): String =
    if (page is ForumPage.Detail) "detail:${page.discussion.id}" else page.toString()

@Composable
private fun CommunityForum(
    session: GithubSession,
    viewer: GithubViewer,
    onBack: () -> Unit,
    discussionNumber: Int?,
) {
    val signedIn = viewer.login
    val repo = remember(session, viewer) { session.repositoryFor(viewer) }
    val vm: DiscussionsViewModel = viewModel(key = "community-$viewer") {
        // miuix-nav 的页面没有 SavedStateRegistryOwner，不能 createSavedStateHandle()（会直接崩），草稿只放内存
        DiscussionsViewModel(
            owner = CommunityRepo.OWNER,
            name = CommunityRepo.NAME,
            repository = repo,
            categoryCache = KeyValueDiscussionCategoryCache(),
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf<GithubDiscussion?>(null) }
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
        state.created?.let { open = it; vm.consumeCreated() }
    }
    state.message?.let { text -> LaunchedEffect(text) { showFailure(text); vm.consumeMessage() } }
    // 直达某帖：拉到详情就进；取不到就留在列表并说一声
    LaunchedEffect(discussionNumber) {
        val number = discussionNumber ?: return@LaunchedEffect
        repo.detail(CommunityRepo.OWNER, CommunityRepo.NAME, number)
            .onSuccess { open = it }
            .onFailure { showFailure(CommunityStrings.current.postLoadFailedFallback) }
    }
    val closeDetail: () -> Unit = {
        // 关掉的帖子不留状态，下次打开从头看
        open?.let { saved.removeState(pageKey(ForumPage.Detail(it))) }
        open = null
    }

    val page: ForumPage = when {
        open != null -> ForumPage.Detail(open!!)
        state.composing -> ForumPage.Compose
        else -> ForumPage.Home
    }
    // 列表 ↔ 帖子做一镜到底：帖子卡长成整个帖子页（键见 PostShared），这一对只淡入淡出——飞的是那张卡，
    // 整页再横滑就乱了。发帖页、帖子里点链接跳另一帖照旧横滑
    io.github.dzhz.ui.motion.SharedAnimatedContent(
        targetState = page,
        contentKey = ::pageKey,
        transitionSpec = {
            val sharedPair = (initialState is ForumPage.Home && targetState is ForumPage.Detail) ||
                (initialState is ForumPage.Detail && targetState is ForumPage.Home)
            if (sharedPair) io.github.dzhz.ui.motion.sharedFade()
            else communitySlide(forward = targetState.depth >= initialState.depth)
        },
        // 从首页卡片、消息直达的帖子，上一级也是社区列表；发帖途中不让退
        onBack = when {
            page is ForumPage.Detail -> closeDetail
            page is ForumPage.Compose && !state.submitting -> { { vm.setComposing(false) } }
            else -> null
        },
        label = "communityPage",
    ) { shown ->
        saved.SaveableStateProvider(pageKey(shown)) {
        when (shown) {
            is ForumPage.Detail -> {
                val linkScope = androidx.compose.runtime.rememberCoroutineScope()
                // 帖子里的 #编号：讨论留在 App 内，issue 和 PR 交给浏览器
                val discussionUrl = "https://github.com/${CommunityRepo.OWNER}/${CommunityRepo.NAME}/discussions/"
                val links = remember(uriHandler) {
                    object : androidx.compose.ui.platform.UriHandler {
                        override fun openUri(uri: String) {
                            val number = uri.removePrefix(discussionUrl).takeIf { uri.startsWith(discussionUrl) }?.toIntOrNull()
                            if (number == null) {
                                uriHandler.openUri(uri)
                            } else {
                                linkScope.launch {
                                    repo.detail(CommunityRepo.OWNER, CommunityRepo.NAME, number)
                                        .onSuccess { open = it }
                                        .onFailure { uriHandler.openUri(uri) }
                                }
                            }
                        }
                    }
                }
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalIssueRefs provides refs,
                    LocalUriHandler provides links,
                ) {
                    Box(Modifier.fillMaxSize().sharedPage(PostShared.card(shown.discussion.id), 16.dp)) {
                        DiscussionDetailScreen(
                            initial = shown.discussion,
                            forum = vm,
                            viewer = viewer,
                            repo = repo,
                            onChanged = vm::replace,
                            onDeleted = { vm.remove(shown.discussion.id); closeDetail() },
                            onBack = closeDetail,
                        )
                    }
                }
            }
            ForumPage.Compose -> {
                BackHandler(enabled = state.submitting) {}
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
                onCreate = { vm.setComposing(true) },
                onOpen = { open = it },
                onToggleLike = vm::toggleLike,
                onFilter = vm::selectFilter,
                onSections = vm::selectSections,
                onRetryCategories = vm::loadCategories,
                onState = vm::selectState,
                onSort = vm::selectSort,
                onAuthor = vm::selectAuthor,
                me = signedIn,
                onAccount = { accountDialog = true },
            )
        }
        }
    }

    if (accountDialog) {
        val strings = CommunityStrings.current
        val common = CommonStrings.current
        RoundDialog(show = true, title = strings.signOutGithubTitle, summary = "@$signedIn", onDismissRequest = { accountDialog = false }) {
            DialogButtons(strings.signOutGithubAction, { accountDialog = false; session.signOutIfCurrent(viewer) }, cancel = common.cancel, onCancel = { accountDialog = false }, danger = true)
        }
    }
}
