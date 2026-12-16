package com.xjtu.toolbox.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import com.xjtu.toolbox.harmony.Host
import com.xjtu.toolbox.harmony.HostError
import com.xjtu.toolbox.platform.showBriefMessage
import kotlin.io.encoding.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.impl.use

@Composable
actual fun rememberHeroImagePicker(onPicked: (ByteArray) -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    val latest = rememberUpdatedState(onPicked)
    return remember(scope) {
        {
            scope.launch {
                val encoded = try {
                    Host.call("pickImage", "")
                } catch (e: HostError) {
                    if (!e.message.orEmpty().startsWith("已取消")) showBriefMessage("无法读取所选图片")
                    return@launch
                }
                if (encoded.isEmpty()) return@launch
                val bytes = withContext(Dispatchers.Default) {
                    runCatching { Base64.decode(encoded) }.getOrNull()
                }
                if (bytes == null) showBriefMessage("图片格式错误") else latest.value(bytes)
            }
        }
    }
}

actual fun encodeHeroImage(bitmap: ImageBitmap): ByteArray? = runCatching {
    Image.makeFromBitmap(bitmap.asSkiaBitmap()).use { image ->
        image.encodeToData(EncodedImageFormat.WEBP, 86)?.use { it.bytes }
    }
}.getOrNull()
