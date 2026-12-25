package com.xjtu.toolbox.calendar

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.ui.components.ZoomableBox
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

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
    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        cornerRadius = 16.dp,
    ) {
        Column(Modifier.clickable(enabled = loaded != null, onClick = onOpen).padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(image.label, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.Bold)
                    Text(
                        if (loaded != null) "教务处发布" else "教务处发布 · 正在加载原图…",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
                Icon(Icons.Default.ZoomIn, contentDescription = null, tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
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
                    .clip(RoundedCornerShape(10.dp))
                    .background(MiuixTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)),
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
}

/** 全屏查看：双指缩放 / 拖动，双击在 1 倍和 2.5 倍之间切换；右上角保存原图到下载管理。 */
@Composable
internal fun SchoolCalendarImageViewer(
    loaded: LoadedCalendarImage,
    onDismiss: () -> Unit,
    save: suspend (SchoolCalendarImage, ByteArray) -> CalendarImageSaveResult,
) {
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            ZoomableBox(Modifier.fillMaxSize(), key = loaded) { zoom ->
                Image(
                    bitmap = loaded.bitmap,
                    contentDescription = loaded.image.label,
                    contentScale = ContentScale.Fit,
                    modifier = zoom,
                )
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "关闭", tint = Color.White)
                }
                Text(
                    loaded.image.label,
                    color = Color.White,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                )
                IconButton(
                    enabled = !saving,
                    onClick = {
                        saving = true
                        scope.launch {
                            try {
                                when (save(loaded.image, loaded.bytes)) {
                                    CalendarImageSaveResult.Saved -> showBriefMessage("已保存到下载管理")
                                    CalendarImageSaveResult.SavedWithoutRecord -> showBriefMessage("文件已保存，下载记录写入失败")
                                    CalendarImageSaveResult.Failed -> showBriefMessage("保存失败")
                                    CalendarImageSaveResult.Cancelled -> Unit
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                showBriefMessage("保存失败")
                            } finally {
                                saving = false
                            }
                        }
                    },
                ) {
                    Icon(Icons.Default.Download, contentDescription = "保存原图", tint = Color.White)
                }
            }
        }
    }
}
