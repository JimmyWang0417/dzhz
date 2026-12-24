package com.xjtu.toolbox.lms

import com.xjtu.toolbox.ui.input.cardShowsIndication
import com.xjtu.toolbox.ui.input.appPressFeedbackType
import com.xjtu.toolbox.ui.glass.PageScaffold

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Group
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Image
import com.xjtu.toolbox.ui.glass.tabContentPadding
import com.xjtu.toolbox.html.HtmlContent
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.ui.adaptive.readableWidth
import com.xjtu.toolbox.ui.glass.*
import com.xjtu.toolbox.ui.glass.rememberCouiTopAppBarScrollBehavior
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 公告主题强调色（暖橙金） */
val LmsBulletinColor = Color(0xFFD97706)

/**
 * 公告卡（课程页的公告栏、学堂消息的公告栏和指向公告的消息）↔ 公告详情的信息卡共用的键（一镜到底）。
 * 全校公告和课程公告是两张表、id 会撞号，所以把是哪种也带上。
 */
internal fun bulletinCardKey(bulletin: LmsBulletin) =
    "lms-bulletin-${if (bulletin.courseId == 0) "org" else "course"}-${bulletin.id}"

// ════════════════════════════════════════
//  公告卡片（复用 LmsActivityCard 视觉语言）
// ════════════════════════════════════════

@Composable
internal fun LmsBulletinCard(
    bulletin: LmsBulletin,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        pressFeedbackType = appPressFeedbackType(),
        showIndication = cardShowsIndication(),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 3.dp)
            // 点开时这张卡长成公告详情顶上的信息卡（一镜到底）
            .lmsShared(bulletinCardKey(bulletin), RoundedCornerShape(CardDefaults.CornerRadius)),
        colors = CardDefaults.defaultColors(
            color = com.xjtu.toolbox.ui.components.AppCardColor
        )
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = LmsBulletinColor.copy(alpha = 0.12f),
                modifier = Modifier.size(46.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Campaign,
                        contentDescription = "公告",
                        tint = LmsBulletinColor,
                        modifier = Modifier.size(25.dp)
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = bulletin.title.ifBlank { "未命名公告" },
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "公告",
                        fontSize = 12.sp,
                        color = LmsBulletinColor,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (bulletin.createdBy.name.isNotBlank()) {
                        Text(
                            text = bulletin.createdBy.name,
                            fontSize = 12.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (bulletin.createdAt.isNotBlank()) {
                        Text(
                            text = formatLmsTime(bulletin.createdAt),
                            fontSize = 12.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                        )
                    }
                    if (bulletin.uploads.isNotEmpty()) {
                        Text(
                            text = "📎 ${bulletin.uploads.size} 个附件",
                            fontSize = 12.sp,
                            color = MiuixTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }
}

// ════════════════════════════════════════
//  公告详情页
// ════════════════════════════════════════

@Composable
internal fun BulletinDetailPage(
    source: LmsSource,
    course: LmsCourseSummary,
    bulletin: LmsBulletin,
    files: com.xjtu.toolbox.media.DownloadedFilesHost?,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()


    PageScaffold(
        title = "公告详情",
        largeTitle = bulletin.title.ifBlank { "公告详情" },
        onBack = onBack,
        scrollBehavior = scrollBehavior,
    ) { page ->
        Box(
            Modifier
                .fillMaxSize()


        ) {
            LazyColumn(
                state = com.xjtu.toolbox.ui.glass.rememberReportedLazyListState(scrollBehavior),
                modifier = Modifier
                    .fillMaxSize()
                    .readableWidth(),
                contentPadding = tabContentPadding(PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = page.top + 12.dp,
                    bottom = 24.dp
                ))
            ) {
                // 基本信息卡
                item(key = "info") {
                    BulletinInfoCard(course = course, bulletin = bulletin)
                }

                // 正文卡片
                item(key = "body") {
                    Spacer(Modifier.height(8.dp))
                    SectionHeader("公告正文")
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        colors = CardDefaults.defaultColors(color = com.xjtu.toolbox.ui.components.AppCardColor)
                    ) {
                        Box(Modifier.padding(16.dp)) {
                            if (bulletin.content.isNotBlank()) {
                                HtmlContent(
                                    html = bulletin.content,
                                    imageLoader = rememberLmsImageLoader(source),
                                    baseUrl = source.siteUrl,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            } else {
                                Text(
                                    text = "（无正文描述）",
                                    style = MiuixTheme.textStyles.body2,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                                )
                            }
                        }
                    }
                }

                // 附件列表卡片
                if (bulletin.uploads.isNotEmpty()) {
                    item(key = "uploads_header") {
                        Spacer(Modifier.height(8.dp))
                        SectionHeader("附件 (${bulletin.uploads.size})")
                    }
                    items(bulletin.uploads, key = { it.id }) { upload ->
                        val attachment = rememberLmsAttachment(upload, files.takeIf { source.supportsDownload })
                        var isDownloading by remember(attachment) { mutableStateOf(false) }
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            colors = CardDefaults.defaultColors(color = com.xjtu.toolbox.ui.components.AppCardColor)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = fileTypeIcon(upload.type),
                                    contentDescription = null,
                                    tint = MiuixTheme.colorScheme.primary,
                                    modifier = Modifier.size(32.dp)
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = upload.name,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = upload.readableSize,
                                        fontSize = 12.sp,
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                                    )
                                }
                                // 本端落不下文件（serve 形态，见 `LmsSource.supportsDownload`）就不摆下载钮
                                if (source.supportsDownload) Spacer(Modifier.width(8.dp))
                                if (source.supportsDownload) Button(
                                    onClick = {
                                        if (isDownloading || !attachment.ready) return@Button
                                        isDownloading = true
                                        scope.launch {
                                            try {
                                                if (attachment.saved) {
                                                    if (!attachment.open()) showBriefMessage("文件已移除或无法读取")
                                                    return@launch
                                                }
                                                val res = source.saveDownload(
                                                    LmsDownloadJob(name = upload.name, mimeType = upload.type, folder = "", upload = upload)
                                                )
                                                if (res == LmsDownloadResult.Ok) attachment.refresh()
                                                showBriefMessage(source.downloadToast(res))
                                            } catch (cancel: kotlinx.coroutines.CancellationException) {
                                                throw cancel
                                            } catch (e: Exception) {
                                                showBriefMessage(com.xjtu.toolbox.error.FriendlyError.of(e, if (attachment.saved) "打开" else "下载"))
                                            } finally {
                                                isDownloading = false
                                            }
                                        }
                                    },
                                    enabled = !isDownloading && attachment.ready,
                                    colors = com.xjtu.toolbox.ui.components.appTonalButtonColors(),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(if (attachment.saved) Icons.Default.OpenInNew else Icons.Default.Download, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(when {
                                            !attachment.ready -> "查询中"
                                            attachment.saved -> if (isDownloading) "打开中" else "打开"
                                            isDownloading -> "保存中"
                                            else -> "下载"
                                        })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BulletinInfoCard(course: LmsCourseSummary, bulletin: LmsBulletin) {
    Card(
        // 列表里那张公告卡（或那条消息）长成的（一镜到底）；在 LazyColumn 第一项，进页第一帧就在
        modifier = Modifier.fillMaxWidth()
            .lmsShared(bulletinCardKey(bulletin), RoundedCornerShape(CardDefaults.CornerRadius)),
        colors = CardDefaults.defaultColors(color = com.xjtu.toolbox.ui.components.AppCardColor)
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                text = bulletin.title.ifBlank { "未命名公告" },
                style = MiuixTheme.textStyles.title4,
                fontWeight = FontWeight.Bold,
                color = MiuixTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(10.dp))
            MetaRow(
                icon = Icons.Default.Person,
                label = "发布人",
                value = bulletin.createdBy.name.ifBlank { "任课教师" }
            )
            if (bulletin.createdAt.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                MetaRow(
                    icon = Icons.Default.Schedule,
                    label = "发布时间",
                    value = formatLmsTime(bulletin.createdAt)
                )
            }
            bulletin.classificationName?.let { name ->
                Spacer(Modifier.height(6.dp))
                MetaRow(icon = Icons.Default.Campaign, label = "公告分类", value = name)
            }
            val targets = if (bulletin.targetsName.isNotEmpty()) bulletin.targetsName.joinToString("、") else "所有人"
            Spacer(Modifier.height(6.dp))
            MetaRow(
                icon = Icons.Default.Group,
                label = "接收范围",
                value = targets
            )
        }
    }
}

@Composable
private fun MetaRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    value: String
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = "$label：",
            fontSize = 13.sp,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary
        )
        Text(
            text = value,
            fontSize = 13.sp,
            color = MiuixTheme.colorScheme.onSurface
        )
    }
}
