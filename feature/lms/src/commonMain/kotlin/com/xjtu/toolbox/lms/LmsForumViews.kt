package com.xjtu.toolbox.lms

import io.github.dzhz.ui.lists.PageList
import io.github.dzhz.ui.theme.TextSizes
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.surface.AppInsetColor
import io.github.dzhz.ui.controls.Avatar
import androidx.compose.foundation.layout.PaddingValues
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.glass.ReportScrollPosition
import io.github.dzhz.ui.glass.rememberPageGlass
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.glass.PageScaffold

import com.xjtu.toolbox.platform.Log
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Comment
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.html.HtmlContent
import io.github.dzhz.ui.adaptive.readableWidth
import io.github.dzhz.ui.lists.rememberRetainedLazyListState
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import kotlinx.coroutines.launch

private const val TAG = "LmsForumViews"

/** 帖子 / 回复正文转纯文本：转换用的是 jsoup（在 :data 那边），实现方自己包 IO，这里只等结果。 */
@Composable
private fun rememberLmsPlainText(source: LmsSource, html: String): String {
    val text by produceState(initialValue = "", source, html) {
        value = runCatching { source.htmlToPlainText(html) }.getOrDefault("")
    }
    return text
}

// ════════════════════════════════════════
//  讨论区标签与小部件
// ════════════════════════════════════════

@Composable
private fun ForumStatusBadge(text: String, color: Color) {
    Tag(text, color = color)
}

@Composable
private fun CountLabel(icon: ImageVector, text: String, active: Boolean = false) {
    val tint = if (active) DzhzTheme.colors.accent else DzhzTheme.colors.muted
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text(text, style = DzhzTheme.type.note, color = tint)
    }
}

// ════════════════════════════════════════
//  帖子卡片 (分区详情页内展示)
// ════════════════════════════════════════

@Composable
internal fun LmsForumTopicCard(
    topic: LmsForumTopic,
    source: LmsSource,
    onClick: () -> Unit,
) {
    val colors = DzhzTheme.colors
    SolidCard(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        padding = PaddingValues(),
    ) {
        Column(Modifier.padding(16.dp)) {
            // 作者信息行
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(topic.createdBy.name.ifBlank { "匿名" }, size = 32.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            topic.createdBy.name.ifEmpty { "匿名用户" },
                            fontSize = TextSizes.Small,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val role = topic.createdBy.roleLabel
                        if (role != null) {
                            Spacer(Modifier.width(6.dp))
                            Tag(role)
                        }
                    }
                    Text(
                        formatLmsTime(topic.createdAt),
                        fontSize = TextSizes.Note,
                        color = colors.muted
                    )
                }
                if (topic.isTopped) {
                    ForumStatusBadge("置顶", Color(0xFFBC4C00))
                    Spacer(Modifier.width(6.dp))
                }
                if (topic.isHotTopic) {
                    ForumStatusBadge("热门", Color(0xFFE53935))
                }
            }

            Spacer(Modifier.height(10.dp))

            // 标题
            Text(
                topic.title,
                style = DzhzTheme.type.body,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            // 摘要
            val plain = rememberLmsPlainText(source, topic.content)
            if (plain.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    plain,
                    style = DzhzTheme.type.small,
                    color = colors.muted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // 附件提示
            if (topic.uploads.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.AttachFile,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = colors.accent
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "${topic.uploads.size} 个附件",
                        fontSize = TextSizes.Note,
                        color = colors.accent
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // 底部统计行
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                CountLabel(Icons.AutoMirrored.Filled.Comment, "${topic.replyCount}")
                CountLabel(
                    if (topic.currentUserLiked) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp,
                    "${topic.likeCount}",
                    active = topic.currentUserLiked
                )
                CountLabel(Icons.Outlined.Visibility, "${topic.userVisitsNumber}")
                if (topic.unreadReplyCount > 0) {
                    Spacer(Modifier.weight(1f))
                    ForumStatusBadge("${topic.unreadReplyCount} 条未读", colors.accent)
                }
            }
        }
    }
}

// ════════════════════════════════════════
//  回复卡片 (帖子详情页内展示)
// ════════════════════════════════════════

@Composable
internal fun LmsForumReplyCard(
    reply: LmsForumReply,
    source: LmsSource,
) {
    val colors = DzhzTheme.colors
    SolidCard(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(Modifier.padding(14.dp)) {
            // 作者行
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(reply.createdBy.name.ifBlank { "匿名" }, size = 28.dp)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            reply.createdBy.name.ifEmpty { "用户" },
                            fontSize = TextSizes.Note,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val role = reply.createdBy.roleLabel
                        if (role != null) {
                            Spacer(Modifier.width(6.dp))
                            Tag(role)
                        }
                    }
                    Text(
                        formatLmsTime(reply.createdAt),
                        fontSize = TextSizes.Note,
                        color = colors.muted
                    )
                }
                if (reply.likeCount > 0) {
                    CountLabel(
                        if (reply.currentUserLiked) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp,
                        "${reply.likeCount}",
                        active = reply.currentUserLiked
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // 回复正文
            if (reply.content.isNotBlank()) {
                HtmlContent(
                    html = reply.content,
                    imageLoader = rememberLmsImageLoader(source),
                    baseUrl = source.siteUrl,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // 楼中楼子评论
            if (reply.comments.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                SolidCard(Modifier.fillMaxWidth(), color = AppInsetColor, corner = Corners.Block, padding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        reply.comments.forEach { comment ->
                            Row(verticalAlignment = Alignment.Top) {
                                Text(
                                    "${comment.createdBy.name}: ",
                                    fontSize = TextSizes.Note,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.accent
                                )
                                Text(
                                    rememberLmsPlainText(source, comment.content),
                                    fontSize = TextSizes.Note,
                                    color = colors.ink
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ════════════════════════════════════════
//  帖子详情页
// ════════════════════════════════════════

@Composable
internal fun LmsForumTopicDetailPage(
    source: LmsSource,
    cache: LmsPageCache,
    course: LmsCourseSummary,
    activity: LmsActivity,
    topic: LmsForumTopic,
    files: com.xjtu.toolbox.media.DownloadedFilesHost?,
    onBack: () -> Unit,
) {
    val listState = rememberRetainedLazyListState("lms_topic_${topic.id}")
    val replies = cache.topicReplies[topic.id]
    var isLoading by remember { mutableStateOf(cache.topicReplies[topic.id] == null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun loadReplies() {
        scope.launch {
            isLoading = true
            errorMsg = null
            try {
                val list = source.forumTopicReplies(topic.id)
                cache.topicReplies[topic.id] = list
            } catch (e: Exception) {
                Log.e(TAG, "loadReplies error", e)
                errorMsg = com.xjtu.toolbox.error.FriendlyError.of(e, "加载回复失败")
            } finally {
                isLoading = false
            }
        }
    }

    LaunchedEffect(topic.id) {
        if (cache.topicReplies[topic.id] == null) loadReplies()
    }

    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    val glass = rememberPageGlass()

    PageScaffold(
        title = "帖子详情",
        onBack = onBack,
        scrollBehavior = scrollBehavior,
    ) { page ->
        Box(
            Modifier
                .fillMaxSize()


        ) {
            io.github.dzhz.ui.glass.ReportScrollPosition(listState, scrollBehavior)
            PageList(
                modifier = Modifier.readableWidth(),
                state = listState,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = page.top + 12.dp, bottom = 24.dp),
            ) {
                // 主帖卡片
                item(key = "topic_main") {
                    SolidCard(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Column(Modifier.padding(16.dp)) {
                            // 作者信息行
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Avatar(topic.createdBy.name.ifBlank { "匿名" }, size = 36.dp)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            topic.createdBy.name.ifEmpty { "匿名用户" },
                                            fontSize = TextSizes.Small,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        val role = topic.createdBy.roleLabel
                                        if (role != null) {
                                            Spacer(Modifier.width(6.dp))
                                            Tag(role)
                                        }
                                    }
                                    Text(
                                        "${formatLmsTime(topic.createdAt)} · ${topic.userVisitsNumber} 次浏览",
                                        fontSize = TextSizes.Note,
                                        color = DzhzTheme.colors.muted
                                    )
                                }
                                if (topic.isTopped) {
                                    ForumStatusBadge("置顶", Color(0xFFBC4C00))
                                    Spacer(Modifier.width(6.dp))
                                }
                                if (topic.isHotTopic) {
                                    ForumStatusBadge("热门", Color(0xFFE53935))
                                }
                            }

                            Spacer(Modifier.height(14.dp))

                            // 标题
                            Text(
                                topic.title,
                                style = DzhzTheme.type.title,
                                fontWeight = FontWeight.SemiBold
                            )

                            Spacer(Modifier.height(12.dp))

                            // 正文
                            if (topic.content.isNotBlank()) {
                                HtmlContent(
                                    html = topic.content,
                                    imageLoader = rememberLmsImageLoader(source),
                                    baseUrl = source.siteUrl,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }

                // 附件列表（图片可弹窗放大预览，文件可下载）
                if (topic.uploads.isNotEmpty()) {
                    item(key = "uploads_header") { SectionHeader("附件 (${topic.uploads.size})") }
                    item(key = "uploads") { UploadList(topic.uploads) { UploadRow(it, source, files = files) } }
                }

                // 楼层回复部分
                item(key = "replies_header") {
                    val count = replies?.size ?: topic.replyCount
                    SectionHeader("回复 ($count)")
                }

                when {
                    isLoading && replies == null -> {
                        item(key = "replies_loading") {
                            LoadingState("加载回复中…", compact = true)
                        }
                    }
                    errorMsg != null && replies == null -> {
                        item(key = "replies_error") {
                            ErrorState(errorMsg!!, onRetry = { loadReplies() }, compact = true)
                        }
                    }
                    replies.isNullOrEmpty() -> {
                        item(key = "replies_empty") {
                            EmptyState("暂无回复", compact = true)
                        }
                    }
                    else -> {
                        items(replies, key = { "reply_${it.id}" }) { reply ->
                            LmsForumReplyCard(reply, source)
                        }
                    }
                }
            }
        }
    }
}
