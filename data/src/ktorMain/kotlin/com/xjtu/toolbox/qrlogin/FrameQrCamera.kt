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
import com.xjtu.toolbox.platform.PermissionResult
import com.xjtu.toolbox.platform.SystemPermission
import io.github.dzhz.ui.page.LocalPageVisible
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.time.TimeSource

/** For providers that expose preview frames instead of a platform view. Frames stay in memory. */
class FrameQrCamera(
    private val request: suspend () -> Boolean,
    private val capture: suspend (suspend (ImageBitmap) -> Boolean) -> Unit,
) : QrCamera {
    // 桥接只提供异步授权结果。每次打开页面都向系统核实，不在进程里沿用旧授权。
    override val permission = object : SystemPermission {
        override fun granted() = false

        @Composable
        override fun rememberRequest(): suspend () -> PermissionResult {
            val visible = LocalPageVisible.current
            return {
                androidx.compose.runtime.snapshotFlow { visible.value }.first { it }
                val allowed = try {
                    request()
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    false
                }
                currentCoroutineContext().ensureActive()
                if (allowed && visible.value) PermissionResult.Granted else PermissionResult.Denied
            }
        }

        // 桥接不能区分永久拒绝，不返回 Blocked，页面提供再次申请。
        override fun openSettings() = Unit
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
                val reader = QrFrameDecoder.FrameReader()
                try {
                    capture { bitmap ->
                        currentCoroutineContext().ensureActive()
                        if (!active()) return@capture true
                        val now = clock.elapsedNow().inWholeMilliseconds
                        val repair = now >= nextRepair
                        if (repair) nextRepair = now + QrFrameDecoder.REPAIR_INTERVAL_MS
                        // 读像素完成后再把这帧交给 Compose，避免渲染和取色并发访问同一张图。
                        val text = withContext(Dispatchers.Default) {
                            reader.read(bitmap.width, bitmap.height, repair) { bitmap.readPixels(it) }
                        }
                        currentCoroutineContext().ensureActive()
                        if (!active()) return@capture true
                        frame = bitmap
                        if (text != null) decoded(text)
                        // 扫到的内容可能不适用于当前入口。退出预览由页面或生命周期决定。
                        !active()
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

/** 单独嵌入的扫描器不拥有整页权限提示，仅需本次申请的结果。 */
@Composable
internal fun QrCamera.RequestPermission(result: (Boolean) -> Unit) {
    val request by rememberUpdatedState(permission.rememberRequest())
    val reply by rememberUpdatedState(result)
    LaunchedEffect(permission) { reply(request() == PermissionResult.Granted) }
}
