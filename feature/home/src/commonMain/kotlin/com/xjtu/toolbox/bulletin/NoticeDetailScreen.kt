package com.xjtu.toolbox.bulletin

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.Dot
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.feedback.EmptyState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.home.l10n.HomeStrings
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.rememberPageGlass
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import com.xjtu.toolbox.ui.markdown.GithubMarkdown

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
) {
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    val glass = rememberPageGlass()
    val hasInlineContent = notice.title.isNotBlank() || notice.body.isNotBlank()
    val cached = remember(notice.noticeId, hasInlineContent) {
        if (hasInlineContent) {
            null
        } else {
            runCatching { BulletinStore().peekCached().firstOrNull { it.id == notice.noticeId } }.getOrNull()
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

    val strings = HomeStrings.current
    val current = resolved
    val level = remember(current?.level) { BulletinLevel.parse(current?.level ?: notice.level) }
    val accent = bulletinAccent(level)

    PageScaffold(
        title = strings.noticeDetailTitle,
        onBack = onBack,
        scrollBehavior = scrollBehavior,
    ) { page ->
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(io.github.dzhz.ui.glass.rememberReportedScrollState(scrollBehavior)),
        ) {
            Spacer(Modifier.height(page.top))
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                if (current == null) {
                    if (loading) LoadingState(strings.noticeDetailLoading) else EmptyState(strings.noticeDetailNotFound, strings.noticeDetailNotFoundHint)
                    return@Column
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Dot(accent, size = 8.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        bulletinLevelLabel(level, strings),
                        style = DzhzTheme.type.note,
                        color = accent,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    current.title,
                    style = DzhzTheme.type.title,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(14.dp))
                SolidCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        GithubMarkdown(
                            current.body.ifBlank { strings.noticeDetailNoMoreContent },
                        )
                    }
                }
                if (current.url.isNotBlank()) {
                    Spacer(Modifier.height(16.dp))
                    PillButton(
                        text = strings.noticeDetailOpenInBrowser,
                        onClick = { onOpenUrl(current.url) },
                        modifier = Modifier.fillMaxWidth(),
                        primary = true,
                    )
                }
            }
        }
    }
}
