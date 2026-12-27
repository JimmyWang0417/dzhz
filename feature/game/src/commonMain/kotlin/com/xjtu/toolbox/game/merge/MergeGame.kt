package com.xjtu.toolbox.game.merge

import io.github.dzhz.ui.controls.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.game.GameIds
import com.xjtu.toolbox.game.GameSound
import com.xjtu.toolbox.game.GameStore
import com.xjtu.toolbox.game.LocalGameRecord
import com.xjtu.toolbox.game.Sfx
import com.xjtu.toolbox.game.board.Leaderboard
import com.xjtu.toolbox.game.board.LeaderboardAskDialog
import com.xjtu.toolbox.game.board.LeaderboardRun
import com.xjtu.toolbox.game.board.RunAskDialog
import com.xjtu.toolbox.game.board.RunAsker
import com.xjtu.toolbox.game.board.rememberRunAsker
import com.xjtu.toolbox.game.ui.LeaveGuard
import com.xjtu.toolbox.game.ui.RestartConfirmMenu
import com.xjtu.toolbox.game.ui.rememberLeaveGuard
import io.github.dzhz.ui.platform.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.game.ui.LeaveButton
import io.github.dzhz.ui.glass.GlassPageTopAppBar
import io.github.dzhz.ui.glass.GlassToolbarActionButton

fun clearMergeGameBestScore() = GameStore.clearRecord(LocalGameRecord.MERGE)

/**
 * 「合成西交大」一局的记分与上榜：页面（Android 的 WebView、桌面的独立浏览器窗口）通过
 * `AndroidGameBridge` 的五个方法回报，这里落到本机最高分与全服榜。
 *
 * 桥方法可能跑在非主线程上，所以只写状态，不起协程；上榜询问由 [MergeGameFlow] 在主线程上接。
 */
@Stable
class MergeGameSession {

    /** 页面回报的 (当前分数, 是否已结束)。 */
    var progress by mutableStateOf(0 to false)
        private set

    /** 最近一局打完的分数；[MergeGameFlow] 拿去报榜。 */
    var finishedScore by mutableStateOf<Int?>(null)
        private set

    /**
     * 每次 [finishRun] 递增。报榜的 `LaunchedEffect` 要把它和分数一起当键：同一分数的两局
     * 如果只按分数做键，第二局不会重新触发，榜上就少一局。
     */
    var finishSeq by mutableStateOf(0L)
        private set

    /** 对局中：有分数且还没结束。 */
    val inProgress: Boolean get() = progress.let { (score, over) -> score > 0 && !over }

    /** 分数变了 / 一局结束时页面回报。 */
    fun progress(score: Int, over: Boolean) {
        progress = score to over
        when {
            // 分数回零 = 新的一局：基线抬到当前本地最高分，上一局的账不该算到这一局头上
            score <= 0 -> LeaderboardRun.restart(GameIds.MERGE)
            !over -> LeaderboardRun.progress(GameIds.MERGE, score)
            // 结束这一下交给 report 处理：它会划账，失败时再记一笔待补
            else -> Unit
        }
    }

    fun submitScore(score: Int) {
        if (score <= 0) return
        GameStore.submitScore(GameIds.MERGE, score)
    }

    fun bestScore(): Int = GameStore.bestScore(GameIds.MERGE)

    /**
     * 一局打完。和 [submitScore] 分开：那个记本地最高分，页面加载时补 localStorage 迁移也会调它，
     * 拿它去报榜会让玩家一进游戏就被问「要不要上榜」。只在游戏里 lose() 那一刻调。
     */
    fun finishRun(score: Int) {
        if (score <= 0) return
        finishedScore = score
        finishSeq += 1
    }

    /** 网页里按 [Sfx] 的名字点音效，和原生小游戏共用同一套声音与开关。 */
    fun playSound(name: String, rate: Float) {
        Sfx.entries.firstOrNull { it.name == name }?.let { GameSound.play(it, 1f, rate) }
    }
}

/** 一局之外的流程：退出 / 重开前的「要不要上传」、暂停菜单、结算上榜询问。两端的页面各自摆按钮，流程共用。 */
@Stable
class MergeGameFlow internal constructor(
    val session: MergeGameSession,
    val asker: RunAsker,
    val leave: LeaveGuard,
    private val restartGame: () -> Unit,
) {
    internal var boardAsk by mutableStateOf<Leaderboard.PendingAsk?>(null)

    var confirmRestart by mutableStateOf(false)

    /** 有菜单或询问盖在游戏上：页面里的物理循环要停住，否则球在弹窗底下接着掉。 */
    val menuShown: Boolean get() = leave.menuOpen || confirmRestart || asker.offer != null || boardAsk != null

    /** 顶栏「重新开始」：对局中先二次确认，否则直接重开。 */
    fun requestRestart() {
        if (session.inProgress) confirmRestart = true else restartGame()
    }

    private fun restartAfterAsk() = asker.leave(session.progress.first) { restartGame() }

    /** 盖在游戏上的菜单与询问弹窗。 */
    @Composable
    fun Overlays() {
        when {
            confirmRestart -> RestartConfirmMenu(
                onConfirm = { confirmRestart = false; restartAfterAsk() },
                onCancel = { confirmRestart = false },
            )
            else -> leave.Menu("本局 ${session.progress.first} 分") { restartAfterAsk() }
        }
        LeaderboardAskDialog(boardAsk) { boardAsk = null }
        // 和结算弹窗互斥（同一时刻只会有一种）
        RunAskDialog(asker)
    }
}

/** [restartGame] 让页面里的游戏重开；[onBack] 在询问答完后真正退出。 */
@Composable
fun rememberMergeGameFlow(session: MergeGameSession, onBack: () -> Unit, restartGame: () -> Unit): MergeGameFlow {
    val asker = rememberRunAsker(GameIds.MERGE)
    // 退出 / 重开都先过一遍「这局要不要上传」：没破纪录的话 asker 会直接放行。
    // 已经结束（lose 过）的一局由结算流程负责，这里不再重复问
    val leave = rememberLeaveGuard(session.inProgress) {
        if (session.progress.second) onBack() else asker.leave(session.progress.first, onBack)
    }
    val restart = rememberUpdatedState(restartGame)
    val flow = remember(session, asker, leave) { MergeGameFlow(session, asker, leave) { restart.value() } }
    BackHandler(enabled = flow.confirmRestart) { flow.confirmRestart = false }
    LaunchedEffect(session.finishedScore, session.finishSeq) {
        session.finishedScore?.let { flow.boardAsk = Leaderboard.report(GameIds.MERGE, it) }
    }
    return flow
}

/** 顶栏：左上角暂停 / 返回，右上角重新开始与排行榜。[color] 与页面顶部渐变同色，标题栏和游戏连成一片。 */
@Composable
fun MergeGameTopBar(flow: MergeGameFlow, color: Color) {
    GlassPageTopAppBar(
        title = "合成西交大",
        color = color,
        pinned = true,
        navigationIcon = { LeaveButton(flow.session.inProgress, flow.leave::request) },
        actions = {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                // 分数页面里已经实时记进最高分，重开不用再补记
                GlassToolbarActionButton(onClick = flow::requestRestart) {
                    Icon(Icons.Default.Refresh, contentDescription = "重新开始")
                }
                if (Leaderboard.enabled) {
                    GlassToolbarActionButton(onClick = { Leaderboard.openRanking(GameIds.MERGE) }) {
                        Icon(Icons.Default.EmojiEvents, contentDescription = "排行榜")
                    }
                }
            }
        },
    )
}
