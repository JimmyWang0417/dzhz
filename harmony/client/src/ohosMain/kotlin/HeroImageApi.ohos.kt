package com.xjtu.toolbox.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import com.xjtu.toolbox.harmony.HostError
import com.xjtu.toolbox.harmony.pickSystemPhotos
import com.xjtu.toolbox.platform.showBriefMessage
import kotlinx.coroutines.launch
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
                val bytes = try {
                    pickSystemPhotos(1).singleOrNull()
                } catch (e: HostError) {
                    showBriefMessage(e.message ?: "无法读取所选图片")
                    return@launch
                }
                if (bytes != null) latest.value(bytes)
            }
        }
    }
}

actual fun encodeHeroImage(bitmap: ImageBitmap): ByteArray? = runCatching {
    Image.makeFromBitmap(bitmap.asSkiaBitmap()).use { image ->
        image.encodeToData(EncodedImageFormat.WEBP, 86)?.use { it.bytes }
    }
}.getOrNull()
