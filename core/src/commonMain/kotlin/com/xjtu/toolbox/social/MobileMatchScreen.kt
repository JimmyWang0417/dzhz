package com.xjtu.toolbox.social

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.platform.BackHandler
import com.xjtu.toolbox.qrlogin.QrCamera
import com.xjtu.toolbox.ui.components.LocalPageVisible
import kotlinx.coroutines.CompletableDeferred
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun MobileMatchScreen(
    host: MatchHost,
    camera: QrCamera,
    onBack: () -> Unit,
    pickCodeFromImage: suspend () -> MatchScanOutcome,
) {
    var scanning by remember(host) { mutableStateOf<CompletableDeferred<MatchScanOutcome>?>(null) }
    val pickImage by rememberUpdatedState(pickCodeFromImage)
    val scanner = remember(host) {
        object : MatchScanner {
            override suspend fun scan(): MatchScanOutcome {
                if (scanning != null) return MatchScanOutcome()
                val waiter = CompletableDeferred<MatchScanOutcome>()
                scanning = waiter
                return try {
                    waiter.await()
                } finally {
                    if (scanning === waiter) scanning = null
                }
            }

            override suspend fun fromImage(): MatchScanOutcome = pickImage()
        }
    }

    val visible = LocalPageVisible.current.value
    LaunchedEffect(visible, scanning) {
        if (!visible) scanning?.complete(MatchScanOutcome())
    }
    MatchScreen(host = host, onBack = onBack, scanner = scanner)
    scanning?.takeIf { visible }?.let { waiter ->
        MatchCameraOverlay(
            camera = camera,
            onResult = { waiter.complete(MatchScanOutcome(code = it)) },
            onClose = { waiter.complete(MatchScanOutcome()) },
        )
    }
}

@Composable
private fun MatchCameraOverlay(camera: QrCamera, onResult: (String) -> Unit, onClose: () -> Unit) {
    var attempts by remember { mutableStateOf(0) }
    var granted by remember { mutableStateOf<Boolean?>(null) }
    var cameraFailed by remember { mutableStateOf(false) }
    if (granted == null || granted == false) {
        key(attempts) {
            camera.RequestPermission { granted = it }
        }
    }
    camera.NavigationAppearance(granted == true)
    BackHandler(onBack = onClose)
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (granted == true && !cameraFailed) {
            camera.Preview(Modifier.fillMaxSize(), onResult, onFailure = { cameraFailed = true })
        }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                when {
                    cameraFailed -> "相机无法打开"
                    granted == true -> "对准对方屏幕上的二维码"
                    else -> "得先允许用一下相机"
                },
                style = MiuixTheme.textStyles.body2,
                color = Color.White,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(12.dp))
            if (granted == false) {
                TextButton(
                    text = "允许使用相机", onClick = { attempts++ },
                    modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.textButtonColorsPrimary(),
                )
                Spacer(Modifier.height(8.dp))
            }
            TextButton(text = "取消", onClick = onClose, modifier = Modifier.fillMaxWidth())
        }
    }
}
