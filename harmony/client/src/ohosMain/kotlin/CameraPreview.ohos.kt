@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class, kotlinx.cinterop.ExperimentalForeignApi::class)

package com.xjtu.toolbox.harmony

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.xjtu.toolbox.qrlogin.FrameQrCamera
import kotlinx.cinterop.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.impl.use

// Both the N-API callback and the owner run on the UI thread. Never queue camera bytes in Host.
private class PreviewFrame(val width: Int, val height: Int, val bytes: ByteArray)
private class PreviewOwner(val token: Int) {
    val slot = FrameSlot()
    val frames = Channel<PreviewFrame>(1)
}
private var nextCameraToken = 0
private var cameraOwner: PreviewOwner? = null

@CName("DzhzCameraFrame")
fun cameraFrame(token: Int, width: Int, height: Int, pixels: CPointer<ByteVar>?) = atNativeBoundary(Unit) {
    val owner = cameraOwner ?: return@atNativeBoundary
    if (owner.token != token || pixels == null || width <= 0 || height <= 0 ||
        width.toLong() * height > 1920 * 1080) return@atNativeBoundary
    owner.slot.offer {
        owner.frames.trySend(PreviewFrame(width, height, pixels.readBytes(width * height * 4))).isSuccess
    }
}

private suspend fun cameraFrames(deliver: suspend (ImageBitmap) -> Boolean) = withContext(Dispatchers.Main) {
    val owner = PreviewOwner(++nextCameraToken)
    cameraOwner?.frames?.cancel()
    cameraOwner = owner
    val stream = launch {
        try {
            Host.call("cameraStream", owner.token.toString())
        } catch (_: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            error("Camera preview timed out")
        } finally {
            owner.frames.close()
        }
    }
    try {
        for (frame in owner.frames) {
            owner.slot.consumed()
            if (owner !== cameraOwner) break
            val info = ImageInfo(frame.width, frame.height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)
            val bitmap = Image.makeRaster(info, frame.bytes, frame.width * 4).use { it.toComposeImageBitmap() }
            if (deliver(bitmap)) break
        }
    } finally {
        if (owner === cameraOwner) cameraOwner = null
        owner.frames.cancel()
        stream.cancel()
    }
}

internal val phoneQrCamera = FrameQrCamera(
    request = { Host.call("cameraPermission", "") == "granted" },
    capture = ::cameraFrames,
)
