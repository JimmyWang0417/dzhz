package com.xjtu.toolbox.game.net

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.xjtu.toolbox.app.l10n.AppStrings
import com.xjtu.toolbox.qrlogin.QrScannerView
import com.xjtu.toolbox.ui.l10n.CommonStrings
import com.xjtu.toolbox.util.QrBitmap
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.media.CodePlate
import io.github.dzhz.ui.theme.DzhzTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 给 NavHost 用的便利函数：把当前 Context 装进 [AppOnlineLobby] 并记住它。 */
@Composable
fun rememberAppOnlineLobby(): OnlineLobby {
    val context = LocalContext.current
    return remember(context) { AppOnlineLobby(context) }
}

/**
 * 联机入口的 **Android 实现**：一个蓝牙 [OnlineLobbyHost] + 原样的 Android 大厅能力适配。
 *
 * 界面与阶段切换统一委托给 `:feature:game` 的 [SharedOnlineLobbyContent]；
 * 这里只保留 Android 专属的三样东西：运行时权限弹窗、`QrScannerView` 与 `Bitmap` 二维码。
 *
 * Web 端传 `null`：浏览器没有 BLE，联机入口整个不出现（不是做一个假大厅）。
 */
class AppOnlineLobby(private val context: Context) : OnlineLobby {
    override val host: OnlineLobbyHost = BleOnlineLobbyHost(context)

    @Composable
    override fun Content(
        state: OnlineLobbyState,
        kind: GameKind,
        ruleParam: String?,
        onSessionReady: (session: OnlineGameSession, amHost: Boolean, hostFirst: Boolean, ruleParam: String?) -> Unit,
        onCancel: () -> Unit,
        hostOptions: (@Composable () -> Unit)?,
    ) {
        OnlineLobbyContent(
            state = state,
            kind = kind,
            ruleParam = ruleParam,
            onSessionReady = onSessionReady,
            onCancel = onCancel,
            hostOptions = hostOptions,
        )
    }
}

/**
 * 三种棋共用的联机入口 UI：薄适配层，委托 [SharedOnlineLobbyContent] 绘制界面，
 * 只在 Android 侧处理蓝牙/相机运行时权限、`QrScannerView` 与 `QrBitmap`。
 */
@Composable
fun OnlineLobbyContent(
    state: OnlineLobbyState,
    kind: GameKind,
    /** 房主开房时的规则参数（围棋的路数等），加入方从房主的 hello 里拿，不看这个。 */
    ruleParam: String?,
    onSessionReady: (session: OnlineGameSession, amHost: Boolean, hostFirst: Boolean, ruleParam: String?) -> Unit,
    onCancel: () -> Unit,
    /** 房主开房前可选的规则（比如围棋路数），画在「创建房间」上面。 */
    hostOptions: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    val strings = AppStrings.current
    val commonStrings = CommonStrings.current

    // 蓝牙三件套权限一起要，只在点了「创建 / 加入」之后才申请，单机、同屏双人碰不到。
    // **授权结果回来之后**才真正开房 / 进扫码，免得开房那一刻权限还没给。
    var afterPermission by remember { mutableStateOf<(() -> Unit)?>(null) }
    val blePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        afterPermission?.invoke()
        afterPermission = null
    }

    fun withBlePermission(action: () -> Unit) {
        if (OnlinePermissions.hasAllBlePermissions(context)) {
            action()
        } else {
            afterPermission = action
            blePermissionLauncher.launch(OnlinePermissions.BLE_PERMISSIONS)
        }
    }

    // 扫码加入要用相机，跟扫码登录/匹配交友那两处一样就地要权限，不跳系统设置再跳回来。
    var cameraGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { cameraGranted = it }

    val copy = OnlineLobbyCopy(
        title = strings.gameOnlineTitle,
        intro = strings.gameOnlineIntro,
        turnOrder = strings.gameOnlineTurnOrder,
        iGoFirst = strings.gameOnlineIGoFirst,
        opponentFirst = strings.gameOnlineOpponentFirst,
        createRoom = strings.gameOnlineCreateRoom,
        createRoomDesc = strings.gameOnlineCreateRoomDesc,
        joinRoom = strings.gameOnlineJoinRoom,
        joinRoomDesc = strings.gameOnlineJoinRoomDesc,
        ruleNote = strings.gameOnlineRuleNote,
        cancelWait = strings.gameOnlineCancelWait,
        scanHost = strings.gameOnlineScanHost,
        cancel = commonStrings.cancel,
        back = commonStrings.back,
        connectFailed = strings.gameOnlineConnectFailed,
    )

    SharedOnlineLobbyContent(
        state = state,
        kind = kind,
        ruleParam = ruleParam,
        onSessionReady = onSessionReady,
        onCancel = onCancel,
        copy = copy,
        hostOptions = hostOptions,
        onRequestHost = { action -> withBlePermission(action) },
        onRequestJoin = { action -> withBlePermission(action) },
        qrCodeContent = { qrText -> HostQrCard(qrText) },
        scannerContent = { onScanned ->
            if (cameraGranted) {
                Box(
                    Modifier.fillMaxWidth().height(320.dp).clip(RoundedCornerShape(12.dp)).background(Color.Black),
                ) {
                    QrScannerView(Modifier.fillMaxSize(), onResult = onScanned)
                }
            } else {
                LaunchedEffect(Unit) { cameraPermissionLauncher.launch(Manifest.permission.CAMERA) }
                Text(
                    strings.gameOnlineNeedCamera,
                    style = DzhzTheme.type.small,
                    textAlign = TextAlign.Center,
                )
            }
        },
    )
}

@Composable
private fun HostQrCard(qrText: String?) {
    var bitmap by remember(qrText) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var failed by remember(qrText) { mutableStateOf(false) }
    LaunchedEffect(qrText) {
        val text = qrText ?: return@LaunchedEffect
        val bmp = withContext(Dispatchers.Default) { QrBitmap.generate(text, 640) }
        if (bmp == null) failed = true else bitmap = bmp
    }
    when {
        failed -> Text(
            AppStrings.current.gameOnlineQrFailed,
            style = DzhzTheme.type.small,
            color = DzhzTheme.colors.danger,
            textAlign = TextAlign.Center,
        )
        bitmap != null -> CodePlate(qrText) {
            Image(bitmap!!.asImageBitmap(), AppStrings.current.gameOnlineQrDesc, Modifier.size(220.dp))
        }
        else -> Box(Modifier.size(256.dp), Alignment.Center) { LoadingState(message = null, compact = true) }
    }
}
