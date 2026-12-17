package com.xjtu.toolbox.calendar

import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.xjtu.toolbox.lms.LmsDownloadStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
                val sample = SchoolCalendarImages.previewSample(maxOf(bounds.outWidth, bounds.outHeight))
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.let { bitmap ->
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
