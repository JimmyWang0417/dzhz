package com.xjtu.toolbox.zyxf

import com.xjtu.toolbox.ui.input.appCombinedClickable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.EventNote
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.TextSnippet
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.sharedContainer
import com.xjtu.toolbox.ui.components.sharedText
import com.xjtu.toolbox.ui.theme.AppCorner
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import com.xjtu.toolbox.ui.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.xjtu.toolbox.util.formatTwoDigits
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

internal fun zyxfUploadedAt(millis: Long, zone: TimeZone = TimeZone.currentSystemDefault()): String {
    val local = Instant.fromEpochMilliseconds(millis).toLocalDateTime(zone)
    return "${local.date} ${formatTwoDigits(local.hour)}:${formatTwoDigits(local.minute)}"
}

/** 一项的点击：轻点打开，长按出操作菜单（#200）。 */
@OptIn(ExperimentalFoundationApi::class)
internal fun Modifier.entryClicks(onClick: () -> Unit, onLongClick: () -> Unit): Modifier =
    appCombinedClickable(onClick = onClick, onLongClick = onLongClick)

/** 分组卡片里一行的形状：首行圆上角、末行圆下角，连起来是一整张卡。 */
internal fun groupShape(first: Boolean, last: Boolean): RoundedCornerShape {
    val r = AppCorner.Card
    return RoundedCornerShape(
        topStart = if (first) r else 0.dp, topEnd = if (first) r else 0.dp,
        bottomStart = if (last) r else 0.dp, bottomEnd = if (last) r else 0.dp,
    )
}

@Composable
private fun GroupDivider(start: Dp) {
    Box(Modifier.padding(start = start).fillMaxWidth().height(0.5.dp).background(MiuixTheme.colorScheme.dividerLine))
}

// ── 一镜到底：文件夹卡上的首字色块 ↔ 文件夹页顶上的色带 ─────────────────────

/** 文件夹卡上的色块和点进去后页头色带共用的键（见 ui/components/SharedTransitions.kt）。 */
internal fun zyxfFolderKey(folderId: Int) = "zyxf-folder-$folderId"

/** 文件夹卡上的名字飞成色带上的名字（按缩放飞，途中不重新排版）。 */
internal fun zyxfFolderNameKey(folderId: Int) = "zyxf-folder-name-$folderId"

/**
 * 文件夹的首字色块：课程首字 + 按名字取的颜色。点开时它长成文件夹页顶上的大色带（[FolderHero]）。
 * 共享过渡的作用域由 [ZyxfBrowseScreen] 的 SharedAnimatedContent 提供，拿不到时什么都不做。
 */
@Composable
internal fun FolderBadge(entry: ZyxfApi.Entry, size: Dp = 36.dp) {
    val tone = folderTone(entry.name)
    val shape = RoundedCornerShape(AppCorner.Inset)
    Box(
        Modifier
            .sharedContainer(zyxfFolderKey(entry.id), shape)
            .size(size)
            .clip(shape)
            .background(tone.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            folderInitial(entry.name),
            style = MiuixTheme.textStyles.body1,
            fontWeight = FontWeight.Bold,
            color = tone,
            maxLines = 1,
        )
    }
}

/**
 * 文件夹页顶上的大色带：上一页那张文件夹卡的首字色块长成的。
 * 按名字取色的渐变、左上角实色首字块、右下角放大倾斜的淡水印，底下是名字和这一层有多少东西。
 */
@Composable
internal fun FolderHero(crumb: Crumb, entries: List<ZyxfApi.Entry>) {
    val tone = folderTone(crumb.name)
    val initial = folderInitial(crumb.name)
    val shape = RoundedCornerShape(AppCorner.Card)
    val folders = entries.count { it.isFolder }
    val files = entries.size - folders
    val facts = listOfNotNull(
        folders.takeIf { it > 0 }?.let { "$it 个文件夹" },
        files.takeIf { it > 0 }?.let { "$it 份资料" },
    ).joinToString(" · ")
    Box(
        Modifier
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .fillMaxWidth()
            .height(112.dp),
    ) {
        Box(
            Modifier
                .matchParentSize()
                .sharedContainer(zyxfFolderKey(crumb.id), shape)
                .clip(shape)
                .background(Brush.linearGradient(listOf(tone.copy(alpha = 0.30f), tone.copy(alpha = 0.10f)))),
        ) {
            // 水印：放大、倾斜、很淡，压在右下角
            Text(
                initial,
                fontSize = 96.sp,
                fontWeight = FontWeight.Black,
                color = tone.copy(alpha = 0.14f),
                maxLines = 1,
                modifier = Modifier.align(Alignment.BottomEnd).offset(x = (-8).dp, y = 26.dp).rotate(-12f),
            )
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .offset(14.dp, 12.dp)
                    .size(40.dp)
                    .clip(RoundedCornerShape(AppCorner.Inset))
                    .background(tone),
                contentAlignment = Alignment.Center,
            ) {
                Text(initial, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
            }
        }
        // 名字和计数压在色带上，但不放进色带那一块：放进去名字就嵌在色带的共享过渡里，
        // 飞行途中会被色带当时的外框裁掉（色带从卡上的小色块长出来，名字却在色块右边）
        Column(Modifier.align(Alignment.BottomStart).padding(start = 16.dp, end = 88.dp, bottom = 12.dp)) {
            Text(
                crumb.name,
                style = MiuixTheme.textStyles.body1,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                // 文件夹卡上的名字飞到这里（一镜到底）
                modifier = Modifier.sharedText(zyxfFolderNameKey(crumb.id)),
            )
            // 计数这一行一直占着位置：这一层的条目是后到的，以前到了才冒出这一行，
            // 名字压在色带底边上，会被它往上顶一下。现在只让字淡入，名字从头到尾不挪
            val factsShown by androidx.compose.animation.core.animateFloatAsState(
                if (facts.isNotEmpty()) 1f else 0f, label = "folderFacts",
            )
            Text(
                facts.ifEmpty { " " },
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.68f),
                maxLines = 1,
                modifier = Modifier.graphicsLayer { alpha = factsShown },
            )
        }
    }
}

/** 列表视图（#199）的文件夹行：首字色块、名字、上传时间、右箭头。 */
@Composable
internal fun FolderLine(entry: ZyxfApi.Entry, first: Boolean, last: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .clip(groupShape(first, last))
            .background(AppCardColor)
            .entryClicks(onClick, onLongClick),
    ) {
        Row(Modifier.padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            FolderBadge(entry)
            Spacer(Modifier.width(12.dp))
            // 点开时名字飞成色带上的名字。外面套一层占位的 Box：名字自己只有字那么宽，
            // 两端都是字的实际宽度，缩放才对得上（直接 weight 会把右边空白也算进去）
            Box(Modifier.weight(1f)) {
                Text(
                    entry.name,
                    style = MiuixTheme.textStyles.body2,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.sharedText(zyxfFolderNameKey(entry.id)),
                )
            }
            if (entry.timeText.isNotBlank()) {
                Spacer(Modifier.width(8.dp))
                Text(entry.timeText, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 1)
            }
            Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.size(20.dp))
        }
        if (!last) GroupDivider(62.dp)
    }
}

// ── 文件卡 ──────────────────────────────────────────────────────────────────

/** 一类文件的图标和颜色。颜色沿用 [extTone]，扫一眼按颜色就分得出 PDF、课件、文档。 */
internal class FileKind(val icon: ImageVector, val tone: Color)

private val IMAGE_EXTS = setOf("png", "jpg", "jpeg", "gif", "bmp", "webp", "heic", "svg")
private val VIDEO_EXTS = setOf("mp4", "mov", "mkv", "avi", "wmv", "flv", "webm")
private val AUDIO_EXTS = setOf("mp3", "wav", "flac", "aac", "m4a", "ogg")

internal fun fileKind(ext: String): FileKind {
    val (tone, label) = extTone(ext)
    val e = ext.lowercase().removePrefix(".")
    val icon = when {
        label == "PDF" -> Icons.Filled.PictureAsPdf
        label == "DOC" -> Icons.Filled.Description
        label == "PPT" -> Icons.Filled.Slideshow
        label == "XLS" -> Icons.Filled.TableChart
        label == "ZIP" -> Icons.Filled.FolderZip
        label == "TXT" -> Icons.AutoMirrored.Filled.TextSnippet
        e in IMAGE_EXTS -> Icons.Filled.Image
        e in VIDEO_EXTS -> Icons.Filled.VideoFile
        e in AUDIO_EXTS -> Icons.Filled.AudioFile
        else -> Icons.AutoMirrored.Filled.InsertDriveFile
    }
    return FileKind(icon, Color(tone))
}

/** 文件卡左边的类型色块：浅色圆角方底 + 同色的类型图标。 */
@Composable
private fun FileKindBadge(entry: ZyxfApi.Entry, size: Dp) {
    val kind = fileKind(entry.ext)
    Box(
        Modifier.size(size).clip(RoundedCornerShape(AppCorner.Inset)).background(kind.tone.copy(alpha = 0.13f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(kind.icon, contentDescription = null, tint = kind.tone, modifier = Modifier.size(size * 0.55f))
    }
}

/**
 * 文件卡底下那一行灰字：大小 · 类型 · 时间（检索结果最前面带上所在目录）。
 * 一周内上传的打一个「新」，下载失败的换成红字「下载失败」。
 */
@Composable
private fun FileMeta(entry: ZyxfApi.Entry, state: String?) {
    val cs = MiuixTheme.colorScheme
    val lead = when {
        state == ZYXF_DOWNLOAD_FAILED -> "下载失败" to cs.error
        entry.isFresh -> "新" to cs.primary
        else -> null
    }
    val facts = listOfNotNull(
        entry.path.takeIf { it.isNotBlank() },
        entry.sizeText.takeIf { it.isNotBlank() },
        entry.extNormalized.uppercase().ifBlank { null },
        entry.timeText.takeIf { it.isNotBlank() },
    ).joinToString(" · ")
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (lead != null) {
            Text(lead.first, style = MiuixTheme.textStyles.footnote1, fontWeight = FontWeight.Medium, color = lead.second, maxLines = 1)
            if (facts.isNotEmpty()) Spacer(Modifier.width(6.dp))
        }
        if (facts.isNotEmpty()) {
            Text(
                facts,
                style = MiuixTheme.textStyles.footnote1,
                color = cs.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 文件卡右边唯一的操作，同时就是下载状态：
 * 没下过 = 浅色圆底的下载图标；下载中 = 小转圈；下载失败 = 红色重试；下好了 = 「✓ 打开」小胶囊。
 * 点它和点整张卡是同一件事（下载，或打开已下好的那份），所以这里只收一个 [onClick]。
 */
@Composable
private fun FileAction(state: String?, onClick: () -> Unit) {
    val cs = MiuixTheme.colorScheme
    when (state) {
        DOWNLOADING -> Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(size = 18.dp, strokeWidth = 2.dp, progress = null)
        }
        ZYXF_DOWNLOADED -> Row(
            Modifier
                .clip(CircleShape)
                .background(cs.primary.copy(alpha = 0.10f))
                .clickable(role = Role.Button, onClick = onClick)
                .padding(start = 8.dp, end = 10.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Check, contentDescription = null, tint = cs.primary, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(3.dp))
            Text("打开", style = MiuixTheme.textStyles.footnote1, fontWeight = FontWeight.Medium, color = cs.primary, maxLines = 1)
        }
        else -> {
            val failed = state == ZYXF_DOWNLOAD_FAILED
            val tint = if (failed) cs.error else cs.primary
            Box(
                Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(tint.copy(alpha = 0.10f))
                    .clickable(role = Role.Button, onClick = onClick),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (failed) Icons.Filled.Refresh else Icons.Filled.Download,
                    contentDescription = if (failed) "下载失败，重试" else "下载",
                    tint = tint,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/**
 * 列表视图的文件行，和思源活动卡同一套样子：左边类型色块，中间文件名（最多两行）和一行灰字，
 * 右边一个紧凑的下载 / 打开。点整行就是右边那个操作，长按出操作菜单。
 */
@Composable
internal fun FileLine(
    entry: ZyxfApi.Entry,
    state: String?,
    first: Boolean,
    last: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .clip(groupShape(first, last))
            .background(AppCardColor)
            .entryClicks(onClick, onLongClick),
    ) {
        Row(Modifier.padding(start = 14.dp, end = 12.dp, top = 11.dp, bottom = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            FileKindBadge(entry, 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    entry.name,
                    style = MiuixTheme.textStyles.body2,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                FileMeta(entry, state)
            }
            Spacer(Modifier.width(10.dp))
            FileAction(state, onClick)
        }
        if (!last) GroupDivider(66.dp)
    }
}

/**
 * 卡片视图的文件格子：类型色块和下载 / 打开在上，名字（两行）在中，灰字贴底——
 * 同一排两格的灰字因此对齐。
 */
@Composable
internal fun FileTile(
    entry: ZyxfApi.Entry,
    state: String?,
    modifier: Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Column(
        modifier
            .fillMaxHeight()
            .entryClicks(onClick, onLongClick)
            .padding(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            FileKindBadge(entry, 36.dp)
            Spacer(Modifier.weight(1f))
            FileAction(state, onClick)
        }
        Spacer(Modifier.height(10.dp))
        Text(
            entry.name,
            style = MiuixTheme.textStyles.body2,
            fontWeight = FontWeight.Medium,
            color = MiuixTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        Spacer(Modifier.weight(1f))
        FileMeta(entry, state)
    }
}

/** 长按一项弹出的操作菜单（#200）：上面是能拿到的全部信息，下面是操作。 */
@Composable
internal fun ZyxfEntrySheet(
    entry: ZyxfApi.Entry?,
    downloadState: String?,
    location: String,
    onTodo: () -> Unit,
    onDownload: () -> Unit,
    onLocateDownload: (() -> Unit)?,
    /** null = 这一端没有系统分享，不画这一行。 */
    onShare: (() -> Unit)?,
    onAsk: () -> Unit,
    onDismiss: () -> Unit,
) {
    OverlayBottomSheet(show = entry != null, title = entry?.name.orEmpty(), onDismissRequest = onDismiss) {
        val e = entry ?: return@OverlayBottomSheet
        Column(Modifier.navigationBarsPadding().padding(bottom = 12.dp)) {
            val facts = listOfNotNull(
                (if (e.isFolder) "文件夹" else extTone(e.ext).second.ifBlank { "文件" }),
                e.sizeText.takeIf { it.isNotBlank() },
                e.createdAt.takeIf { it > 0 }?.let { zyxfUploadedAt(it) + " 上传" },
            ).joinToString(" · ")
            Text(facts, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            (e.path.takeIf { it.isNotBlank() } ?: location.takeIf { it.isNotBlank() })?.let {
                Text("位置：$it", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
            Spacer(Modifier.height(10.dp))
            SheetAction(Icons.AutoMirrored.Filled.EventNote, "加入待办", onTodo)
            if (!e.isFolder) {
                if (onLocateDownload != null && downloadState != DOWNLOADING) {
                    SheetAction(Icons.Filled.Folder, "在下载管理中定位", onLocateDownload)
                } else {
                    val retrying = downloadState == ZYXF_DOWNLOAD_FAILED
                    SheetAction(
                        Icons.Filled.Download,
                        if (retrying) "下载失败，重试" else downloadState ?: "下载",
                        onDownload,
                        enabled = downloadState == null || retrying,
                    )
                }
                if (onShare != null) SheetAction(Icons.Filled.Share, "分享", onShare, enabled = downloadState != DOWNLOADING)
            }
            SheetAction(Icons.AutoMirrored.Filled.Chat, "小岱解读", onAsk)
        }
    }
}

@Composable
private fun SheetAction(icon: ImageVector, label: String, onClick: () -> Unit, enabled: Boolean = true) {
    val tint = if (enabled) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.onSurfaceVariantSummary
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(14.dp))
        Text(label, style = MiuixTheme.textStyles.body1, color = tint)
    }
}
