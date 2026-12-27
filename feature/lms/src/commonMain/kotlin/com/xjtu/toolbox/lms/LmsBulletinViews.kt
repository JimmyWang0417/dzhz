package com.xjtu.toolbox.lms

import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.lists.PageList
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.FieldRow
import io.github.dzhz.ui.controls.IconTile
import io.github.dzhz.ui.theme.Corners
import androidx.compose.foundation.layout.Box
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.glass.PageScaffold

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Group
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.html.HtmlContent
import io.github.dzhz.ui.adaptive.readableWidth
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior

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
    SolidCard(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 3.dp)
            // 点开时这张卡长成公告详情顶上的信息卡（一镜到底）
            .lmsShared(bulletinCardKey(bulletin), RoundedCornerShape(Corners.Card)),
        color = io.github.dzhz.ui.surface.AppCardColor,
    ) {
        ListRow(
            bulletin.title.ifBlank { "未命名公告" },
            note = listOfNotNull(
                "公告", bulletin.createdBy.name.takeIf { it.isNotBlank() }, bulletin.createdAt.takeIf { it.isNotBlank() }?.let { formatLmsTime(it) },
                "${bulletin.uploads.size} 个附件".takeIf { bulletin.uploads.isNotEmpty() },
            ).joinToString(" · "),
            leading = { IconTile(Icons.Default.Campaign, LmsBulletinColor, size = 40.dp) },
        )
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
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()


    PageScaffold(
        title = "公告详情",
        onBack = onBack,
        scrollBehavior = scrollBehavior,
    ) { page ->
        Box(
            Modifier
                .fillMaxSize()


        ) {
            PageList(
                modifier = Modifier.readableWidth(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = page.top + 12.dp,
                    bottom = 24.dp
                ),
            ) {
                // 基本信息卡
                item(key = "info") {
                    BulletinInfoCard(course = course, bulletin = bulletin)
                }

                // 正文卡片
                item(key = "body") {
                    Spacer(Modifier.height(8.dp))
                    SectionHeader("公告正文")
                    SolidCard(modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)) {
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
                                    style = DzhzTheme.type.small,
                                    color = DzhzTheme.colors.muted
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
                    item(key = "uploads") { UploadList(bulletin.uploads) { UploadRow(it, source, files = files) } }
                }
            }
        }
    }
}

@Composable
private fun BulletinInfoCard(course: LmsCourseSummary, bulletin: LmsBulletin) {
    SolidCard(modifier = Modifier.fillMaxWidth()
            .lmsShared(bulletinCardKey(bulletin), RoundedCornerShape(Corners.Card))) {
        Column(Modifier.padding(16.dp)) {
            Text(
                text = bulletin.title.ifBlank { "未命名公告" },
                style = DzhzTheme.type.title,
                fontWeight = FontWeight.Bold,
                color = DzhzTheme.colors.ink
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
    FieldRow(label, value, leading = {
        Icon(icon, null, Modifier.size(16.dp), tint = DzhzTheme.colors.muted)
    })
}
