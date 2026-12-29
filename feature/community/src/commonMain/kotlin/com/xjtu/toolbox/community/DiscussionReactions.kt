package com.xjtu.toolbox.community

import com.xjtu.toolbox.community.l10n.CommunityStrings
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.ReactionChip
import io.github.dzhz.ui.controls.LikeButton
import io.github.dzhz.ui.controls.EmojiRow
import io.github.dzhz.ui.controls.AppIconButton
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddReaction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.animation.togetherWith
import androidx.compose.ui.unit.dp

/** GitHub 支持的 8 种表情回应，顺序同网页。 */
val REACTION_EMOJI = linkedMapOf(
    "THUMBS_UP" to "👍", "THUMBS_DOWN" to "👎", "LAUGH" to "😄", "HOORAY" to "🎉",
    "CONFUSED" to "😕", "HEART" to "❤️", "ROCKET" to "🚀", "EYES" to "👀",
)

/** 点赞就是 👍 回应。 */
const val LIKE = "THUMBS_UP"

/** 踩就是 👎 回应。 */
const val DISLIKE = "THUMBS_DOWN"

/** 动作栏里单独成按钮的两种回应。 */
val BAR_REACTIONS = setOf(LIKE, DISLIKE)

fun List<GithubReaction>.count(content: String) = firstOrNull { it.content == content }?.count ?: 0
fun List<GithubReaction>.mine(content: String) = any { it.content == content && it.mine }

/** 本地先切换一次，失败时调用方再换回原列表。 */
fun List<GithubReaction>.toggled(content: String): List<GithubReaction> {
    val old = firstOrNull { it.content == content }
    val next = if (old?.mine == true) old.copy(count = old.count - 1, mine = false)
    else GithubReaction(content, (old?.count ?: 0) + 1, mine = true)
    val order = REACTION_EMOJI.keys.toList()
    return (filterNot { it.content == content } + next)
        .filter { it.count > 0 || it.mine }
        .sortedBy { order.indexOf(it.content) }
}

/** 动作栏没单独列出（[inBar]）的已有表情回应，点一下加 / 撤自己那一份。 */
@Composable
fun ReactionChips(
    reactions: List<GithubReaction>,
    enabled: Boolean,
    inBar: Set<String> = BAR_REACTIONS,
    onToggle: (String) -> Unit,
) {
    val shown = reactions.filter { it.content !in inBar && it.count > 0 && it.content in REACTION_EMOJI }
    if (shown.isEmpty()) return
    FlowRow(
        Modifier.padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        shown.forEach { r -> ReactionPill(r, enabled, { onToggle(r.content) }) }
    }
}

/** 赞在动作区里只此一处：点一下 +1 / 撤回，长按弹出全部表情（[onLongPress]）。 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun LikePill(
    reactions: List<GithubReaction>,
    enabled: Boolean,
    onToggle: () -> Unit,
    onLongPress: () -> Unit,
) = LikeButton(reactions.mine(LIKE), reactions.count(LIKE), onToggle, enabled = enabled, onLongClick = onLongPress)

/** 楼层右侧竖排的赞：图标在上、数在下。长按同样弹出全部表情。 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun SideLike(
    reactions: List<GithubReaction>,
    enabled: Boolean,
    onToggle: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
) = LikeButton(reactions.mine(LIKE), reactions.count(LIKE), onToggle, modifier, enabled = enabled, vertical = true, onLongClick = onLongPress)

/** 加表情的小胶囊：点开同一块表情面板。 */
@Composable
fun AddReactionPill(enabled: Boolean, onClick: () -> Unit) =
    AppIconButton(onClick, enabled = enabled) { Icon(Icons.Outlined.AddReaction, contentDescription = CommunityStrings.current.addReaction, modifier = Modifier.size(20.dp)) }

/** 全部 8 种表情排成一行；自己点过的带底色，再点就撤回。 */
@Composable
fun ReactionPanel(reactions: List<GithubReaction>, enabled: Boolean, onPick: (String) -> Unit) {
    val all = REACTION_EMOJI.entries.toList()
    EmojiRow(all.map { it.value }, { reactions.mine(all[it].key) }, { onPick(all[it].key) }, enabled = enabled)
}

/** 一个表情回应的胶囊（「🎉 2」）：列表卡片和详情主帖用同一个样子，转场时原样飞过去。[onToggle] 为空时只展示。 */
@Composable
fun ReactionPill(reaction: GithubReaction, enabled: Boolean, onToggle: (() -> Unit)?, modifier: Modifier = Modifier) {
    val emoji = REACTION_EMOJI[reaction.content] ?: return
    ReactionChip(emoji, reaction.count, reaction.mine, modifier, enabled, onToggle)
}
