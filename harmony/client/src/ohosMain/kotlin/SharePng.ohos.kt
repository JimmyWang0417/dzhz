package com.xjtu.toolbox.harmony

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import com.xjtu.toolbox.card.mealReportShareExport
import com.xjtu.toolbox.platform.AlbumHandoff
import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.impl.use

@Serializable
private data class PngShare(val name: String, val title: String, val viewAfterSave: Boolean)

internal suspend fun sharePng(
    bitmap: ImageBitmap,
    name: String,
    title: String,
    isCurrent: () -> Boolean,
) {
    presentPng(bitmap, name, title, isCurrent, album = false)
}

internal suspend fun savePngToAlbum(bitmap: ImageBitmap, name: String, isCurrent: () -> Boolean): Boolean =
    presentPng(bitmap, name, "", isCurrent, album = true) == AlbumHandoff.SAVED

internal suspend fun saveAndViewPng(bitmap: ImageBitmap, name: String, isCurrent: () -> Boolean): AlbumHandoff =
    presentPng(bitmap, name, "", isCurrent, album = true, viewAfterSave = true)

private suspend fun presentPng(
    bitmap: ImageBitmap, name: String, title: String, isCurrent: () -> Boolean, album: Boolean,
    viewAfterSave: Boolean = false,
): AlbumHandoff {
    if (!isCurrent()) return AlbumHandoff.CANCELLED
    val bytes = withContext(Dispatchers.Default) {
        Image.makeFromBitmap(bitmap.asSkiaBitmap()).use { image ->
            checkNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
        }
    }
    if (!isCurrent()) return AlbumHandoff.CANCELLED
    return withStagedExport(bytes) { token ->
        val op = if (album) "savePng" else "sharePng"
        val result = Host.call(op, token, AppJson.encodeToString(PngShare(name, title, viewAfterSave)),
            enqueueWith = { start -> if (isCurrent()) start() })
        when {
            !isCurrent() || !album || result.isEmpty() -> AlbumHandoff.CANCELLED
            result == "ok" -> AlbumHandoff.SAVED
            result == "opened" && viewAfterSave -> AlbumHandoff.VIEWER_OPENED
            else -> error("无法确认图片保存结果")
        }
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
