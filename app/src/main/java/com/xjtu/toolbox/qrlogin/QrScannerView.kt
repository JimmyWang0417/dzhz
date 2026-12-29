package com.xjtu.toolbox.qrlogin

import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.Executors
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicReference
import com.xjtu.toolbox.app.l10n.AppStrings

/** 解码在线程池，销毁与最终交付都在主线程。已排队的结果在交付前仍可撤销。 */
internal class QrScanDelivery {
    private enum class State { SCANNING, QUEUED, CLOSED }
    private val state = AtomicReference(State.SCANNING)

    val scanning get() = state.get() == State.SCANNING

    fun deliver(main: Executor, callback: () -> Unit) {
        if (!state.compareAndSet(State.SCANNING, State.QUEUED)) return
        main.execute {
            if (state.compareAndSet(State.QUEUED, State.CLOSED)) callback()
        }
    }

    fun close() = state.set(State.CLOSED)
}

/**
 * 相机取景 + 实时二维码解码的 Compose 组件。
 *
 * CameraX 拿 YUV 帧（`ImageAnalysis`），[QrFrameDecoder] 离线解码（zxing，定位块破损时会补一个再解）。
 * [QrScanDelivery] 只交付第一个结果，退出取景后不再回调 [onResult]。
 */
@Composable
fun QrScannerView(
    modifier: Modifier = Modifier,
    onResult: (String) -> Unit,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val delivery = remember { QrScanDelivery() }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val cameraProviderRef = remember { AtomicReference<ProcessCameraProvider?>(null) }
    // 补定位块比常规解码贵（几十毫秒），每 300ms 最多试一次；常规解码每帧都跑
    val lastRepairAt = remember { java.util.concurrent.atomic.AtomicLong(0L) }

    DisposableEffect(Unit) {
        onDispose {
            delivery.close()
            cameraProviderRef.get()?.unbindAll()
            analysisExecutor.shutdown()
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val previewView = PreviewView(ctx).apply {
                // SurfaceView 会打穿 Compose 层级（取景跑到底栏/标题下面）。TextureView 跟普通 View 同层。
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                scaleType = PreviewView.ScaleType.FILL_CENTER
            }
            val providerFuture = ProcessCameraProvider.getInstance(ctx)
            providerFuture.addListener({
                if (!delivery.scanning || !previewView.isAttachedToWindow) return@addListener
                // 相机被策略禁用、相机服务异常时这里会抛，主线程回调里没人接就整个 App 退出
                val provider = runCatching { providerFuture.get() }.getOrElse {
                    android.util.Log.w("QrScanner", "相机初始化失败", it) // l10n-ignore
                    com.xjtu.toolbox.platform.showBriefMessage(AppStrings.current.qrCameraOpenFailed)
                    return@addListener
                }
                cameraProviderRef.set(provider)
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    // 不设分辨率的话 CameraX 默认给 640x480。一千多字的分享码
                    // 是 27 版（125x125 模块），在 480px 取景里每格不到 2.5px，
                    // 怎么对都扫不出来。要到 1080p 后约 5px/模块，才稳。
                    // CLOSEST_HIGHER_THEN_LOWER：没有 1080p 的机器先往上找，实在没有再往下。
                    .setResolutionSelector(
                        ResolutionSelector.Builder()
                            .setResolutionStrategy(
                                ResolutionStrategy(
                                    Size(1920, 1080),
                                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                                )
                            )
                            .build()
                    )
                    .build()
                analysis.setAnalyzer(analysisExecutor) { proxy ->
                    if (!delivery.scanning) {
                        proxy.close()
                        return@setAnalyzer
                    }
                    val now = android.os.SystemClock.elapsedRealtime()
                    val repair = now - lastRepairAt.get() >= REPAIR_INTERVAL_MS
                    if (repair) lastRepairAt.set(now)
                    val text = decodeQr(proxy, repair)
                    proxy.close()
                    if (text != null) {
                        delivery.deliver(ContextCompat.getMainExecutor(ctx)) { onResult(text) }
                    }
                }
                runCatching {
                    provider.unbindAll()
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        analysis,
                    )
                }
            }, ContextCompat.getMainExecutor(ctx))
            previewView
        },
    )
}

/**
 * 解 [proxy] 的 Y 平面。按 rowStride 读：1080p 下很多机型每行末尾有填充字节，
 * 以前按 width 当行宽读，整幅图逐行错位，能扫出来全凭运气。
 */
private fun decodeQr(proxy: ImageProxy, repair: Boolean): String? {
    val plane = proxy.planes.firstOrNull() ?: return null
    val buffer = plane.buffer
    val data = ByteArray(buffer.remaining()).also { buffer.get(it) }
    return runCatching {
        QrFrameDecoder.decode(data, plane.rowStride, proxy.width, proxy.height, repair)
    }.getOrNull()
}

private const val REPAIR_INTERVAL_MS = 300L
