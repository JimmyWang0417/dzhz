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
import androidx.compose.foundation.rememberScrollState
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
import top.yukonga.miuix.kmp.utils.PressFeedbackType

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
            CommunityLoginScreen(session, deviceAuth, onBack)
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
    // 列表 ↔ 帖子做一镜到底：帖子卡长成主帖卡（键见 PostShared），这一对只淡入淡出——飞的是那张卡，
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

/** 设备码登录：拿到一次性验证码，用户去 github.com/login/device 输入，这边轮询等授权。 */
@Composable
private fun CommunityLoginScreen(
    session: GithubSession,
    auth: GithubDeviceAuthRepository,
    onBack: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    // Compose 的多平台剪切板（Android 上它就是平台 ClipboardManager），所以这一屏不必再要 Context。
    // 用的是已标 deprecated 的 LocalClipboardManager：新的 LocalClipboard 要平台自己的 ClipEntry，
    // 把“复制一段文本”这件小事写成了三端各一份 —— 等它在所有端都好用了再迁。
    val clipboard = LocalClipboardManager.current
    var authorization by remember { mutableStateOf<GithubDeviceAuthorization?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var showManualToken by remember { mutableStateOf(false) }
    val colors = MiuixTheme.colorScheme

    val pending = authorization
    LaunchedEffect(pending) {
        if (pending == null) return@LaunchedEffect
        AwaitGithubDeviceAuthorizationUseCase(auth)(pending).fold(
            onSuccess = { token ->
                session.signIn(token).onFailure { message = "授权成功了，但读取 GitHub 账号失败，请重试。" }
            },
            onFailure = { error ->
                message = when (error) {
                    is GithubDeviceAuthorizationDeniedException -> "你在 GitHub 上拒绝了授权。"
                    is GithubDeviceAuthorizationExpiredException -> "验证码过期了，请重新获取。"
                    else -> "连不上 GitHub，检查网络后重试。"
                }
            },
        )
        authorization = null
    }
    if (pending != null) BackHandler { authorization = null }

    CommunityPage(title = "社区", onBack = onBack, root = true) { top ->
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberReportedScrollState()).tabContentBottomPadding()
                .padding(horizontal = 16.dp)
                .padding(top = top + 24.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(Icons.Outlined.Forum, null, tint = colors.primary, modifier = Modifier.size(56.dp))
            Text("岱宗盒子社区", style = MiuixTheme.textStyles.title3, fontWeight = FontWeight.Bold)
            Text(
                "提建议、报问题、交流心得。社区搭在 GitHub 上，看帖发帖需登录 GitHub。",
                style = MiuixTheme.textStyles.body2,
                color = colors.onSurfaceVariantSummary,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            when {
                !auth.isConfigured && !auth.supportsManualToken ->
                    Text("社区登录暂不可用",
                        color = colors.error,
                        style = MiuixTheme.textStyles.body2)

                // Web 默认使用令牌，手机端由用户选择。
                (showManualToken || auth.supportsManualToken) && pending == null -> ManualTokenLogin(
                    auth = auth,
                    session = session,
                    busy = busy,
                    onBusyChange = { busy = it },
                    onMessage = { message = it },
                )
                pending == null -> Button(
                    onClick = {
                        busy = true; message = null
                        showManualToken = false
                        scope.launch {
                            auth.start().fold(
                                onSuccess = { authorization = it },
                                onFailure = { message = "连不上 GitHub，检查网络后重试。" },
                            )
                            busy = false
                        }
                    },
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColorsPrimary(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (busy) CircularProgressIndicator(size = 18.dp) else Text("用 GitHub 登录", color = colors.onPrimary)
                }
                else -> Card(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 16.dp,
                    insideMargin = PaddingValues(16.dp),
                    colors = CardDefaults.defaultColors(color = AppCardColor),
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("在 GitHub 页面输入这个验证码", style = MiuixTheme.textStyles.body2, color = colors.onSurfaceVariantSummary)
                        Text(
                            pending.userCode,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 30.sp,
                            letterSpacing = 3.sp,
                        )
                        Button(
                            onClick = {
                                clipboard.setText(AnnotatedString(pending.userCode))
                                uriHandler.openUri(pending.verificationUri)
                            },
                            colors = ButtonDefaults.buttonColorsPrimary(),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("复制验证码并打开 GitHub", color = colors.onPrimary) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(size = 14.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("授权完成后会自动登录", style = MiuixTheme.textStyles.footnote1, color = colors.onSurfaceVariantSummary)
                        }
                        TextButton(text = "取消", onClick = { authorization = null })
                    }
                }
            }
            message?.let { Text(it, color = colors.error, style = MiuixTheme.textStyles.body2, textAlign = TextAlign.Center) }
            Text(
                text = "没有 GitHub 账号？免费注册一个",
                style = MiuixTheme.textStyles.body2,
                color = colors.primary,
                textDecoration = TextDecoration.Underline,
                modifier = Modifier.clickable { uriHandler.openUri("https://github.com/signup") },)

            // 仅手机端：设备码 / token 两种方式互切，Web 端不显示
            if (auth.isConfigured && !auth.supportsManualToken && pending == null) {
                Text(
                    text = if (showManualToken) "改用设备码登录" else "手动输入token登录",
                    style = MiuixTheme.textStyles.footnote1,
                    color = colors.onSurfaceVariantSummary,
                    modifier = Modifier.clickable(enabled = !busy) {
                        if (!busy && authorization == null) {
                            message = null
                            showManualToken = !showManualToken
                        }
                    },
                )
            }
        }
    }
}

/** Never echo an exception message from a request containing a credential. */
internal fun githubTokenFailure(error: Throwable): String = when {
    error is GithubApiException && (error.rateLimited || error.statusCode == 429) ->
        "GitHub 请求太频繁，请稍后重试。"
    error is GithubApiException && error.statusCode == 401 -> "token 无效或已过期，请检查后重试。"
    error is GithubApiException && error.statusCode == 403 -> "GitHub 拒绝了登录请求，请检查 token 权限。"
    classifyNetworkFailure(error) != null -> "连不上 GitHub，检查网络后重试。"
    else -> "GitHub 登录失败，请稍后重试。"
}

@Composable
private fun ManualTokenLogin(
    auth: GithubDeviceAuthRepository,
    session: GithubSession,
    busy: Boolean,
    onBusyChange: (Boolean) -> Unit,
    onMessage: (String?) -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val colors = MiuixTheme.colorScheme
    var text by remember { mutableStateOf("") }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            if (auth.supportsManualToken && !auth.isConfigured)
                "粘贴有讨论区写权限的 GitHub token 登录。令牌会保存在当前浏览器中。"
            else "粘贴有讨论区写权限的 GitHub token 登录。令牌会保存在本机的安全存储中。",
            style = MiuixTheme.textStyles.body2,
            color = colors.onSurfaceVariantSummary,
            textAlign = TextAlign.Center,
        )
        TextField(
            value = text,
            onValueChange = { text = it },
            label = "GitHub token",
            singleLine = true,
            enabled = !busy,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth().sensitive(),
        )
        Button(
            onClick = {
                val raw = text.trim()
                if (raw.isEmpty()) {
                    onMessage("先粘贴一个 token。")
                } else {
                    onBusyChange(true)
                    onMessage(null)
                    scope.launch {
                        // 手动 token 构造一个简单的 AccessToken 对象
                        // 因为 PAT (Personal Access Token) 通常没有 refresh_token 和过期时间（除非 fine-grained 设了）
                        val tokenObj = GithubDeviceAccessToken(
                            accessToken = raw,
                            tokenType = "bearer",
                            scopes = emptySet()
                        )

                        session.signIn(accessToken = tokenObj).fold(
                            onSuccess = {
                                // 登录成功，session.login 变了，外层 Crossfade 会自动切界面
                                onMessage(null)
                            },
                            onFailure = { onMessage(githubTokenFailure(it)) },
                        )
                        onBusyChange(false)
                    }
                }
            },
            enabled = !busy,
            colors = ButtonDefaults.buttonColorsPrimary(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (busy) CircularProgressIndicator(size = 18.dp) else Text("用 token 登录", color = colors.onPrimary)
        }
        TextButton(
            text = "去 GitHub 创建一个 token",
            onClick = { uriHandler.openUri(GITHUB_NEW_TOKEN_URL) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** 经典 token 创建页，预勾「公开仓库读写」（`public_repo`）与「讨论区」（`write:discussion`）。 */
private const val GITHUB_NEW_TOKEN_URL =
    "https://github.com/settings/tokens/new?scopes=public_repo,write:discussion&description=XJTU%20Toolbox%20community"


