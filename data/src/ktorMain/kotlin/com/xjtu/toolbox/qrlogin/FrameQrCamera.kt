package com.xjtu.toolbox.qrlogin

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.dzhz.ui.page.LocalPageVisible
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.time.TimeSource

/** For providers that expose preview frames instead of a platform view. Frames stay in memory. */
class FrameQrCamera(
    private val request: suspend () -> Boolean,
    private val capture: suspend (suspend (ImageBitmap) -> Boolean) -> Unit,
) : QrCamera {
    @Composable
    override fun RequestPermission(result: (Boolean) -> Unit) {
        val visible = LocalPageVisible.current
        val reply by rememberUpdatedState(result)
        if (visible.value) LaunchedEffect(this) {
            val granted = try {
                request()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                false
            }
            ensureActive()
            if (visible.value) reply(granted)
        }
    }

    @Composable
    override fun Preview(modifier: Modifier, onResult: (String) -> Unit, onFailure: () -> Unit) {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val visible = LocalPageVisible.current
        if (!visible.value) return
        var frame by remember { mutableStateOf<ImageBitmap?>(null) }
        val decoded by rememberUpdatedState(onResult)
        val failed by rememberUpdatedState(onFailure)
        LaunchedEffect(this, lifecycle, visible) {
            fun active() = visible.value && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                val clock = TimeSource.Monotonic.markNow()
                var nextRepair = 0L
                try {
                    capture { bitmap ->
                        currentCoroutineContext().ensureActive()
                        if (!active()) return@capture true
                        frame = bitmap
                        val now = clock.elapsedNow().inWholeMilliseconds
                        val repair = now >= nextRepair
                        if (repair) nextRepair = now + QrFrameDecoder.REPAIR_INTERVAL_MS
                        val text = withContext(Dispatchers.Default) {
                            val pixels = IntArray(bitmap.width * bitmap.height)
                            bitmap.readPixels(pixels)
                            QrFrameDecoder.decodeArgb(pixels, bitmap.width, bitmap.height, repair)
                        }
                        currentCoroutineContext().ensureActive()
                        if (text != null && active()) decoded(text)
                        text != null || !active()
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    if (active()) failed()
                } finally {
                    frame = null
                }
            }
        }
        frame?.let { Image(it, null, modifier, contentScale = ContentScale.Crop) }
    }
}
