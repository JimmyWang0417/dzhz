package com.xjtu.toolbox.calendar

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import com.xjtu.toolbox.platform.Log
import kotlinx.coroutines.CancellationException

class LoadedCalendarImage(
    val image: SchoolCalendarImage,
    val bytes: ByteArray,
    val bitmap: ImageBitmap,
    val fromDisk: Boolean = false,
)

interface CalendarImageSource {
    suspend fun refresh(): List<SchoolCalendarImage>
    suspend fun load(image: SchoolCalendarImage): LoadedCalendarImage?
}

enum class CalendarImageSaveResult { Saved, SavedWithoutRecord, Failed, Cancelled }

/** 校历屏的公用原图槽。各端只提供原图的读取、解码与保存。 */
@Composable
fun SchoolCalendarImageSlot(
    selectedYear: String?,
    source: CalendarImageSource,
    save: suspend (SchoolCalendarImage, ByteArray) -> CalendarImageSaveResult,
) {
    val ratioStore = remember { com.xjtu.toolbox.platform.keyValueStore("school_calendar_image") }
    val placeholderRatio = remember {
        ratioStore.getString(RATIO_KEY)?.toFloatOrNull()?.takeIf { it in 0.3f..5f } ?: DEFAULT_RATIO
    }

    // 先用上次存下的列表，卡片马上出来（#948）；联网拿到新的再换
    var calendarImages by remember { mutableStateOf(runCatching { SchoolCalendarImages.cachedImages() }.getOrDefault(emptyList())) }
    var loadedImage by remember { mutableStateOf<LoadedCalendarImage?>(null) }
    var showImageViewer by remember { mutableStateOf(false) }

    LaunchedEffect(source) {
        val fresh = try {
            source.refresh()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("SchoolCalendar", "校历图片列表获取失败", e) // l10n-ignore
            emptyList()
        }
        if (fresh.isNotEmpty() && fresh != calendarImages) calendarImages = fresh
    }

    // 显示所选学期那一学年的校历；教务处还没发这一学年的，就显示最新一张
    val wantedImage = remember(calendarImages, selectedYear) {
        calendarImages.firstOrNull { it.year == selectedYear } ?: calendarImages.firstOrNull()
    }
    var failed by remember { mutableStateOf<SchoolCalendarImage?>(null) }
    LaunchedEffect(source, wantedImage) {
        val image = wantedImage ?: return@LaunchedEffect
        if (loadedImage?.image == image) return@LaunchedEffect
        loadedImage = try {
            source.load(image)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("SchoolCalendar", "校历图片下载失败：${image.year}", e) // l10n-ignore
            null
        }
        failed = image.takeIf { loadedImage == null }
        loadedImage?.bitmap?.let { ratioStore.putString(RATIO_KEY, (it.width.toFloat() / it.height).toString()) }
    }

    loadedImage?.let {
        SchoolCalendarImageViewer(loaded = it, onDismiss = { showImageViewer = false }, save = save, open = showImageViewer)
    }
    // 列表一到就出卡片占位；下载失败才整张不出
    val image = wantedImage ?: return
    if (failed == image) return
    SchoolCalendarImageCard(
        image = image,
        loaded = loadedImage?.takeIf { it.image == image },
        placeholderRatio = placeholderRatio,
        onOpen = { showImageViewer = true },
    )
}

/** 上次见过的校历图宽高比，没见过就按原图常见的约 4600×2000。 */
private const val RATIO_KEY = "image_ratio"
private const val DEFAULT_RATIO = 2.3f
