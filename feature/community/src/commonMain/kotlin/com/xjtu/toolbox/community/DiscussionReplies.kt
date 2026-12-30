package com.xjtu.toolbox.community

// 改编自 JoyinJoester/Etoile（GPL-3.0）：github/feature/discussions/DiscussionReplies.kt。
// 改成论坛的「楼中楼」：默认露出前两条，点「查看全部」再拉完整列表；回复框统一走详情页的编辑页。

import com.xjtu.toolbox.community.l10n.CommunityStrings
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.surface.AppInsetColor
import androidx.compose.foundation.layout.PaddingValues
import io.github.dzhz.ui.feedback.LoadingArc
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope

/** 一楼的楼中楼：默认露出预览那几条，展开后换成完整列表。归 ViewModel 所有，见 [DiscussionDetailViewModel.replies]。 */
class FloorReplies(
    scope: CoroutineScope,
    preview: List<GithubDiscussionComment>,
    load: suspend (String?) -> Result<GithubDiscussionComments>,
) {
    val loader = DiscussionCommentsLoader(scope, load)
    var full by mutableStateOf(false)
    var preview by mutableStateOf(preview); private set

    fun expand() {
        full = true
        loader.fetch(true)
    }

    fun edited(comment: GithubDiscussionComment) {
        loader.edited(comment)
        preview = preview.map { if (it.id == comment.id) comment else it }
    }

    /** 预览和完整列表是两次读取的结果，展开、收起看到的回应要一致。 */
    fun syncReactions(latest: Map<String, List<GithubReaction>>) {
        loader.syncReactions(latest)
        preview = preview.withReactions(latest)
    }

    /** 删掉其中一条；这一楼没有它时返回 false。 */
    fun deleted(id: String): Boolean {
        if (loader.state.value.items.none { it.id == id } && preview.none { it.id == id }) return false
        loader.deleted(id)
        preview = preview.filterNot { it.id == id }
        return true
    }
}

@Composable
fun DiscussionReplies(
    comment: GithubDiscussionComment,
    op: String?,
    state: FloorReplies,
    canReply: Boolean,
    onReact: (GithubDiscussionComment, String) -> Unit,
    onReply: (GithubDiscussionComment) -> Unit,
    menu: (GithubDiscussionComment) -> List<MenuAction>,
) {
    val loader = state.loader
    val connection by loader.state.collectAsStateWithLifecycle()
    val full = state.full
    val preview = state.preview

    // 完整列表拉回来之前先留着预览：中途清空会让这一楼突然变矮，列表跟着跳
    val shown = if (full && connection.loaded) connection.items else preview
    val total = comment.replyCount.coerceAtLeast(shown.size)
    if (shown.isEmpty() && !full && total == 0) return

    val colors = DzhzTheme.colors
    val strings = CommunityStrings.current
    SolidCard(Modifier.fillMaxWidth().animateContentSize().padding(bottom = 12.dp), color = AppInsetColor, corner = Corners.Block, padding = PaddingValues(start = 2.dp, top = 5.dp, bottom = 3.dp)) {
        shown.forEach { reply ->
            key(reply.id) {
                CommentItem(
                    comment = reply,
                    op = op,
                    avatar = 22.dp,
                    meta = communityTime(reply.createdAt),
                    canReply = canReply,
                    onReply = { onReply(reply) },
                    onReact = { onReact(reply, it) },
                    actions = menu(reply),
                    contentPadding = PaddingValues(start = 8.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
                    surface = colors.card,
                    corner = 12.dp,
                )
            }
        }
        when {
            !full && total > shown.size -> ReplyExpansionAction(
                text = strings.expandReplies(total - shown.size),
                onClick = state::expand,
            )
            full && connection.loading -> ReplyExpansionAction(strings.loadingReplies, loading = true, onClick = {})
            full && connection.failed -> ReplyExpansionAction(strings.repliesLoadFailedRetry, retry = true, onClick = { loader.fetch(!connection.loaded) })
            full && connection.cursor != null -> ReplyExpansionAction(strings.loadMoreReplies, onClick = { loader.fetch(false) })
            full && total > preview.size -> ReplyExpansionAction(strings.collapseAction, collapse = true, onClick = { state.full = false })
        }
    }
}

/** 楼中楼底部的「展开 / 收起」：引导短线 + 文字 + 箭头，箭头随展开状态翻转。 */
@Composable
private fun ReplyExpansionAction(
    text: String,
    loading: Boolean = false,
    retry: Boolean = false,
    collapse: Boolean = false,
    onClick: () -> Unit,
) {
    Row(Modifier.padding(start = 38.dp, top = 3.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        if (retry) PillButton(text, onClick, small = true)
        else TextLink(text, onClick, enabled = !loading, expanded = if (loading) null else collapse)
        if (loading) LoadingArc(size = 12.dp, strokeWidth = 1.5.dp)
    }
}
