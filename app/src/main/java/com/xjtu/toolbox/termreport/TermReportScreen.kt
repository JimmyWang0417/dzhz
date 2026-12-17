package com.xjtu.toolbox.termreport

import androidx.compose.ui.input.pointer.pointerInput
import com.xjtu.toolbox.platform.keyValueStore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.widthIn
import android.annotation.SuppressLint
import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.MusicOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.xjtu.toolbox.card.shareImage
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.showBriefMessage
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text

@Composable
fun TermReportScreen(onBack: () -> Unit, onNavigate: (AppRoute) -> Unit) {
    val context = LocalContext.current
    val env = remember(context) { AndroidTermReportEnv(context) }
    TermReportPage(
        env = env,
        onBack = onBack,
        onNavigate = onNavigate,
        logoDataUri = { TermReportExport.logoDataUri(context) },
        showDebugExamples = com.xjtu.toolbox.BuildConfig.DEBUG,
    ) { report, busy, onRefresh, onLoad ->
        ReportViewer(report, busy, onRefresh, onLoad)
    }
}

/**
 * 存下来的 HTML 用 WebView 原样展示，铺满全屏；右上角一个胶囊操作条（刷新、音乐、目录、分享）。
 * 这页不放小岱悬浮球、页面上也不压提示条，保持沉浸；缺数据时胶囊里多一个小图标，点开才给去加载的入口。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ReportViewer(
    v: TermReportViewing,
    busy: Boolean,
    onRefresh: () -> Unit,
    onLoad: (AppRoute) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var webView by remember { mutableStateOf<WebView?>(null) }
    // 背景音乐默认开；进页自动取直链播放，自动加载失败时静默回退到关闭态，手动点开失败才弹提示
    var musicOn by remember { mutableStateOf(true) }
    var musicManual by remember { mutableStateOf(false) }
    var musicState by remember { mutableStateOf(MusicState.OFF) }
    key(v.year != null) {
        // 学期、年度各一首；换了一份看，播放器跟着换
        BackgroundMusic(
            songId = if (v.year != null) YEAR_SONG_ID else TERM_SONG_ID,
            playing = musicOn,
            onStateChange = { musicState = it },
            onFailed = {
                if (musicOn && musicManual) showBriefMessage("背景音乐加载失败，请稍后重试")
                musicOn = false
                musicState = MusicState.OFF
            },
        )
    }
    var sharing by remember { mutableStateOf(false) }
    /** 开场序幕每个学期只放一次：看过的再打开直接进封面（给 body 加 nointro）。 */
    val introKey = "intro:" + (v.year?.let { "year-$it" } ?: v.termCode ?: "demo")
    val introSeen = remember(introKey) { keyValueStore("term_report_ui").getString(introKey) != null }
    /** 分享时把 GPA、消费额这类数字打码。 */
    var hideNumbers by remember { mutableStateOf(false) }
    /**
     * 这份页面支不支持打码和逐页导出：升级前存的旧总结没有这两个接口。null = 还没加载完。
     * 不支持的不让打码开关显示「开」、不让导出，免得以为打了码其实是明文。
     */
    val pageModern = remember { mutableStateOf<Boolean?>(null) }
    val privacyOn = hideNumbers && pageModern.value == true
    /** 一键导出进行到第几张。 */
    var exportProgress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val loadingMusic = musicOn && musicState == MusicState.LOADING
    val toolbarStatus = listOfNotNull(
        "正在刷新报告".takeIf { busy },
        "正在加载音乐".takeIf { loadingMusic },
        exportProgress?.let { (done, total) -> "正在导出 $done/$total" } ?: "正在准备分享".takeIf { sharing },
    ).joinToString(" · ")
    val missing = v.missing.orEmpty()
    Column(Modifier.fillMaxSize().background(Color(0xFF101426))) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        // 缺省 WRAP_CONTENT 时页面视口高度为 0，`height:100%` 的滚动容器塌掉，整页空白
                        layoutParams = android.view.ViewGroup.LayoutParams(
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        // 年度总结是米白纸面：底色跟着换，加载前不闪一下深色
                        setBackgroundColor(if (v.year != null) 0xFFF6F0E4.toInt() else 0xFF101426.toInt())
                        settings.javaScriptEnabled = true
                        // 锁定网页文字缩放为 100%，避免系统超大字体把单页排版撑爆
                        settings.textZoom = 100
                        // 报告里的链接（去 GitHub 点星）交给浏览器，不在报告里跳走
                        webViewClient = object : android.webkit.WebViewClient() {
                            override fun onPageFinished(view: WebView, url: String?) {
                                view.evaluateJavascript(
                                    "typeof window.__setPrivate==='function'&&typeof window.__slideParts==='function'",
                                ) { pageModern.value = it == "true" }
                            }

                            override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean {
                                // 只放 https 出去（去 GitHub 点星）；别的协议一律不跳
                                if (request.url.scheme == "https") {
                                    runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, request.url)) }
                                }
                                return true
                            }
                        }
                        // 揭晓、盖章那一下的触感：网页里 DzHaptic.tick()
                        addJavascriptInterface(object {
                            @android.webkit.JavascriptInterface
                            fun tick() {
                                post { performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM) }
                            }
                        }, "DzHaptic")
                        webView = this
                    }
                },
                update = {
                    if (it.tag != v.html) {
                        it.tag = v.html
                        // 按当前状态给 body 加 class：看过开场的跳过开场；刷新前开着打码的，重新载入后也还打着码
                        // native：顶栏已有目录按钮，网页自己那个藏起来
                        val html = withBodyClasses(v.html, listOfNotNull("native", "nointro".takeIf { introSeen }, "private".takeIf { hideNumbers }))
                        pageModern.value = null
                        it.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
                        keyValueStore("term_report_ui").putString(introKey, "1")
                    }
                },
                onRelease = { it.destroy() },
                modifier = Modifier.fillMaxSize(),
            )
            // 截图期间吃掉所有触摸：手一滑就会把别的页、翻页中间那一帧截进去
            if (sharing) {
                Box(Modifier.matchParentSize().pointerInput(Unit) {
                    awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
                })
            }
            Column(
                Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(12.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    Modifier.clip(CircleShape)
                        .background(Color(0xFF101426).copy(alpha = 0.56f))
                        .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (missing.isNotEmpty()) Box {
                        var open by remember { mutableStateOf(false) }
                        ToolbarIconButton(Icons.Default.Info, "还没读到${missing.joinToString("、") { it.first }}", tint = Color(0xFFFDE68A)) { open = true }
                        MissingMenu(open, missing, busy, onDismiss = { open = false }) { route -> open = false; onLoad(route) }
                    }
                    if (v.year != null) {
                        ToolbarIconButton(Icons.Default.Refresh, "按最新的记录重新整理这一年", enabled = !busy && !sharing, onClick = onRefresh)
                    } else if (v.term != null || v.termCode != null) {
                        ToolbarIconButton(Icons.Default.Refresh, "刷新一下，补上新出的成绩", enabled = !busy && !sharing, onClick = onRefresh)
                    }
                    ToolbarIconButton(
                        icon = if (musicOn) Icons.Default.MusicNote else Icons.Default.MusicOff,
                        label = if (musicOn) "关闭背景音乐" else "打开背景音乐",
                        tint = if (musicState == MusicState.PLAYING) Color(0xFFFDE68A) else Color.White,
                    ) {
                        musicManual = true
                        musicOn = !musicOn
                    }
                    // 章节目录（页面上不再常驻页码胶囊）
                    ToolbarIconButton(Icons.AutoMirrored.Filled.List, "章节目录", enabled = webView != null && !sharing) {
                        webView?.evaluateJavascript("window.__openToc && window.__openToc()", null)
                    }
                    Box {
                        var shareMenu by remember { mutableStateOf(false) }
                        ToolbarIconButton(Icons.Default.Share, "分享", enabled = webView != null && !busy && !sharing) { shareMenu = true }
                        ShareMenu(
                            expanded = shareMenu,
                            onDismiss = { shareMenu = false },
                            hideNumbers = privacyOn,
                            modern = pageModern.value != false,
                            onToggleHide = {
                                val want = !privacyOn
                                // 先让网页真的打上（或取消）码，确认成功了才改开关
                                webView?.evaluateJavascript(
                                    "(window.__setPrivate&&(window.__setPrivate($want),document.body.classList.contains('private')===$want))===true",
                                ) { ok -> if (ok == "true") hideNumbers = want else showBriefMessage("这份是旧版总结，不支持打码，刷新一下就能用") }
                            },
                            onShareCurrent = {
                                shareMenu = false
                                val w = webView ?: return@ShareMenu
                                if (hideNumbers && pageModern.value != true) {
                                    showBriefMessage("这份是旧版总结，打不了码，刷新一下再分享")
                                    return@ShareMenu
                                }
                                sharing = true
                                scope.launch {
                                    try {
                                        val bmp = TermReportExport.captureCurrent(context, w)
                                        shareImage(context, bmp.asImageBitmap(), "term-report.png", "分享${if (v.year != null) "年度总结" else "学期总结"}")
                                    } finally {
                                        sharing = false
                                    }
                                }
                            },
                            onExportAll = {
                                shareMenu = false
                                val w = webView ?: return@ShareMenu
                                if (pageModern.value != true) {
                                    showBriefMessage("这份是旧版总结，不支持一键导出，刷新一下就能用")
                                    return@ShareMenu
                                }
                                sharing = true
                                scope.launch {
                                    try {
                                        val album = v.title
                                        val r = TermReportExport.exportAll(context, w, album) { done, total -> exportProgress = done to total }
                                        when {
                                            r.saved.isEmpty() -> showBriefMessage("图片没存下来，再试一次")
                                            r.failedPages.isNotEmpty() -> showBriefMessage(
                                                "已保存 ${r.saved.size} 张，第 ${r.failedPages.joinToString("、")} 页没存下来，可以再导出一次",
                                            )
                                            else -> showBriefMessage("已保存 ${r.saved.size} 张到相册「岱宗盒子 / $album」")
                                        }
                                        if (r.saved.isNotEmpty()) {
                                            TermReportExport.shareAll(context, r.saved, "分享${if (v.year != null) "年度总结" else "学期总结"}")
                                        }
                                    } finally {
                                        exportProgress = null
                                        sharing = false
                                    }
                                }
                            },
                        )
                    }
                }
                if (toolbarStatus.isNotEmpty()) {
                    Text(
                        "$toolbarStatus…", color = Color.White, fontSize = 12.sp,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF101426).copy(alpha = 0.85f))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        }
    }
}

/** 顶栏胶囊下面弹出的一张深色小卡（分享菜单、缺数据说明共用）。 */
@Composable
private fun ToolbarPopup(expanded: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    if (!expanded) return
    androidx.compose.ui.window.Popup(
        alignment = Alignment.TopEnd,
        offset = androidx.compose.ui.unit.IntOffset(0, with(LocalDensity.current) { 52.dp.roundToPx() }),
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.PopupProperties(focusable = true),
    ) {
        Column(
            Modifier.widthIn(min = 220.dp, max = 300.dp).clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF1B1F3B)).border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp))
                .padding(vertical = 6.dp),
            content = content,
        )
    }
}

@Composable
private fun PopupRow(text: String, sub: String? = null, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(text, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            if (sub != null) Text(sub, color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp)
        }
        trailing?.invoke()
    }
}

/** 分享：这一页 / 全部导出到相册 / 打码开关。 */
@Composable
private fun ShareMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    hideNumbers: Boolean,
    /** false = 升级前存的旧总结：不支持打码和一键导出，提示刷新。 */
    modern: Boolean,
    onToggleHide: () -> Unit,
    onShareCurrent: () -> Unit,
    onExportAll: () -> Unit,
) = ToolbarPopup(expanded, onDismiss) {
    PopupRow("分享这一页", onClick = onShareCurrent)
    PopupRow("导出全部图片", sub = if (modern) "每页一张，存进相册再一起分享" else "旧版总结不支持，刷新一下就能用", onClick = onExportAll)
    PopupRow("隐藏 GPA 和消费额", sub = if (modern) "分享、导出的图里打码" else "旧版总结不支持，刷新一下就能用", trailing = {
        Text(if (hideNumbers) "开" else "关", color = if (hideNumbers) Color(0xFFFDE68A) else Color.White.copy(alpha = 0.6f), fontSize = 13.sp)
    }, onClick = onToggleHide)
}

/** 缺数据：说清楚哪几块没读到，给去加载的入口（加载完回来会自动补进这份报告）。 */
@Composable
private fun MissingMenu(
    expanded: Boolean,
    missing: List<Pair<String, AppRoute>>,
    busy: Boolean,
    onDismiss: () -> Unit,
    onLoad: (AppRoute) -> Unit,
) = ToolbarPopup(expanded, onDismiss) {
    Text(
        "还没读到${missing.joinToString("、") { it.first }}。可能没登录，或学校系统暂时连不上。打开对应页面加载一次，回来会自动补上。",
        color = Color.White.copy(alpha = 0.75f), fontSize = 13.sp,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
    )
    missing.forEach { (name, route) -> PopupRow("去加载$name", onClick = { if (!busy) onLoad(route) }) }
}

@Composable
private fun ToolbarIconButton(icon: ImageVector, label: String, tint: Color = Color.White, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = label, tint = tint.copy(alpha = if (enabled) 1f else 0.45f), modifier = Modifier.size(20.dp)) }
}
