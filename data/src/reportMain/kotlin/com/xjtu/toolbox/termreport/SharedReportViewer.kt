package com.xjtu.toolbox.termreport

import androidx.compose.ui.input.pointer.pointerInput
import com.xjtu.toolbox.platform.keyValueStore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material.icons.filled.Lock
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.showBriefMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text

enum class MusicState { OFF, LOADING, PLAYING }

/** 学期手账的背景音乐：知晏、Zenn白景《当此刻听见你我》。 */
const val TERM_SONG_ID = 3332739305L

/** 年度手账的背景音乐：欧阳娜娜、Wing《我们终将在音乐里相遇》（纯音乐）。 */
const val YEAR_SONG_ID = 2107579370L

data class ReportImageExport(val savedCount: Int, val failedPages: List<Int>, val namedAlbum: Boolean = true, val share: suspend (String) -> Unit)

interface ReportViewerSurface {
    val isAttached: Boolean
    val modern: Boolean?
    val supportsExport: Boolean get() = true

    @Composable
    fun Mount(html: String, annual: Boolean, modifier: Modifier, onLoad: () -> Unit)

    fun openContents()

    fun setPrivate(value: Boolean, result: (Boolean) -> Unit)

    suspend fun shareCurrent(title: String)

    suspend fun exportAll(album: String, onProgress: (Int, Int) -> Unit): ReportImageExport
}

/**
 * 存下来的 HTML 用 WebView 原样展示，铺满全屏；右上角一个胶囊操作条（刷新、音乐、目录、分享）。
 * 这页不放小岱悬浮球、页面上也不压提示条，保持沉浸；缺数据时胶囊里多一个小图标，点开才给去加载的入口。
 */
@Composable
fun SharedReportViewer(
    v: TermReportViewing,
    busy: Boolean,
    onRefresh: () -> Unit,
    onLoad: (AppRoute) -> Unit,
    surface: ReportViewerSurface,
    music: (@Composable (Long, Boolean, (MusicState) -> Unit, () -> Unit) -> Unit)?,
) {
    val scope = rememberCoroutineScope()
    // 背景音乐默认开；进页自动取直链播放，自动加载失败时静默回退到关闭态，手动点开失败才弹提示
    var musicOn by remember { mutableStateOf(music != null) }
    var musicManual by remember { mutableStateOf(false) }
    var musicState by remember { mutableStateOf(MusicState.OFF) }
    key(v.year != null) {
        // 学期、年度各一首；换了一份看，播放器跟着换
        music?.invoke(
            if (v.year != null) YEAR_SONG_ID else TERM_SONG_ID,
            musicOn,
            { musicState = it },
            {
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
    var hideNumbers by remember(surface) { mutableStateOf(false) }
    var changingPrivacy by remember(surface) { mutableStateOf(false) }
    /**
     * 这份页面支不支持打码和逐页导出：升级前存的旧总结没有这两个接口。null = 还没加载完。
     * 不支持的不让打码开关显示「开」、不让导出，免得以为打了码其实是明文。
     */
    val pageModern = surface.modern
    val privacyOn = hideNumbers && pageModern == true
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
            val html = remember(v.html, introKey) {
                withBodyClasses(v.html, listOfNotNull("native", "nointro".takeIf { introSeen }, "private".takeIf { hideNumbers }))
            }
            surface.Mount(html, v.year != null, Modifier.fillMaxSize()) {
                keyValueStore("term_report_ui").putString(introKey, "1")
            }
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
                        label = when {
                            music == null -> "本机查看模式不播放背景音乐"
                            musicOn -> "关闭背景音乐"
                            else -> "打开背景音乐"
                        },
                        enabled = music != null,
                        tint = if (musicState == MusicState.PLAYING) Color(0xFFFDE68A) else Color.White,
                    ) {
                        musicManual = true
                        musicOn = !musicOn
                    }
                    // 章节目录（页面上不再常驻页码胶囊）
                    ToolbarIconButton(Icons.AutoMirrored.Filled.List, "章节目录", enabled = surface.isAttached && !sharing) {
                        surface.openContents()
                    }
                    Box {
                        var shareMenu by remember { mutableStateOf(false) }
                        ToolbarIconButton(
                            if (surface.supportsExport) Icons.Default.Share else Icons.Default.Lock,
                            if (surface.supportsExport) "分享" else "报告隐私设置",
                            enabled = surface.isAttached && !busy && !sharing,
                        ) { shareMenu = true }
                        ShareMenu(
                            expanded = shareMenu,
                            onDismiss = { shareMenu = false },
                            hideNumbers = privacyOn,
                            modern = pageModern != false,
                            supportsExport = surface.supportsExport,
                            onToggleHide = {
                                if (changingPrivacy || sharing) return@ShareMenu
                                changingPrivacy = true
                                val want = !privacyOn
                                // 先让网页真的打上（或取消）码，确认成功了才改开关
                                surface.setPrivate(want) { ok ->
                                    changingPrivacy = false
                                    if (ok) hideNumbers = want else showBriefMessage("这份是旧版总结，不支持打码，刷新一下就能用")
                                }
                            },
                            onShareCurrent = {
                                shareMenu = false
                                if (!surface.isAttached || sharing || changingPrivacy) return@ShareMenu
                                if (hideNumbers && pageModern != true) {
                                    showBriefMessage("这份是旧版总结，打不了码，刷新一下再分享")
                                    return@ShareMenu
                                }
                                sharing = true
                                scope.launch {
                                    try {
                                        surface.shareCurrent("分享${if (v.year != null) "年度总结" else "学期总结"}")
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        showBriefMessage("图片分享失败，请重试")
                                    } finally {
                                        sharing = false
                                    }
                                }
                            },
                            onExportAll = {
                                shareMenu = false
                                if (!surface.isAttached || sharing || changingPrivacy) return@ShareMenu
                                if (pageModern != true) {
                                    showBriefMessage("这份是旧版总结，不支持一键导出，刷新一下就能用")
                                    return@ShareMenu
                                }
                                sharing = true
                                scope.launch {
                                    try {
                                        val album = v.title
                                        val r = surface.exportAll(album) { done, total -> exportProgress = done to total }
                                        when {
                                            r.savedCount == 0 -> showBriefMessage("图片没存下来，再试一次")
                                            r.failedPages.isNotEmpty() -> showBriefMessage(
                                                "已保存 ${r.savedCount} 张，第 ${r.failedPages.joinToString("、")} 页没存下来，可以再导出一次",
                                            )
                                            !r.namedAlbum -> showBriefMessage("已保存 ${r.savedCount} 张到相册")
                                            else -> showBriefMessage("已保存 ${r.savedCount} 张到相册「岱宗盒子 / $album」")
                                        }
                                        if (r.savedCount > 0) r.share("分享${if (v.year != null) "年度总结" else "学期总结"}")
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        showBriefMessage("图片导出或分享失败，请重试")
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
    supportsExport: Boolean,
    onToggleHide: () -> Unit,
    onShareCurrent: () -> Unit,
    onExportAll: () -> Unit,
) = ToolbarPopup(expanded, onDismiss) {
    if (supportsExport) {
        PopupRow("分享这一页", onClick = onShareCurrent)
        PopupRow("导出全部图片", sub = if (modern) "每页一张，存进相册再一起分享" else "旧版总结不支持，刷新一下就能用", onClick = onExportAll)
    }
    val privacySummary = when {
        !modern -> "旧版总结不支持，刷新一下就能用"
        supportsExport -> "分享、导出的图里打码"
        else -> "在本机浏览报告时打码"
    }
    PopupRow("隐藏 GPA 和消费额", sub = privacySummary, trailing = {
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
