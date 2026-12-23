package com.xjtu.toolbox.community

import com.xjtu.toolbox.ui.input.appCombinedClickable
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddReaction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.animation.togetherWith
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjtu.toolbox.ui.components.AppDropdownMenu
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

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
    val colors = MiuixTheme.colorScheme
    FlowRow(
        Modifier.padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        shown.forEach { r ->
            Text(
                "${REACTION_EMOJI.getValue(r.content)} ${r.count}",
                style = MiuixTheme.textStyles.footnote1,
                color = if (r.mine) colors.primary else colors.onSurfaceVariantSummary,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (r.mine) colors.primary.copy(alpha = 0.12f) else colors.surfaceContainerHigh)
                    .clickable(enabled = enabled || r.mine) { onToggle(r.content) }
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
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
) {
    val liked = reactions.mine(LIKE)
    val likes = reactions.count(LIKE)
    val colors = MiuixTheme.colorScheme
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val bg by androidx.compose.animation.animateColorAsState(
        if (liked) colors.primary.copy(alpha = 0.14f) else colors.surfaceContainerHigh, label = "likeBg",
    )
    val tint by androidx.compose.animation.animateColorAsState(
        if (liked) colors.primary else colors.onSurfaceVariantSummary, label = "likeTint",
    )
    Row(
        Modifier
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(bg)
            .appCombinedClickable(
                enabled = enabled || liked,
                onClick = onToggle,
                onLongClick = { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); onLongPress() },
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BouncyThumb(liked, tint, 17.dp)
        Spacer(Modifier.width(5.dp))
        RollingCount(if (likes > 0) "$likes" else "赞", tint, MiuixTheme.textStyles.footnote1)
    }
}

/** 楼层右侧竖排的赞：图标在上、数在下。长按同样弹出全部表情。 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun SideLike(
    reactions: List<GithubReaction>,
    enabled: Boolean,
    onToggle: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val liked = reactions.mine(LIKE)
    val likes = reactions.count(LIKE)
    val colors = MiuixTheme.colorScheme
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val tint by androidx.compose.animation.animateColorAsState(
        if (liked) colors.primary else colors.onSurfaceVariantSummary, label = "sideLikeTint",
    )
    androidx.compose.foundation.layout.Column(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .appCombinedClickable(
                enabled = enabled || liked,
                onClick = onToggle,
                onLongClick = { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); onLongPress() },
            )
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BouncyThumb(liked, tint, 18.dp)
        RollingCount(if (likes > 0) "$likes" else "赞", tint, MiuixTheme.textStyles.footnote2)
    }
}

/** 点亮那一下图标弹起再落回；首次进来就已点亮的不弹。 */
@Composable
private fun BouncyThumb(liked: Boolean, tint: Color, size: androidx.compose.ui.unit.Dp) {
    val scale = remember { androidx.compose.animation.core.Animatable(1f) }
    var last by remember { mutableStateOf(liked) }
    androidx.compose.runtime.LaunchedEffect(liked) {
        val wasLiked = last
        // 先记下状态再挂起：动画中途被打断（连点、请求失败回滚）也不会漏记
        last = liked
        if (liked && !wasLiked) {
            scale.animateTo(1.35f, androidx.compose.animation.core.tween(110))
            scale.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.4f, stiffness = 500f))
        } else {
            // 取消赞会打断还没弹完的动画：缩放直接回到原样，不停在半路
            scale.snapTo(1f)
        }
    }
    top.yukonga.miuix.kmp.basic.Icon(
        if (liked) androidx.compose.material.icons.Icons.Filled.ThumbUp else androidx.compose.material.icons.Icons.Outlined.ThumbUp,
        contentDescription = if (liked) "取消赞" else "赞",
        tint = tint,
        modifier = Modifier.size(size).scale(scale.value),
    )
}


/** 数字变了就上下翻一下（多了往上、少了往下）。 */
@Composable
private fun RollingCount(text: String, color: Color, style: androidx.compose.ui.text.TextStyle) {
    androidx.compose.animation.AnimatedContent(
        targetState = text,
        transitionSpec = {
            val up = (targetState.toIntOrNull() ?: 0) >= (initialState.toIntOrNull() ?: 0)
            slideInVertically { if (up) it else -it } + fadeIn() togetherWith
                slideOutVertically { if (up) -it else it } + fadeOut()
        },
        label = "rollingCount",
    ) { t -> Text(t, style = style, color = color) }
}

/** 加表情的小胶囊：点开同一块表情面板。 */
@Composable
fun AddReactionPill(enabled: Boolean, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    Box(
        Modifier
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(colors.surfaceContainerHigh)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        top.yukonga.miuix.kmp.basic.Icon(Icons.Outlined.AddReaction, contentDescription = "加表情", tint = colors.onSurfaceVariantSummary, modifier = Modifier.size(17.dp))
    }
}

/** 全部 8 种表情排成一行；自己点过的带底色，再点就撤回。 */
@Composable
fun ReactionPanel(reactions: List<GithubReaction>, enabled: Boolean, onPick: (String) -> Unit) {
    Row(Modifier.padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        REACTION_EMOJI.forEach { (content, emoji) ->
            val mine = reactions.mine(content)
            Box(
                Modifier
                    .size(31.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (mine) MiuixTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent)
                    .clickable(enabled = enabled || mine) { onPick(content) },
                contentAlignment = Alignment.Center,
            ) { Text(emoji, fontSize = 18.sp) }
        }
    }
}

/** 一个表情回应的胶囊（「🎉 2」）：列表卡片和详情主帖用同一个样子，转场时原样飞过去。[onToggle] 为空时只展示。 */
@Composable
fun ReactionPill(reaction: GithubReaction, enabled: Boolean, onToggle: (() -> Unit)?, modifier: Modifier = Modifier) {
    val colors = MiuixTheme.colorScheme
    val emoji = REACTION_EMOJI[reaction.content] ?: return
    Text(
        "$emoji ${reaction.count}",
        style = MiuixTheme.textStyles.footnote1,
        color = if (reaction.mine) colors.primary else colors.onSurfaceVariantSummary,
        modifier = modifier
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(if (reaction.mine) colors.primary.copy(alpha = 0.14f) else colors.surfaceContainerHigh)
            .then(if (onToggle != null) Modifier.clickable(enabled = enabled || reaction.mine, onClick = onToggle) else Modifier)
            .padding(horizontal = 11.dp, vertical = 6.dp),
    )
}
