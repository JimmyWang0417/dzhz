package com.xjtu.toolbox.calendar

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.xjtu.toolbox.lms.LmsDownloadStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 解码成显示用位图。原图约 4600×2000，全尺寸解码要 30 多 MB，
 * 这里压到最长边两千多像素（放大到 3 倍仍然清楚），下载保存的仍是原图。
 */
fun decodeCalendarBitmap(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val sample = SchoolCalendarImages.previewSample(maxOf(bounds.outWidth, bounds.outHeight))
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
}

/** 校历屏的原图槽（平台能力）—— 委托给 `:feature:schedule` 的 [SchoolCalendarImageSlot]。 */
@Composable
fun AppSchoolCalendarImage(selectedYear: String?) {
    val context = LocalContext.current
    val source = remember(context) {
        val api = SchoolCalendarImageApi(context)
        object : CalendarImageSource {
            override suspend fun refresh() = withContext(Dispatchers.IO) { api.refreshImages() }

            override suspend fun load(image: SchoolCalendarImage) = withContext(Dispatchers.IO) {
                val local = api.isCached(image)
                val bytes = api.getImageBytes(image)
                decodeCalendarBitmap(bytes)?.let { bitmap ->
                    LoadedCalendarImage(image, bytes, bitmap.asImageBitmap(), fromDisk = local)
                }
            }
        }
    }
    SchoolCalendarImageSlot(selectedYear, source) { image, bytes ->
        val uri = withContext(Dispatchers.IO) {
            LmsDownloadStore.saveBytes(context, image.fileName, image.mimeType, bytes, LmsDownloadStore.CATEGORY_OTHER)
        }
        if (uri != null) CalendarImageSaveResult.Saved else CalendarImageSaveResult.Failed
    }
}
