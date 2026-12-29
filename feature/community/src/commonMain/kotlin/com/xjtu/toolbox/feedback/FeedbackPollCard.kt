package com.xjtu.toolbox.feedback

import com.xjtu.toolbox.community.l10n.CommunityStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings

import io.github.dzhz.ui.controls.ButtonPhase
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.feedback.NoticeBar
import androidx.compose.ui.text.style.TextOverflow
import io.github.dzhz.ui.lists.ExpandRow
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.PollOption
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.lists.SectionDivider
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.bulletin.Bulletin
import com.xjtu.toolbox.bulletin.PollResult
import io.github.dzhz.ui.controls.ChoiceList
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.rememberChoiceState
import com.xjtu.toolbox.util.campusDateTimeOf
import kotlinx.coroutines.launch
import com.xjtu.toolbox.ui.markdown.GithubMarkdown
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * 反馈页的投票区：进行中的一张张卡片（没投的直接投，投过的看结果、可改投），截止的收进「往期投票」。
 * 数据跟首页公告是同一份缓存；[refreshKey] 大于 0（下拉过）才重新拉，进页面不额外请求。
 */
@Composable
internal fun PollSection(polls: FeedbackPolls, refreshKey: Int) {
    val scope = rememberCoroutineScope()
    val strings = CommunityStrings.current
    var items by remember { mutableStateOf(polls.cached()) }
    var votes by remember { mutableStateOf(items.associate { it.id to polls.myVote(it.id) }) }
    LaunchedEffect(refreshKey) {
        if (refreshKey == 0) return@LaunchedEffect
        polls.refresh()?.let { got ->
            items = got
            votes = got.associate { it.id to polls.myVote(it.id) }
        }
    }
    val now = Clock.System.now()
    val (closed, open) = items.partition { it.isClosedAt(now) }
    if (open.isNotEmpty()) {
        // 页签名已经是「投票」，进行中的直接列，不再挂小标题
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            open.forEach { poll ->
                OpenPollCard(poll, votes[poll.id], now) { selected, onDone ->
                    scope.launch {
                        val ok = runCatching { polls.vote(poll, selected) }.isSuccess
                        if (ok) votes = votes + (poll.id to selected)
                        onDone(ok)
                    }
                }
            }
        }
    }
    if (open.isEmpty()) {
        io.github.dzhz.ui.feedback.EmptyState(
            title = strings.pollNoneActiveTitle,
            subtitle = strings.pollNoneActiveSubtitle,
            modifier = Modifier.fillMaxWidth().height(220.dp),
        )
    }
    if (closed.isNotEmpty()) {
        SectionHeader(strings.pastPollsHeader)
        PastPolls(closed, votes)
    }
}

// ---------------------------------------------------------------- 进行中

@Composable
private fun OpenPollCard(
    poll: Bulletin,
    myVote: List<String>?,
    now: Instant,
    onVote: (selected: List<String>, onDone: (Boolean) -> Unit) -> Unit,
) {
    val colors = DzhzTheme.colors
    val strings = CommunityStrings.current
    var changing by remember(myVote) { mutableStateOf(false) }
    val voting = myVote == null || changing
    PollCardShell {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Pill(if (myVote == null) strings.pollStatusVoting else strings.pollStatusVoted, colors.accent)
            Spacer(Modifier.weight(1f))
            poll.remainingText(now)?.let {
                Text(it, style = DzhzTheme.type.note, color = colors.muted)
            }
        }
        Text(poll.title, style = DzhzTheme.type.title, fontWeight = FontWeight.SemiBold)
        if (poll.body.isNotBlank()) {
            GithubMarkdown(poll.body, color = colors.muted, textStyle = DzhzTheme.type.small)
        }
        if (voting) {
            PollChoices(poll, myVote.orEmpty(), onCancel = if (changing) ({ changing = false }) else null) { selected, onDone ->
                onVote(selected) { ok -> if (ok) changing = false; onDone(ok) }
            }
        } else {
            PollResults(poll, myVote.orEmpty())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    footer(poll, strings.pollTallyInterval),
                    style = DzhzTheme.type.note,
                    color = colors.muted,
                    modifier = Modifier.weight(1f),
                )
                TextLink(strings.pollChangeVote, { changing = true }, color = colors.accent)
            }
        }
    }
}

@Composable
private fun PollChoices(
    poll: Bulletin,
    previous: List<String>,
    onCancel: (() -> Unit)?,
    onVote: (List<String>, (Boolean) -> Unit) -> Unit,
) {
    val colors = DzhzTheme.colors
    val strings = CommunityStrings.current
    val common = CommonStrings.current
    val choice = rememberChoiceState(poll.id, poll.options, poll.allowMultiple, previous)
    var sending by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    Text(
        if (poll.allowMultiple) strings.pollMultipleChoice else strings.pollSingleChoice,
        style = DzhzTheme.type.note,
        color = colors.muted,
    )
    ChoiceList(choice, poll.options, poll.allowOther)
    val selected = choice.answers
    if (failed) {
        NoticeBar(strings.pollVoteFailed, tone = NoticeTone.Danger)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (onCancel != null) {
            PillButton(text = common.cancel, onClick = onCancel, modifier = Modifier.weight(1f))
        }
        PillButton(
            text = when {
                choice.otherMissing -> strings.pollFillOther
                selected.isEmpty() -> strings.pollSelectOne
                else -> strings.pollVoteAction
            },
            onClick = {
                sending = true
                failed = false
                onVote(selected) { ok -> sending = false; failed = !ok }
            },
            enabled = selected.isNotEmpty() && !choice.otherMissing,
            phase = if (sending) ButtonPhase.Busy else ButtonPhase.Idle,
            primary = true,
            modifier = Modifier.weight(1f),
        )
    }
}

// ---------------------------------------------------------------- 结果

/** 结果条：底色是选项轨道，票数比例从左往右铺主色，自己投的那项更深并打勾。还没统计过就只列选项。 */
@Composable
private fun PollResults(poll: Bulletin, mine: List<String>) {
    val colors = DzhzTheme.colors
    val strings = CommunityStrings.current
    if (poll.results.isEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            poll.options.forEach { ResultBar(it, null, 0f, it in mine, leading = false) }
            mine.filter { it !in poll.options }.forEach { ResultBar(strings.pollOtherWithDetail(it.removePrefix("其他：")), null, 0f, mine = true, leading = false) } // l10n-ignore
        }
        Text(strings.pollCountsAfterFirstTally, style = DzhzTheme.type.note, color = colors.muted)
        return
    }
    val total = poll.results.sumOf { it.votes }.coerceAtLeast(1)
    val top = poll.results.maxOf { it.votes }
    val mineOther = mine.any { it !in poll.options }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        poll.results.forEach { r ->
            val isMine = r.option in mine || (r.option == "其他" && mineOther && r.option !in poll.options) // l10n-ignore
            ResultBar(r.option, r, r.votes.toFloat() / total, isMine, leading = top > 0 && r.votes == top)
        }
    }
}

@Composable
private fun ResultBar(option: String, result: PollResult?, share: Float, mine: Boolean, leading: Boolean) =
    PollOption(option, mine, {}, share = if (result != null) share else null, leading = leading, enabled = false, note = if (result != null) CommunityStrings.current.pollVoteCount(result.votes) else "")

// ---------------------------------------------------------------- 往期

/** 截止的投票收在一张卡里：每行一句话结论（谁最多、多少人），点开看完整结果。 */
@Composable
private fun PastPolls(polls: List<Bulletin>, votes: Map<String, List<String>?>) {
    var open by remember { mutableStateOf<String?>(null) }
    PollCardShell(padded = false) {
        polls.forEachIndexed { i, poll ->
            if (i > 0) SectionDivider(16.dp, 16.dp)
            PastPollRow(poll, votes[poll.id].orEmpty(), expanded = open == poll.id) {
                open = if (open == poll.id) null else poll.id
            }
        }
    }
}

@Composable
private fun PastPollRow(poll: Bulletin, mine: List<String>, expanded: Boolean, onToggle: () -> Unit) {
    val colors = DzhzTheme.colors
    val strings = CommunityStrings.current
    ExpandRow(
        expanded, onToggle,
        header = {
            Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                Text(poll.title, style = DzhzTheme.type.body, fontWeight = FontWeight.Medium, maxLines = if (expanded) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis)
                Text(verdict(poll), style = DzhzTheme.type.note, color = colors.muted)
            }
        },
    ) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (poll.body.isNotBlank()) {
                GithubMarkdown(
                    poll.body,
                    color = DzhzTheme.colors.muted,
                    textStyle = DzhzTheme.type.small,
                )
            }
            PollResults(poll, mine)
            Text(
                footer(poll, if (mine.isEmpty()) strings.pollDidNotVote else strings.pollYouVoted(mine.joinToString(strings.listSeparator))),
                style = DzhzTheme.type.note,
                color = colors.muted,
            )
        }
    }
}

// ---------------------------------------------------------------- 小件

@Composable
private fun PollCardShell(padded: Boolean = true, content: @Composable () -> Unit) = SolidCard(Modifier.fillMaxWidth()) {
    if (padded) Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() } else content()
}

@Composable
private fun Pill(text: String, tint: Color) {
    Tag(text, color = tint)
}

/** 往期一句话：「X」最多 · 63% · 128 人参与；还没出最终统计就说一声。 */
private fun verdict(poll: Bulletin): String {
    val strings = CommunityStrings.current
    val ended = poll.endsAt?.let { strings.pollEndedAt(dateText(it)) }
    val total = poll.results.sumOf { it.votes }
    val top = poll.results.maxByOrNull { it.votes }
    if (top == null || total == 0) return listOfNotNull(ended, strings.pollWaitingFinalTally).joinToString(" · ")
    val tie = poll.results.count { it.votes == top.votes } > 1
    return listOfNotNull(
        if (tie) strings.pollTie else strings.pollTopOption(top.option, top.votes * 100 / total),
        strings.pollParticipantsCount(poll.voters),
        ended,
    ).joinToString(" · ")
}

private fun footer(poll: Bulletin, tail: String): String =
    listOfNotNull(poll.voters.takeIf { it > 0 }?.let { CommunityStrings.current.pollParticipantsCount(it) }, tail).joinToString(" · ")

private fun dateText(t: Instant): String {
    val d = campusDateTimeOf(t.toEpochMilliseconds())
    return CommunityStrings.current.dateMonthDay(d.date.monthNumber, d.date.dayOfMonth)
}
