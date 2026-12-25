package com.xjtu.toolbox.ui.theme

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.platform.LocalView
import com.xjtu.toolbox.platform.findActivity
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlinx.coroutines.suspendCancellableCoroutine

/** 拷屏幕上真正显示的像素：嵌套的硬件图层和模糊离屏重录不可靠，拷屏幕最稳。窗口不在屏幕上时失败，返回 null。 */
@Composable
internal actual fun rememberScreenCapture(): (suspend (Rect) -> ImageBitmap?)? {
    val view = LocalView.current
    return remember(view) {
        capture@{ bounds ->
            val window = view.context.findActivity()?.window ?: return@capture null
            val source = android.graphics.Rect(
                bounds.left.roundToInt(), bounds.top.roundToInt(), bounds.right.roundToInt(), bounds.bottom.roundToInt(),
            )
            if (source.isEmpty) return@capture null
            val bitmap = runCatching { Bitmap.createBitmap(source.width(), source.height(), Bitmap.Config.ARGB_8888) }.getOrNull()
                ?: return@capture null
            val copied = suspendCancellableCoroutine { continuation ->
                // 窗口还没有画过、已经销毁时直接抛异常
                runCatching {
                    PixelCopy.request(window, source, bitmap, { result ->
                        if (continuation.isActive) continuation.resume(result == PixelCopy.SUCCESS)
                    }, Handler(Looper.getMainLooper()))
                }.onFailure { if (continuation.isActive) continuation.resume(false) }
            }
            if (copied) bitmap.asImageBitmap() else null
        }
    }
}

// 安卓拍的是屏幕，走不到这里；嵌套图层引用的是活的 RenderNode，定不住
internal actual fun DrawScope.recordFrozen(layer: GraphicsLayer, block: DrawScope.() -> Unit) = layer.record { block() }
