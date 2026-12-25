package com.xjtu.toolbox.schedule

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ScheduleWallpaperEditor(courses: List<CourseItem>, week: Int, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val metrics = context.resources.displayMetrics
    val height = context.getSystemService(android.view.WindowManager::class.java)?.maximumWindowMetrics?.bounds?.height()
        ?: metrics.heightPixels
    ScheduleWallpaperEditor(
        courses,
        week,
        onDismiss,
        IntSize(metrics.widthPixels, height),
        saveImage = { image, name ->
            withContext(Dispatchers.IO) { check(AndroidWallpaper.save(context, image.asAndroidBitmap(), name)) }
            true
        },
        setWallpaper = { image, lock ->
            withContext(Dispatchers.IO) { check(AndroidWallpaper.apply(context, image.asAndroidBitmap(), lock)) }
            true
        },
    )
}
