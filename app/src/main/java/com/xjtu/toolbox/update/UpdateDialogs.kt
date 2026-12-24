package com.xjtu.toolbox.update

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.BuildConfig
import com.xjtu.toolbox.ui.markdown.GithubMarkdown
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.xjtu.toolbox.ui.overlay.MorphSheet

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
    // 画在主窗口根部的同窗口覆盖层里（MorphSheet）：本弹窗由 AppNavigation 直接调用，那一层没有 Scaffold，
    // Overlay* 渲染不出来；同窗口覆盖层不靠 Scaffold，也不用另开窗口（返回键、跟手返回、下拉、点外部都走 closing）。
    // 不设表头：版本号只在题记下的落款里出现一次。正文的滚动、导航条避让由弹层自己做
    MorphSheet(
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
                    append("岱宗盒子 v").append(latest)
                    if (entries.size > 1) append(" · 含 ").append(entries.size).append(" 个版本")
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
            Button(
                onClick = { closing = true },
                modifier = Modifier.fillMaxWidth(),
                colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColorsPrimary(),
            ) {
                Text("知道了", color = MiuixTheme.colorScheme.onPrimary)
            }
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
    val cs = MiuixTheme.colorScheme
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
                color = cs.primary.copy(alpha = 0.32f),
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
                color = cs.onSurface,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            Spacer(Modifier.height(18.dp))
        }
        Box(
            Modifier
                .width(28.dp)
                .height(1.5.dp)
                .background(cs.primary.copy(alpha = 0.55f), RoundedCornerShape(1.dp)),
        )
        Spacer(Modifier.height(10.dp))
        Text(
            caption,
            style = MiuixTheme.textStyles.footnote1,
            letterSpacing = 1.sp,
            color = cs.onSurfaceVariantSummary,
        )
    }
}

/** 多版本叠在一起时的版本小标题：版本号 + 一道细线。 */
@Composable
private fun ChangelogVersionHeader(version: String, quote: String?, first: Boolean) {
    val cs = MiuixTheme.colorScheme
    if (!first) Spacer(Modifier.height(18.dp))
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 6.dp)) {
        Text(
            "v$version",
            style = MiuixTheme.textStyles.subtitle,
            fontWeight = FontWeight.Bold,
            color = cs.primary,
        )
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f).height(1.dp).background(cs.outline.copy(alpha = 0.22f)))
    }
    if (quote != null) {
        Text(
            quote,
            fontFamily = FontFamily.Serif,
            style = MiuixTheme.textStyles.footnote1,
            letterSpacing = 1.sp,
            color = cs.onSurfaceVariantSummary,
            modifier = Modifier.padding(bottom = 6.dp),
        )
    }
}

/** 一条改动：emoji 落在浅色圆底里，正文留足行距。 */
@Composable
private fun ChangelogLine(emoji: String, text: String) {
    val cs = MiuixTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
        Box(
            Modifier.size(32.dp).background(cs.primary.copy(alpha = 0.08f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(emoji, fontSize = 15.sp)
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text,
            style = MiuixTheme.textStyles.body2,
            lineHeight = 22.sp,
            color = cs.onSurface,
            modifier = Modifier.weight(1f).padding(top = 5.dp),
        )
    }
}

/** 已知问题：浅红底的一小块，与改动条目分开。 */
@Composable
private fun ChangelogIssues(issues: List<String>) {
    val cs = MiuixTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .background(cs.error.copy(alpha = 0.07f), RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text("已知问题", style = MiuixTheme.textStyles.footnote1, fontWeight = FontWeight.Bold, color = cs.error)
        issues.forEach { issue ->
            Row(Modifier.padding(top = 6.dp)) {
                Text("·", style = MiuixTheme.textStyles.body2, color = cs.error)
                Spacer(Modifier.width(8.dp))
                Text(issue, style = MiuixTheme.textStyles.body2, lineHeight = 21.sp, color = cs.onSurfaceVariantSummary)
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
    dismissText: String = "稍后提醒",
) {
    val version = updateInfo.version
    val body = updateInfo.notes
    val downloadUrl = updateInfo.downloadUrl
    val releaseUrl = updateInfo.releaseUrl
    val channelLabel = updateInfo.channelLabel
    val isPreview = updateInfo.isPreview

    val show = remember { mutableStateOf(true) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isDownloading by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableFloatStateOf(0f) }
    var downloadedApk by remember { mutableStateOf<java.io.File?>(null) }

    // 画在主窗口根部的同窗口覆盖层里（MorphSheet），不靠 Scaffold、不另开窗口。
    // 关掉统一是 show = false：演完滑出才调 onDismiss（调用方一收到就把这一层移出组合）。
    // 返回键、跟手返回、下拉、点外部都走这里；正文的滚动、导航条避让由弹层自己做
    MorphSheet(
        visible = show.value,
        onDismissRequest = { show.value = false },
        onDismissed = onDismiss,
        anchor = null,
        title = title ?: when {
            updateInfo.prNumber > 0 -> "发现新构建 $version"
            isPreview -> "发现预览版 $version"
            else -> "发现新版本 v$version"
        },
    ) {
        Column(Modifier.fillMaxWidth()) {
            val published = updateInfo.publishedAtMillis.takeIf { it > 0 }?.let {
                java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault())
                    .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
            }
            val meta = listOfNotNull(
                channelLabel.takeIf { it.isNotBlank() }?.let { "来源：$it" },
                published?.let { "发布于 $it" },
            )
            if (meta.isNotEmpty()) {
                Text(
                    meta.joinToString(" · "),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                )
                Spacer(Modifier.height(8.dp))
            }
            if (body.isNotBlank()) {
                GithubMarkdown(body, textStyle = MiuixTheme.textStyles.body2)
            }

            Spacer(Modifier.height(16.dp))

            // PR 测试包要登录 GitHub 才能直接下；没登录就交给浏览器
            val isPr = updateInfo.prNumber > 0
            // 只有 PR 包才去读 GitHub 登录：普通更新不碰那份加密存储
            val github = if (isPr) com.xjtu.toolbox.community.SecureGithubSession.get().login.collectAsState().value else null
            if (isPr && github == null) {
                Button(
                    onClick = {
                        com.xjtu.toolbox.update.PrBuild.open(context, releaseUrl)
                        show.value = false
                    },
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColorsPrimary(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("去浏览器下载", color = MiuixTheme.colorScheme.onPrimary)
                }
                Text(
                    "浏览器里要登录过 GitHub。也可以在「岱宗盒子 Dev」的开发者选项里登录，直接下载安装。",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(top = 8.dp),
                )
            } else if (downloadUrl.isNotEmpty()) {
                if (isDownloading) {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator(
                            progress = downloadProgress,
                            size = 20.dp,
                            strokeWidth = 2.dp,
                            colors = ProgressIndicatorDefaults.progressIndicatorColors(foregroundColor = MiuixTheme.colorScheme.primary)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "${(downloadProgress * 100).toInt()}%",
                            style = MiuixTheme.textStyles.body1,
                            color = MiuixTheme.colorScheme.primary
                        )
                    }
                } else {
                    Button(
                        onClick = {
                            val readyApk = downloadedApk
                            if (readyApk != null && readyApk.exists()) {
                                if (AppUpdater.canInstallPackages(context)) {
                                    AppUpdater.install(context, readyApk)
                                    show.value = false
                                } else {
                                    AppUpdater.requestInstallPermission(context)
                                    com.xjtu.toolbox.platform.showBriefMessage("允许安装后，返回并点击“继续安装”")
                                }
                                return@Button
                            }
                            isDownloading = true
                            downloadProgress = 0f
                            scope.launch {
                                try {
                                    val apkFile = AppUpdater.download(
                                        context,
                                        updateInfo
                                    ) { progress ->
                                        scope.launch { downloadProgress = progress }
                                    }
                                    downloadedApk = apkFile
                                    isDownloading = false
                                    if (AppUpdater.canInstallPackages(context)) {
                                        AppUpdater.install(context, apkFile)
                                        show.value = false
                                    } else {
                                        AppUpdater.requestInstallPermission(context)
                                        com.xjtu.toolbox.platform.showBriefMessage("允许安装后，返回并点击“继续安装”")
                                    }
                                } catch (e: Exception) {
                                    isDownloading = false
                                    com.xjtu.toolbox.platform.showBriefMessage(com.xjtu.toolbox.error.FriendlyError.of(e, "更新"))
                                }
                            }
                        },
                        colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColorsPrimary(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Download, null, Modifier.size(16.dp), tint = MiuixTheme.colorScheme.onPrimary)
                        Spacer(Modifier.width(6.dp))
                        Text(if (downloadedApk != null) "继续安装" else "下载并安装", color = MiuixTheme.colorScheme.onPrimary)
                    }
                }
            }

            // 直接下载被 GitHub 拒掉时还有一条路
            if (isPr && github != null && !isDownloading) {
                Spacer(Modifier.height(8.dp))
                TextButton(
                    text = "去浏览器下载",
                    onClick = {
                        com.xjtu.toolbox.update.PrBuild.open(context, releaseUrl)
                        show.value = false
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = com.xjtu.toolbox.ui.components.appTonalTextButtonColors(),
                )
            }

            Spacer(Modifier.height(8.dp))
            TextButton(
                text = dismissText,
                onClick = { show.value = false },
                modifier = Modifier.fillMaxWidth(),
                colors = com.xjtu.toolbox.ui.components.appTonalTextButtonColors(),
            )
        }
    }
}
