package com.xjtu.toolbox.bulletin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.nav.AppRoute
import kotlinx.coroutines.CancellationException
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.glass.PageScaffold
import com.xjtu.toolbox.ui.glass.glassSource
import com.xjtu.toolbox.ui.glass.glassTop
import com.xjtu.toolbox.ui.glass.rememberPageGlass
import com.xjtu.toolbox.ui.glass.withoutTop
import com.xjtu.toolbox.ui.glass.rememberCouiTopAppBarScrollBehavior
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import com.xjtu.toolbox.ui.markdown.GithubMarkdown
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** The announcement exists but its update channel could not be verified. */
class BulletinUpdateCheckFailed : Exception()

private enum class NoticeFailure { FEED, UPDATE }

/**
 * 站内公告详情。首页公告条「查看详情」的目标页：
 * - ROM 支持金标联盟一镜到底时，本屏由 [com.xjtu.toolbox.sharedview.SeamlessPageActivity] 承载（独立 Activity）；
 * - 其它设备压 [AppRoute.NoticeDetail] 路由，由首页公告卡经 Compose 转场放大进来。
 */
@Composable
fun NoticeDetailScreen(
    notice: AppRoute.NoticeDetail,
    onBack: () -> Unit,
    onOpenUrl: (String) -> Unit,
    resolveBulletin: (suspend (id: String, retryUpdate: Boolean) -> Bulletin?)? = null,
    cachedBulletin: (String) -> Bulletin? = { id -> BulletinStore().peekCached().firstOrNull { it.id == id } },
    onRead: (suspend (String) -> Unit)? = null,
    onUpdate: (() -> Unit)? = null,
) {
    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
    val glass = rememberPageGlass()
    val visible = com.xjtu.toolbox.ui.components.LocalPageVisible.current.value
    val withdrawn = remember(notice, visible) {
        runCatching { BulletinStore().isWithdrawn(notice.noticeId) }.getOrDefault(false)
    }
    val hasInlineContent = notice.title.isNotBlank() || notice.body.isNotBlank()
    val cached = remember(notice.noticeId, hasInlineContent, withdrawn) {
        if (hasInlineContent || withdrawn) {
            null
        } else {
            runCatching { cachedBulletin(notice.noticeId) }.getOrNull()
        }
    }
    var resolved by remember(notice, withdrawn) {
        mutableStateOf(
            when {
                withdrawn -> null
                hasInlineContent -> notice
                cached != null -> AppRoute.NoticeDetail.of(cached)
                else -> null
            },
        )
    }
    var loading by remember(notice, withdrawn) {
        mutableStateOf(!withdrawn && resolved == null && resolveBulletin != null)
    }

    var failure by remember(notice, withdrawn) { mutableStateOf<NoticeFailure?>(null) }
    var retry by remember(notice, withdrawn) { mutableStateOf(0) }
    LaunchedEffect(notice, withdrawn, retry, resolveBulletin != null) {
        if (withdrawn || resolved != null || resolveBulletin == null) return@LaunchedEffect
        loading = true
        val retryUpdate = retry > 0 && failure == NoticeFailure.UPDATE
        failure = null
        try {
            resolved = resolveBulletin(notice.noticeId, retryUpdate)?.let { AppRoute.NoticeDetail.of(it) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            failure = if (error is BulletinUpdateCheckFailed) NoticeFailure.UPDATE else NoticeFailure.FEED
        } finally {
            loading = false
        }
    }

    val current = resolved
    LaunchedEffect(current, visible, onRead) {
        if (visible && current != null) onRead?.invoke(current.noticeId)
    }
    val level = remember(current?.level) { BulletinLevel.parse(current?.level ?: notice.level) }
    val accent = bulletinAccent(level)

    PageScaffold(
        title = "公告详情",
        onBack = onBack,
        scrollBehavior = scrollBehavior,
    ) { page ->
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(com.xjtu.toolbox.ui.glass.rememberReportedScrollState(scrollBehavior)),
        ) {
            Spacer(Modifier.height(page.top))
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp)) {
                if (current == null) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        cornerRadius = 18.dp,
                        colors = CardDefaults.defaultColors(color = AppCardColor),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(16.dp)) {
                            Text(
                                when {
                                    loading -> "正在加载公告…"
                                    failure == NoticeFailure.UPDATE -> "暂时无法确认更新，请重试。"
                                    failure != null -> "公告加载失败，请检查网络后重试。"
                                    else -> "未找到该公告，可能已过期或链接无效。"
                                },
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                            if (failure != null && !loading) {
                                Spacer(Modifier.height(12.dp))
                                Button(onClick = {
                                    loading = true
                                    retry++
                                }) {
                                    Text(if (failure == NoticeFailure.UPDATE) "重新检查更新" else "重新加载")
                                }
                            }
                        }
                    }
                    return@Column
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        bulletinLevelLabel(level),
                        style = MiuixTheme.textStyles.footnote2,
                        color = accent,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    current.title,
                    style = MiuixTheme.textStyles.title4,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(14.dp))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 18.dp,
                    colors = CardDefaults.defaultColors(color = AppCardColor),
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        GithubMarkdown(
                            current.body.ifBlank { "这条公告没有更多内容。" },
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            textStyle = MiuixTheme.textStyles.body2,
                        )
                    }
                }
                val update = onUpdate?.takeIf { level.requiresUpdater() }
                if (update != null || current.url.isNotBlank()) {
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = update ?: { onOpenUrl(current.url) },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColorsPrimary(),
                    ) { Text(if (update == null) "在浏览器中打开" else "前往更新", color = MiuixTheme.colorScheme.onPrimary) }
                }
            }
        }
    }
}
