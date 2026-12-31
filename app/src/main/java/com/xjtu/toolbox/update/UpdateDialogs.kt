package com.xjtu.toolbox.update

import io.github.dzhz.ui.controls.ButtonPhase
import io.github.dzhz.ui.theme.TextSizes
import io.github.dzhz.ui.theme.strong
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.surface.AppInsetColor
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import io.github.dzhz.ui.lists.SectionDivider
import io.github.dzhz.ui.controls.IconTile
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.controls.PillButton
import com.xjtu.toolbox.ui.markdown.GithubMarkdown
import io.github.dzhz.ui.overlay.ElementSheet
import com.xjtu.toolbox.app.l10n.AppStrings

// ══════════════════════════════════════════
//  本地 What's New 弹窗 —— 堆叠展示版
// ══════════════════════════════════════════

@Composable
internal fun UpdateNoticeDialog(
    entries: List<Pair<String, VersionChangelog>>,
    show: MutableState<Boolean>,
    fromVersion: String? = null,
    onDismiss: () -> Unit
) {
    if (entries.isEmpty()) return
    // 关掉时先演完滑出、再交给调用方（调用方一收到就把这一层移出组合，来不及演）
    var closing by remember { mutableStateOf(false) }
    val latest = entries.first().first
    // 画在主窗口根部的同窗口覆盖层里（ElementSheet）：本弹窗由 AppNavigation 直接调用，那一层没有 Scaffold，
    // Overlay* 渲染不出来；同窗口覆盖层不靠 Scaffold，也不用另开窗口（返回键、跟手返回、下拉、点外部都走 closing）。
    // 不设表头：版本号只在题记下的落款里出现一次。正文的滚动、导航条避让由弹层自己做
    ElementSheet(
        visible = show.value && !closing,
        onDismissRequest = { closing = true },
        onDismissed = onDismiss,
        anchor = null,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // 卷首：最新那一版的 🪶 引言单独放大，像一本书的题记
            ChangelogEpigraph(
                quote = entries.first().second.quote,
                caption = buildString {
                    append(AppStrings.current.updateChangelogTitle(latest))
                    if (entries.size > 1) append(AppStrings.current.updateChangelogCount(entries.size))
                },
            )
            entries.forEachIndexed { index, (version, changelog) ->
                if (entries.size > 1) {
                    // 叠了几个版本时每版一个小标题；旧版本的题记缩成一行小字跟在标题下
                    ChangelogVersionHeader(version, quote = changelog.quote.takeIf { index > 0 }, first = index == 0)
                }
                changelog.notes.forEach { (emoji, text) -> ChangelogLine(emoji, text) }
                if (changelog.issues.isNotEmpty()) ChangelogIssues(changelog.issues)
            }
            Spacer(Modifier.height(20.dp))
            PillButton(
                text = AppStrings.current.updateGotIt,
                onClick = { closing = true },
                modifier = Modifier.fillMaxWidth(),
                primary = true,
            )
        }
    }
}

/** 每版第一条 🪶 是题记（一句引言），不算改动条目。 */
private const val QUOTE_MARK = "🪶"

private val VersionChangelog.quote: String? get() = items.firstOrNull { it.first == QUOTE_MARK }?.second

private val VersionChangelog.notes: List<Pair<String, String>> get() = items.filterNot { it.first == QUOTE_MARK }

/** 两句的引言在逗号处断成两行，像诗；断不匀（一边过长）就让它自然换行。 */
private fun verse(quote: String): String {
    val cut = quote.indexOfFirst { it == '，' || it == '；' }
    if (cut <= 0 || cut == quote.lastIndex) return quote
    val head = quote.substring(0, cut + 1)
    val tail = quote.substring(cut + 1)
    return if (head.length <= 14 && tail.length <= 14) "$head\n$tail" else quote
}

/** 卷首题记：大号衬线字、居中，进场时缓缓浮起。 */
@Composable
private fun ChangelogEpigraph(quote: String?, caption: String) {
    val cs = DzhzTheme.colors
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(900), label = "epigraph-alpha")
    val rise by animateFloatAsState(if (shown) 0f else 14f, tween(900), label = "epigraph-rise")
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 24.dp)
            .graphicsLayer {
                this.alpha = alpha
                translationY = rise * density
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (quote != null) {
            Text(
                "“",
                fontFamily = FontFamily.Serif,
                fontSize = 54.sp,
                lineHeight = 54.sp,
                color = cs.accent.copy(alpha = 0.32f),
                modifier = Modifier.height(34.dp),
            )
            Text(
                verse(quote),
                fontFamily = FontFamily.Serif,
                fontSize = 21.sp,
                lineHeight = 36.sp,
                letterSpacing = 2.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                color = cs.ink,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            Spacer(Modifier.height(18.dp))
        }
        Spacer(Modifier.height(10.dp))
        Text(
            caption,
            style = DzhzTheme.type.note,
            letterSpacing = 1.sp,
            color = cs.muted,
        )
    }
}

/** 多版本叠在一起时的版本小标题：版本号 + 一道细线。 */
@Composable
private fun ChangelogVersionHeader(version: String, quote: String?, first: Boolean) {
    val cs = DzhzTheme.colors
    if (!first) Spacer(Modifier.height(18.dp))
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 6.dp)) {
        Text(
            "v$version",
            style = DzhzTheme.type.small.strong,
            fontWeight = FontWeight.Bold,
            color = cs.accent,
        )
        Spacer(Modifier.width(10.dp))
        SectionDivider(startInset = 0.dp, endInset = 0.dp, modifier = Modifier.weight(1f))
    }
    if (quote != null) {
        Text(
            quote,
            fontFamily = FontFamily.Serif,
            style = DzhzTheme.type.note,
            letterSpacing = 1.sp,
            color = cs.muted,
            modifier = Modifier.padding(bottom = 6.dp),
        )
    }
}

/** 一条改动：emoji 落在浅色圆底里，正文留足行距。 */
@Composable
private fun ChangelogLine(emoji: String, text: String) {
    val cs = DzhzTheme.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
        IconTile(cs.accent, size = 32.dp) {
            Text(emoji, fontSize = TextSizes.Small)
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text,
            style = DzhzTheme.type.small,
            lineHeight = 22.sp,
            color = cs.ink,
            modifier = Modifier.weight(1f).padding(top = 5.dp),
        )
    }
}

/** 已知问题：浅红底的一小块，与改动条目分开。 */
@Composable
private fun ChangelogIssues(issues: List<String>) {
    val cs = DzhzTheme.colors
    SolidCard(Modifier.fillMaxWidth().padding(top = 10.dp), color = AppInsetColor, corner = Corners.Block, padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
        Text(AppStrings.current.updateKnownIssues, style = DzhzTheme.type.note, fontWeight = FontWeight.Bold, color = cs.danger)
        issues.forEach { issue ->
            Row(Modifier.padding(top = 6.dp)) {
                Text("·", style = DzhzTheme.type.small, color = cs.danger)
                Spacer(Modifier.width(8.dp))
                Text(issue, style = DzhzTheme.type.small, lineHeight = 21.sp, color = cs.muted)
            }
        }
    }
}

// ══════════════════════════════════════════
//  自动更新弹窗（启动时后台检查到新版本时弹出）
// ══════════════════════════════════════════

@Composable
fun AutoUpdateDialog(
    updateInfo: AppUpdateInfo,
    onDismiss: () -> Unit,
    /** 不给就按「发现新版本 / 预览版」；主应用里安装 Dev 应用时换成自己的标题。 */
    title: String? = null,
    dismissText: String = AppStrings.current.updateRemindLater,
) {
    val version = updateInfo.version
    val body = updateInfo.notes
    val downloadUrl = updateInfo.downloadUrl
    val releaseUrl = updateInfo.releaseUrl
    val channelLabel = updateInfo.channelLabel
    val isPreview = updateInfo.isPreview

    val show = remember { mutableStateOf(true) }
    val context = LocalContext.current
    // 下载不归弹窗管（见 [UpdateDownloads]）：收起后继续下，再打开看到的是当前进度
    val download = UpdateDownloads.state.collectAsState().value?.takeIf { it.info.samePackage(updateInfo) }
    val running = (download as? UpdateDownloads.State.Running)?.takeUnless { it.quiet }
    // 在这里等着下完、已经弹出安装的，弹窗跟着收起；没有安装权限时留着，回来还能点
    var waited by remember { mutableStateOf(false) }
    LaunchedEffect(running != null, download is UpdateDownloads.State.Ready) {
        if (running != null) waited = true
        else if (waited && download is UpdateDownloads.State.Ready && AppUpdater.canInstallPackages(context)) show.value = false
    }

    // 画在主窗口根部的同窗口覆盖层里（ElementSheet），不靠 Scaffold、不另开窗口。
    // 关掉统一是 show = false：演完滑出才调 onDismiss（调用方一收到就把这一层移出组合）。
    // 返回键、跟手返回、下拉、点外部都走这里；正文的滚动、导航条避让由弹层自己做
    ElementSheet(
        visible = show.value,
        onDismissRequest = { show.value = false },
        onDismissed = onDismiss,
        anchor = null,
        title = title ?: when {
            updateInfo.prNumber > 0 -> AppStrings.current.updateFoundBuild(version)
            isPreview -> AppStrings.current.updateFoundPreview(version)
            else -> AppStrings.current.updateFoundVersion(version)
        },
    ) {
        Column(Modifier.fillMaxWidth()) {
            val published = updateInfo.publishedAtMillis.takeIf { it > 0 }?.let {
                java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault())
                    .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
            }
            val meta = listOfNotNull(
                channelLabel.takeIf { it.isNotBlank() }?.let { AppStrings.current.updateSource(it) },
                published?.let { AppStrings.current.updatePublishedAt(it) },
            )
            if (meta.isNotEmpty()) {
                Text(
                    meta.joinToString(" · "),
                    style = DzhzTheme.type.small,
                    color = DzhzTheme.colors.muted
                )
                Spacer(Modifier.height(8.dp))
            }
            if (body.isNotBlank()) {
                GithubMarkdown(body, textStyle = DzhzTheme.type.small)
            }

            Spacer(Modifier.height(16.dp))

            // PR 测试包要登录 GitHub 才能直接下；没登录就交给浏览器
            val isPr = updateInfo.prNumber > 0
            // 只有 PR 包才去读 GitHub 登录：普通更新不碰那份加密存储
            val github = if (isPr) com.xjtu.toolbox.community.SecureGithubSession.get().login.collectAsState().value else null
            if (isPr && github == null) {
                PillButton(
                    text = AppStrings.current.updateDownloadInBrowser,
                    onClick = {
                        com.xjtu.toolbox.update.PrBuild.open(context, releaseUrl)
                        show.value = false
                    },
                    primary = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    AppStrings.current.updateGithubBrowserHint,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                    modifier = Modifier.padding(top = 8.dp),
                )
            } else if (downloadUrl.isNotEmpty()) {
                if (running != null) {
                    PillButton(
                        AppStrings.current.updateDownloadingBtn, { }, Modifier.fillMaxWidth(), primary = true, phase = ButtonPhase.Busy, progress = { running.percent / 100f }, busyText = AppStrings.current.updateDownloadingPercent(running.percent),
                    )
                } else {
                    if (download is UpdateDownloads.State.Failed) {
                        Text(
                            download.message,
                            style = DzhzTheme.type.note,
                            color = DzhzTheme.colors.danger,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                    PillButton(
                        // 已经下好的（含 Wi-Fi 下提前下好的）直接弹安装
                        onClick = { UpdateDownloads.start(context, updateInfo) },
                        primary = true,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Download, null, Modifier.size(16.dp), tint = DzhzTheme.colors.onAccent)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            when (download) {
                                is UpdateDownloads.State.Ready -> AppStrings.current.updateInstallNow
                                is UpdateDownloads.State.Failed -> AppStrings.current.updateResumeDownload
                                else -> AppStrings.current.updateDownloadAndInstall
                            },
                            color = DzhzTheme.colors.onAccent,
                        )
                    }
                }
            }

            // 直接下载被 GitHub 拒掉时还有一条路
            if (isPr && github != null && running == null) {
                Spacer(Modifier.height(8.dp))
                PillButton(
                    text = AppStrings.current.updateDownloadInBrowser,
                    onClick = {
                        com.xjtu.toolbox.update.PrBuild.open(context, releaseUrl)
                        show.value = false
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(Modifier.height(8.dp))
            // 开始下载后这一行分成左右两颗，行数不变，弹窗不会跳
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
                if (running != null) PillButton(
                    text = AppStrings.current.updateCancelDownload,
                    onClick = { waited = false; UpdateDownloads.cancel() },
                    modifier = Modifier.weight(1f),
                )
                PillButton(
                    text = if (running != null) AppStrings.current.updateDownloadInBg else dismissText,
                    onClick = { show.value = false },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
