package com.xjtu.toolbox.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.desktop.jiaocai1.desktopCacheRoot
import com.xjtu.toolbox.desktop.web.AppWindow
import com.xjtu.toolbox.desktop.web.MergeGamePage
import com.xjtu.toolbox.game.GameIds
import com.xjtu.toolbox.game.GameStore
import com.xjtu.toolbox.game.board.Leaderboard
import com.xjtu.toolbox.game.merge.MergeGameSession
import com.xjtu.toolbox.game.merge.MergeGameTopBar
import com.xjtu.toolbox.game.merge.rememberMergeGameFlow
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.io.File

private val TOP_LIGHT = Color(0xFFEAF1FF)
private val TOP_DARK = Color(0xFF0E141D)

/**
 * 「合成西交大」：游戏在本机回环页里跑、显示在一个独立的浏览器窗口（Edge / Chrome 的 `--app=` 模式，
 * 没有就用默认浏览器）；这里的主窗口只给状态与入口。离开这一页就关掉回环服务并收掉那个窗口。
 */
@Composable
internal fun DesktopMergeGameScreen(onBack: () -> Unit) {
    val dark = LocalIsDarkTheme.current
    val session = remember { MergeGameSession() }
    val page = remember { MergeGamePage(session) }
    var window by remember { mutableStateOf<AppWindow?>(null) }
    val flow = rememberMergeGameFlow(session, onBack) { page.send("restart") }

    fun openWindow() {
        window?.close()
        window = AppWindow.open(page.url(dark), File(desktopCacheRoot(), "app-window"), width = 460, height = 820)
    }
    LaunchedEffect(page) { openWindow() }
    DisposableEffect(page) {
        onDispose {
            window?.close()
            page.close()
        }
    }
    // 有菜单或询问盖在主窗口上时，让页面里的游戏停住
    LaunchedEffect(flow.menuShown) { page.send(if (flow.menuShown) "pause" else "resume") }

    Scaffold(topBar = { MergeGameTopBar(flow, if (dark) TOP_DARK else TOP_LIGHT) }) { padding ->
        Column(
            Modifier.fillMaxSize().background(if (dark) TOP_DARK else TOP_LIGHT).padding(padding).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                if (window?.dedicated == false) "游戏已在默认浏览器打开" else "游戏已在独立窗口打开",
                color = MiuixTheme.colorScheme.onSurface,
                style = MiuixTheme.textStyles.title3,
            )
            val (score, _) = session.progress
            val best = remember(GameStore.version) { session.bestScore() }
            Text(
                "最高分 ${maxOf(best, score)}" + if (session.inProgress) " · 本局 $score" else "",
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Button(onClick = ::openWindow, colors = ButtonDefaults.buttonColorsPrimary()) {
                Text("重新打开", color = MiuixTheme.colorScheme.onPrimary)
            }
            if (Leaderboard.enabled) {
                TextButton(text = "排行榜", onClick = { Leaderboard.openRanking(GameIds.MERGE) })
            }
        }
        flow.Overlays()
    }
}
