package com.xjtu.toolbox.ios

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.xjtu.toolbox.game.net.LobbyStage
import com.xjtu.toolbox.game.net.MobileBleLobbyHost
import com.xjtu.toolbox.game.net.OnlineGameSession
import com.xjtu.toolbox.game.net.OnlineLobby
import com.xjtu.toolbox.game.net.OnlineLobbyCopy
import com.xjtu.toolbox.game.net.OnlineLobbyHost
import com.xjtu.toolbox.game.net.OnlineLobbyState
import com.xjtu.toolbox.game.net.SharedOnlineLobbyContent
import com.xjtu.toolbox.ios.l10n.IosStrings
import com.xjtu.toolbox.platform.qrCodeModules
import com.xjtu.toolbox.ui.components.CodeMatrixView
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.media.CodePlate
import io.github.dzhz.ui.theme.DzhzTheme
import kotlinx.coroutines.launch

/** 棋盘页开着期间的联机入口，离开时断开蓝牙。 */
@Composable
internal fun rememberIosOnlineLobby(): OnlineLobby {
    val lobby = remember { IosOnlineLobby() }
    DisposableEffect(lobby) { onDispose { lobby.close() } }
    return lobby
}

/** 流程在公共层的 [OnlineLobbyState]，界面委托 [SharedOnlineLobbyContent]，这里只管蓝牙与相机授权。只走蓝牙，能和安卓对战。 */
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
        val strings = IosStrings.current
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
                    if (granted) action() else state.fail(strings.lobbyBtPermission)
                } finally {
                    asking = false
                }
            }
        }

        val copy = OnlineLobbyCopy(
            title = strings.lobbyTitle,
            intro = strings.lobbyBtHint,
            turnOrder = strings.lobbyTurnOrder,
            iGoFirst = strings.lobbyIGoFirst,
            opponentFirst = strings.lobbyOpponentFirst,
            createRoom = strings.lobbyCreateRoom,
            createRoomDesc = "",
            joinRoom = strings.lobbyJoinRoom,
            joinRoomDesc = "",
            ruleNote = strings.lobbyHostRulesHint,
            cancelWait = strings.lobbyCancelWaiting,
            scanHost = strings.lobbyScanHostQr,
            cancel = strings.commonCancel,
            back = strings.commonBack,
            connectFailed = strings.lobbyConnectFailed,
        )

        SharedOnlineLobbyContent(
            state = state,
            kind = kind,
            ruleParam = ruleParam,
            onSessionReady = onSessionReady,
            onCancel = onCancel,
            copy = copy,
            hostOptions = hostOptions,
            onRequestHost = ::withBluetooth,
            onRequestJoin = ::withBluetooth,
            qrCodeContent = { qrText -> RoomCode(qrText) },
            scannerContent = { onScanned ->
                Scanner(
                    active = state.stage == LobbyStage.JOIN_SCANNING,
                    onCode = onScanned,
                ) { state.fail(strings.lobbyCameraOpenFailed) }
            },
            failedSecondaryAction = if (bluetoothDenied) {
                { TextLink(text = strings.commonOpenSettings, onClick = IosCameraAccess::openSettings) }
            } else {
                null
            },
        )
    }
}

/** [active]：切走的过场动画里还会画一会儿，那时相机要先关。 */
@Composable
private fun Scanner(active: Boolean, onCode: (String) -> Unit, onFailure: () -> Unit) {
    var granted by remember { mutableStateOf<Boolean?>(null) }
    IosQrCamera.RequestPermission { granted = it }
    if (granted == false) {
        Text(
            IosStrings.current.cameraPermissionSettings,
            style = DzhzTheme.type.small,
            color = DzhzTheme.colors.muted,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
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
    when {
        text != null && matrix == null -> Text(
            IosStrings.current.lobbyQrFailed,
            style = DzhzTheme.type.small,
            color = DzhzTheme.colors.danger,
            textAlign = TextAlign.Center,
        )
        matrix != null -> CodePlate(text) {
            CodeMatrixView(
                matrix = matrix,
                quietZoneModules = 1,
                modifier = Modifier.size(220.dp).semantics { contentDescription = IosStrings.current.lobbyQrDesc },
            )
        }
        else -> Box(Modifier.size(256.dp), Alignment.Center) {
            LoadingState(message = null, compact = true)
        }
    }
}
