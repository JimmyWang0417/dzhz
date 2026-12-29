package com.xjtu.toolbox.calendar

import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.surface.ContinuousRoundedShape
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.media.PictureViewer
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.schedule.l10n.ScheduleStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 校历页里的「教务处校历原图」卡片，点击全屏查看。
 *
 * 图还没下完就先出卡片：按 [placeholderRatio]（上次见过的比例）留好位置，下完后图自上而下铺开，
 * 不会最后突然撑开、把下面的内容往下推（#551）。
 */
@Composable
internal fun SchoolCalendarImageCard(
    image: SchoolCalendarImage,
    loaded: LoadedCalendarImage?,
    placeholderRatio: Float,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = ScheduleStrings.current
    SolidCard(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        onClick = onOpen.takeIf { loaded != null },
        padding = PaddingValues(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(image.label, style = DzhzTheme.type.body, fontWeight = FontWeight.Bold)
                Text(
                    if (loaded != null) strings.schoolCalPublishedBy else strings.schoolCalLoadingImage,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                )
            }
            Icon(Icons.Default.ZoomIn, contentDescription = null, tint = DzhzTheme.colors.muted)
        }
        Spacer(Modifier.height(10.dp))
        val ratio = loaded?.let { it.bitmap.width.toFloat() / it.bitmap.height } ?: placeholderRatio
        // 实际比例与占位不同时高度平滑过渡，而不是跳一下
        val shownRatio by animateFloatAsState(ratio, tween(320), label = "calendarRatio")
        val reveal = remember { Animatable(0f) }
        LaunchedEffect(loaded) {
            if (loaded == null) return@LaunchedEffect
            if (loaded.fromDisk) reveal.snapTo(1f) else reveal.animateTo(1f, tween(520, easing = FastOutSlowInEasing))
        }
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(shownRatio)
                .clip(ContinuousRoundedShape(Corners.Block))
                .background(DzhzTheme.colors.fill.copy(alpha = 0.5f)),
        ) {
            if (loaded != null) {
                Image(
                    bitmap = loaded.bitmap,
                    contentDescription = image.label,
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier
                        .fillMaxSize()
                        .drawWithContent {
                            clipRect(bottom = size.height * reveal.value) { this@drawWithContent.drawContent() }
                        },
                )
            }
        }
    }
}

/** 全屏查看：双指缩放 / 拖动，双击在 1 倍和 2.5 倍之间切换；往下拖关掉；底下一颗保存原图到下载管理。 */
@Composable
internal fun SchoolCalendarImageViewer(
    loaded: LoadedCalendarImage,
    onDismiss: () -> Unit,
    save: suspend (SchoolCalendarImage, ByteArray) -> CalendarImageSaveResult,
    /** 一直留在组合里、用它开关，收起的动画才演得完。 */
    open: Boolean = true,
) {
    val scope = rememberCoroutineScope()
    val strings = ScheduleStrings.current
    var saving by remember { mutableStateOf(false) }

    PictureViewer(
        open = open,
        onDismiss = onDismiss,
        description = loaded.image.label,
        ratio = { loaded.bitmap.width.toFloat() / loaded.bitmap.height },
        onSave = {
            saving = true
            scope.launch {
                try {
                    when (save(loaded.image, loaded.bytes)) {
                        CalendarImageSaveResult.Saved -> showBriefMessage(strings.schoolCalSavedDownloads)
                        CalendarImageSaveResult.SavedWithoutRecord -> showBriefMessage(strings.schoolCalSavedNoRecord)
                        CalendarImageSaveResult.Failed -> showFailure(strings.schoolCalSaveFailed)
                        CalendarImageSaveResult.Cancelled -> Unit
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    showFailure(strings.schoolCalSaveFailed)
                } finally {
                    saving = false
                }
            }
        },
        saving = saving,
    ) { _, zoom ->
        Image(
            bitmap = loaded.bitmap,
            contentDescription = loaded.image.label,
            contentScale = ContentScale.Fit,
            modifier = zoom,
        )
    }
}
