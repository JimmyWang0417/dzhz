package com.xjtu.toolbox.community

// 改编自 JoyinJoester/Etoile（GPL-3.0）：github/feature/discussions/DiscussionsScreen.kt。
// 界面改用 MIUIX，按论坛帖子列表重排：作者头像、时间、分类、回复数、点赞、状态标签，分类筛选，下拉刷新，滑到底自动翻页。

import com.xjtu.toolbox.ui.glass.CouiToolbarTextButton
import com.xjtu.toolbox.ui.glass.tabContentPadding
import com.xjtu.toolbox.ui.glass.tabContentBottomPadding
import com.xjtu.toolbox.ui.components.AppPullToRefresh
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.AppChipTabRow
import com.xjtu.toolbox.ui.components.EmptyState
import com.xjtu.toolbox.ui.components.ErrorState
import com.xjtu.toolbox.ui.components.LoadingState
import com.xjtu.toolbox.ui.components.sharedContainer
import com.xjtu.toolbox.ui.components.sharedText
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.foundation.shape.CircleShape
import com.xjtu.toolbox.ui.markdown.GithubMarkdown
import com.xjtu.toolbox.ui.markdown.markdownSummary
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.window.WindowDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.utils.overScrollVertical

@Composable
fun DiscussionsScreen(
    state: DiscussionsUiState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onCreate: () -> Unit,
    onOpen: (GithubDiscussion) -> Unit,
    onToggleLike: (String) -> Unit = {},
    onFilter: (String?) -> Unit,
    onSections: (Set<DiscussionSection>) -> Unit,
    onRetryCategories: () -> Unit,
    onState: (DiscussionStateFilter) -> Unit,
    onSort: (DiscussionSort) -> Unit,
    onAuthor: (String?) -> Unit,
    /** 当前登录的 GitHub 用户名，「我发的」用。 */
    me: String,
    onAccount: () -> Unit,
) {
    val listState = key(state.sections, state.filter) { rememberLazyListState() }
    var pinnedExpanded by rememberSaveable { mutableStateOf(false) }
    val (pinned, posts) = remember(state.items) { state.items.partition(GithubDiscussion::pinned) }
    val sections = remember(state.categories) { discussionSections(state.categories) }
    // 分类还没拉回来时先用写死的分区枚举第一帧直接画出来，列表顶部不再跳动（#1018）
    val visibleSections = remember(sections) {
        if (sections.isEmpty()) DEFAULT_DISCUSSION_SECTIONS else sections.keys.toList()
    }
    val chips = remember(sections, state.sections) {
        sections.filterKeys { state.sections.isEmpty() || it in state.sections }.values.flatten()
    }
    // 顶部的刷新圈只跟用户下拉触发的那一次走，滑到底翻页时不转
    var pulling by remember { mutableStateOf(false) }
    LaunchedEffect(state.loading) { if (!state.loading) pulling = false }
    val nearEnd by remember(listState) {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: return@derivedStateOf false
            last >= listState.layoutInfo.totalItemsCount - 3
        }
    }
    // 翻页失败后不自动重试，免得对着挂掉的网络一直请求；底部给一个手动重试
    LaunchedEffect(nearEnd, state.nextCursor, state.loadError) {
        if (nearEnd && state.nextCursor != null && !state.loadError) onLoadMore()
    }

    // 状态、排序、细分类、「我发的」和 GitHub 账号收进顶栏「更多」菜单；右上角只留发帖与更多两个按钮
    var showOptions by remember { mutableStateOf(false) }
    val mine = state.author.equals(me, ignoreCase = true)
    val customized = state.stateFilter != DiscussionStateFilter.OPEN ||
        state.sort != DiscussionSort.UPDATED || mine || state.filter != null

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        CommunityPage(
            title = "社区",
            onBack = onBack,
            root = true,
            actions = {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CommunityBarAction(Icons.Outlined.Edit, "发帖", onClick = onCreate)
                    Box {
                        com.xjtu.toolbox.ui.glass.CouiIconMenu(
                            expanded = showOptions,
                            onExpandedChange = { showOptions = it },
                            icon = { Icon(Icons.Outlined.MoreHoriz, contentDescription = "更多", tint = MiuixTheme.colorScheme.onSurface) },
                        ) {
                            submenu(title = "状态", summary = state.stateFilter.label) {
                                DiscussionStateFilter.entries.forEach { filter ->
                                    option(filter.label, selected = filter == state.stateFilter) {
                                        onState(filter)
                                    }
                                }
                            }
                            submenu(title = "排序", summary = state.sort.label) {
                                DiscussionSort.entries.forEach { sort ->
                                    option(sort.label, selected = sort == state.sort) {
                                        onSort(sort)
                                    }
                                }
                            }
                            if (chips.size > 1) {
                                val currentCategory = chips.firstOrNull { it.id == state.filter }?.name ?: "全部"
                                submenu(title = "分类", summary = currentCategory) {
                                    option("全部", selected = state.filter == null) { onFilter(null) }
                                    chips.forEach { category ->
                                        option(category.name, selected = category.id == state.filter) {
                                            onFilter(category.id)
                                        }
                                    }
                                }
                            } else if (state.categoriesError) {
                                option("分类加载失败，点此重试", onClick = onRetryCategories)
                            }
                            option("只看我发的", selected = mine) {
                                onAuthor(if (mine) null else me)
                            }
                            divider()
                            option("GitHub 账号", icon = Icons.Outlined.AccountCircle) {
                                onAccount()
                            }
                        }
                        // 改过默认筛选时亮一个小点，免得忘了自己筛过
                        if (customized) Box(
                            Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 10.dp).size(7.dp)
                                .background(MiuixTheme.colorScheme.primary, CircleShape),
                        )
                    }
                }
            },
        ) { top ->
            Row(Modifier.fillMaxSize()) {
                if (wide) {
                    DiscussionSectionSidebar(
                        visibleSections.toSet(), state.sections, state.categoriesError, onSections, onRetryCategories,
                        modifier = Modifier.width(196.dp).fillMaxHeight().padding(top = top),
                    )
                    VerticalDivider(modifier = Modifier.fillMaxHeight().padding(top = top))
                }
                AppPullToRefresh(
                    isRefreshing = pulling && state.loading,
                    onRefresh = { pulling = true; onRefresh() },
                    scrollBehavior = LocalCommunityBarScroll.current,
                    topPadding = top,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                ) {
                    com.xjtu.toolbox.ui.glass.ReportScrollPosition(listState)
                    val feedWidth = if (wide) Modifier.widthIn(max = 760.dp) else Modifier
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().overScrollVertical(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        contentPadding = tabContentPadding(PaddingValues(start = 12.dp, end = 12.dp, top = top + 8.dp, bottom = 96.dp)),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        // 窄屏顶部用分区胶囊代替原分区菜单，枚举写死不靠网络，第一帧即稳定显示
                        if (!wide) item(key = "sections") {
                            val byName = remember(visibleSections) { visibleSections.associateBy { it.name } }
                            val selectedSection = state.sections.singleOrNull()?.name.orEmpty()
                            AppChipTabRow(
                                options = listOf("") + visibleSections.map { it.name },
                                selected = selectedSection,
                                onSelect = { picked ->
                                    val section = byName[picked]
                                    onSections(if (section == null) emptySet() else setOf(section))
                                },
                                label = { byName[it]?.title ?: "全部" },
                                bleed = 12.dp,
                            )
                        }
                        if (pinned.isNotEmpty()) {
                            item(key = "pinned-posts") {
                                PinnedDiscussionSection(
                                    posts = pinned,
                                    expanded = pinnedExpanded,
                                    onToggle = { pinnedExpanded = !pinnedExpanded },
                                    onOpen = onOpen,
                                    modifier = feedWidth,
                                )
                            }
                            if (posts.isNotEmpty()) item(key = "post-order") {
                                Text(
                                    state.sort.label,
                                    modifier = feedWidth.fillMaxWidth().padding(start = 4.dp, top = 4.dp),
                                    style = MiuixTheme.textStyles.footnote1,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                            }
                            if (posts.isEmpty() && state.nextCursor == null && !state.loading && !state.loadError) {
                                item(key = "no-unpinned-posts") {
                                    Text(
                                        "暂无其他帖子",
                                        modifier = feedWidth.fillMaxWidth().padding(horizontal = 4.dp, vertical = 12.dp),
                                        style = MiuixTheme.textStyles.footnote1,
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    )
                                }
                            }
                        }
                        when {
                            state.items.isEmpty() && state.loading -> item(key = "loading") {
                                LoadingState("正在加载帖子…", feedWidth.fillMaxWidth().padding(vertical = 48.dp))
                            }
                            state.items.isEmpty() && state.loadError -> item(key = "error") {
                                ErrorState("帖子加载失败，检查网络后重试", onRetry = onRefresh, modifier = feedWidth.fillMaxWidth().padding(vertical = 32.dp))
                            }
                            state.items.isEmpty() -> item(key = "empty") {
                                val filtering = state.sections.isNotEmpty() || state.filter != null || state.author != null || state.stateFilter != DiscussionStateFilter.OPEN
                                EmptyState(
                                    if (filtering) "没有符合条件的帖子" else "还没有帖子",
                                    if (filtering) "换个筛选条件试试" else "点右上角发帖按钮发第一帖",
                                    Icons.Outlined.Forum, feedWidth.fillMaxWidth().padding(vertical = 48.dp),
                                )
                            }
                        }
                        items(posts, key = { it.id }) { discussion ->
                            DiscussionCard(
                                discussion = discussion,
                                onClick = { onOpen(discussion) },
                                onToggleLike = { onToggleLike(discussion.id) },
                                modifier = feedWidth.animateItem(),
                            )
                        }
                        if (state.items.isNotEmpty() && (posts.isNotEmpty() || state.loading || state.loadError)) item(key = "footer") {
                            Box(feedWidth.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                                when {
                                    state.loading -> CircularProgressIndicator(size = 22.dp)
                                    state.loadError -> com.xjtu.toolbox.ui.components.TextLink(text = "加载失败，点这里重试", onClick = onLoadMore)
                                    state.nextCursor == null -> Text(
                                        "没有更多帖子了",
                                        style = MiuixTheme.textStyles.footnote1,
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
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

private const val PINNED_PREVIEW_COUNT = 2

@Composable
private fun PinnedDiscussionSection(
    posts: List<GithubDiscussion>,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpen: (GithubDiscussion) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    val visible = if (expanded) posts else posts.take(PINNED_PREVIEW_COUNT)
    val hasMore = posts.size > PINNED_PREVIEW_COUNT
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(COMMUNITY_ORANGE.copy(alpha = 0.06f))
            .border(1.dp, COMMUNITY_ORANGE.copy(alpha = 0.22f), shape),
    ) {
        visible.forEachIndexed { index, discussion ->
            if (index > 0) {
                HorizontalDivider(
                    Modifier.padding(horizontal = 14.dp),
                    color = COMMUNITY_ORANGE.copy(alpha = 0.14f),
                )
            }
            Row(
                Modifier.fillMaxWidth()
                    // 置顶帖这一行也长成主帖卡（一镜到底），标题飞到主帖标题上
                    .sharedContainer(PostShared.card(discussion.id), RoundedCornerShape(16.dp))
                    .clickable(role = Role.Button) { onOpen(discussion) }
                    .heightIn(min = 44.dp)
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CommunityTag("置顶", COMMUNITY_ORANGE)
                // 标题按缩放飞（途中不重新排版）。外面套一层占位的 Box：标题自己只有字那么宽，
                // 两端都按字宽缩放才对得上（直接 weight 会把右边空白也算进去）
                Box(Modifier.weight(1f)) {
                    Text(
                        discussion.title,
                        modifier = Modifier.sharedText(PostShared.title(discussion.id)),
                        style = MiuixTheme.textStyles.body2,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (hasMore) {
            HorizontalDivider(
                Modifier.padding(horizontal = 14.dp),
                color = COMMUNITY_ORANGE.copy(alpha = 0.14f),
            )
            Row(
                Modifier.fillMaxWidth()
                    .semantics { stateDescription = if (expanded) "已展开" else "已收起" }
                    .clickable(role = Role.Button, onClickLabel = if (expanded) "收起置顶帖子" else "展开置顶帖子", onClick = onToggle)
                    .heightIn(min = 38.dp)
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Text(
                    if (expanded) "收起置顶" else "查看全部 ${posts.size} 条置顶",
                    style = MiuixTheme.textStyles.footnote1,
                    color = colors.onSurfaceVariantSummary,
                )
                Spacer(Modifier.width(4.dp))
                Icon(
                    if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    tint = colors.onSurfaceVariantSummary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun DiscussionCard(
    discussion: GithubDiscussion,
    onClick: () -> Unit,
    onToggleLike: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    val summary = remember(discussion.body) { markdownSummary(discussion.body) }
    val images = remember(discussion.body) { extractDiscussionImages(discussion.body) }
    val tagColor = remember(discussion.category.id) { categoryAccentColor(discussion.category.id) } ?: colors.primary
    val timeLabel = communityTime(discussion.updatedAt.ifEmpty { discussion.createdAt })
    val metaText = if (timeLabel.isNotEmpty()) "$timeLabel · #${discussion.number}" else "#${discussion.number}"
    val topReactions = remember(discussion.reactions) {
        discussion.reactions
            .filter { it.content !in BAR_REACTIONS && it.count > 0 && it.content in REACTION_EMOJI }
            .sortedByDescending { it.count }
            .take(2)
    }
    Card(
        // 点开时整张卡长成帖子详情的主帖卡（一镜到底）；标题、头像、作者名各自飞到主帖卡里同样的位置
        modifier = modifier.fillMaxWidth().sharedContainer(PostShared.card(discussion.id), RoundedCornerShape(16.dp)),
        cornerRadius = 16.dp,
        insideMargin = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        colors = CardDefaults.defaultColors(color = AppCardColor),
        pressFeedbackType = PressFeedbackType.Sink,
        showIndication = true,
        onClick = onClick,
    ) {
        // 双行作者头：左侧 32dp 头像 + 作者/次行时间与编号，右侧语义色分类胶囊
        Row(verticalAlignment = Alignment.CenterVertically) {
            CommunityAvatar(
                discussion.authorAvatar,
                discussion.author,
                32.dp,
                Modifier.sharedContainer(PostShared.avatar(discussion.id), CircleShape),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        discussion.author ?: "已注销用户",
                        style = MiuixTheme.textStyles.body2,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false).sharedContainer(PostShared.author(discussion.id), RectangleShape),
                    )
                    if (discussion.authorIsAdmin) {
                        Spacer(Modifier.width(6.dp))
                        AdminTag()
                    }
                }
                Text(
                    metaText,
                    style = MiuixTheme.textStyles.footnote2,
                    color = colors.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            CommunityTag(discussion.category.name, tagColor, shape = CircleShape)
        }
        Spacer(Modifier.height(10.dp))
        // 外层占位 Box 保持标题按字宽参与 sharedText 缩放，不把右侧空白算进缩放框
        Box(Modifier.fillMaxWidth()) {
            Text(
                discussion.title,
                style = MiuixTheme.textStyles.title4,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.sharedText(PostShared.title(discussion.id)),
            )
        }
        if (summary.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                summary,
                style = MiuixTheme.textStyles.body2,
                color = colors.onSurfaceVariantSummary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (images.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            DiscussionImageStrip(images)
        }
        discussion.poll?.let { poll ->
            Spacer(Modifier.height(8.dp))
            DiscussionPollPreview(poll)
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val liked = discussion.reactions.mine(LIKE)
            val likes = discussion.reactions.count(LIKE)
            FeedPill(
                icon = if (liked) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp,
                text = if (likes > 0) "$likes" else "赞",
                active = liked,
                onClick = if (discussion.canReact) onToggleLike else null,
            )
            FeedPill(
                icon = Icons.Outlined.ChatBubbleOutline,
                text = "${discussion.comments}",
            )
            topReactions.forEach { reaction ->
                val emoji = REACTION_EMOJI[reaction.content] ?: return@forEach
                Text(
                    "$emoji ${reaction.count}",
                    style = MiuixTheme.textStyles.footnote2,
                    color = if (reaction.mine) colors.primary else colors.onSurfaceVariantSummary,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (reaction.mine) colors.primary.copy(alpha = 0.12f) else colors.surfaceContainerHigh)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            Spacer(Modifier.weight(1f))
            DiscussionStateTags(discussion)
        }
    }
}

@Composable
private fun FeedPill(
    icon: ImageVector,
    text: String,
    active: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val colors = MiuixTheme.colorScheme
    val tint = if (active) colors.primary else colors.onSurfaceVariantSummary
    val bg = if (active) colors.primary.copy(alpha = 0.12f) else colors.surfaceContainerHigh
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(14.dp))
        Text(
            text,
            style = MiuixTheme.textStyles.footnote2,
            fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
            color = tint,
        )
    }
}

/** 列表卡片内的图片缩略图条：1 张宽图、2 张双列、3 张及以上三列并在末格叠 +N。 */
@Composable
private fun DiscussionImageStrip(images: List<String>) {
    val shown = images.take(3)
    val overflow = (images.size - shown.size).coerceAtLeast(0)
    if (shown.size == 1) {
        DiscussionThumb(
            url = shown[0],
            modifier = Modifier.fillMaxWidth().height(176.dp),
        )
    } else {
        val ratio = if (shown.size == 2) 4f / 3f else 1f
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            shown.forEachIndexed { index, url ->
                Box(Modifier.weight(1f).aspectRatio(ratio)) {
                    DiscussionThumb(url = url, modifier = Modifier.fillMaxSize())
                    if (index == shown.lastIndex && overflow > 0) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.Black.copy(alpha = 0.42f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "+$overflow",
                                style = MiuixTheme.textStyles.body1,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscussionThumb(url: String, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier
            .clip(shape)
            .background(MiuixTheme.colorScheme.surfaceContainerHigh),
    ) {
        AsyncImage(
            model = ImageRequest.Builder(LocalPlatformContext.current)
                .data(url)
                .crossfade(true)
                .build(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/** 列表卡片内的投票预览：展示前 2 个选项的比例条与参与人数。 */
@Composable
private fun DiscussionPollPreview(poll: GithubPoll) {
    val colors = MiuixTheme.colorScheme
    val previewOptions = poll.options.take(2)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        previewOptions.forEach { option ->
            val ratio = if (poll.total > 0) option.votes.toFloat() / poll.total else 0f
            val percent = if (poll.total > 0) (option.votes * 100 / poll.total) else 0
            val shape = RoundedCornerShape(8.dp)
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(colors.surfaceContainerHigh),
            ) {
                if (ratio > 0f) {
                    Box(Modifier.matchParentSize()) {
                        Box(
                            Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(ratio.coerceIn(0f, 1f))
                                .background(colors.primary.copy(alpha = if (option.mine) 0.22f else 0.12f)),
                        )
                    }
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        option.text,
                        style = MiuixTheme.textStyles.footnote1,
                        fontWeight = if (option.mine) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "$percent%",
                        style = MiuixTheme.textStyles.footnote2,
                        color = if (option.mine) colors.primary else colors.onSurfaceVariantSummary,
                    )
                }
            }
        }
        Text(
            "投票 · 共 ${poll.options.size} 个选项 · ${poll.total} 人参与",
            style = MiuixTheme.textStyles.footnote2,
            color = colors.onSurfaceVariantSummary,
        )
    }
}

private val MD_IMAGE_REGEX = Regex("""!\[[^\]]*]\(\s*<?(https?://[^)\s>]+)>?(?:\s+["'][^"']*["'])?\s*\)""")
private val HTML_IMG_REGEX = Regex("""<img\b[^>]*\bsrc\s*=\s*["'](https?://[^"'\s>]+)["']""", RegexOption.IGNORE_CASE)

/** 从帖子 Markdown 正文提取图片 URL（跳过代码块，按出现顺序去重）。 */
internal fun extractDiscussionImages(markdown: String): List<String> {
    if (markdown.isBlank()) return emptyList()
    val result = LinkedHashSet<String>()
    var fenced = false
    for (line in markdown.lines()) {
        val trimmed = line.trimStart()
        if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
            fenced = !fenced
            continue
        }
        if (fenced) continue
        MD_IMAGE_REGEX.findAll(line).forEach { m -> result += m.groupValues[1] }
        HTML_IMG_REGEX.findAll(line).forEach { m -> result += m.groupValues[1] }
    }
    return result.toList()
}

/** GitHub 的「已解答」绿、「已关闭」紫、置顶橙。 */
val COMMUNITY_GREEN = Color(0xFF2DA44E)
val COMMUNITY_PURPLE = Color(0xFF8250DF)
val COMMUNITY_ORANGE = Color(0xFFBC4C00)

/** 宿主提供的诊断信息（App 版本、机型、系统）；null = 这一端不提供，发帖页不出现相关入口（#463）。 */
val LocalCommunityDiagnostics = androidx.compose.runtime.staticCompositionLocalOf<(() -> String)?> { null }

private const val DIAGNOSTICS_HEADER = "> ### 诊断信息"

internal fun hasDiagnostics(body: String): Boolean = body.lines().any { it.trim() == DIAGNOSTICS_HEADER }

/** 正文末尾换行后接上诊断引用块；[info] 是「键：值」的多行文本，可带折叠的日志块（空行保留，`<details>` 要靠它分段）。 */
internal fun withDiagnostics(body: String, info: String): String =
    joinDiagnostics(if (body.isBlank()) "" else body.trimEnd(), diagnosticsBlock(info))

private fun diagnosticsBlock(info: String): String =
    (listOf(DIAGNOSTICS_HEADER) + info.trim().lines().map { if (it.isBlank()) ">" else "> $it" }).joinToString("\n")

/** 用户写的正文接上诊断块；[splitDiagnostics] 能原样拆回来（输入框里行尾的换行也不丢）。 */
internal fun joinDiagnostics(written: String, block: String?): String = when {
    block == null -> written
    written.isEmpty() -> block
    else -> written + "\n\n" + block
}

/**
 * 正文拆成用户写的部分和末尾的诊断块（没附时为 null）。只认「从诊断标题到结尾都是引用行」的块：
 * 标题后面还跟着别的文字（旧草稿里手打过）就不拆，整段照原样给输入框，免得把用户写的藏起来。
 */
internal fun splitDiagnostics(body: String): Pair<String, String?> {
    var lineStart = 0
    while (lineStart <= body.length) {
        val lineEnd = body.indexOf('\n', lineStart).let { if (it < 0) body.length else it }
        if (body.substring(lineStart, lineEnd).trim() == DIAGNOSTICS_HEADER) {
            val block = body.substring(lineStart)
            if (!block.lines().all { it.trimStart().startsWith(">") }) return body to null
            return body.substring(0, lineStart).removeSuffix("\n\n") to block
        }
        lineStart = lineEnd + 1
    }
    return body to null
}

/** 发帖页：选分类、写标题和正文，可切到预览看 Markdown 效果。 */
@Composable
fun DiscussionComposer(
    state: DiscussionsUiState,
    onEdit: (String, String, String?) -> Unit,
    onSubmit: () -> Unit,
    onBack: () -> Unit,
    onRetryCategories: () -> Unit,
) {
    var preview by remember { mutableStateOf(false) }
    // 无权发帖的分类（如通知公告）不列出
    val postable = remember(state.categories, state.viewerPermission) { postableCategories(state.categories, state.viewerPermission) }
    // 分区加载好了还没选（或选中的发不了）：默认选第一个可发的，少点一下
    LaunchedEffect(postable) {
        if (state.categories.isNotEmpty() && postable.none { it.id == state.categoryId }) {
            val first = postable.firstOrNull()
            onEdit(state.title, bodyForCategory(first, state.body), first?.id)
        }
    }
    // 发新帖时能 @ 的人：列表里出现过的作者
    val candidates = remember(state.items) {
        state.items.mapNotNull { d -> d.author?.let { CommunityUser(it, d.authorAvatar) } }.distinctBy { it.login }
    }
    val canSubmit = !state.submitting && postable.any { it.id == state.categoryId } &&
        state.title.isNotBlank() && state.body.isNotBlank()
    // 反馈类分类可附诊断信息（#463）；宿主没提供（桌面 / 网页）就不出现
    val diagnosticsSource = LocalCommunityDiagnostics.current
    val diagnostics = diagnosticsSource?.takeIf {
        state.categoryId in DiscussionSection.FEEDBACK.categoryIds && postable.any { c -> c.id == state.categoryId }
    }
    var askDiagnostics by remember { mutableStateOf(false) }
    // 「确定」后先把诊断信息写进正文，等正文更新到 state 里再发，免得发出去的还是旧正文
    var pendingSubmit by remember { mutableStateOf(false) }
    LaunchedEffect(pendingSubmit, state.body) {
        if (pendingSubmit && hasDiagnostics(state.body)) {
            pendingSubmit = false
            onSubmit()
        }
    }
    CommunityPage(
        title = "发帖",
        onBack = { if (!state.submitting) onBack() },
        actions = {
            // 顶栏文字动作：与右侧圆钮同一套 COUI 玻璃材质（原版 text 分支，40dp 高胶囊）
            CouiToolbarTextButton(
                text = if (state.submitting) "发布中…" else "发布",
                onClick = { if (diagnostics != null && !hasDiagnostics(state.body)) askDiagnostics = true else onSubmit() },
                enabled = canSubmit,
            )
        },
    ) { top ->
        if (askDiagnostics && diagnostics != null) {
            WindowDialog(
                show = true,
                title = "是否要附带诊断信息",
                summary = "是否在消息末尾附带应用版本、设备型号、系统版本及最近一次崩溃日志以协助排错？（不含账号密码）",
                onDismissRequest = { askDiagnostics = false },
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(text = "取消", modifier = Modifier.weight(1f), onClick = { askDiagnostics = false; onSubmit() })
                    TextButton(
                        text = "确定",
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        modifier = Modifier.weight(1f),
                        onClick = {
                            askDiagnostics = false
                            onEdit(state.title, withDiagnostics(state.body, diagnostics()), state.categoryId)
                            pendingSubmit = true
                        },
                    )
                }
            }
        }
        Column(
            Modifier
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState()).tabContentBottomPadding()
                .padding(horizontal = 16.dp)
                .padding(top = top + 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 灰色输入框要放在白卡片上：直接放在同样灰的页面上就分不出来了
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(AppCardColor)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                DiscussionCategoryRow(
                    categories = postable,
                    selectedId = state.categoryId,
                    loading = state.categories.isEmpty() && !state.categoriesError,
                    failed = state.categoriesError,
                    enabled = !state.submitting,
                    onRetry = onRetryCategories,
                    onPick = { id -> onEdit(state.title, bodyForCategory(postable.firstOrNull { it.id == id }, state.body), id) },
                )
                TextField(
                    value = state.title,
                    onValueChange = { if (it.length <= 256) onEdit(it, state.body, state.categoryId) },
                    label = "标题",
                    singleLine = true,
                    enabled = !state.submitting,
                    modifier = Modifier.fillMaxWidth(),
                )
                MarkdownEditor(
                    value = state.body,
                    onValueChange = { onEdit(state.title, it, state.categoryId) },
                    preview = preview,
                    onPreviewChange = { preview = it },
                    label = "正文，支持 Markdown，输入 @ 可提到别人",
                    enabled = !state.submitting,
                    minLines = 10,
                    mentionCandidates = candidates,
                    diagnostics = diagnostics,
                )
            }
            if (postable.firstOrNull { it.id == state.categoryId }?.acceptsAnswers == true) {
                Text(
                    "这是问答分类：别人的回复可以被你采纳为答案。",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            if (state.submitError) {
                Text(
                    state.submitMessage?.let { "发布失败：$it" } ?: "发布失败，检查网络后重试。",
                    color = MiuixTheme.colorScheme.error,
                    style = MiuixTheme.textStyles.body2,
                )
            }
            Text(
                "帖子会公开发布在 GitHub 上，署名是你的 GitHub 用户名。",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

/** 选分类：和输入框同样的灰底一行，点开是下拉菜单。 */
@Composable
private fun DiscussionCategoryRow(
    categories: List<GithubDiscussionCategory>,
    selectedId: String?,
    loading: Boolean,
    failed: Boolean,
    enabled: Boolean,
    onRetry: () -> Unit,
    onPick: (String) -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(colors.secondaryContainer)
                .clickable(enabled = enabled && !loading) { if (failed) onRetry() else open = true }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("分类", style = MiuixTheme.textStyles.body2, color = colors.onSurfaceVariantSummary)
            Spacer(Modifier.width(12.dp))
            Text(
                when {
                    failed -> "加载失败，点这里重试"
                    loading -> "加载中…"
                    else -> categories.firstOrNull { it.id == selectedId }?.name ?: "选个分类"
                },
                style = MiuixTheme.textStyles.body2,
                fontWeight = FontWeight.Medium,
                color = if (failed) colors.error else colors.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (loading) CircularProgressIndicator(size = 16.dp, strokeWidth = 2.dp)
            else if (!failed) Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(20.dp), tint = colors.onSurfaceVariantSummary)
        }
        com.xjtu.toolbox.ui.components.AppDropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            morph = com.xjtu.toolbox.ui.components.MenuMorph.FromRow,
        ) {
            categories.forEach { category ->
                com.xjtu.toolbox.ui.components.AppDropdownOption(
                    text = category.name,
                    selected = category.id == selectedId,
                    onClick = { open = false; onPick(category.id) },
                )
            }
        }
    }
}

/** 输入框下面那一条：诊断信息已经附上，发出去时在正文末尾（预览里能看到，日志是折叠的）。 */
@Composable
private fun AttachedDiagnosticsChip(enabled: Boolean, onRemove: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.secondaryContainer)
            .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "已附诊断信息：版本、机型、系统和最近一次崩溃日志，发布时接在正文末尾",
            style = MiuixTheme.textStyles.footnote1,
            color = colors.onSurfaceVariantSummary,
            modifier = Modifier.weight(1f),
        )
        Text(
            "移除",
            style = MiuixTheme.textStyles.footnote1,
            color = colors.primary,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = enabled, onClick = onRemove)
                .padding(horizontal = 10.dp, vertical = 8.dp),
        )
    }
}

/**
* 编辑 / 预览两态的 Markdown 输入框，发帖和回帖共用。
* 输入 @ 时在上方列出 [mentionCandidates] 里匹配的人，点一下补全成「@用户名 」。
*/
@Composable
fun MarkdownEditor(
    value: String,
    onValueChange: (String) -> Unit,
    preview: Boolean,
    onPreviewChange: (Boolean) -> Unit,
    label: String,
    enabled: Boolean,
    minLines: Int,
    mentionCandidates: List<CommunityUser> = emptyList(),
    /** 非 null 时显示「插入诊断信息」，返回要插的引用块。 */
    diagnostics: (() -> String)? = null,
) {
    // 附上的诊断信息（含整段崩溃日志）不进输入框：框里只有用户自己写的，诊断块挂在下面一条小条上，
    // 改字时原样接回末尾。整段堆栈摊在输入框里，发帖页会长得翻不到底
    val (written, attached) = remember(value) { splitDiagnostics(value) }
    val emit: (String) -> Unit = { text -> onValueChange(joinDiagnostics(text, attached)) }
    // 要知道光标位置才能判断「正在输 @」，所以内部用 TextFieldValue；外部仍只关心字符串
    var field by remember { mutableStateOf(TextFieldValue(written, TextRange(written.length))) }
    if (field.text != written) field = TextFieldValue(written, TextRange(written.length))
    val query = remember(field) { if (field.selection.collapsed) mentionQuery(field.text, field.selection.start) else null }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            com.xjtu.toolbox.ui.components.AppSegmentedTabs(
                tabs = listOf("编辑", "预览"),
                selectedTabIndex = if (preview) 1 else 0,
                onTabSelected = { onPreviewChange(it == 1) },
                modifier = Modifier.width(144.dp),
                compact = true,
            )
            Spacer(Modifier.weight(1f))
            // 反馈类分类：图片左边一个「插入诊断信息」，已插过就不再显示（#463）
            if (diagnostics != null && attached == null && !hasDiagnostics(value)) {
                Text(
                    "插入诊断信息",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = enabled) {
                            val text = joinDiagnostics(field.text, diagnosticsBlock(diagnostics()))
                            if (text.length <= 65536) onValueChange(text)
                        }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
            CommunityImageActions(enabled = enabled) { markdown ->
                val start = field.selection.min
                val end = field.selection.max
                val text = field.text.replaceRange(start, end, markdown)
                require(joinDiagnostics(text, attached).length <= 65536) { "正文已接近长度上限，请缩短后再插入图片" }
                field = TextFieldValue(text, TextRange(start + markdown.length))
                emit(text)
                onPreviewChange(false)
            }
        }
        AnimatedContent(
            targetState = preview,
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
            label = "editorPreview",
        ) { showPreview ->
            if (showPreview) {
                Card(Modifier.fillMaxWidth(), cornerRadius = 16.dp, colors = CardDefaults.defaultColors(color = AppCardColor)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        if (value.isBlank()) {
                            Text("还没写内容", color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                        } else {
                            GithubMarkdown(value)
                        }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (query != null && enabled) {
                        MentionSuggestions(mentionCandidates, query) { user ->
                            val cursor = field.selection.start
                            val start = cursor - query.length - 1
                            val inserted = "@${user.login} "
                            val text = field.text.replaceRange(start, cursor, inserted)
                            field = TextFieldValue(text, TextRange(start + inserted.length))
                            emit(text)
                        }
                    }
                    TextField(
                        value = field,
                        onValueChange = {
                            if (joinDiagnostics(it.text, attached).length <= 65536) {
                                field = it
                                if (it.text != written) emit(it.text)
                            }
                        },
                        label = label,
                        minLines = minLines,
                        enabled = enabled,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (attached != null) AttachedDiagnosticsChip(enabled) { onValueChange(field.text) }
                }
            }
        }
    }
}
