package com.xjtu.toolbox.ios

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import com.xjtu.toolbox.calendar.CalendarImageSource
import com.xjtu.toolbox.calendar.LoadedCalendarImage
import com.xjtu.toolbox.calendar.SchoolCalendarImage
import com.xjtu.toolbox.calendar.SchoolCalendarImages
import com.xjtu.toolbox.campus.schoolCalendarBytes
import io.github.dzhz.ui.platform.decodeImage
import io.github.dzhz.ui.platform.decodeImageSize
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUserDomainMask
import platform.Foundation.writeToFile
import platform.Photos.PHAccessLevelAddOnly
import platform.Photos.PHAssetCreationRequest
import platform.Photos.PHAssetResourceTypePhoto
import platform.Photos.PHAuthorizationStatusAuthorized
import platform.Photos.PHAuthorizationStatusLimited
import platform.Photos.PHPhotoLibrary
import com.xjtu.toolbox.ios.l10n.IosStrings

/** 先写进临时目录再弹系统分享面板，每次先清掉上一份。给不用留在下载管理里的文件用。 */
internal suspend fun shareIosBytes(name: String, bytes: ByteArray): Boolean {
    val path = withContext(Dispatchers.IO) {
        val directory = NSTemporaryDirectory().trimEnd('/') + "/academic_export"
        val files = NSFileManager.defaultManager
        files.removeItemAtPath(directory, null)
        files.createDirectoryAtPath(directory, withIntermediateDirectories = true, attributes = null, error = null)
        val target = "$directory/${name.replace('/', '_').ifBlank { "export" }}"
        target.takeIf { bytes.toNSData().writeToFile(it, atomically = true) }
    } ?: return false
    return shareIosFile(path)
}

/** 教务处的校历原图。取过的留在系统缓存目录，换图时地址会变，不用管过期。 */
internal object IosCalendarImages : CalendarImageSource {
    override suspend fun refresh(): List<SchoolCalendarImage> = withContext(Dispatchers.IO) {
        val html = schoolCalendarBytes(SchoolCalendarImages.PAGE_URL).decodeToString()
        SchoolCalendarImages.parse(html).also(SchoolCalendarImages::rememberImages)
    }

    override suspend fun load(image: SchoolCalendarImage): LoadedCalendarImage? = withContext(Dispatchers.IO) {
        val url = SchoolCalendarImages.imageUrl(image.url) ?: return@withContext null
        val path = cachePath(url)
        path?.let { NSFileManager.defaultManager.contentsAtPath(it) }?.toByteArray()?.let { cached ->
            decodePreview(cached)?.let { return@withContext LoadedCalendarImage(image, cached, it, fromDisk = true) }
        }
        val bytes = schoolCalendarBytes(url, referer = SchoolCalendarImages.PAGE_URL)
        val bitmap = decodePreview(bytes) ?: return@withContext null
        // 存不下就下次再取，不影响这次显示
        if (path != null) bytes.toNSData().writeToFile(path, atomically = true)
        LoadedCalendarImage(image, bytes, bitmap)
    }

    /** 原图约 4600×2000，显示用的缩到两千多像素，放大看仍然清楚；保存的仍是原图。 */
    private fun decodePreview(bytes: ByteArray): ImageBitmap? = decodeImageSize(bytes)?.let { size ->
        val longest = maxOf(size.width, size.height)
        decodeImage(bytes, size, longest / SchoolCalendarImages.previewSample(longest))
    }

    private fun cachePath(url: String): String? {
        val root = NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true).firstOrNull() as? String
            ?: return null
        val directory = "$root/school_calendar"
        NSFileManager.defaultManager.createDirectoryAtPath(directory, withIntermediateDirectories = true, attributes = null, error = null)
        val file = url.substringBefore('?').substringAfterLast('/').filter { it.isLetterOrDigit() || it == '.' }.takeLast(48)
        return "$directory/${url.hashCode().toUInt().toString(16)}-$file"
    }
}

/** 课表壁纸存进相册，只要「添加照片」的权限。系统不允许应用直接换壁纸。 */
internal suspend fun saveWallpaperToPhotos(image: ImageBitmap, name: String): Boolean {
    if (!canAddPhotos()) {
        showBriefMessage(IosStrings.current.commonAllowPhotosSettings)
        return false
    }
    val data = withContext(Dispatchers.Default) {
        Image.makeFromBitmap(image.asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)?.bytes?.toNSData()
    }
    val saved = data != null && addToPhotos(data)
    if (!saved) showFailure(IosStrings.current.commonSaveFailed)
    return saved
}

/** 存一张图进相册。先用 [canAddPhotos] 问过权限。 */
internal suspend fun addToPhotos(data: NSData): Boolean = suspendCancellableCoroutine { waiting ->
    PHPhotoLibrary.sharedPhotoLibrary().performChanges(
        { PHAssetCreationRequest.creationRequestForAsset().addResourceWithType(PHAssetResourceTypePhoto, data, null) },
    ) { done, _ -> if (waiting.isActive) waiting.resume(done) }
}

internal suspend fun canAddPhotos(): Boolean = suspendCancellableCoroutine { waiting ->
    PHPhotoLibrary.requestAuthorizationForAccessLevel(PHAccessLevelAddOnly) { status ->
        val allowed = status == PHAuthorizationStatusAuthorized || status == PHAuthorizationStatusLimited
        if (waiting.isActive) waiting.resume(allowed)
    }
}
