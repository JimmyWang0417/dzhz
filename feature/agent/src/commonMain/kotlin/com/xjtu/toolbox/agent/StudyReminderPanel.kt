package com.xjtu.toolbox.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.xjtu.toolbox.ui.components.AppCheckRow
import com.xjtu.toolbox.ui.components.AppSearchBar
import com.xjtu.toolbox.ui.components.ArrowPreference
import com.xjtu.toolbox.ui.components.CouiPreferenceItem
import com.xjtu.toolbox.ui.components.OpaquePageOverWallpaper
import com.xjtu.toolbox.ui.components.CouiSectionDivider
import com.xjtu.toolbox.ui.overlay.OverlayLayer
import com.xjtu.toolbox.ui.theme.SemanticColors
import io.github.xjtudzhz.pinyin.matchesSearch
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

enum class StudyAccess(val action: String) {
    NOTIFICATIONS("允许常驻通知"),
    USAGE("允许使用情况访问"),
    ACCESSIBILITY("打开无障碍设置"),
    OVERLAY("允许悬浮窗"),
    READY("开始督学"),
}

data class StudyApp(val id: String, val name: String)

/** 两个入口共用子页。保留父页及滚动位置，返回只关闭督学设置。 */
@Composable
fun StudySettingsEntry(running: Boolean, page: @Composable (close: () -> Unit) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    ArrowPreference(
        title = "小岱督学",
        summary = if (running) "督学中" else "未开启",
        onClick = { open = true },
    )
    if (!open) return
    val close = { open = false }
    val content: @Composable () -> Unit = { OpaquePageOverWallpaper { page(close) } }
    if (!OverlayLayer(interactive = true, onBack = close) { content() }) {
        // 独立窗口里的推送设置没有主窗口的覆盖层。
        Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            content()
        }
    }
}

@Composable
fun StudyReminderPanel(
    running: Boolean,
    access: StudyAccess,
    selected: Set<String>,
    loadApps: suspend () -> List<StudyApp>,
    saveSelection: (Set<String>) -> Unit,
    onAction: () -> Unit,
    experimental: Boolean,
    onExperimentalChange: (Boolean) -> Unit,
) {
    var picking by remember { mutableStateOf(false) }
    StudyPreview(running)
    StudyActions(running, selected, access, onAction, onPick = { picking = true }) {
        StudyDetectionMode(running, experimental, onExperimentalChange)
    }
    Text(
        "不保存或上传使用记录，不调用 AI。应用名单随存档和 WebDAV 同步，权限与检测方式不同步。",
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
    )
    if (picking) StudyPicker(selected, loadApps, saveSelection, dismiss = { picking = false })
}

@Composable
private fun StudyPreview(running: Boolean) {
    val colors = MiuixTheme.colorScheme
    var preview by remember { mutableIntStateOf(1) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(Brush.linearGradient(listOf(colors.primary.copy(alpha = 0.16f), colors.primary.copy(alpha = 0.05f))))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            if (running) "督学中 · 点通知可停止" else "提醒预览 · 点气泡换一句",
            style = MiuixTheme.textStyles.footnote1,
            fontWeight = FontWeight.Medium,
            color = colors.onSurface,
        )
        Box(Modifier.align(Alignment.End)) {
            StudyBubble(StudyReminder.lines[preview]) { preview = (preview + 1) % StudyReminder.lines.size }
        }
        Text(
            "打开选中的应用时，小岱会探头提醒 5 秒。每 5 分钟最多提醒一次。",
            style = MiuixTheme.textStyles.footnote1,
            color = colors.onSurfaceVariantSummary,
        )
    }
}

@Composable
private fun StudyActions(
    running: Boolean,
    selected: Set<String>,
    access: StudyAccess,
    onAction: () -> Unit,
    onPick: () -> Unit,
    detectionMode: @Composable () -> Unit,
) {
    val needsSelection = !running && selected.isEmpty()
    Card(colors = CardDefaults.defaultColors(color = com.xjtu.toolbox.ui.components.AppCardColor)) {
        if (!needsSelection) {
            CouiPreferenceItem(
                title = "提醒应用",
                value = "已选 ${selected.size} 个",
                showChevron = !running,
                onClick = if (running) null else onPick,
            )
            CouiSectionDivider(startInset = 16.dp, endInset = 16.dp)
        }
        detectionMode()
        TextButton(
            text = when {
                running -> "停止督学"
                needsSelection -> "选择应用"
                else -> access.action
            },
            modifier = Modifier.fillMaxWidth().padding(
                start = 16.dp, end = 16.dp, bottom = 16.dp,
            ),
            colors = ButtonDefaults.textButtonColorsPrimary(),
            onClick = if (needsSelection) onPick else onAction,
        )
    }
}

@Composable
private fun StudyPicker(
    selected: Set<String>,
    loadApps: suspend () -> List<StudyApp>,
    saveSelection: (Set<String>) -> Unit,
    dismiss: () -> Unit,
) {
    val apps by produceState<List<StudyApp>?>(null) { value = loadApps() }
    var draft by remember { mutableStateOf(selected) }
    var query by remember { mutableStateOf("") }
    WindowDialog(show = true, title = "在哪些应用里提醒我", onDismissRequest = dismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AppSearchBar(query = query, onQueryChange = { query = it }, label = "搜索应用")
            val matches = remember(apps, query) {
                apps.orEmpty().filter { query.isBlank() || it.name.matchesSearch(query.trim()) }
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                if (matches.isEmpty()) item {
                    Text(if (apps == null) "正在读取应用列表…" else "没有找到应用")
                }
                items(matches, key = { it.id }) { app ->
                    AppCheckRow(app.name, app.id in draft) {
                        draft = if (app.id in draft) draft - app.id else draft + app.id
                    }
                }
            }
            TextButton(
                text = "确认（${draft.size}）",
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    saveSelection(draft)
                    dismiss()
                },
            )
        }
    }
}

private enum class DetectionDialog { OPTIONS, CONFIRM }

@Composable
private fun StudyDetectionMode(
    running: Boolean,
    experimental: Boolean,
    onExperimentalChange: (Boolean) -> Unit,
) {
    var dialog by remember(running, experimental) { mutableStateOf<DetectionDialog?>(null) }
    CouiPreferenceItem(
        title = "检测方式",
        value = if (experimental) "无障碍检测" else "低频检测",
        enabled = !running,
        showChevron = !running,
        onClick = { dialog = DetectionDialog.OPTIONS },
    )
    if (experimental || running) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
            if (experimental) StudyPermissionNotice()
            if (running) Text(
                "停止督学后才能切换检测方式。",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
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
private fun StudyPermissionNotice() {
    Text(
        "高敏感权限，停止督学后需手动撤销",
        style = MiuixTheme.textStyles.footnote1,
        color = SemanticColors.current.danger.foreground,
    )
}

@Composable
private fun StudyDetectionChoices(experimental: Boolean, dismiss: () -> Unit, choose: (Boolean) -> Unit) {
    WindowDialog(show = true, title = "选择检测方式", onDismissRequest = dismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                DetectionChoice(false, !experimental) { choose(false) }
                DetectionChoice(true, experimental) { choose(true) }
            }
            TextButton(text = "取消", modifier = Modifier.fillMaxWidth(), onClick = dismiss)
        }
    }
}

@Composable
private fun DetectionChoice(experimental: Boolean, selected: Boolean, choose: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    val warning = SemanticColors.current.warning
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape)
            .background(if (selected) colors.primary.copy(alpha = 0.10f) else colors.surfaceContainer)
            .selectable(selected = selected, role = Role.RadioButton, onClick = choose)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (experimental) "无障碍检测" else "低频检测",
                    style = MiuixTheme.textStyles.body1,
                    fontWeight = FontWeight.Medium,
                )
                if (experimental) Text(
                    "实验性",
                    modifier = Modifier.background(warning.container, RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    style = MiuixTheme.textStyles.footnote1,
                    color = warning.foreground,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                if (experimental) "在窗口切换时检查应用包名，不读取页面内容。部分系统可能漏报。"
                else "默认方式。约每 10 秒检查一次前台应用，需要使用情况访问权限。",
                style = MiuixTheme.textStyles.footnote1,
                color = colors.onSurfaceVariantSummary,
            )
            if (experimental) StudyPermissionNotice()
        }
        Box(
            Modifier.size(20.dp).border(1.5.dp, if (selected) colors.primary else colors.onSurfaceVariantSummary, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) Box(Modifier.size(12.dp).background(colors.primary, CircleShape))
        }
    }
}

@Composable
private fun StudyDetectionConsent(dismiss: () -> Unit, confirm: () -> Unit) {
    WindowDialog(show = true, title = "切换到无障碍检测？", onDismissRequest = dismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                "Android 无障碍服务属于高敏感权限，可感知其他应用的窗口变化。督学期间，小岱只使用窗口切换时的应用包名，在本机判断是否要提醒你。" +
                    "不读取页面内容，不代你点击，不保存或上传使用记录。\n\n" +
                    "同意仅切换检测模式。服务需在系统设置中手动开启，停止督学后也需手动关闭。若安装 APK 后系统提示「受限设置」，可返回选择低频检测。",
                modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                style = MiuixTheme.textStyles.body2,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(text = "取消", modifier = Modifier.weight(1f), onClick = dismiss)
                TextButton(
                    text = "同意并切换",
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    onClick = confirm,
                )
            }
        }
    }
}

@Composable
fun StudyBubble(message: String, dismiss: () -> Unit) {
    val style = pidaiNavAppearance()
    Row(
        Modifier.widthIn(max = 280.dp).clip(RoundedCornerShape(24.dp))
            .background(MiuixTheme.colorScheme.surface).clickable(onClick = dismiss)
            .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(message, modifier = Modifier.weight(1f, fill = false), color = MiuixTheme.colorScheme.onSurface)
        PidaiNavButton(
            onClick = dismiss, cast = style.cast, shape = style.shape,
            ink = style.ink, stance = PidaiBeat.PEEK,
        )
    }
}
