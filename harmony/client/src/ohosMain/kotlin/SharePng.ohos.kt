package com.xjtu.toolbox.harmony

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import com.xjtu.toolbox.card.mealReportShareExport
import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.impl.use

@Serializable
private data class PngShare(val name: String, val title: String)

internal suspend fun sharePng(
    bitmap: ImageBitmap,
    name: String,
    title: String,
    isCurrent: () -> Boolean,
) {
    presentPng(bitmap, name, title, isCurrent, album = false)
}

internal suspend fun savePngToAlbum(bitmap: ImageBitmap, name: String, isCurrent: () -> Boolean): Boolean =
    presentPng(bitmap, name, "", isCurrent, album = true)

private suspend fun presentPng(
    bitmap: ImageBitmap, name: String, title: String, isCurrent: () -> Boolean, album: Boolean,
): Boolean {
    if (!isCurrent()) return false
    val bytes = withContext(Dispatchers.Default) {
        Image.makeFromBitmap(bitmap.asSkiaBitmap()).use { image ->
            checkNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
        }
    }
    if (!isCurrent()) return false
    return withStagedExport(bytes) { token ->
        val op = if (album) "savePng" else "sharePng"
        val result = Host.call(op, token, AppJson.encodeToString(PngShare(name, title)),
            enqueueWith = { start -> if (isCurrent()) start() })
        isCurrent() && (!album || result == "ok")
    }
}

internal fun harmonyMealReportExport(isCurrent: () -> Boolean) = mealReportShareExport { image, name, title ->
    try {
        sharePng(image, name, title, isCurrent)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        if (isCurrent()) Host.notify("图片没存下来，再试一次")
    }
}
