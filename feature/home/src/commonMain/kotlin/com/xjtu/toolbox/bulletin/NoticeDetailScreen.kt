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
    resolveBulletin: (suspend (String) -> Bulletin?)? = null,
    cachedBulletin: (String) -> Bulletin? = { id -> BulletinStore().peekCached().firstOrNull { it.id == id } },
) {
    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
    val glass = rememberPageGlass()
    val hasInlineContent = notice.title.isNotBlank() || notice.body.isNotBlank()
    val cached = remember(notice.noticeId, hasInlineContent) {
        if (hasInlineContent) {
            null
        } else {
            runCatching { cachedBulletin(notice.noticeId) }.getOrNull()
        }
    }
    var resolved by remember(notice) {
        mutableStateOf(
            when {
                hasInlineContent -> notice
                cached != null -> AppRoute.NoticeDetail.of(cached)
                else -> null
            },
        )
    }
    var loading by remember(notice) {
        mutableStateOf(resolved == null && resolveBulletin != null)
    }

    LaunchedEffect(notice.noticeId, hasInlineContent, resolveBulletin) {
        if (resolved != null || resolveBulletin == null) return@LaunchedEffect
        loading = true
        val fetched = runCatching { resolveBulletin(notice.noticeId) }.getOrNull()
        if (fetched != null) resolved = AppRoute.NoticeDetail.of(fetched)
        loading = false
    }

    val current = resolved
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
                                if (loading) "正在加载公告…" else "未找到该公告，可能已过期或链接无效。",
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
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
                if (current.url.isNotBlank()) {
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = { onOpenUrl(current.url) },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColorsPrimary(),
                    ) { Text("在浏览器中打开", color = MiuixTheme.colorScheme.onPrimary) }
                }
            }
        }
    }
}
