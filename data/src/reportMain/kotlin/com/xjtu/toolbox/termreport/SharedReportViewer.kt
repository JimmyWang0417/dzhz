package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.data.l10n.DataStrings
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
                if (musicOn && musicManual) showBriefMessage(DataStrings.current.termReportScreenCouldNotLoadBackgroundMusic)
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
        DataStrings.current.termReportScreenRefreshingReport.takeIf { busy },
        DataStrings.current.termReportScreenLoadingMusic.takeIf { loadingMusic },
        exportProgress?.let { (done, total) -> DataStrings.current.termReportScreenExporting(done, total) } ?: DataStrings.current.termReportScreenPreparingShare.takeIf { sharing },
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
                        ToolbarIconButton(Icons.Default.Info, DataStrings.current.termReportScreenMissing(missing.joinToString("、") { it.first }), tint = Color(0xFFFDE68A)) { open = true }
                        MissingMenu(open, missing, busy, onDismiss = { open = false }) { route -> open = false; onLoad(route) }
                    }
                    if (v.year != null) {
                        ToolbarIconButton(Icons.Default.Refresh, DataStrings.current.termReportScreenUpdateYearReviewLatestRecords, enabled = !busy && !sharing, onClick = onRefresh)
                    } else if (v.term != null || v.termCode != null) {
                        ToolbarIconButton(Icons.Default.Refresh, DataStrings.current.termReportScreenRefreshIncludeRecentGrades, enabled = !busy && !sharing, onClick = onRefresh)
                    }
                    ToolbarIconButton(
                        icon = if (musicOn) Icons.Default.MusicNote else Icons.Default.MusicOff,
                        label = when {
                            music == null -> DataStrings.current.sharedReportViewerBackgroundMusicOffLocalViewing
                            musicOn -> DataStrings.current.termReportScreenTurnBackgroundMusicOff
                            else -> DataStrings.current.termReportScreenTurnBackgroundMusic
                        },
                        enabled = music != null,
                        tint = if (musicState == MusicState.PLAYING) Color(0xFFFDE68A) else Color.White,
                    ) {
                        musicManual = true
                        musicOn = !musicOn
                    }
                    // 章节目录（页面上不再常驻页码胶囊）
                    ToolbarIconButton(Icons.AutoMirrored.Filled.List, DataStrings.current.termReportScreenChapters, enabled = surface.isAttached && !sharing) {
                        surface.openContents()
                    }
                    Box {
                        var shareMenu by remember { mutableStateOf(false) }
                        ToolbarIconButton(
                            if (surface.supportsExport) Icons.Default.Share else Icons.Default.Lock,
                            if (surface.supportsExport) DataStrings.current.zyxfActionShare else DataStrings.current.sharedReportViewerReportPrivacy,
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
                                    if (ok) hideNumbers = want else showBriefMessage(DataStrings.current.termReportScreenRefreshOlderReviewEnableMasking)
                                }
                            },
                            onShareCurrent = {
                                shareMenu = false
                                if (!surface.isAttached || sharing || changingPrivacy) return@ShareMenu
                                if (hideNumbers && pageModern != true) {
                                    showBriefMessage(DataStrings.current.termReportScreenRefreshOlderReviewMaskDetails)
                                    return@ShareMenu
                                }
                                sharing = true
                                scope.launch {
                                    try {
                                        surface.shareCurrent(DataStrings.current.termReportScreenShare(if (v.year != null) DataStrings.current.termReportScreenYearReview else DataStrings.current.routeTermReport))
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        showBriefMessage(DataStrings.current.sharedReportViewerCouldNotShareImageTry)
                                    } finally {
                                        sharing = false
                                    }
                                }
                            },
                            onExportAll = {
                                shareMenu = false
                                if (!surface.isAttached || sharing || changingPrivacy) return@ShareMenu
                                if (pageModern != true) {
                                    showBriefMessage(DataStrings.current.termReportScreenRefreshOlderReviewEnableBulk)
                                    return@ShareMenu
                                }
                                sharing = true
                                scope.launch {
                                    try {
                                        val album = v.title
                                        val r = surface.exportAll(album) { done, total -> exportProgress = done to total }
                                        when {
                                            r.savedCount == 0 -> showBriefMessage(DataStrings.current.mealReportSaveFailed)
                                            r.failedPages.isNotEmpty() -> showBriefMessage(
                                                DataStrings.current.termReportScreenSavedImagesPageFailedTry(r.savedCount, r.failedPages.joinToString("、")),
                                            )
                                            !r.namedAlbum -> showBriefMessage(DataStrings.current.sharedReportViewerSavedImagesGallery(r.savedCount))
                                            else -> showBriefMessage(DataStrings.current.termReportScreenSavedImagesAlbum(r.savedCount, album))
                                        }
                                        if (r.savedCount > 0) r.share(DataStrings.current.termReportScreenShare(if (v.year != null) DataStrings.current.termReportScreenYearReview else DataStrings.current.routeTermReport))
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        showBriefMessage(DataStrings.current.sharedReportViewerCouldNotExportShareImages)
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
        PopupRow(DataStrings.current.termReportScreenSharePage, onClick = onShareCurrent)
        PopupRow(DataStrings.current.termReportScreenExportAllImages, sub = if (modern) DataStrings.current.termReportScreenSaveOneImagePerPage else DataStrings.current.termReportScreenRefreshOlderReviewUseFeature, onClick = onExportAll)
    }
    val privacySummary = when {
        !modern -> DataStrings.current.termReportScreenRefreshOlderReviewUseFeature
        supportsExport -> DataStrings.current.termReportScreenMaskDetailsSharedExportedImages
        else -> DataStrings.current.sharedReportViewerMaskDetailsViewingReportsDevice
    }
    PopupRow(DataStrings.current.termReportScreenHideGpaSpending, sub = privacySummary, trailing = {
        Text(if (hideNumbers) DataStrings.current.termReportScreenDateLabel else DataStrings.current.termReportScreenOff, color = if (hideNumbers) Color(0xFFFDE68A) else Color.White.copy(alpha = 0.6f), fontSize = 13.sp)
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
        DataStrings.current.termReportScreenCouldNotLoadMaySigned(missing.joinToString("、") { it.first }),
        color = Color.White.copy(alpha = 0.75f), fontSize = 13.sp,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
    )
    missing.forEach { (name, route) -> PopupRow(DataStrings.current.termReportScreenLoad(name), onClick = { if (!busy) onLoad(route) }) }
}

@Composable
private fun ToolbarIconButton(icon: ImageVector, label: String, tint: Color = Color.White, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = label, tint = tint.copy(alpha = if (enabled) 1f else 0.45f), modifier = Modifier.size(20.dp)) }
}
