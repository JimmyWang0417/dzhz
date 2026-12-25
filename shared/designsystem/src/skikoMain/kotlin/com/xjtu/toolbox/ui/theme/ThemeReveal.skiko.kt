package com.xjtu.toolbox.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.draw
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import org.jetbrains.skia.PictureRecorder

/** 录自己的画面：整个窗口画在同一块画布上，录下来的就是全部。 */
@Composable
internal actual fun rememberScreenCapture(): (suspend (Rect) -> ImageBitmap?)? = null

/** Skia 收录制时会把里面的图层一起拍成快照；直接录进 Compose 的图层只存引用，旧画面会跟着新主题变。 */
internal actual fun DrawScope.recordFrozen(layer: GraphicsLayer, block: DrawScope.() -> Unit) {
    val recorder = PictureRecorder()
    val canvas = recorder.beginRecording(0f, 0f, size.width, size.height)
    draw(this, layoutDirection, canvas.asComposeCanvas(), size) { block() }
    val picture = recorder.finishRecordingAsPicture()
    recorder.close()
    layer.record { drawIntoCanvas { it.nativeCanvas.drawPicture(picture) } }
}
