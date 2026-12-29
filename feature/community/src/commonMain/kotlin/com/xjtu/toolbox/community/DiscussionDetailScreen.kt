package com.xjtu.toolbox.community

// 改编自 JoyinJoester/Etoile（GPL-3.0）：github/feature/discussions/DiscussionDetailScreen.kt、
// DiscussionCommentActions.kt。界面改用 MIUIX，按论坛楼层重排：主帖卡片、N 楼、楼主标记、楼中楼预览、
// 表情回应、投票、引用、分享、关闭 / 锁定 / 折叠、底部回帖栏、全屏编辑页（编辑 / 预览）。

import io.github.dzhz.ui.lists.PageList
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.Byline
import io.github.dzhz.ui.lists.GroupRowShape
import io.github.dzhz.ui.fields.SendKey
import io.github.dzhz.ui.fields.MessageField
import io.github.dzhz.ui.controls.ClosableChip
import io.github.dzhz.ui.controls.AppIconButton
import io.github.dzhz.ui.lists.SectionDivider
import io.github.dzhz.ui.feedback.LoadingArc
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.animation.scaleOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import io.github.dzhz.ui.glass.GlassToolbarTextButton
import io.github.dzhz.ui.glass.LocalTabBottomPadding
import io.github.dzhz.ui.glass.ReportScrollPosition
import io.github.dzhz.ui.glass.rememberReportedScrollState
import io.github.dzhz.ui.glass.tabContentBottomPadding
import io.github.dzhz.ui.feedback.DropRefresh
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.dzhz.ui.platform.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import io.github.dzhz.ui.overlay.RoundDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Share
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import com.xjtu.toolbox.community.l10n.CommunityStrings
import com.xjtu.toolbox.community.l10n.CommunityStringsTable
import com.xjtu.toolbox.ui.l10n.CommonStrings
import com.xjtu.toolbox.platform.rememberShareLink
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.surface.AppCardColor
import io.github.dzhz.ui.motion.sharedContainer
import io.github.dzhz.ui.motion.sharedText
import io.github.dzhz.ui.motion.sharedBottomBar
import androidx.compose.ui.graphics.RectangleShape
import io.github.dzhz.ui.feedback.ErrorState
import com.xjtu.toolbox.ui.markdown.GithubMarkdown
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import io.github.dzhz.ui.fields.TextField

/** 编辑页正在写什么。 */
sealed interface EditorTarget {
    data object NewComment : EditorTarget
    /** 引用某条回复发新楼。 */
    data class Quote(val comment: GithubDiscussionComment) : EditorTarget
    /** 回复某一楼；[prefill] 是回复楼中楼某条时预填的引用和「@某人 」。 */
    data class ReplyTo(val comment: GithubDiscussionComment, val prefill: String?) : EditorTarget
    data class EditComment(val comment: GithubDiscussionComment) : EditorTarget
    data object EditDiscussion : EditorTarget

    /** 回帖就在详情页底部的输入框里写；编辑已有内容才进全屏页。 */
    val inline: Boolean get() = this !is EditComment && this != EditDiscussion
}

@Composable
fun DiscussionDetailScreen(
    initial: GithubDiscussion,
    fetched: Boolean,
    viewer: GithubViewer,
    repo: GithubDiscussionsRepository,
    current: () -> Boolean,
    onChanged: (GithubDiscussion) -> Unit,
    onRemoved: (String) -> Unit,
    onDeleted: () -> Unit,
    onOpenInBrowser: (String) -> Unit,
    onBack: () -> Unit,
) {
    // 系统分享面板（Android = ACTION_SEND，见 platform/Share.kt）；这里不再需要 Context
    val share = rememberShareLink()
    val vm: DiscussionDetailViewModel = viewModel(key = "discussion-${viewer.login}:${viewer.generation}:${initial.id}") {
        DiscussionDetailViewModel(initial, repo, current, onChanged, onRemoved, fetched)
    }
    val discussion = vm.discussion
    val loader = vm.loader
    val comments by loader.state.collectAsStateWithLifecycle()
    LaunchedEffect(vm, initial) { vm.onShown(initial, fetched) }
    LaunchedEffect(vm) { vm.deleted.collect { if (current()) onDeleted() } }

    var refreshing by remember { mutableStateOf(false) }
    var editor by remember { mutableStateOf<EditorTarget?>(null) }
    var deleting by remember { mutableStateOf<GithubDiscussionComment?>(null) }
    var deletingPost by remember { mutableStateOf(false) }
    var locking by remember { mutableStateOf(false) }
    // 本帖参与者，写回复时 @ 联想用
    val participants = remember(discussion, comments.items) {
        buildList {
            discussion.author?.let { add(CommunityUser(it, discussion.authorAvatar)) }
            comments.items.forEach { c ->
                c.author?.let { add(CommunityUser(it, c.authorAvatar)) }
                c.previewReplies.forEach { r -> r.author?.let { add(CommunityUser(it, r.authorAvatar)) } }
            }
        }.distinctBy { it.login }
    }
    LaunchedEffect(comments.loading) { if (!comments.loading) refreshing = false }

    val strings = CommunityStrings.current
    val common = CommonStrings.current
    // 楼层和楼中楼共用的「…」菜单
    fun commentMenu(comment: GithubDiscussionComment) = buildList {
        add(MenuAction(CommunityStrings.current.quoteReply) { editor = EditorTarget.Quote(comment) })
        if (comment.url.isNotEmpty()) add(MenuAction(CommunityStrings.current.shareAction) { if (current()) share(discussion.title, comment.url) })
        if (comment.canEdit) add(MenuAction(CommunityStrings.current.editTab) { editor = EditorTarget.EditComment(comment) })
        if (comment.canUnminimize && comment.minimized) add(MenuAction(CommunityStrings.current.unminimizeAction) { vm.unminimize(comment) })
        else if (comment.canMinimize && !comment.minimized) add(MenuAction(CommunityStrings.current.minimizeAction, options = MINIMIZE_REASONS, onPick = { vm.minimize(comment, it) }))
        if (comment.canDelete) add(MenuAction(CommunityStrings.current.actionDelete, danger = true) { deleting = comment })
    }
    // 锁帖后只有管理员还能回复
    val canReply = !discussion.locked || discussion.canModerate

    // 评论区等进场的一镜到底播完再建：第一帧只画主帖，点开不会先卡一下
    val visibility = io.github.dzhz.ui.motion.LocalSharedVisibilityScope.current
    var commentsReady by remember { mutableStateOf(visibility == null) }
    if (!commentsReady) LaunchedEffect(visibility) {
        snapshotFlow { visibility?.transition?.isRunning == true }.first { !it }
        commentsReady = true
    }

    // 评论排序：最早（楼层顺序）/ 最新 / 最热；被采纳的回答始终第一楼
    var sort by rememberSaveable { mutableStateOf(CommentSort.OLDEST) }
    val floorOf = remember(comments.items) { comments.items.withIndex().associate { (i, c) -> c.id to i + 1 } }
    val shown = remember(comments.items, sort, commentsReady) { if (commentsReady) sortComments(comments.items, sort) else emptyList() }
    // 按最新、最热排时只排已加载的不够：把后面的页一口气拉完
    LaunchedEffect(sort, comments.cursor, comments.loading, comments.failed) {
        if (sort != CommentSort.OLDEST && comments.cursor != null && !comments.loading && !comments.failed) loader.fetch(false)
    }

    // 放在编辑页的 return 之前：开关编辑页时楼层列表的滚动位置不丢
    val listState = rememberLazyListState()
    val nearEnd by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: return@derivedStateOf false
            last >= listState.layoutInfo.totalItemsCount - 2
        }
    }
    LaunchedEffect(nearEnd, comments.cursor, comments.failed) {
        if (nearEnd && comments.cursor != null && !comments.failed && !comments.loading) loader.fetch(false)
    }
    LaunchedEffect(vm.pendingReplyId, comments, shown, commentsReady, sort) {
        val id = vm.pendingReplyId ?: return@LaunchedEffect
        if (!commentsReady || comments.loading || comments.failed || comments != loader.state.value) return@LaunchedEffect
        // 最新、最热必须等排序所需的分页完成。主帖和评论栏占前两项。
        if (sort != CommentSort.OLDEST && comments.cursor != null) return@LaunchedEffect
        val at = vm.locateReply(shown) ?: return@LaunchedEffect
        listState.animateScrollToItem(2 + at)
        vm.replyLocated(id)
    }

    deleting?.let { comment ->
        ConfirmDialog(
            title = strings.deleteCommentTitle,
            summary = strings.deleteCommentSummary,
            confirm = common.delete, danger = true,
            onDismiss = { deleting = null },
            onConfirm = {
                deleting = null
                vm.deleteComment(comment)
            },
        )
    }
    if (deletingPost) {
        ConfirmDialog(
            title = strings.deleteDiscussionTitle,
            summary = strings.deleteDiscussionSummary,
            confirm = common.delete, danger = true,
            onDismiss = { deletingPost = false },
            onConfirm = {
                deletingPost = false
                vm.deleteDiscussion()
            },
        )
    }
    if (locking) {
        ConfirmDialog(
            title = strings.lockDiscussionTitle,
            summary = strings.lockDiscussionSummary,
            confirm = strings.lockAction,
            onDismiss = { locking = false },
            onConfirm = { locking = false; vm.moderate(CommunityStringsTable::actionLock) { lock(discussion.id, true) } },
        )
    }
    vm.message?.let { text ->
        LaunchedEffect(text) { com.xjtu.toolbox.platform.showFailure(text); vm.message = null }
    }

    // 开全屏编辑页时帖子页会被销毁：大标题折叠这类 rememberSaveable 状态存在这里，编辑完回来原样
    val saved = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    AnimatedContent(
        targetState = editor?.takeUnless { it.inline },
        contentKey = { it?.let { t -> "editor:${t.hashCode()}" } ?: "detail" },
        transitionSpec = { communitySlide(forward = targetState != null) },
        label = "detailEditor",
    ) { shownEditor ->
    // ── 全屏编辑页：编辑回复 / 编辑主帖 ──
    if (shownEditor != null) {
        val target = shownEditor
        CommunityEditor(
            target = target,
            discussion = discussion,
            onClose = { editor = null },
            mentionCandidates = participants,
            onSubmit = { title, body -> vm.submit(target, title, body) },
        )
    } else saved.SaveableStateProvider("detail") {
    CommunityPage(
        title = discussion.category.name,
        onBack = onBack,
        actions = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CommunityBarAction(Icons.Outlined.Share, CommunityStrings.current.shareAction) { if (current()) share(discussion.title, discussion.url) }
                CommunityBarAction(Icons.Outlined.OpenInBrowser, CommunityStrings.current.openInBrowser) { onOpenInBrowser(discussion.url) }
            }
        },
        bottomBar = {
            // 转场期间回帖栏画在共享元素之上：长帖正文展开、收回时盖不住它；跟着页面从底部滑入滑出
            Box(Modifier.sharedBottomBar()) {
            ReplyComposer(
                discussion = discussion,
                canReply = canReply,
                target = editor?.takeIf { it.inline },
                onClearTarget = { editor = null },
                mentionCandidates = participants,
                onReact = vm::reactDiscussion,
                sending = vm.sendingReply != null,
                sent = vm.sentReply,
                error = vm.replyError,
                onSend = vm::sendReply,
                onSentShown = vm::consumeSentReply,
                onEdit = vm::clearReplyError,
            )
            }
        },
    ) { top ->
        DropRefresh(
            refreshing = refreshing,
            onRefresh = { refreshing = true; vm.reloadAll() },
            scrollBehavior = LocalCommunityBarScroll.current,
            topPadding = top,
            modifier = Modifier.fillMaxSize(),
        ) {
            ReportScrollPosition(listState)
            PageList(state = listState, contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = top + 8.dp, bottom = 16.dp)) {
                item(key = "op") {
                    OriginalPost(
                        modifier = Modifier.padding(bottom = 12.dp),
                        discussion = discussion,
                        onReact = vm::reactDiscussion,
                        onVote = vm::vote,
                        menu = buildList {
                            if (discussion.canEdit) add(MenuAction(strings.editAction) { editor = EditorTarget.EditDiscussion })
                            if (discussion.canClose && !discussion.closed) add(MenuAction(strings.closeDiscussion, options = closeReasons(strings), onPick = { reason -> vm.moderate(CommunityStringsTable::actionClose) { close(discussion.id, reason) } }))
                            if (discussion.canReopen && discussion.closed) {
                                add(MenuAction(strings.reopenDiscussion) { vm.moderate(CommunityStringsTable::actionReopen) { reopen(discussion.id) } })
                            }
                            if (discussion.canModerate) {
                                if (discussion.locked) add(MenuAction(strings.unlockDiscussion) { vm.moderate(CommunityStringsTable::actionUnlock) { lock(discussion.id, false) } })
                                else add(MenuAction(strings.lockDiscussion) { locking = true })
                            }
                            if (discussion.canDelete) add(MenuAction(strings.deleteDiscussion, danger = true) { deletingPost = true })
                        },
                    )
                }
                // 评论区是一整块面板：「评论 N + 排序」在顶上，楼层之间细线隔开，底下是加载 / 到底了
                item(key = "section") {
                    Box(Modifier.fillMaxWidth().clip(GroupRowShape(first = true, last = false)).background(AppCardColor)) {
                        CommentsHeader(discussion.comments, sort, onSort = { sort = it })
                    }
                }
                itemsIndexed(shown, key = { _, c -> c.id }) { index, comment ->
                    Floor(
                        modifier = Modifier.animateItem(),
                        floor = floorOf[comment.id] ?: (index + 1),
                        first = index == 0,
                        comment = comment,
                        op = discussion.author,
                        answerable = discussion.category.acceptsAnswers,
                        replies = vm.replies(comment),
                        canReply = canReply,
                        onReact = vm::reactComment,
                        onReactFloor = { content -> vm.reactComment(comment, content) },
                        onReply = { prefill -> editor = EditorTarget.ReplyTo(comment, prefill) },
                        menu = ::commentMenu,
                        onToggleAnswer = { vm.moderate(CommunityStringsTable::actionAccept) { markAnswer(comment.id, !comment.isAnswer) } },
                    )
                }
                item(key = "footer") {
                    Box(
                        Modifier.fillMaxWidth().clip(GroupRowShape(first = false, last = true))
                            .background(AppCardColor).padding(vertical = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        when {
                            comments.failed && comments.items.isEmpty() ->
                                ErrorState(CommunityStrings.current.commentsLoadFailed, onRetry = loader::retry, modifier = Modifier.fillMaxWidth())
                            comments.failed -> io.github.dzhz.ui.controls.TextLink(text = CommunityStrings.current.loadFailedTapRetry, onClick = loader::retry)
                            comments.loading || !commentsReady -> LoadingArc(size = 22.dp)
                            comments.loaded && comments.items.isEmpty() -> Text(
                                strings.noCommentsYet,
                                style = DzhzTheme.type.small,
                                color = DzhzTheme.colors.muted,
                            )
                            comments.loaded && comments.cursor == null -> Text(
                                strings.endOfList,
                                style = DzhzTheme.type.note,
                                color = DzhzTheme.colors.muted,
                            )
                        }
                    }
                }
            }
        }
    }
    }
    }
}

@Composable
private fun OriginalPost(
    discussion: GithubDiscussion,
    onReact: (String) -> Unit,
    onVote: (GithubPollOption) -> Unit,
    menu: List<MenuAction>,
    modifier: Modifier = Modifier,
) {
    val colors = DzhzTheme.colors
    val strings = CommunityStrings.current
    val tagColor = remember(discussion.category.id) { categoryAccentColor(discussion.category.id) } ?: colors.accent
    // 列表卡片上露出的那几张缩略图（最多 3 张）和正文里同一张图一一配对；在屏幕外的那段飞行按可见范围裁掉
    val stripImages = remember(discussion.body) { extractDiscussionImages(discussion.body).take(3).toSet() }
    val bodyMotion = PostShared.Body(discussion.id, stripImages.isNotEmpty())
    val imageModifier: (@Composable (String) -> Modifier)? = remember(discussion.id, stripImages) {
        if (stripImages.isEmpty()) null else { url: String ->
            if (url in stripImages) Modifier.sharedContainer(PostShared.image(discussion.id, url), RoundedCornerShape(12.dp)) else Modifier
        }
    }
    var panel by remember { mutableStateOf(false) }
    // 表情面板第一次打开才建，首帧不多背一个弹窗
    var panelUsed by remember { mutableStateOf(false) }
    SolidCard(modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
        // 作者行在上、标题在下，和列表卡片同一个顺序：点开时各自原地长大，不再交叉换位
        Column(Modifier.fillMaxWidth()) {
            Byline(
                discussion.author ?: strings.deletedUser, meta = "${communityTime(discussion.createdAt)} · #${discussion.number}",
                avatar = { CommunityAvatar(discussion.authorAvatar, discussion.author, 36.dp, Modifier.sharedContainer(PostShared.avatar(discussion.id), CircleShape)) },
                tags = {
                    CommunityTag(strings.opTag)
                    if (discussion.authorIsAdmin) AdminTag()
                },
                trailing = {
                    Box(Modifier.sharedContainer(PostShared.tag(discussion.id), CircleShape)) {
                        CommunityTag(discussion.category.name, tagColor)
                    }
                },
                nameModifier = Modifier.sharedContainer(PostShared.author(discussion.id), RectangleShape),
                metaModifier = Modifier.sharedText(PostShared.meta(discussion.id)),
            )
            Spacer(Modifier.height(12.dp))
            Box(Modifier.fillMaxWidth()) {
                Text(
                    discussion.title,
                    style = DzhzTheme.type.title,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.sharedText(PostShared.title(discussion.id)),
                )
            }
            DiscussionStateTags(discussion, Modifier.padding(top = 10.dp))
        }
        Spacer(Modifier.height(12.dp))
        // 图片帖的正文和互动栏跟随整卡布局，纯文字帖保留摘要展开效果
        Box(Modifier.fillMaxWidth().then(bodyMotion.reveal())) {
            androidx.compose.runtime.CompositionLocalProvider(com.xjtu.toolbox.ui.markdown.LocalMarkdownImageModifier provides imageModifier) {
                GithubMarkdown(discussion.body.ifBlank { strings.emptyBody })
            }
        }
        discussion.poll?.let { DiscussionPollCard(it, onVote) }
        Spacer(Modifier.height(12.dp))
        // 一行胶囊：赞（长按出全部表情）、已有的表情、加表情；「⋯」靠右。踩是表情面板里的 👎
        Box {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FlowRow(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(bodyMotion.like()) {
                        LikePill(discussion.reactions, discussion.canReact, onToggle = { onReact(LIKE) }, onLongPress = { panelUsed = true; panel = true })
                    }
                    discussion.reactions.filter { it.content != LIKE && it.count > 0 && it.content in REACTION_EMOJI }.forEach { r ->
                        ReactionPill(
                            r,
                            enabled = discussion.canReact,
                            onToggle = { onReact(r.content) },
                            modifier = bodyMotion.reaction(r.content),
                        )
                    }
                    AddReactionPill(discussion.canReact) { panelUsed = true; panel = true }
                }
                MoreMenu(menu)
            }
            if (panelUsed) ReactionMenu(
                expanded = panel,
                onDismiss = { panel = false },
                reactions = discussion.reactions,
                canReact = discussion.canReact,
                onReact = onReact,
            )
        }
    }
}

/** 已解答 / 已关闭 / 已锁定；都没有时不占位置。 */
@Composable
fun DiscussionStateTags(discussion: GithubDiscussion, modifier: Modifier = Modifier) {
    if (!discussion.answered && !discussion.closed && !discussion.locked && !discussion.pinned) return
    val strings = CommunityStrings.current
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (discussion.pinned) CommunityTag(strings.pinnedTag, COMMUNITY_ORANGE)
        if (discussion.answered) CommunityTag(strings.answeredTag, COMMUNITY_GREEN)
        discussion.closedReason?.let { CommunityTag(strings.closedWithReason(closeReasonLabel(it, strings)), COMMUNITY_PURPLE) }
        if (discussion.locked) CommunityTag(strings.lockedTag, DzhzTheme.colors.muted)
    }
}

@Composable
private fun Floor(
    modifier: Modifier,
    floor: Int,
    first: Boolean,
    comment: GithubDiscussionComment,
    op: String?,
    answerable: Boolean,
    replies: FloorReplies,
    canReply: Boolean,
    onReact: (GithubDiscussionComment, String) -> Unit,
    onReactFloor: (String) -> Unit,
    onReply: (prefill: String?) -> Unit,
    menu: (GithubDiscussionComment) -> List<MenuAction>,
    onToggleAnswer: () -> Unit,
) {
    val colors = DzhzTheme.colors
    val strings = CommunityStrings.current
    // 长按面板里的事：回复、采纳打头，后面是引用、分享、编辑、折叠、删除
    val actions = buildList {
        if (canReply) add(MenuAction(strings.replyAction) { onReply(null) })
        if (answerable && (if (comment.isAnswer) comment.canUnmarkAnswer else comment.canMarkAnswer)) {
            add(MenuAction(if (comment.isAnswer) strings.unmarkAnswer else strings.markAnswer, onClick = onToggleAnswer))
        }
        addAll(menu(comment))
    }
    Column(modifier.fillMaxWidth().background(AppCardColor)) {
        // 楼与楼之间一条从头像右侧开始的细线
        if (!first) SectionDivider(startInset = 56.dp, endInset = 0.dp)
        CommentItem(
            comment = comment,
            op = op,
            avatar = 32.dp,
            meta = "${communityTime(comment.createdAt)} · #$floor",
            canReply = canReply,
            onReply = { onReply(null) },
            onReact = onReactFloor,
            actions = actions,
        ) {
            DiscussionReplies(
                comment = comment,
                op = op,
                state = replies,
                canReply = canReply,
                onReact = onReact,
                // GitHub 的楼中楼只有一层，回的是其中哪条只能靠引用说明
                onReply = { reply -> onReply(quoteMarkdown(reply)) },
                menu = menu,
            )
        }
    }
}

/**
 * 详情页底部常驻的回帖输入框，和小岱的输入框一个样子：点一下原地开写，跟着文字长高，
 * 草稿一直留着。从某一楼点「回复」只是给它定个对象。锁帖后改成提示。
 */
@Composable
private fun ReplyComposer(
    discussion: GithubDiscussion,
    canReply: Boolean,
    target: EditorTarget?,
    onClearTarget: () -> Unit,
    mentionCandidates: List<CommunityUser>,
    /** 给主帖加 / 撤一个表情回应（赞是 [LIKE]）。 */
    onReact: (String) -> Unit,
    /** 发送状态都在 ViewModel 里：页面重建（转屏、换主题）后仍知道还在发、发完了没有，不会让同一条再发一次。 */
    sending: Boolean,
    /** 刚发成功的正文；输入框里还是它就清空。 */
    sent: String?,
    error: String?,
    onSend: (EditorTarget, String) -> Unit,
    onSentShown: () -> Unit,
    onEdit: () -> Unit,
) {
    val colors = DzhzTheme.colors
    val strings = CommunityStrings.current
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    var focused by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current

    LaunchedEffect(target) {
        if (target == null) return@LaunchedEffect
        val prefill = when (target) {
            is EditorTarget.Quote -> quoteMarkdown(target.comment)
            is EditorTarget.ReplyTo -> target.prefill.orEmpty()
            else -> ""
        }
        if (prefill.isNotEmpty() && field.text.isBlank()) field = TextFieldValue(prefill, TextRange(prefill.length))
        focus.requestFocus()
        keyboard?.show()
    }
    BackHandler(enabled = target != null, onBack = onClearTarget)

    val text = field.text
    val canSend = canReply && !sending && text.isNotBlank()
    val send = { onSend(target ?: EditorTarget.NewComment, text) }
    LaunchedEffect(sent) {
        val body = sent ?: return@LaunchedEffect
        if (field.text == body) {
            field = TextFieldValue()
            preview = false
            onClearTarget()
            focusManager.clearFocus()
        }
        onSentShown()
    }
    val query = if (focused && field.selection.collapsed) mentionQuery(text, field.selection.start) else null
    val density = androidx.compose.ui.platform.LocalDensity.current
    val tabBottom = LocalTabBottomPadding.current
    // 悬浮底栏下页面铺到窗口底边，底栏占位只是「不让子页再垫导航条」的声明，并没真垫：键盘按原始高度让。
    // 其余宿主（经典底栏、独立页）垫了多少都声明了消费，走 windowInsetsPadding 自动扣掉
    val keyboardAvoid = if (tabBottom > 0.dp) {
        Modifier.padding(bottom = with(density) { WindowInsets.ime.getBottom(density).toDp() }.coerceAtLeast(tabBottom))
    } else {
        Modifier.windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
    }

    Column(
        Modifier
            .fillMaxWidth()
            .background(colors.page)
            // 顶上一道细线，和正文分开
            .drawBehind { drawRect(colors.outline, size = androidx.compose.ui.geometry.Size(size.width, 0.5.dp.toPx())) }
            .then(keyboardAvoid)
            .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val targetLabel = when (target) {
            is EditorTarget.Quote -> strings.quoteReply
            is EditorTarget.ReplyTo -> strings.replyToTarget(target.comment.author ?: strings.thisFloor)
            else -> null
        }
        if (targetLabel != null) {
            ClosableChip(targetLabel, onClearTarget)
        }
        error?.let { Text(it, color = colors.danger, style = DzhzTheme.type.note, modifier = Modifier.padding(start = 12.dp)) }
        if (preview && text.isNotBlank()) {
            SolidCard(Modifier.fillMaxWidth().heightIn(max = 240.dp)) {
                Box(Modifier.verticalScroll(rememberScrollState()).padding(14.dp)) { GithubMarkdown(text) }
            }
        }
        if (query != null) {
            MentionSuggestions(mentionCandidates, query) { user ->
                val cursor = field.selection.start
                val start = cursor - query.length - 1
                val inserted = "@${user.login} "
                field = TextFieldValue(text.replaceRange(start, cursor, inserted), TextRange(start + inserted.length))
            }
        }
        var panel by remember { mutableStateOf(false) }
        var panelUsed by remember { mutableStateOf(false) }
        val writing = focused || text.isNotEmpty()
        Row(verticalAlignment = Alignment.CenterVertically) {
            val bodyTooLongMsg = strings.bodyTooLongForImage
            // 左边插图，写了字才出现预览和发送；没在写时右边是赞（和主帖同一个胶囊，长按出全部表情）
            MessageField(
                field, { if (it.text.length <= 65536) { field = it; onEdit() } }, if (canReply) strings.replyPlaceholder else strings.lockedReplyPlaceholder,
                Modifier.weight(1f).onFocusChanged { focused = it.hasFocus }, enabled = canReply && !sending, focusRequester = focus,
                leading = {
                    CommunityImageActions(enabled = canReply && !sending) { markdown ->
                            val start = field.selection.min
                            val inserted = text.replaceRange(start, field.selection.max, markdown)
                            require(inserted.length <= 65536) { bodyTooLongMsg }
                            field = TextFieldValue(inserted, TextRange(start + markdown.length))
                        }
                },
                trailing = {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = text.isNotBlank(),
                        enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.scaleIn(initialScale = 0.6f),
                        exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.scaleOut(targetScale = 0.6f),
                    ) {
                        AppIconButton({ preview = !preview }) {
                            Icon(
                                Icons.Outlined.Visibility, if (preview) strings.collapsePreview else strings.previewMarkdown, Modifier.size(20.dp),
                                tint = if (preview) colors.accent else colors.muted,
                            )
                        }
                    }
                    if (sending) Box(Modifier.size(42.dp), Alignment.Center) { LoadingArc(size = 18.dp, strokeWidth = 2.dp) }
                    else if (writing) SendKey(send, enabled = canSend)
                },
            )
            androidx.compose.animation.AnimatedVisibility(!writing) {
                Box(Modifier.padding(start = 8.dp)) {
                    LikePill(
                        discussion.reactions,
                        discussion.canReact,
                        onToggle = { onReact(LIKE) },
                        onLongPress = { panelUsed = true; panel = true },
                    )
                    if (panelUsed) ReactionMenu(
                        expanded = panel,
                        onDismiss = { panel = false },
                        reactions = discussion.reactions,
                        canReact = discussion.canReact,
                        onReact = onReact,
                    )
                }
            }
        }
    }
}

/** 编辑已有内容的全屏页：编辑回复、编辑主帖。回帖走 [ReplyComposer]。 */
@Composable
private fun CommunityEditor(
    target: EditorTarget,
    discussion: GithubDiscussion,
    onClose: () -> Unit,
    mentionCandidates: List<CommunityUser>,
    onSubmit: suspend (title: String?, body: String) -> Result<Unit>,
) {
    val scope = rememberCoroutineScope()
    val strings = CommunityStrings.current
    val common = CommonStrings.current
    val initialBody = when (target) {
        EditorTarget.NewComment -> ""
        is EditorTarget.Quote -> quoteMarkdown(target.comment)
        is EditorTarget.ReplyTo -> target.prefill.orEmpty()
        is EditorTarget.EditComment -> target.comment.body
        EditorTarget.EditDiscussion -> discussion.body
    }
    val withTitle = target == EditorTarget.EditDiscussion
    var title by rememberSaveable(target) { mutableStateOf(if (withTitle) discussion.title else "") }
    var body by rememberSaveable(target) { mutableStateOf(initialBody) }
    var preview by rememberSaveable(target) { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDiscard by remember { mutableStateOf(false) }
    val dirty = body != initialBody || (withTitle && title != discussion.title)
    val close = { if (!sending) { if (dirty && body.isNotBlank()) confirmDiscard = true else onClose() } }
    BackHandler(onBack = close)

    val pageTitle = when (target) {
        EditorTarget.NewComment -> strings.replyOpTitle
        is EditorTarget.Quote -> strings.quoteReply
        is EditorTarget.ReplyTo -> strings.replyToTarget(target.comment.author ?: strings.thisFloor)
        is EditorTarget.EditComment -> strings.editCommentTitle
        EditorTarget.EditDiscussion -> strings.editDiscussionTitle
    }
    val isEdit = target is EditorTarget.EditComment || withTitle
    val submitLabel = if (isEdit) common.save else strings.sendAction
    val canSubmit = !sending && body.isNotBlank() && (!withTitle || title.isNotBlank())
    val submit = {
        sending = true; error = null
        scope.launch {
            onSubmit(if (withTitle) title else null, body).fold(
                onSuccess = { onClose() },
                onFailure = { e ->
                    val s = CommunityStrings.current
                    error = (e as? GithubDiscussionException)?.message?.let { s.submitFailedWithReason(it) } ?: s.submitFailedNetwork
                },
            )
            sending = false
        }
        Unit
    }

    val form: @Composable ColumnScope.() -> Unit = {
            if (withTitle) {
                TextField(
                    value = title,
                    onValueChange = { if (it.length <= 256) title = it },
                    label = strings.titleLabel,
                    singleLine = true,
                    enabled = !sending,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            MarkdownEditor(
                value = body,
                onValueChange = { body = it; error = null },
                preview = preview,
                onPreviewChange = { preview = it },
                label = strings.markdownMentionHint,
                enabled = !sending,
                minLines = 10,
                mentionCandidates = mentionCandidates,
            )
            error?.let { Text(it, color = DzhzTheme.colors.danger, style = DzhzTheme.type.small) }
    }
    val submitText = if (sending) (if (isEdit) strings.savingAction else strings.sendingAction) else submitLabel

    CommunityPage(
        title = pageTitle,
        onBack = close,
        actions = {
            // 顶栏文字动作：与右侧圆钮同一套 COUI 玻璃材质（原版 text 分支，40dp 高胶囊）
            GlassToolbarTextButton(
                text = submitText,
                onClick = submit,
                enabled = canSubmit,
            )
        },
    ) { top ->
        Column(
            Modifier
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberReportedScrollState())
                .tabContentBottomPadding()
                .padding(horizontal = 16.dp)
                .padding(top = top + 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = form,
        )
    }

    if (confirmDiscard) {
        RoundDialog(
            show = true,
            title = strings.discardEditTitle,
            summary = strings.discardEditSummary,
            onDismissRequest = { confirmDiscard = false },
        ) {
            DialogButtons(strings.discardAction, { confirmDiscard = false; onClose() }, cancel = strings.keepWritingAction, onCancel = { confirmDiscard = false }, danger = true)
        }
    }
}
