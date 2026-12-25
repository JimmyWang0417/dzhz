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
import androidx.compose.runtime.DisposableEffect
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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Camera and picker results belong to one uninterrupted visit to the page. */
internal class MobileMatchScanner(
    private val current: () -> Boolean,
    private val camera: suspend () -> MatchScanOutcome,
    private val image: suspend () -> MatchScanOutcome,
) : MatchScanner {
    private val busy = Mutex()
    private var visit = 0L

    fun invalidate() { visit++ }

    override suspend fun scan() = read(camera)
    override suspend fun fromImage() = read(image)

    private suspend fun read(action: suspend () -> MatchScanOutcome): MatchScanOutcome {
        currentCoroutineContext().ensureActive()
        if (!current() || !busy.tryLock()) return MatchScanOutcome()
        val started = visit
        try {
            val result = action()
            currentCoroutineContext().ensureActive()
            return if (visit == started && current()) result else MatchScanOutcome()
        } finally {
            busy.unlock()
        }
    }
}

@Composable
fun MobileMatchScreen(
    host: MatchHost,
    camera: QrCamera,
    onBack: () -> Unit,
    pickCodeFromImage: suspend () -> MatchScanOutcome,
    isCurrent: () -> Boolean,
) {
    var scanning by remember(host) { mutableStateOf<CompletableDeferred<MatchScanOutcome>?>(null) }
    val pickImage by rememberUpdatedState(pickCodeFromImage)
    val owner by rememberUpdatedState(isCurrent)
    val page = LocalPageVisible.current
    val visible = page.value
    val scanner = remember(host, page) {
        MobileMatchScanner(
            current = { page.value && owner() },
            camera = {
                val waiter = CompletableDeferred<MatchScanOutcome>()
                scanning = waiter
                try {
                    waiter.await()
                } finally {
                    if (scanning === waiter) scanning = null
                }
            },
            image = { pickImage() },
        )
    }
    DisposableEffect(scanner, visible) {
        onDispose {
            scanner.invalidate()
            scanning?.complete(MatchScanOutcome())
        }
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
