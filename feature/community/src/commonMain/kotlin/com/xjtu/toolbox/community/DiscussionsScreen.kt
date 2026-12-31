package com.xjtu.toolbox.community

// 改编自 JoyinJoester/Etoile（GPL-3.0）：github/feature/discussions/DiscussionsScreen.kt。
// 界面改用 MIUIX，按论坛帖子列表重排：作者头像、时间、分类、回复数、点赞、状态标签，分类筛选，下拉刷新，滑到底自动翻页。

import androidx.compose.ui.platform.LocalUriHandler
import com.xjtu.toolbox.community.l10n.CommunityStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.lists.PageList
import androidx.compose.material.icons.filled.PushPin
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.surface.ContinuousRoundedShape
import io.github.dzhz.ui.media.PictureStrip
import io.github.dzhz.ui.media.PictureState
import io.github.dzhz.ui.media.PictureBox
import com.xjtu.toolbox.ui.markdown.markdownThumbCacheKey
import coil3.compose.AsyncImagePainter
import coil3.memory.MemoryCache
import coil3.SingletonImageLoader
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.lists.Byline
import io.github.dzhz.ui.controls.LikeButton
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.controls.PollOption
import androidx.compose.foundation.layout.PaddingValues
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.lists.Dot
import io.github.dzhz.ui.lists.VerticalSectionDivider
import io.github.dzhz.ui.feedback.LoadingArc
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.glass.GlassToolbarTextButton
import io.github.dzhz.ui.glass.tabContentBottomPadding
import io.github.dzhz.ui.feedback.DropRefresh
import androidx.compose.foundation.background
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import io.github.dzhz.ui.surface.AppCardColor
import io.github.dzhz.ui.controls.AppChipTabRow
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.motion.sharedContainer
import io.github.dzhz.ui.motion.sharedText
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.foundation.shape.CircleShape
import com.xjtu.toolbox.ui.markdown.GithubMarkdown
import com.xjtu.toolbox.ui.markdown.markdownSummary
import org.intellij.markdown.MarkdownElementTypes as Elements
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.parser.MarkdownParser
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.fields.TextField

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
    val uriHandler = LocalUriHandler.current
    val strings = CommunityStrings.current
    val common = CommonStrings.current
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
            title = strings.communityTitle,
            onBack = onBack,
            root = true,
            edgeToEdgeBottom = true,
            actions = {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CommunityBarAction(Icons.Outlined.Edit, strings.newPost, onClick = onCreate)
                    Box {
                        io.github.dzhz.ui.glass.GlassIconMenu(
                            expanded = showOptions,
                            onExpandedChange = { showOptions = it },
                            icon = { Icon(Icons.Outlined.MoreHoriz, contentDescription = common.more, tint = DzhzTheme.colors.ink) },
                        ) {
                            submenu(title = strings.filterState, summary = state.stateFilter.label) {
                                DiscussionStateFilter.entries.forEach { filter ->
                                    option(filter.label, selected = filter == state.stateFilter) {
                                        onState(filter)
                                    }
                                }
                            }
                            submenu(title = strings.filterSort, summary = state.sort.label) {
                                DiscussionSort.entries.forEach { sort ->
                                    option(sort.label, selected = sort == state.sort) {
                                        onSort(sort)
                                    }
                                }
                            }
                            if (chips.size > 1) {
                                val currentCategory = chips.firstOrNull { it.id == state.filter }?.name ?: common.all
                                submenu(title = strings.filterCategory, summary = currentCategory) {
                                    option(common.all, selected = state.filter == null) { onFilter(null) }
                                    chips.forEach { category ->
                                        option(category.name, selected = category.id == state.filter) {
                                            onFilter(category.id)
                                        }
                                    }
                                }
                            } else if (state.categoriesError) {
                                option(strings.categoriesLoadFailedRetry, onClick = onRetryCategories)
                            }
                            option(strings.onlyMyPosts, selected = mine) {
                                onAuthor(if (mine) null else me)
                            }
                            divider()
                            option(strings.openInBrowser) { uriHandler.openUri(CommunityRepo.WEB_URL) }
                            option(strings.signOutGithub) {
                                onAccount()
                            }
                        }
                        // 改过默认筛选时亮一个小点，免得忘了自己筛过
                        if (customized) Dot(DzhzTheme.colors.accent, Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 10.dp), size = 7.dp)
                    }
                }
            },
        ) { top ->
            Row(Modifier.fillMaxSize()) {
                if (wide) {
                    DiscussionSectionSidebar(
                        visibleSections.toSet(), state.sections, state.categoriesError, onSections, onRetryCategories,
                        modifier = Modifier.width(208.dp).fillMaxHeight().padding(top = top),
                    )
                    VerticalSectionDivider(Modifier.fillMaxHeight().padding(top = top))
                }
                DropRefresh(
                    refreshing = pulling && state.loading,
                    onRefresh = { pulling = true; onRefresh() },
                    scrollBehavior = LocalCommunityBarScroll.current,
                    topPadding = top,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                ) {
                    io.github.dzhz.ui.glass.ReportScrollPosition(listState)
                    val feedWidth = if (wide) Modifier.widthIn(max = 760.dp) else Modifier
                    PageList(
                        state = listState,
                        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = top + 8.dp, bottom = 96.dp + navigationBarBottom()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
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
                                label = { byName[it]?.title ?: common.all },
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
                                    style = DzhzTheme.type.note,
                                    color = DzhzTheme.colors.muted,
                                )
                            }
                            if (posts.isEmpty() && state.nextCursor == null && state.loaded && !state.loadError) {
                                item(key = "no-unpinned-posts") {
                                    Text(
                                        strings.noOtherPosts,
                                        modifier = feedWidth.fillMaxWidth().padding(horizontal = 4.dp, vertical = 12.dp),
                                        style = DzhzTheme.type.note,
                                        color = DzhzTheme.colors.muted,
                                    )
                                }
                            }
                        }
                        when {
                            state.items.isEmpty() && state.loading && !state.loaded -> item(key = "loading") {
                                LoadingState(strings.loadingPosts, feedWidth.fillMaxWidth().padding(vertical = 48.dp))
                            }
                            state.items.isEmpty() && state.loadError -> item(key = "error") {
                                ErrorState(strings.loadPostsFailed, onRetry = onRefresh, modifier = feedWidth.fillMaxWidth().padding(vertical = 32.dp))
                            }
                            state.items.isEmpty() -> item(key = "empty") {
                                val filtering = state.sections.isNotEmpty() || state.filter != null || state.author != null || state.stateFilter != DiscussionStateFilter.OPEN
                                EmptyState(
                                    if (filtering) strings.noMatchingPosts else strings.noPostsYet,
                                    if (filtering) strings.tryOtherFilters else strings.tapToCreateFirstPost,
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
                                    state.loading -> LoadingArc(size = 22.dp)
                                    state.loadError -> io.github.dzhz.ui.controls.TextLink(text = strings.loadFailedTapRetry, onClick = onLoadMore)
                                    state.nextCursor == null -> Text(
                                        strings.noMorePosts,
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

private const val PINNED_PREVIEW_COUNT = 2

@Composable
private fun PinnedDiscussionSection(
    posts: List<GithubDiscussion>,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpen: (GithubDiscussion) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = DzhzTheme.colors
    val strings = CommunityStrings.current
    val visible = if (expanded) posts else posts.take(PINNED_PREVIEW_COUNT)
    val hasMore = posts.size > PINNED_PREVIEW_COUNT
    SolidCard(modifier.fillMaxWidth()) {
        visible.forEach { discussion ->
            ListRow(
                discussion.title,
                // 置顶帖这一行也长成帖子页（一镜到底），标题飞到主帖标题上
                Modifier.sharedContainer(PostShared.card(discussion.id), ContinuousRoundedShape(Corners.Card), Alignment.TopCenter),
                leading = { Icon(Icons.Default.PushPin, strings.pinnedTag, Modifier.size(18.dp), tint = colors.muted) }, titleModifier = Modifier.sharedText(PostShared.title(discussion.id)), titleLines = 1,
                onClick = { onOpen(discussion) },
            )
        }
        if (hasMore) {
            TextLink(if (expanded) strings.collapsePinned else strings.expandAllPinned(posts.size), onToggle, Modifier.fillMaxWidth(), color = colors.muted, style = DzhzTheme.type.note, expanded = expanded)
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
    val colors = DzhzTheme.colors
    val strings = CommunityStrings.current
    val summary = remember(discussion.body) { markdownSummary(discussion.body, imageAlt = false) }
    val images = remember(discussion.body) { extractDiscussionImages(discussion.body) }
    val bodyMotion = PostShared.Body(discussion.id, images.isNotEmpty())
    val timeLabel = communityTime(discussion.updatedAt.ifEmpty { discussion.createdAt })
    val metaText = if (timeLabel.isNotEmpty()) "$timeLabel · #${discussion.number}" else "#${discussion.number}"
    val topReactions = remember(discussion.reactions) {
        discussion.reactions
            .filter { it.content != LIKE && it.count > 0 && it.content in REACTION_EMOJI }
            .sortedByDescending { it.count }
            .take(3)
    }
    SolidCard(
        // 点开时整张卡长成帖子页（一镜到底）；标题、头像、作者名各自飞到主帖里同样的位置
        modifier = modifier.fillMaxWidth().sharedContainer(PostShared.card(discussion.id), ContinuousRoundedShape(Corners.Card), Alignment.TopCenter),
        padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        color = AppCardColor,
        onClick = onClick,
    ) {
        // 双行作者头：左侧 32dp 头像 + 作者/次行时间与编号，右侧语义色分类胶囊
        Byline(
            discussion.author ?: strings.deletedUser, meta = metaText,
            avatar = { CommunityAvatar(discussion.authorAvatar, discussion.author, 32.dp, Modifier.sharedContainer(PostShared.avatar(discussion.id), CircleShape)) },
            tags = if (discussion.authorIsAdmin) ({ AdminTag() }) else null,
            trailing = {
                Box(Modifier.sharedContainer(PostShared.tag(discussion.id), CircleShape)) {
                    CategoryTag(discussion.category)
                }
            },
            nameModifier = Modifier.sharedContainer(PostShared.author(discussion.id), RectangleShape),
            metaModifier = Modifier.sharedText(PostShared.meta(discussion.id)),
        )
        Spacer(Modifier.height(10.dp))
        // 外层占位 Box 保持标题按字宽参与 sharedText 缩放，不把右侧空白算进缩放框
        Box(Modifier.fillMaxWidth()) {
            Text(
                discussion.title,
                style = DzhzTheme.type.body,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.sharedText(PostShared.title(discussion.id)),
            )
        }
        if (summary.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                summary,
                style = DzhzTheme.type.small,
                color = colors.muted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                // 纯文字帖的摘要展开成整篇正文，图片帖跟随整卡转场
                modifier = Modifier.fillMaxWidth().then(bodyMotion.reveal()),
            )
        }
        if (images.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            DiscussionImageStrip(discussion.id, images)
        }
        discussion.poll?.let { poll ->
            Spacer(Modifier.height(8.dp))
            DiscussionPollPreview(poll)
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val liked = discussion.reactions.mine(LIKE)
            val likes = discussion.reactions.count(LIKE)
            Box(bodyMotion.like()) {
                LikeButton(liked, likes, onToggleLike, enabled = discussion.canReact)
            }
            topReactions.forEach { reaction ->
                ReactionPill(
                    reaction,
                    enabled = false,
                    onToggle = null,
                    modifier = bodyMotion.reaction(reaction.content),
                )
            }
            Spacer(Modifier.weight(1f))
            DiscussionStateTags(discussion)
            // 评论数放最右边：和详情主帖互动栏「左边是赞和表情、右边是其他」一个排法
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(Icons.Outlined.ChatBubbleOutline, strings.commentsTitle, tint = colors.muted, modifier = Modifier.size(17.dp))
                Text("${discussion.comments}", style = DzhzTheme.type.note, color = colors.muted)
            }
        }
    }
}

/** 列表卡片内的图片缩略图条：1 张宽图、2 张双列、3 张及以上三列并在末格叠 +N。 */
@Composable
private fun DiscussionImageStrip(id: String, images: List<String>) = PictureStrip(images.size) { i, m ->
    // 共享过渡挂在外面，「+N」画在 m 上，跟着图一起飞
    DiscussionThumb(images[i], Modifier.sharedContainer(PostShared.image(id, images[i]), ContinuousRoundedShape(Corners.Menu)).then(m))
}

@Composable
private fun DiscussionThumb(url: String, modifier: Modifier = Modifier) {
    val context = LocalPlatformContext.current
    // 详情正文里同一张图拿它当占位，一打开就有图
    val key = markdownThumbCacheKey(url)
    // 内存里已经有的一上来就是显示好的：从帖子页返回、列表滚回来都不闪。加载失败也算到位，露出下面的灰底
    var settled by remember(url) { mutableStateOf(SingletonImageLoader.get(context).memoryCache?.get(MemoryCache.Key(key)) != null) }
    PictureBox(if (settled) PictureState.Ready else PictureState.Loading, modifier) {
        AsyncImage(
            model = remember(context, url) { ImageRequest.Builder(context).data(url).memoryCacheKey(key).build() },
            contentDescription = null,
            onState = { if (it is AsyncImagePainter.State.Success || it is AsyncImagePainter.State.Error) settled = true },
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().background(DzhzTheme.colors.fill),
        )
    }
}

/** 列表卡片内的投票预览：展示前 2 个选项的比例条与参与人数。 */
@Composable
private fun DiscussionPollPreview(poll: GithubPoll) {
    val colors = DzhzTheme.colors
    val previewOptions = poll.options.take(2)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        previewOptions.forEach { option ->
            PollOption(option.text, option.mine, {}, share = if (poll.total > 0) option.votes.toFloat() / poll.total else 0f, enabled = false)
        }
        Text(
            CommunityStrings.current.pollPreviewSummary(poll.options.size, poll.total),
            style = DzhzTheme.type.note,
            color = colors.muted,
        )
    }
}

private val MD_IMAGE_REGEX = Regex("""!\[[^\]]*]\(\s*<?(https?://[^)\s>]+)>?(?:\s+["'][^"']*["'])?\s*\)""")
private val HTML_IMG_REGEX = Regex("""<img\b[^>]*\bsrc\s*=\s*["'](https?://[^"'\s>]+)["']""", RegexOption.IGNORE_CASE)

/** 与正文一样按 GFM 匹配成对的反引号。代码示例里的图片不应产生缩略图或改变转场。 */
private fun withoutImageExamples(markdown: String): String {
    if ('`' !in markdown && "~~~" !in markdown) return markdown
    val chars = markdown.toCharArray()
    fun visit(node: ASTNode) {
        when (node.type) {
            Elements.CODE_SPAN, Elements.CODE_FENCE, Elements.CODE_BLOCK ->
                chars.fill(' ', node.startOffset, node.endOffset)
            else -> node.children.forEach(::visit)
        }
    }
    visit(MarkdownParser(GFMFlavourDescriptor()).buildMarkdownTreeFromString(markdown))
    return chars.concatToString()
}

/** 从帖子 Markdown 正文提取图片 URL，按出现顺序去重。 */
internal fun extractDiscussionImages(markdown: String): List<String> {
    if ("![" !in markdown && !markdown.contains("<img", ignoreCase = true)) return emptyList()
    val result = LinkedHashSet<String>()
    for (line in withoutImageExamples(markdown).lineSequence()) {
        MD_IMAGE_REGEX.findAll(line).forEach { m -> result += m.groupValues[1] }
        HTML_IMG_REGEX.findAll(line).forEach { m -> result += m.groupValues[1] }
    }
    return result.toList()
}

/** 「管理员」标签。 */
val COMMUNITY_RED = Color(0xFFE5484D)

/** GitHub 的「已解答」绿、「已关闭」紫、置顶橙。 */
val COMMUNITY_GREEN = Color(0xFF2DA44E)
val COMMUNITY_PURPLE = Color(0xFF8250DF)
val COMMUNITY_ORANGE = Color(0xFFBC4C00)

/** 宿主提供的诊断信息（App 版本、机型、系统）；null = 这一端不提供，发帖页不出现相关入口（#463）。 */
val LocalCommunityDiagnostics = androidx.compose.runtime.staticCompositionLocalOf<(() -> String)?> { null }

private const val DIAGNOSTICS_HEADER = "> ### 诊断信息" // l10n-ignore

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
    val strings = CommunityStrings.current
    // 无权发帖的分类（如通知公告）不列出
    val postable = remember(state.categories, state.viewerPermission) { postableCategories(state.categories, state.viewerPermission) }
    // 分区加载好了还没选（或选中的发不了）：默认选第一个可发的，少点一下
    LaunchedEffect(postable) {
        if (state.categories.isNotEmpty() && postable.none { it.id == state.categoryId }) {
            val first = postable.firstOrNull()
            onEdit(state.title, state.body, first?.id)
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
        title = strings.newPost,
        onBack = { if (!state.submitting) onBack() },
        actions = {
            // 顶栏文字动作：与右侧圆钮同一套 COUI 玻璃材质（原版 text 分支，40dp 高胶囊）
            GlassToolbarTextButton(
                text = if (state.submitting) strings.publishing else strings.publishAction,
                onClick = { if (diagnostics != null && !hasDiagnostics(state.body)) askDiagnostics = true else onSubmit() },
                enabled = canSubmit,
            )
        },
    ) { top ->
        if (askDiagnostics && diagnostics != null) {
            RoundDialog(
                show = true,
                title = strings.attachDiagnosticsTitle,
                summary = strings.attachDiagnosticsSummary,
                onDismissRequest = { askDiagnostics = false },
            ) {
                DialogButtons(
                    strings.attachAndPublish,
                    {
                        askDiagnostics = false
                        onEdit(state.title, withDiagnostics(state.body, diagnostics()), state.categoryId)
                        pendingSubmit = true
                    },
                    cancel = strings.publishWithoutDiagnostics, onCancel = { askDiagnostics = false; onSubmit() },
                )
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
            SolidCard(Modifier.fillMaxWidth(), padding = PaddingValues(12.dp)) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                DiscussionCategoryRow(
                    categories = postable,
                    selectedId = state.categoryId,
                    loading = state.categories.isEmpty() && !state.categoriesError,
                    failed = state.categoriesError,
                    enabled = !state.submitting,
                    onRetry = onRetryCategories,
                    onPick = { id -> onEdit(state.title, state.body, id) },
                )
                TextField(
                    value = state.title,
                    onValueChange = { if (it.length <= 256) onEdit(it, state.body, state.categoryId) },
                    label = strings.titleLabel,
                    singleLine = true,
                    enabled = !state.submitting,
                    modifier = Modifier.fillMaxWidth(),
                )
                MarkdownEditor(
                    value = state.body,
                    onValueChange = { onEdit(state.title, it, state.categoryId) },
                    preview = preview,
                    onPreviewChange = { preview = it },
                    label = strings.bodyMarkdownMentionHint,
                    enabled = !state.submitting,
                    minLines = 10,
                    mentionCandidates = candidates,
                    diagnostics = diagnostics,
                )
    }
}
            if (postable.firstOrNull { it.id == state.categoryId }?.acceptsAnswers == true) {
                Text(
                    strings.qaCategoryHint,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                )
            }
            if (state.submitError) {
                Text(
                    state.submitMessage?.let { strings.publishFailedWithReason(it) } ?: strings.publishFailedNetwork,
                    color = DzhzTheme.colors.danger,
                    style = DzhzTheme.type.small,
                )
            }
            Text(
                strings.publicPostSignatureNote,
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted,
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
    val colors = DzhzTheme.colors
    val strings = CommunityStrings.current
    val common = CommonStrings.current
    var open by remember { mutableStateOf(false) }
    Box {
        PillButton({ if (failed) onRetry() else open = true }, Modifier.fillMaxWidth(), enabled = enabled && !loading) {
            Text(strings.categoryLabel, style = DzhzTheme.type.small, color = colors.muted)
            Spacer(Modifier.width(12.dp))
            Text(
                when {
                    failed -> strings.loadFailedTapRetry
                    loading -> common.loading
                    else -> categories.firstOrNull { it.id == selectedId }?.name ?: strings.pickCategory
                },
                Modifier.weight(1f), style = DzhzTheme.type.small, fontWeight = FontWeight.Medium, color = if (failed) colors.danger else colors.ink,
            )
            if (loading) LoadingArc(size = 16.dp, strokeWidth = 2.dp)
            else if (!failed) Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(20.dp), tint = colors.muted)
        }
        io.github.dzhz.ui.overlay.AppDropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            morph = io.github.dzhz.ui.overlay.MenuMorph.FromRow,
        ) {
            categories.forEach { category ->
                option(category.name, selected = category.id == selectedId) { onPick(category.id) }
            }
        }
    }
}

/** 输入框下面那一条：诊断信息已经附上，发出去时在正文末尾（预览里能看到，日志是折叠的）。 */
@Composable
private fun AttachedDiagnosticsChip(enabled: Boolean, onRemove: () -> Unit) = NoticeBar(
    CommunityStrings.current.attachedDiagnosticsNotice,
    trailing = { TextLink(CommunityStrings.current.removeAction, onRemove, enabled = enabled) },
)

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
    val strings = CommunityStrings.current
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
            io.github.dzhz.ui.controls.AppSegmentedTabs(
                tabs = listOf(strings.editTab, strings.previewTab),
                selectedTabIndex = if (preview) 1 else 0,
                onTabSelected = { onPreviewChange(it == 1) },
                modifier = Modifier.width(144.dp),
                compact = true,
            )
            Spacer(Modifier.weight(1f))
            // 反馈类分类：图片左边一个「插入诊断信息」，已插过就不再显示（#463）
            if (diagnostics != null && attached == null && !hasDiagnostics(value)) {
                TextLink(
                    strings.insertDiagnostics,
                    {
                        val text = joinDiagnostics(field.text, diagnosticsBlock(diagnostics()))
                        if (text.length <= 65536) onValueChange(text)
                    },
                    enabled = enabled,
                )
            }
            CommunityImageActions(enabled = enabled) { markdown ->
                val start = field.selection.min
                val end = field.selection.max
                val text = field.text.replaceRange(start, end, markdown)
                require(joinDiagnostics(text, attached).length <= 65536) { strings.bodyTooLongForImage }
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
                SolidCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        if (value.isBlank()) {
                            Text(strings.emptyPreview, color = DzhzTheme.colors.muted)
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
