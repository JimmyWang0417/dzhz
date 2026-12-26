package com.xjtu.toolbox.ios

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.game.net.GameKind
import com.xjtu.toolbox.game.net.LobbyOptionRow
import com.xjtu.toolbox.game.net.LobbyStage
import com.xjtu.toolbox.game.net.MobileBleLobbyHost
import com.xjtu.toolbox.game.net.OnlineGameSession
import com.xjtu.toolbox.game.net.OnlineLobby
import com.xjtu.toolbox.game.net.OnlineLobbyHost
import com.xjtu.toolbox.game.net.OnlineLobbyState
import com.xjtu.toolbox.platform.qrCodeModules
import com.xjtu.toolbox.ui.components.AppSegmentedTabs
import com.xjtu.toolbox.ui.components.AppSwitchContent
import com.xjtu.toolbox.ui.components.CodeMatrixView
import com.xjtu.toolbox.ui.components.ErrorState
import com.xjtu.toolbox.ui.components.LinearProgressIndicator
import com.xjtu.toolbox.ui.components.TextLink
import com.xjtu.toolbox.ui.components.appTonalButtonColors
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 棋盘页开着期间的联机入口，离开时断开蓝牙。 */
@Composable
internal fun rememberIosOnlineLobby(): OnlineLobby {
    val lobby = remember { IosOnlineLobby() }
    DisposableEffect(lobby) { onDispose { lobby.close() } }
    return lobby
}

/** 流程在公共层的 [OnlineLobbyState]，这里是界面、蓝牙与相机授权。只走蓝牙，能和安卓对战。 */
private class IosOnlineLobby : OnlineLobby {
    private val ble = IosBleGatt()
    override val host: OnlineLobbyHost = MobileBleLobbyHost(ble)

    fun close() = ble.close()

    @Composable
    override fun Content(
        state: OnlineLobbyState,
        kind: GameKind,
        ruleParam: String?,
        onSessionReady: (session: OnlineGameSession, amHost: Boolean, hostFirst: Boolean, ruleParam: String?) -> Unit,
        onCancel: () -> Unit,
        hostOptions: (@Composable () -> Unit)?,
    ) {
        val scope = rememberCoroutineScope()
        var asking by remember { mutableStateOf(false) }
        var bluetoothDenied by remember { mutableStateOf(false) }

        // 点了「创建」「加入」才问蓝牙权限，单机和同屏双人碰不到
        fun withBluetooth(action: () -> Unit) {
            if (asking) return
            asking = true
            scope.launch {
                try {
                    val granted = ble.requestPermission()
                    bluetoothDenied = !granted
                    if (state.stage != LobbyStage.CHOOSE) return@launch
                    if (granted) action() else state.fail("联机需要使用蓝牙，请在「设置」中允许岱宗盒子使用蓝牙。")
                } finally {
                    asking = false
                }
            }
        }

        fun startHost() = state.startHost(kind, ruleParam) { session, hostFirst, rule -> onSessionReady(session, true, hostFirst, rule) }
        fun join(code: String) = state.startJoinWith(code, kind) { session, hostFirst, rule -> onSessionReady(session, false, hostFirst, rule) }
        val cancel = {
            state.reset()
            onCancel()
        }

        AppSwitchContent(state.stage, Modifier.fillMaxSize(), label = "lobbyStage") { stage ->
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                when (stage) {
                    LobbyStage.CHOOSE -> Choose(state, hostOptions, { withBluetooth(::startHost) }, { withBluetooth(state::beginScanning) })
                    LobbyStage.HOST_WAITING -> {
                        RoomCode(state.qrText)
                        Gap(12)
                        Waiting(state.statusText, "取消等待", cancel)
                    }
                    LobbyStage.JOIN_SCANNING -> {
                        Text("扫描房主的二维码", style = MiuixTheme.textStyles.title3)
                        Gap(12)
                        Scanner(active = state.stage == LobbyStage.JOIN_SCANNING, onCode = ::join) { state.fail("无法打开相机，请稍后重试。") }
                        Gap(12)
                        TextLink(text = "取消", onClick = cancel)
                    }
                    LobbyStage.JOIN_CONNECTING -> Waiting(state.statusText, "取消", cancel)
                    LobbyStage.FAILED -> ErrorState(
                        title = "连接失败",
                        message = state.failReason,
                        onRetry = { state.reset() },
                        compact = true,
                        secondaryAction = {
                            if (bluetoothDenied) TextLink(text = "去设置", onClick = IosCameraAccess::openSettings)
                            else TextLink(text = "返回", onClick = cancel)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun Choose(state: OnlineLobbyState, hostOptions: (@Composable () -> Unit)?, onHost: () -> Unit, onJoin: () -> Unit) {
    Text("联机对战", style = MiuixTheme.textStyles.title3)
    Gap(12)
    Hint("两台手机通过蓝牙直接连接，无需联网。")
    Gap(12)
    LobbyOptionRow("先后手") {
        AppSegmentedTabs(
            tabs = listOf("我先走", "对方先走"),
            selectedTabIndex = if (state.hostFirst) 0 else 1,
            onTabSelected = { state.hostFirst = it == 0 },
            compact = true,
        )
    }
    if (hostOptions != null) {
        Gap(8)
        hostOptions()
    }
    Gap(12)
    Button(onClick = onHost, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColorsPrimary()) {
        Text("创建房间（显示二维码）", color = MiuixTheme.colorScheme.onPrimary)
    }
    Gap(8)
    Button(onClick = onJoin, modifier = Modifier.fillMaxWidth(), colors = appTonalButtonColors()) {
        Text("加入房间（扫描二维码）")
    }
    Gap(8)
    Hint("规则由创建房间的一方决定。")
}

@Composable
private fun Waiting(status: String, cancelText: String, onCancel: () -> Unit) {
    LinearProgressIndicator(Modifier.width(120.dp))
    Gap(8)
    Text(status, style = MiuixTheme.textStyles.body2, textAlign = TextAlign.Center)
    Gap(12)
    TextLink(text = cancelText, onClick = onCancel)
}

/** [active]：切走的过场动画里还会画一会儿，那时相机要先关。 */
@Composable
private fun Scanner(active: Boolean, onCode: (String) -> Unit, onFailure: () -> Unit) {
    var granted by remember { mutableStateOf<Boolean?>(null) }
    IosQrCamera.RequestPermission { granted = it }
    if (granted == false) {
        Hint("请在「设置」中允许岱宗盒子使用相机。")
        Gap(8)
        TextLink(text = "去设置", onClick = IosCameraAccess::openSettings)
        return
    }
    Box(Modifier.fillMaxWidth().height(320.dp).clip(RoundedCornerShape(12.dp)).background(Color.Black)) {
        if (granted == true && active) IosQrCamera.Preview(Modifier.fillMaxSize(), onCode, onFailure)
    }
}

@Composable
private fun RoomCode(text: String?) {
    val matrix = remember(text) { text?.let(::qrCodeModules) }
    if (text != null && matrix == null) {
        Text("二维码生成失败，请稍后重试。", style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.error)
        return
    }
    CodeMatrixView(
        matrix = matrix,
        quietZoneModules = 4,
        modifier = Modifier.size(232.dp).semantics { contentDescription = "联机对局二维码" }.clip(RoundedCornerShape(12.dp)),
    )
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MiuixTheme.textStyles.body2,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun Gap(height: Int) = Spacer(Modifier.height(height.dp))
