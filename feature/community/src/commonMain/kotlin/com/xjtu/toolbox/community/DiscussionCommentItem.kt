package com.xjtu.toolbox.community

import io.github.dzhz.ui.overlay.AppDropdownMenu
import io.github.dzhz.ui.controls.AppFilterChip
import androidx.compose.foundation.layout.Box
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.Byline
import io.github.dzhz.ui.overlay.PreviewMenu
import io.github.dzhz.ui.overlay.previewMenuAnchor
import io.github.dzhz.ui.overlay.rememberPreviewMenu
import io.github.dzhz.ui.input.appCombinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.surface.AppCardColor
import com.xjtu.toolbox.community.l10n.CommunityStrings
import com.xjtu.toolbox.community.l10n.CommunityStringsTable
import com.xjtu.toolbox.ui.markdown.GithubMarkdown

/**
 * 一条回复（楼层或楼中楼）：头像 | 名字、「时间 · #楼层 · 回复」、正文、表情 | 右侧竖排的赞。
 * 没有动作按钮行：表情、引用、分享、采纳、编辑、折叠、删除都在长按菜单里（[PreviewMenu]），
 * 点「回复」或右侧的赞是两个常用动作的快捷入口。
 *
 * [below] 接在正文下面（楼中楼）；它不属于这一条，长按时不跟着浮起来。
 * [surface]、[corner] 是这一条浮起来时的底色和圆角，跟它所在的那块一致。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CommentItem(
    comment: GithubDiscussionComment,
    op: String?,
    avatar: Dp,
    meta: String,
    canReply: Boolean,
    onReply: () -> Unit,
    onReact: (String) -> Unit,
    actions: List<MenuAction>,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 10.dp),
    surface: Color = AppCardColor,
    corner: Dp = 16.dp,
    below: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val colors = DzhzTheme.colors
    val strings = CommunityStrings.current
    val menu = rememberPreviewMenu()
    var expanded by remember(comment.id) { mutableStateOf(false) }
    // 长按浮起这一条：上面一排全部表情，下面是能做的事（回复、引用、分享、采纳、编辑、折叠、删除）
    PreviewMenu(menu, cornerRadius = corner, containerColor = surface, accessory = {
        ReactionPanel(comment.reactions, comment.canReact) { menu.close(); onReact(it) }
    }) { menuActions(actions) }
    Column(modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .previewMenuAnchor(menu)
                .appCombinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                    onLongClick = menu::open,
                )
                .padding(contentPadding),
        ) {
            CommunityAvatar(comment.authorAvatar, comment.author, avatar)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Byline(
                    comment.author ?: strings.deletedUser, meta = meta,
                    tags = {
                        if (op != null && comment.author == op) CommunityTag(strings.opTag)
                        if (comment.authorIsAdmin) AdminTag()
                        if (comment.isAnswer) CommunityTag(strings.acceptedAnswerTag, COMMUNITY_GREEN)
                    },
                    action = if (canReply) strings.replyAction else "", onAction = if (canReply) onReply else null,
                )
                Spacer(Modifier.height(6.dp))
                val reason = comment.minimizedReason
                if (reason != null && !expanded) {
                    MinimizedNotice(reason) { expanded = true }
                } else {
                    GithubMarkdown(comment.body)
                    ReactionChips(comment.reactions, comment.canReact, inBar = setOf(LIKE), onToggle = onReact)
                }
            }
            Spacer(Modifier.width(4.dp))
            SideLike(
                reactions = comment.reactions,
                enabled = comment.canReact,
                onToggle = { onReact(LIKE) },
                onLongPress = menu::open,
                modifier = Modifier.widthIn(min = SideLikeWidth),
            )
        }
        // 和正文左右对齐
        if (below != null) Column(
            Modifier.padding(
                start = contentPadding.calculateStartPadding(LocalLayoutDirection.current) + avatar + 10.dp,
                end = contentPadding.calculateEndPadding(LocalLayoutDirection.current) + 4.dp + SideLikeWidth,
            ),
            content = below,
        )
    }
}

/** 右侧竖排的赞占多宽：图标加两边的留白。 */
private val SideLikeWidth = 30.dp

/** 评论区顶上：「评论 N」+ 排序。 */
enum class CommentSort {
    OLDEST,
    NEWEST,
    HOT;

    val label: String get() = localizedLabel(CommunityStrings.current)
}

internal fun CommentSort.localizedLabel(strings: CommunityStringsTable): String = when (this) {
    CommentSort.OLDEST -> strings.commentSortOldest
    CommentSort.NEWEST -> strings.commentSortNewest
    CommentSort.HOT -> strings.commentSortHot
}

/**
 * 按 [sort] 排一下已加载的回复；被采纳的回答永远放第一楼。
 * 「最热」看表情回应和楼中楼的总数，一样多时早的在前。
 */
fun sortComments(items: List<GithubDiscussionComment>, sort: CommentSort): List<GithubDiscussionComment> {
    val ordered = when (sort) {
        CommentSort.OLDEST -> items
        CommentSort.NEWEST -> items.asReversed()
        CommentSort.HOT -> items.withIndex()
            .sortedWith(compareByDescending<IndexedValue<GithubDiscussionComment>> { (_, c) -> c.reactions.sumOf { it.count } + c.replyCount }.thenBy { it.index })
            .map { it.value }
    }
    val answer = ordered.firstOrNull { it.isAnswer } ?: return ordered
    return listOf(answer) + ordered.filter { it !== answer }
}

@Composable
fun CommentsHeader(total: Int, sort: CommentSort, onSort: (CommentSort) -> Unit) {
    val colors = DzhzTheme.colors
    val strings = CommunityStrings.current
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 14.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(strings.commentsTitle, style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(6.dp))
        Text("$total", style = DzhzTheme.type.small, color = colors.muted)
        Spacer(Modifier.weight(1f))
        Box {
            var choosing by remember { mutableStateOf(false) }
            AppFilterChip(false, { choosing = true }, sort.localizedLabel(strings), opensMenu = true)
            AppDropdownMenu(choosing, { choosing = false }) {
                CommentSort.entries.forEach { order -> option(order.localizedLabel(strings), selected = order == sort) { onSort(order) } }
            }
        }
    }
}
