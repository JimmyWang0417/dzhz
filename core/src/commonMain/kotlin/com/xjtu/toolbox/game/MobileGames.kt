package com.xjtu.toolbox.game

import com.xjtu.toolbox.core.l10n.CoreStrings
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.xjtu.toolbox.game.blocks.BlocksScreen
import com.xjtu.toolbox.game.board.Leaderboard
import com.xjtu.toolbox.game.g2048.Gpa2048Screen
import com.xjtu.toolbox.game.go.GoScreen
import com.xjtu.toolbox.game.gomoku.GomokuScreen
import com.xjtu.toolbox.game.hop.HopScreen
import com.xjtu.toolbox.game.merge.*
import com.xjtu.toolbox.game.net.OnlineLobby
import com.xjtu.toolbox.game.xiangqi.XiangqiScreen
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.termreport.TrackGamePlaytime
import io.github.dzhz.ui.theme.LocalIsDarkTheme
import top.yukonga.miuix.kmp.basic.Scaffold

/** 手机端共用的游戏入口。各平台只提供地标图片、附近联机和本地网页内容区。 */
enum class MobileGame(val route: AppRoute, val counter: String?, val disableSwipe: Boolean = true) {
    Hub(AppRoute.Games, null, false),
    Gpa(AppRoute.Game2048, "2048", false),
    Merge(AppRoute.GameMerge, "合成"), // l10n-ignore — 手账游戏时长统计使用的固定键
    Blocks(AppRoute.GameBlocks, "方块"), // l10n-ignore — 手账游戏时长统计使用的固定键
    Hop(AppRoute.GameHop, "跳一跳"), // l10n-ignore — 手账游戏时长统计使用的固定键
    Gomoku(AppRoute.GameGomoku, "五子棋"), // l10n-ignore — 手账游戏时长统计使用的固定键
    Go(AppRoute.GameGo, "围棋"), // l10n-ignore — 手账游戏时长统计使用的固定键
    Xiangqi(AppRoute.GameXiangqi, "象棋"); // l10n-ignore — 手账游戏时长统计使用的固定键

    companion object {
        val pages = entries.associateBy { it.route }
    }

    @Composable
    fun Content(
        back: () -> Unit,
        navigate: (AppRoute) -> Unit,
        landmarks: @Composable () -> List<ImageBitmap>,
        lobby: (@Composable () -> OnlineLobby)? = null,
        web: @Composable (MergeGameSession, MergeDisplay, Modifier) -> Unit,
    ) {
        counter?.let { TrackGamePlaytime(it) }
        when (this) {
            Hub -> GamesScreen(onBack = back, onNavigate = navigate, supportsOnline = lobby != null)
            Gpa -> Gpa2048Screen(onBack = back)
            Merge -> MobileMergeGame(back, web)
            Blocks -> BlocksScreen(onBack = back)
            Hop -> HopScreen(onBack = back, landmarkImages = landmarks())
            Gomoku -> GomokuScreen(onBack = back, onlineLobby = lobby?.invoke())
            Go -> GoScreen(onBack = back, onlineLobby = lobby?.invoke())
            Xiangqi -> XiangqiScreen(onBack = back, onlineLobby = lobby?.invoke())
        }
    }
}

fun onMergeRendererLost(back: () -> Unit) {
    com.xjtu.toolbox.platform.showBriefMessage(CoreStrings.current.gameMergeCrashed)
    back()
}

data class MergeDisplay(val dark: Boolean, val paused: Boolean, val restart: Int, val background: Color)

/** 原手机端顶栏、菜单和生命周期只维护一份。重开用序号表示，普通重组不重新开局。 */
@Composable
fun MobileMergeGame(
    back: () -> Unit,
    web: @Composable (MergeGameSession, MergeDisplay, Modifier) -> Unit,
) {
    val session = remember { MergeGameSession() }
    var restart by remember { mutableIntStateOf(0) }
    val flow = rememberMergeGameFlow(session, back) { restart++ }
    val owner = LocalLifecycleOwner.current
    var resumed by remember(owner) { mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, _ ->
            resumed = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val dark = LocalIsDarkTheme.current
    val background = Color(if (dark) 0xFF0E141D else 0xFFEAF1FF)
    val paused = !resumed || flow.menuShown || Leaderboard.sheet != null || Leaderboard.renaming != null
    Scaffold(topBar = { MergeGameTopBar(flow, background) }) { padding ->
        web(session, MergeDisplay(dark, paused, restart, background), Modifier.fillMaxSize().padding(padding))
        flow.Overlays()
    }
}
