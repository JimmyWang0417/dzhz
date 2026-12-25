package com.xjtu.toolbox.game.net

import com.xjtu.toolbox.qrlogin.QrCamera
import com.xjtu.toolbox.platform.BleGatt
import com.xjtu.toolbox.platform.CodeMatrix
import com.xjtu.toolbox.platform.qrCodeModules
import com.xjtu.toolbox.ui.components.CodeMatrixView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.xjtu.toolbox.ui.components.LocalPageVisible
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

class MobileOnlineLobby(
    ble: BleGatt,
    private val camera: QrCamera,
    private val permission: @Composable ((Boolean) -> Unit) -> Unit,
    nearLink: BleGatt? = null,
) : OnlineLobby {
    override val host: OnlineLobbyHost = MobileBleLobbyHost(ble, nearLink?.let { radio -> { radio } })

    @Composable
    override fun Content(
        state: OnlineLobbyState,
        kind: GameKind,
        ruleParam: String?,
        onSessionReady: (session: OnlineGameSession, amHost: Boolean, hostFirst: Boolean, ruleParam: String?) -> Unit,
        onCancel: () -> Unit,
        hostOptions: (@Composable () -> Unit)?,
    ) {
        var request by remember { mutableStateOf<(() -> Unit)?>(null) }
        val visible = LocalPageVisible.current
        if (!visible.value) {
            LaunchedEffect(state) { request = null; state.reset() }
            return
        }
        if (request != null) permission { granted ->
            val action = request
            request = null
            if (action != null && visible.value && state.stage == LobbyStage.CHOOSE) {
                if (granted) action() else state.fail(host.hostFailureReason())
            }
        }
        OnlineLobbyContent(state, kind, ruleParam, onSessionReady, {
            request = null
            onCancel()
        }, camera, { if (request == null) request = it }, hostOptions)
    }
}

@Composable
private fun OnlineLobbyContent(
    state: OnlineLobbyState,
    kind: GameKind,
    /** 房主开房时的规则参数（围棋的路数等），加入方从房主的 hello 里拿，不看这个。 */
    ruleParam: String?,
    onSessionReady: (session: OnlineGameSession, amHost: Boolean, hostFirst: Boolean, ruleParam: String?) -> Unit,
    onCancel: () -> Unit,
    camera: QrCamera,
    withBlePermission: (() -> Unit) -> Unit,
    /** 房主开房前可选的规则（比如围棋路数），画在「创建房间」上面。 */
    hostOptions: (@Composable () -> Unit)? = null,
) {
    var cameraGranted by remember(state.stage) { mutableStateOf<Boolean?>(null) }
    if (state.stage == LobbyStage.JOIN_SCANNING && cameraGranted == null) {
        camera.RequestPermission { cameraGranted = it }
    }

    fun startHost() {
        state.startHost(kind, ruleParam) { session, hostFirst, rule ->
            onSessionReady(session, true, hostFirst, rule)
        }
    }

    fun startJoinWith(scanned: String) {
        state.startJoinWith(scanned, kind) { session, hostFirst, rule ->
            onSessionReady(session, false, hostFirst, rule)
        }
    }

    val cancel = { state.reset(); onCancel() }

    // 开房 → 等人 → 扫码 → 出错几个阶段之间淡入淡出，不硬切
    com.xjtu.toolbox.ui.components.AppSwitchContent(state.stage, Modifier.fillMaxSize(), label = "lobbyStage") { stage ->
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        when (stage) {
            LobbyStage.CHOOSE -> {
                Text("联机对战", style = MiuixTheme.textStyles.title3)
                Spacer12()
                Text(
                    "跟朋友各拿一台手机，蓝牙直连对弈，不用联网，也不改你手机的网络设置。",
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    textAlign = TextAlign.Center,
                )
                Spacer12()
                // 开房的人定规则：先后手、以及各棋自己的参数（围棋路数）
                LobbyOptionRow("先后手") {
                    com.xjtu.toolbox.ui.components.AppSegmentedTabs(
                        tabs = listOf("我先走", "对方先走"),
                        selectedTabIndex = if (state.hostFirst) 0 else 1,
                        onTabSelected = { state.hostFirst = it == 0 },
                        compact = true,
                    )
                }
                hostOptions?.let {
                    Box(Modifier.height(8.dp))
                    it()
                }
                Spacer12()
                Button(onClick = { withBlePermission(::startHost) }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColorsPrimary()) {
                    Text("创建房间（我显示二维码）", color = MiuixTheme.colorScheme.onPrimary)
                }
                Spacer(8.dp)
                Button(onClick = { withBlePermission { state.beginScanning() } }, modifier = Modifier.fillMaxWidth(), colors = com.xjtu.toolbox.ui.components.appTonalButtonColors()) {
                    Text("加入房间（我扫对方的码）")
                }
                Spacer(8.dp)
                Text(
                    "规则由开房的一方决定，加入方自动跟随。",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    textAlign = TextAlign.Center,
                )
            }

            LobbyStage.HOST_WAITING -> {
                HostQrCard(state.qrText)
                Spacer12()
                LinearProgressIndicator(Modifier.width(120.dp))
                Spacer(8.dp)
                Text(state.statusText, style = MiuixTheme.textStyles.body2, textAlign = TextAlign.Center)
                Spacer12()
                com.xjtu.toolbox.ui.components.TextLink(text = "取消等待", onClick = cancel)
            }

            LobbyStage.JOIN_SCANNING -> {
                Text("扫房主的二维码", style = MiuixTheme.textStyles.title3)
                Spacer12()
                if (cameraGranted == true && state.stage == LobbyStage.JOIN_SCANNING) {
                    Box(
                        Modifier.fillMaxWidth().height(320.dp).clip(RoundedCornerShape(12.dp)).background(Color.Black),
                    ) {
                        camera.Preview(Modifier.fillMaxSize(), ::startJoinWith) { state.fail("无法使用相机") }
                    }
                } else {
                    Text(
                        "需要相机权限才能扫码，请在弹出的授权里允许。",
                        style = MiuixTheme.textStyles.body2,
                        textAlign = TextAlign.Center,
                    )
                }
                Spacer12()
                com.xjtu.toolbox.ui.components.TextLink(text = "取消", onClick = cancel)
            }

            LobbyStage.JOIN_CONNECTING -> {
                LinearProgressIndicator(Modifier.width(120.dp))
                Spacer(8.dp)
                Text(state.statusText, style = MiuixTheme.textStyles.body2, textAlign = TextAlign.Center)
                Spacer12()
                com.xjtu.toolbox.ui.components.TextLink(text = "取消", onClick = cancel)
            }

            LobbyStage.FAILED -> {
                Text("没能连上", style = MiuixTheme.textStyles.title3, color = MiuixTheme.colorScheme.error)
                Spacer12()
                Text(state.failReason, style = MiuixTheme.textStyles.body2, textAlign = TextAlign.Center)
                Spacer12()
                Button(onClick = { state.reset() }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColorsPrimary()) {
                    Text("重试", color = MiuixTheme.colorScheme.onPrimary)
                }
                Spacer(8.dp)
                com.xjtu.toolbox.ui.components.TextLink(text = "返回", onClick = cancel)
            }
        }
    }
    }
}


@Composable
private fun HostQrCard(qrText: String?) {
    var bitmap by remember(qrText) { mutableStateOf<CodeMatrix?>(null) }
    var failed by remember(qrText) { mutableStateOf(false) }
    LaunchedEffect(qrText) {
        val text = qrText ?: return@LaunchedEffect
        val bmp = withContext(Dispatchers.Default) { qrCodeModules(text) }
        if (bmp == null) failed = true else bitmap = bmp
    }
    when {
        failed -> Text(
            "二维码生成失败，稍后再试。",
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.error,
            textAlign = TextAlign.Center,
        )
        bitmap != null -> CodeMatrixView(
            bitmap!!, quietZoneModules = 4,
            modifier = Modifier.size(232.dp).semantics { contentDescription = "联机对局二维码" }.clip(RoundedCornerShape(12.dp)).background(Color.White).padding(10.dp),
        )
        else -> Box(Modifier.size(232.dp), contentAlignment = Alignment.Center) {
            LinearProgressIndicator(Modifier.width(80.dp))
        }
    }
}

@Composable
private fun Spacer12() = Spacer(12.dp)

@Composable
private fun Spacer(height: androidx.compose.ui.unit.Dp) {
    Box(Modifier.height(height))
}
