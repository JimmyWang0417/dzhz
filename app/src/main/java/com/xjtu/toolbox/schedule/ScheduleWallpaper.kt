package com.xjtu.toolbox.schedule

import android.app.WallpaperManager
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Environment
import android.provider.MediaStore

internal object AndroidWallpaper {
    /** 设成锁屏（[lock]）或桌面壁纸。 */
    fun apply(context: Context, bitmap: Bitmap, lock: Boolean): Boolean = runCatching {
        val flag = if (lock) WallpaperManager.FLAG_LOCK else WallpaperManager.FLAG_SYSTEM
        WallpaperManager.getInstance(context).setBitmap(bitmap, null, true, flag)
    }.isSuccess

    /** 存进相册「Pictures/XJTU Toolbox」。 */
    fun save(context: Context, bitmap: Bitmap, name: String): Boolean = runCatching {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/XJTU Toolbox")
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("insert failed")
        try {
            resolver.openOutputStream(uri)?.use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                ?: error("open failed")
        } catch (failure: Exception) {
            resolver.delete(uri, null, null)
            throw failure
        }
    }.isSuccess
}
