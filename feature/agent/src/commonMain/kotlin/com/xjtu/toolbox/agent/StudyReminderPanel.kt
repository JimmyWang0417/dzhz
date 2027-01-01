package com.xjtu.toolbox.agent

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.foundation.background
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.xjtu.toolbox.ui.components.SearchFromTop
import io.github.dzhz.ui.background.OpaquePageOverWallpaper
import io.github.dzhz.ui.controls.AppCheckbox
import io.github.dzhz.ui.controls.ChoiceTile
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.fields.SearchField
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.lists.PreferenceItem
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.overlay.OverlayLayer
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.overlay.RoundSheet
import io.github.dzhz.ui.page.PageLevelContent
import io.github.dzhz.ui.page.rememberPageLevel
import io.github.dzhz.ui.surface.ContinuousRoundedShape
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.xjtudzhz.pinyin.matchesSearch

enum class StudyAccess(val action: String) {
    NOTIFICATIONS("允许常驻通知"),
    USAGE("允许使用情况访问"),
    ACCESSIBILITY("打开无障碍设置"),
    OVERLAY("允许悬浮窗"),
    READY("开始督学"),
}

/** @property minutes 近 7 天用了多久；没有使用情况访问权限时为 0，不显示 */
data class StudyApp(val id: String, val name: String, val minutes: Int = 0)

/** 两个入口共用子页。保留父页及滚动位置，返回只关闭督学设置。 */
@Composable
fun StudySettingsEntry(running: Boolean, page: @Composable (close: () -> Unit) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    ArrowPreference(title = "小岱督学", summary = if (running) "督学中" else "未开启", onClick = { open = true })
    val level = rememberPageLevel(open)
    val visible by remember(level) { derivedStateOf { level.cover > 0f } }
    if (!open && !visible) return

    val close = { open = false }
    val content: @Composable () -> Unit = {
        PageLevelContent(level, onBack = close) {
            OpaquePageOverWallpaper { page(close) }
        }
    }
    if (!OverlayLayer(interactive = open) { content() }) {
        // 独立窗口里的推送设置没有主窗口的覆盖层。
        Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) { content() }
    }
}

@Composable
fun StudyReminderPanel(
    running: Boolean,
    access: StudyAccess,
    selected: Set<String>,
    loadApps: suspend () -> List<StudyApp>,
    loadIcon: suspend (id: String) -> ImageBitmap?,
    saveSelection: (Set<String>) -> Unit,
    onAction: () -> Unit,
    experimental: Boolean,
    onExperimentalChange: (Boolean) -> Unit,
) {
    var picking by remember { mutableStateOf(false) }
    val needsSelection = !running && selected.isEmpty()
    StudyPreview(running)
    SolidCard(Modifier.fillMaxWidth()) {
        if (!needsSelection) PreferenceItem(
            title = "提醒应用",
            value = "已选 ${selected.size} 个",
            showChevron = !running,
            onClick = if (running) null else ({ picking = true }),
        )
        StudyDetectionMode(running, experimental, onExperimentalChange)
    }
    PillButton(
        when {
            running -> "停止督学"
            needsSelection -> "选择应用"
            else -> access.action
        },
        { if (needsSelection) picking = true else onAction() },
        Modifier.fillMaxWidth(), primary = true,
    )
    Text(
        "不保存或上传使用记录，不调用 AI。应用名单随存档和 WebDAV 同步，权限与检测方式不同步。",
        style = DzhzTheme.type.note, color = DzhzTheme.colors.muted,
    )
    StudyPicker(picking, selected, loadApps, loadIcon, saveSelection, dismiss = { picking = false })
}

@Composable
private fun StudyPreview(running: Boolean) {
    var preview by remember { mutableIntStateOf(1) }
    SolidCard(Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (running) "督学中 · 点通知可停止" else "提醒预览 · 点气泡换一句", style = DzhzTheme.type.small)
            Row(Modifier.fillMaxWidth(), Arrangement.End) {
                StudyBubble(StudyReminder.lines[preview]) { preview = (preview + 1) % StudyReminder.lines.size }
            }
            Text("打开选中的应用时，小岱会探头提醒 5 秒。每 5 分钟最多提醒一次。", style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
        }
    }
}

@Composable
private fun StudyPicker(
    show: Boolean,
    selected: Set<String>,
    loadApps: suspend () -> List<StudyApp>,
    loadIcon: suspend (id: String) -> ImageBitmap?,
    saveSelection: (Set<String>) -> Unit,
    dismiss: () -> Unit,
) = RoundSheet(show = show, title = "在哪些应用里提醒", onDismissRequest = dismiss, sideMargin = 8.dp, halfFirst = false) {
    val apps by produceState<List<StudyApp>?>(null) { value = loadApps() }
    val icons = remember { mutableStateMapOf<String, ImageBitmap>() }
    var draft by remember { mutableStateOf(selected) }
    var query by remember { mutableStateOf("") }
    Column(Modifier.padding(bottom = 16.dp), Arrangement.spacedBy(8.dp)) {
        val inset = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
        SearchField(query = query, onQueryChange = { query = it }, label = "搜索应用", modifier = inset)
        val matches = remember(apps, query) { apps.orEmpty().filter { query.isBlank() || it.name.matchesSearch(query.trim()) } }
        val listState = rememberLazyListState()
        SearchFromTop(listState, query, matches)
        when {
            apps == null -> LoadingState(message = "正在读取应用列表…", compact = true)
            matches.isEmpty() -> EmptyState("没有找到应用", compact = true)
            else -> LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth(), listState) {
                items(matches, key = { it.id }) { app ->
                    LaunchedEffect(app.id) { if (app.id !in icons) loadIcon(app.id)?.let { icons[app.id] = it } }
                    val on = app.id in draft
                    ListRow(
                        app.name, note = usageText(app.minutes),
                        leading = {
                            Box(Modifier.size(36.dp)) { icons[app.id]?.let { Image(it, null, Modifier.fillMaxSize()) } }
                        },
                        trailing = { AppCheckbox(on, null) },
                        onClick = { draft = if (on) draft - app.id else draft + app.id },
                    )
                }
            }
        }
        PillButton("保存（已选 ${draft.size} 个）", { saveSelection(draft); dismiss() }, inset, primary = true)
    }
}

private fun usageText(minutes: Int): String = when {
    minutes <= 0 -> ""
    minutes < 60 -> "近 7 天 $minutes 分钟"
    else -> "近 7 天 ${minutes / 60} 小时" + (minutes % 60).let { if (it == 0) "" else " $it 分钟" }
}

private enum class DetectionDialog { OPTIONS, CONFIRM }

private const val PERMISSION_NOTICE = "高敏感权限，停止督学后需手动撤销"

@Composable
private fun StudyDetectionMode(running: Boolean, experimental: Boolean, onExperimentalChange: (Boolean) -> Unit) {
    var dialog by remember(running, experimental) { mutableStateOf<DetectionDialog?>(null) }
    PreferenceItem(
        title = "检测方式",
        summary = if (running) "停止督学后才能切换" else null,
        value = if (experimental) "无障碍检测" else "低频检测",
        enabled = !running,
        showChevron = !running,
        onClick = { dialog = DetectionDialog.OPTIONS },
    )
    if (experimental) NoticeBar(PERMISSION_NOTICE, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), tone = NoticeTone.Danger)
    when (dialog) {
        DetectionDialog.OPTIONS -> StudyDetectionChoices(experimental, dismiss = { dialog = null }) { selected ->
            dialog = if (selected && !experimental) DetectionDialog.CONFIRM else null
            if (!selected && experimental) onExperimentalChange(false)
        }
        DetectionDialog.CONFIRM -> StudyDetectionConsent(
            dismiss = { dialog = null },
            confirm = {
                dialog = null
                onExperimentalChange(true)
            },
        )
        null -> Unit
    }
}

@Composable
private fun StudyDetectionChoices(experimental: Boolean, dismiss: () -> Unit, choose: (Boolean) -> Unit) {
    RoundDialog(show = true, title = "选择检测方式", onDismissRequest = dismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).selectableGroup(), Arrangement.spacedBy(10.dp)) {
                ChoiceTile(
                    "低频检测", !experimental, multiple = false, onClick = { choose(false) }, modifier = Modifier.fillMaxWidth(),
                    note = "默认方式。约每 10 秒检查一次前台应用，需要使用情况访问权限。",
                )
                ChoiceTile(
                    "无障碍检测（实验性）", experimental, multiple = false, onClick = { choose(true) }, modifier = Modifier.fillMaxWidth(),
                    note = "在窗口切换时检查应用包名，不读取页面内容。部分系统可能漏报。$PERMISSION_NOTICE。",
                )
            }
            PillButton("取消", dismiss, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun StudyDetectionConsent(dismiss: () -> Unit, confirm: () -> Unit) {
    RoundDialog(show = true, title = "切换到无障碍检测？", onDismissRequest = dismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(
                "Android 无障碍服务属于高敏感权限，可感知其他应用的窗口变化。督学期间，小岱只使用窗口切换时的应用包名，在本机判断是否要提醒你。" +
                    "不读取页面内容，不代你点击，不保存或上传使用记录。\n\n" +
                    "同意仅切换检测模式。服务需在系统设置中手动开启，停止督学后也需手动关闭。若安装 APK 后系统提示「受限设置」，可返回选择低频检测。",
                modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                style = DzhzTheme.type.small,
            )
            DialogButtons("同意并切换", confirm, cancel = "取消", onCancel = dismiss)
        }
    }
}

@Composable
fun StudyBubble(message: String, dismiss: () -> Unit) {
    val style = pidaiNavAppearance()
    Row(
        Modifier.widthIn(max = 280.dp).clip(ContinuousRoundedShape(Corners.Card))
            .background(DzhzTheme.colors.sheet).clickable(onClick = dismiss)
            .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(message, modifier = Modifier.weight(1f, fill = false), color = DzhzTheme.colors.ink)
        PidaiNavButton(onClick = dismiss, cast = style.cast, shape = style.shape, ink = style.ink, stance = PidaiBeat.PEEK)
    }
}
