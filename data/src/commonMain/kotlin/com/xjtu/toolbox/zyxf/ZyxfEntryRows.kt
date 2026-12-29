package com.xjtu.toolbox.zyxf

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.GroupRowShape
import io.github.dzhz.ui.lists.GlowSpots
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.AppIconButton
import io.github.dzhz.ui.lists.SectionDivider
import io.github.dzhz.ui.controls.IconTile
import io.github.dzhz.ui.feedback.LoadingArc
import io.github.dzhz.ui.input.appCombinedClickable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.surface.AppCardColor
import io.github.dzhz.ui.motion.sharedContainer
import io.github.dzhz.ui.motion.sharedText
import io.github.dzhz.ui.overlay.PreviewMenu
import io.github.dzhz.ui.overlay.previewMenuAnchor
import io.github.dzhz.ui.overlay.rememberPreviewMenu
import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.util.formatTwoDigits
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

internal fun zyxfUploadedAt(millis: Long, zone: TimeZone = TimeZone.currentSystemDefault()): String {
    val local = Instant.fromEpochMilliseconds(millis).toLocalDateTime(zone)
    return "${local.date} ${formatTwoDigits(local.hour)}:${formatTwoDigits(local.minute)}"
}

/** 长按一项能做的事；哪些能做由页面按这一端的本事给，null 的不列。 */
internal class ZyxfEntryActions(
    /** 下载状态文案，没下过为 null。 */
    val stateOf: (ZyxfApi.Entry) -> String?,
    val location: () -> String,
    val onTodo: (ZyxfApi.Entry) -> Unit,
    val onDownload: (ZyxfApi.Entry) -> Unit,
    /** 在下载管理里能找到这一份时，返回跳过去的动作。 */
    val locate: (ZyxfApi.Entry) -> (() -> Unit)?,
    val onShare: ((ZyxfApi.Entry) -> Unit)?,
    val onAsk: (ZyxfApi.Entry) -> Unit,
)

/**
 * 一项的点击：轻点打开；长按（电脑上右键）浮起文件信息、旁边出菜单（#200）。
 * 网盘没有给预览图，浮起来的是能拿到的全部信息，不为了预览去下载整个文件。
 */
@Composable
internal fun Modifier.entryClicks(entry: ZyxfApi.Entry, actions: ZyxfEntryActions, onClick: () -> Unit): Modifier {
    val s = DataStrings.current
    val menu = rememberPreviewMenu()
    PreviewMenu(menu, preview = { ZyxfEntryPreview(entry, actions.location()) }) {
        option(s.zyxfActionAddTodo, icon = Icons.AutoMirrored.Filled.EventNote) { actions.onTodo(entry) }
        if (!entry.isFolder) {
            val state = actions.stateOf(entry)
            val downloading = state == DOWNLOADING
            val locate = actions.locate(entry)
            if (locate != null && !downloading) option(s.zyxfActionLocateDownload, icon = Icons.Filled.Folder, onClick = locate)
            else {
                val retry = state == ZYXF_DOWNLOAD_FAILED
                val label = when (state) {
                    DOWNLOADING -> s.zyxfDownloading
                    ZYXF_DOWNLOAD_FAILED -> s.zyxfActionRedownload
                    ZYXF_DOWNLOADED -> s.zyxfDownloaded
                    else -> s.zyxfActionDownload
                }
                option(label, enabled = state == null || retry, icon = Icons.Filled.Download) {
                    actions.onDownload(entry)
                }
            }
            actions.onShare?.let { share -> option(s.zyxfActionShare, enabled = !downloading, icon = Icons.Filled.Share) { share(entry) } }
        }
        option(s.zyxfActionAskPidai, icon = Icons.AutoMirrored.Filled.Chat) { actions.onAsk(entry) }
    }
    return previewMenuAnchor(menu).appCombinedClickable(onClick = onClick, onLongClick = menu::open)
}

@Composable
private fun ZyxfEntryPreview(entry: ZyxfApi.Entry, location: String) {
    val s = DataStrings.current
    Column(Modifier.widthIn(min = 240.dp).padding(horizontal = 18.dp, vertical = 16.dp)) {
        Text(entry.name, style = DzhzTheme.type.title, color = DzhzTheme.colors.ink)
        Spacer(Modifier.height(8.dp))
        val facts = listOfNotNull(
            if (entry.isFolder) s.zyxfKindFolder else extTone(entry.ext).second.ifBlank { s.zyxfKindFile },
            entry.sizeText.takeIf { it.isNotBlank() },
            entry.createdAt.takeIf { it > 0 }?.let { s.zyxfUploadedAt(zyxfUploadedAt(it)) },
        ).joinToString(" · ")
        Text(facts, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
        entry.path.ifBlank { location }.takeIf { it.isNotBlank() }?.let {
            Text(s.zyxfLocationPrefix(it), style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
        }
    }
}

@Composable
private fun GroupDivider(start: Dp) {
    SectionDivider(startInset = start, endInset = 0.dp)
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
    val shape = RoundedCornerShape(io.github.dzhz.ui.theme.Corners.Block)
    IconTile(tone, Modifier.sharedContainer(zyxfFolderKey(entry.id), shape), size = size) {
        Text(folderInitial(entry.name), style = DzhzTheme.type.body, fontWeight = FontWeight.Bold, color = tone, maxLines = 1)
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
    val shape = RoundedCornerShape(io.github.dzhz.ui.theme.Corners.Card)
    val folders = entries.count { it.isFolder }
    val files = entries.size - folders
    val s = DataStrings.current
    val facts = listOfNotNull(
        folders.takeIf { it > 0 }?.let { s.zyxfHeroFoldersCount(it) },
        files.takeIf { it > 0 }?.let { s.zyxfHeroFilesCount(it) },
    ).joinToString(" · ")
    Box(
        Modifier
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .fillMaxWidth()
            .height(112.dp),
    ) {
        Box(Modifier.matchParentSize().sharedContainer(zyxfFolderKey(crumb.id), shape).clip(shape)) {
            GlowSpots(tone, crumb.name, Modifier.matchParentSize())
            IconTile(tone, Modifier.align(Alignment.TopStart).offset(14.dp, 12.dp), size = 40.dp) {
                Text(initial, style = DzhzTheme.type.body, fontWeight = FontWeight.Bold, color = tone, maxLines = 1)
            }
        }
        // 名字和计数压在色带上，但不放进色带那一块：放进去名字就嵌在色带的共享过渡里，
        // 飞行途中会被色带当时的外框裁掉（色带从卡上的小色块长出来，名字却在色块右边）
        Column(Modifier.align(Alignment.BottomStart).padding(start = 16.dp, end = 88.dp, bottom = 12.dp)) {
            Text(
                crumb.name,
                style = DzhzTheme.type.body,
                fontWeight = FontWeight.SemiBold,
                color = DzhzTheme.colors.ink,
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
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.ink.copy(alpha = 0.68f),
                maxLines = 1,
                modifier = Modifier.graphicsLayer { alpha = factsShown },
            )
        }
    }
}

/** 列表视图（#199）的文件夹行：首字色块、名字、上传时间、右箭头。 */
@Composable
internal fun FolderLine(entry: ZyxfApi.Entry, first: Boolean, last: Boolean, onClick: () -> Unit, actions: ZyxfEntryActions) {
    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .clip(GroupRowShape(first, last))
            .background(AppCardColor)
            .entryClicks(entry, actions, onClick),
    ) {
        Row(Modifier.padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            FolderBadge(entry)
            Spacer(Modifier.width(12.dp))
            // 点开时名字飞成色带上的名字。外面套一层占位的 Box：名字自己只有字那么宽，
            // 两端都是字的实际宽度，缩放才对得上（直接 weight 会把右边空白也算进去）
            Box(Modifier.weight(1f)) {
                Text(
                    entry.name,
                    style = DzhzTheme.type.small,
                    fontWeight = FontWeight.Medium,
                    color = DzhzTheme.colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.sharedText(zyxfFolderNameKey(entry.id)),
                )
            }
            if (entry.timeText.isNotBlank()) {
                Spacer(Modifier.width(8.dp))
                Text(entry.timeText, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted, maxLines = 1)
            }
            Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = DzhzTheme.colors.muted, modifier = Modifier.size(20.dp))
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
    IconTile(kind.icon, kind.tone, size = size)
}

/**
 * 文件卡底下那一行灰字：大小 · 类型 · 时间（检索结果最前面带上所在目录）。
 * 一周内上传的打一个「新」，下载失败的换成红字「下载失败」。
 */
@Composable
private fun FileMeta(entry: ZyxfApi.Entry, state: String?) {
    val cs = DzhzTheme.colors
    val s = DataStrings.current
    val lead = when {
        state == ZYXF_DOWNLOAD_FAILED -> s.zyxfDownloadFailed to cs.danger
        entry.isFresh -> s.zyxfBadgeNew to cs.accent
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
            Text(lead.first, style = DzhzTheme.type.note, fontWeight = FontWeight.Medium, color = lead.second, maxLines = 1)
            if (facts.isNotEmpty()) Spacer(Modifier.width(6.dp))
        }
        if (facts.isNotEmpty()) {
            Text(
                facts,
                style = DzhzTheme.type.note,
                color = cs.muted,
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
    val s = DataStrings.current
    val scheme = DzhzTheme.colors
    when (state) {
        DOWNLOADING -> Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { LoadingArc(size = 18.dp, strokeWidth = 2.dp, color = scheme.accent) }
        ZYXF_DOWNLOADED -> PillButton(s.zyxfActionOpen, onClick, small = true, tonal = true, icon = Icons.Filled.Check)
        ZYXF_DOWNLOAD_FAILED -> AppIconButton(onClick) { Icon(Icons.Filled.Refresh, s.zyxfActionRetryDownload, Modifier.size(22.dp), tint = scheme.danger) }
        else -> AppIconButton(onClick) { Icon(Icons.Filled.Download, s.zyxfActionDownload, Modifier.size(22.dp), tint = scheme.accent) }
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
    actions: ZyxfEntryActions,
) {
    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .clip(GroupRowShape(first, last))
            .background(AppCardColor)
            .entryClicks(entry, actions, onClick),
    ) {
        Row(Modifier.padding(start = 14.dp, end = 12.dp, top = 11.dp, bottom = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            FileKindBadge(entry, 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    entry.name,
                    style = DzhzTheme.type.small,
                    fontWeight = FontWeight.Medium,
                    color = DzhzTheme.colors.ink,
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
    actions: ZyxfEntryActions,
) {
    Column(
        modifier
            .fillMaxHeight()
            .entryClicks(entry, actions, onClick)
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
            style = DzhzTheme.type.small,
            fontWeight = FontWeight.Medium,
            color = DzhzTheme.colors.ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        Spacer(Modifier.weight(1f))
        FileMeta(entry, state)
    }
}
