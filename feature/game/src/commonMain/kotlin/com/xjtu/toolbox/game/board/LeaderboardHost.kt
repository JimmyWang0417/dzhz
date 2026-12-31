package com.xjtu.toolbox.game.board

import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.lists.PodiumPlace
import io.github.dzhz.ui.lists.Podium
import io.github.dzhz.ui.overlay.RoundSheet
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.RankRow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import io.github.dzhz.ui.controls.AppCheckbox
import io.github.dzhz.ui.controls.AppIconButton
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.EmptyState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.controls.PillButton
import kotlinx.coroutines.launch
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.overlay.RoundDialog

/**
 * 榜单浮层的宿主：只画玩家主动打开的榜单。
 *
 * 和 MFA 弹窗（Android 的 MfaDialogHost、桌面的 DesktopMfaDialog）一样挂在导航外层，挂一次覆盖所有页面——
 * Overlay* 只能渲染在页面自己的 Scaffold 里，而榜单是在游戏里被点开的。弹窗用 [RoundDialog]：
 * 画在主窗口根部的同窗口覆盖层里（压得住所有页面）；没有覆盖层宿主的窗口（桌面）退回自带 Window 的 WindowDialog。
 *
 * 「上榜询问」不在这里：它属于发起那一局的那个页面，见 [LeaderboardAskDialog]。
 */
@Composable
fun LeaderboardHost() {
    (Leaderboard.sheet as? Leaderboard.Sheet.Ranking)?.let { RankingSheet(it) }
    // 改名框盖在榜单之上：改完 finishRename() 会把榜单的 stamp +1，让它重新拉一次。
    // 关掉时不立刻移出组合，留着演完收起动画，演完才清
    val renaming = Leaderboard.renaming
    var lastRenaming by remember { mutableStateOf<Leaderboard.Renaming?>(null) }
    SideEffect { if (renaming != null) lastRenaming = renaming }
    (renaming ?: lastRenaming)?.let { r ->
        key(r) {
            RenameDialog(
                r,
                show = renaming == r,
                onDismissFinished = { if (Leaderboard.renaming == null) lastRenaming = null },
            )
        }
    }
}

/**
 * 一局结束后够上榜时的询问。由**游戏页面自己**挂载并把 [pending] 传进来：
 * 页面一销毁弹窗就跟着消失，不会飘到已经返回的别的页面上。
 *
 * 关闭（×、「这次不上榜」、返回键、点空白处）都等于这次不上榜。
 *
 * 名字留空就是匿名，按钮文案跟着变，省得再去解释一遍「留空=匿名」。
 * 「后续上榜不再提示」默认勾上：绝大多数人不想每破一次纪录就被问一次。
 *
 * 标题与副标题没有交给弹窗画，而是自己排了一行——这样 × 才能落在右上角。
 * 字号字色照抄 DialogContentLayout 里那份，视觉上和别的弹窗一致。
 */
@Composable
fun LeaderboardAskDialog(pending: Leaderboard.PendingAsk?, onDone: () -> Unit) {
    if (pending == null) return
    val scope = rememberCoroutineScope()
    var name by remember(pending) { mutableStateOf(pending.name.orEmpty()) }
    var silent by remember(pending) { mutableStateOf(true) }
    var busy by remember(pending) { mutableStateOf(false) }
    // 出错时留在弹窗里显示的话；非空即说明上一次提交没成
    var err by remember(pending) { mutableStateOf<String?>(null) }
    // 关掉（×、「这次不上榜」、返回键、点空白处）都等于这次不上榜：账当场划掉，
    // 别拖到下次进游戏又问一遍同一件事
    val decline = {
        Leaderboard.decline(pending.game, pending.score)
        onDone()
    }

    RoundDialog(
        show = true,
        // 不能传 null：返回键 / 点空白都要有人接，否则弹窗（或退回时的透明窗口）会一直盖着页面。
        // 上传中不关（结果回来会走 onDone）
        onDismissRequest = { if (!busy) decline() },
    ) {
        Column(Modifier.fillMaxWidth().imePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp)) {
                    Text(
                        "上榜了",
                        fontSize = DzhzTheme.type.title.fontSize,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        color = DzhzTheme.colors.ink,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "${boardTitle(pending.game)} 全服榜 · ${pending.score} 分",
                        fontSize = DzhzTheme.type.body.fontSize,
                        textAlign = TextAlign.Center,
                        color = DzhzTheme.colors.ink,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                AppIconButton(onClick = { if (!busy) decline() }, modifier = Modifier.align(Alignment.TopEnd)) {
                    Icon(Icons.Default.Close, contentDescription = "关闭", modifier = Modifier.size(20.dp))
                }
            }
            TextField(
                value = name,
                onValueChange = { name = it.take(Leaderboard.MAX_NAME); err = null },
                label = "名字（留空匿名）",
                useLabelAsPlaceholder = true,
                singleLine = true,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            )
            AppCheckbox(silent, { silent = it }, "后续上榜不再提示", Modifier.fillMaxWidth())
            Text(
                "上榜只上传名字和分数，不含账号、学号。",
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted,
            )
            err?.let {
                Text(it, style = DzhzTheme.type.note, color = DzhzTheme.colors.danger)
            }
            val cleaned = Leaderboard.sanitizeName(name)
            PillButton(
                text = when {
                        busy -> "上传中…"
                        cleaned == null -> "匿名上榜"
                        else -> "用「$cleaned」上榜"
                    },
                onClick = {
                    busy = true
                    err = null
                    scope.launch {
                        // answer 失败时也会把选择记下来：同一个问题不该反复问
                        when (val r = Leaderboard.answer(pending.game, pending.score, cleaned, silent)) {
                            Leaderboard.AnswerResult.OK -> onDone()
                            // 服务端有话说（名字不合适／被占用／审核没跑成）就留在原地，原样转达
                            is Leaderboard.AnswerResult.Rejected -> {
                                busy = false
                                err = r.message
                            }
                            Leaderboard.AnswerResult.Failed -> {
                                busy = false
                                err = "没能传上去，检查一下网络再试。"
                            }
                        }
                    }
                },
                primary = true,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            )
            PillButton(
                text = "这次不上榜",
                onClick = { if (!busy) decline() },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** 榜单本体。只画名次、名字、分数三列，前三名站台子。 */
@Composable
private fun RankingSheet(sheet: Leaderboard.Sheet.Ranking) {
    val title = boardTitle(sheet.game)
    var reload by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var snapshot by remember { mutableStateOf<BoardSnapshot?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    // stamp：改名成功后由 Leaderboard.finishRename() 递增，用来刷新列表
    // reload：这一页自己的「重试」按钮
    LaunchedEffect(sheet.game, sheet.stamp, reload) {
        loading = true
        error = null
        runCatching { LeaderboardApi.board(sheet.game, LeaderboardStore.uid(), Leaderboard.LIMIT) }
            .onSuccess { snapshot = it }
            .onFailure { error = it.message ?: "榜单暂时打不开" }
        loading = false
    }

    RoundSheet(
        show = true, halfFirst = false, sideMargin = 8.dp,
        onDismissRequest = { Leaderboard.dismiss() },
        title = "$title 全服榜",
        summary = snapshot?.let { if (it.total > 0) "共 ${it.total} 人上榜" else null },
    ) {
        val muted = DzhzTheme.colors.muted
        when {
            loading -> LoadingState(message = null, compact = true)

            error != null -> ErrorState(error.orEmpty(), onRetry = { reload++ }, compact = true)

            else -> Column {
                val board = snapshot
                val mine = board?.me
                if (board == null || board.rows.isEmpty()) {
                    EmptyState("这个榜还是空的", "打一局就是第一名", compact = true)
                } else {
                    // 前三名站台子，够三个人才摆
                    val podium = board.rows.takeIf { it.size >= 3 }?.take(3).orEmpty()
                    LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                        if (podium.isNotEmpty()) item { Podium(podium.map { PodiumPlace(it.name, "${it.score}") }, Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) }
                        items(board.rows.drop(podium.size)) { row -> BoardRowView(row, isMe = row.rank == mine?.rank) }
                    }
                }
                // 自己那一行固定在底部：名次（百名开外也看得见）+ 改名入口。
                // 在榜内时上面已经高亮过一行，这里再列一次是有意的——改名按钮得有个固定位置。
                if (mine != null) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "你的名次",
                            style = DzhzTheme.type.note,
                            color = muted,
                            modifier = Modifier.weight(1f),
                        )
                        TextLink("改名", { Leaderboard.startRename(sheet.game, mine.name, mine.score) })
                    }
                    BoardRowView(mine, isMe = true)
                }
            }
        }
    }
}

/**
 * 改名。改的就是榜单上自己那一行——服务端按 `(game, uid)` 更新，分数保留。
 *
 * 和上榜询问不同，这里点空白处可以直接取消：改名没提交之前没有任何东西会丢，
 * 误触关掉只是"这次不改了"。真提交时用的是同一套闸（词表、云审核、昵称独占）。
 */
@Composable
private fun RenameDialog(
    state: Leaderboard.Renaming,
    show: Boolean,
    onDismissFinished: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var name by remember(state) { mutableStateOf(state.current.orEmpty()) }
    var busy by remember(state) { mutableStateOf(false) }
    var err by remember(state) { mutableStateOf<String?>(null) }

    RoundDialog(
        show = show,
        onDismissRequest = { if (!busy) Leaderboard.cancelRename() },
        onClosed = onDismissFinished,
        title = "改名",
        summary = "${boardTitle(state.game)} 全服榜",
    ) {
        Column(Modifier.fillMaxWidth().imePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextField(
                value = name,
                onValueChange = { name = it.take(Leaderboard.MAX_NAME); err = null },
                label = "名字（留空匿名）",
                useLabelAsPlaceholder = true,
                singleLine = true,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "改的是榜上那一行，分数保留。名字不能和别人重复。",
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted,
            )
            err?.let {
                Text(it, style = DzhzTheme.type.note, color = DzhzTheme.colors.danger)
            }
            val cleaned = Leaderboard.sanitizeName(name)
            val unchanged = cleaned == state.current
            PillButton(
                text = when {
                        busy -> "提交中…"
                        unchanged -> "名字没变"
                        cleaned == null -> "改为匿名"
                        else -> "改为「$cleaned」"
                    },
                onClick = {
                    busy = true
                    err = null
                    scope.launch {
                        when (val r = Leaderboard.rename(state.game, state.score, cleaned)) {
                            Leaderboard.AnswerResult.OK -> Leaderboard.finishRename()
                            is Leaderboard.AnswerResult.Rejected -> {
                                busy = false
                                err = r.message
                            }
                            Leaderboard.AnswerResult.Failed -> {
                                busy = false
                                err = "没能传上去，检查一下网络再试。"
                            }
                        }
                    }
                },
                primary = true,
                enabled = !busy && !unchanged,
                modifier = Modifier.fillMaxWidth(),
            )
            PillButton(
                text = "取消",
                onClick = { Leaderboard.cancelRename() },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun BoardRowView(row: BoardRow, isMe: Boolean) = RankRow(
    row.rank, row.name, "${row.score}",
    // 读屏一句念完，不拆成名次、名字、分数三段
    Modifier.clearAndSetSemantics { contentDescription = "第 ${row.rank} 名，${row.name}，${row.score} 分" },
    mine = isMe,
)
