package com.xjtu.toolbox.ios

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.ProgressLine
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
import io.github.dzhz.ui.controls.AppSegmentedTabs
import io.github.dzhz.ui.motion.AppSwitchContent
import com.xjtu.toolbox.ui.components.CodeMatrixView
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.TextLink
import kotlinx.coroutines.launch
import com.xjtu.toolbox.ios.l10n.IosStrings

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
                    if (granted) action() else state.fail(IosStrings.current.lobbyBtPermission)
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
                        Waiting(state.statusText, IosStrings.current.lobbyCancelWaiting, cancel)
                    }
                    LobbyStage.JOIN_SCANNING -> {
                        Text(IosStrings.current.lobbyScanHostQr, style = DzhzTheme.type.title)
                        Gap(12)
                        Scanner(active = state.stage == LobbyStage.JOIN_SCANNING, onCode = ::join) { state.fail(IosStrings.current.lobbyCameraOpenFailed) }
                        Gap(12)
                        PillButton(text = IosStrings.current.commonCancel, onClick = cancel, small = true)
                    }
                    LobbyStage.JOIN_CONNECTING -> Waiting(state.statusText, IosStrings.current.commonCancel, cancel)
                    LobbyStage.FAILED -> ErrorState(
                        title = IosStrings.current.lobbyConnectFailed,
                        message = state.failReason,
                        onRetry = { state.reset() },
                        compact = true,
                        secondaryAction = {
                            if (bluetoothDenied) TextLink(text = IosStrings.current.commonOpenSettings, onClick = IosCameraAccess::openSettings)
                            else TextLink(text = IosStrings.current.commonBack, onClick = cancel)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun Choose(state: OnlineLobbyState, hostOptions: (@Composable () -> Unit)?, onHost: () -> Unit, onJoin: () -> Unit) {
    Text(IosStrings.current.lobbyTitle, style = DzhzTheme.type.title)
    Gap(12)
    Hint(IosStrings.current.lobbyBtHint)
    Gap(12)
    LobbyOptionRow(IosStrings.current.lobbyTurnOrder) {
        AppSegmentedTabs(
            tabs = listOf(IosStrings.current.lobbyIGoFirst, IosStrings.current.lobbyOpponentFirst),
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
    PillButton(IosStrings.current.lobbyCreateRoom, onClick = onHost, modifier = Modifier.fillMaxWidth(), primary = true)
    Gap(8)
    PillButton(IosStrings.current.lobbyJoinRoom, onClick = onJoin, modifier = Modifier.fillMaxWidth(), primary = true, tonal = true)
    Gap(8)
    Hint(IosStrings.current.lobbyHostRulesHint)
}

@Composable
private fun Waiting(status: String, cancelText: String, onCancel: () -> Unit) {
    ProgressLine(progress = null, modifier = Modifier.width(120.dp))
    Gap(8)
    Text(status, style = DzhzTheme.type.small, textAlign = TextAlign.Center)
    Gap(12)
    PillButton(text = cancelText, onClick = onCancel, small = true)
}

/** [active]：切走的过场动画里还会画一会儿，那时相机要先关。 */
@Composable
private fun Scanner(active: Boolean, onCode: (String) -> Unit, onFailure: () -> Unit) {
    var granted by remember { mutableStateOf<Boolean?>(null) }
    IosQrCamera.RequestPermission { granted = it }
    if (granted == false) {
        Hint(IosStrings.current.cameraPermissionSettings)
        Gap(8)
        TextLink(text = IosStrings.current.commonOpenSettings, onClick = IosCameraAccess::openSettings)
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
        Text(IosStrings.current.lobbyQrFailed, style = DzhzTheme.type.small, color = DzhzTheme.colors.danger)
        return
    }
    CodeMatrixView(
        matrix = matrix,
        quietZoneModules = 4,
        modifier = Modifier.size(232.dp).semantics { contentDescription = IosStrings.current.lobbyQrDesc }.clip(RoundedCornerShape(12.dp)),
    )
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = DzhzTheme.type.small,
        color = DzhzTheme.colors.muted,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun Gap(height: Int) = Spacer(Modifier.height(height.dp))
