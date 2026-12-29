package com.xjtu.toolbox.community

import com.xjtu.toolbox.community.l10n.CommunityStrings
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.PollOption
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.surface.AppInsetColor
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** 本地先记上这一票，失败时调用方换回原来的。 */
fun GithubPoll.votedFor(optionId: String) = copy(
    voted = true, canVote = false, total = total + 1,
    options = options.map { if (it.id == optionId) it.copy(votes = it.votes + 1, mine = true) else it },
)

/** 帖子里的投票：没投过时点选项投票，投过或不能投时显示结果。 */
@Composable
fun DiscussionPollCard(poll: GithubPoll, onVote: (GithubPollOption) -> Unit) {
    val colors = DzhzTheme.colors
    val strings = CommunityStrings.current
    val results = poll.voted || !poll.canVote
    SolidCard(Modifier.fillMaxWidth().padding(top = 8.dp), color = AppInsetColor, corner = Corners.Block, padding = PaddingValues(12.dp)) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(poll.question, style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold)
        val most = poll.options.maxOfOrNull { it.votes } ?: 0
        poll.options.forEach { option ->
            PollOption(
                option.text, option.mine, { onVote(option) },
                share = if (!results) null else if (poll.total > 0) option.votes.toFloat() / poll.total else 0f,
                leading = results && most > 0 && option.votes == most, enabled = !results,
            )
        }
        Text(
            strings.pollVotersCount(poll.total) + when {
                poll.voted -> strings.pollVotedSuffix
                !poll.canVote -> strings.pollSignInToVoteSuffix
                else -> ""
            },
            style = DzhzTheme.type.note,
            color = colors.muted,
        )
    }
}
}
