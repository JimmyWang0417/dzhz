package com.xjtu.toolbox.agent

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.surface.AppInsetColor
import androidx.compose.foundation.layout.PaddingValues
import io.github.dzhz.ui.controls.AppCheckbox
import io.github.dzhz.ui.controls.AppIconButton
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.EditOff
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.platform.rememberCopyText
import com.xjtu.toolbox.util.campusDateTimeOf
import kotlinx.coroutines.launch
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.overlay.RoundSheet
import kotlin.time.Clock

@Composable
internal fun AgentShareSheet(
    store: AgentShareStore,
    host: AgentHost,
    canSend: Boolean,
    supportsImages: Boolean,
    sendHint: String?,
    /** 发送时总是新开对话。 */
    onSend: (AgentSharedMaterial) -> Unit,
    onDismiss: () -> Unit,
) {
    var entries by remember(store) { mutableStateOf(store.all()) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(store, AgentShareInbox.generation) {
        entries = store.all()
        listState.scrollToItem(0)
    }
    val copy = rememberCopyText()
    val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val summary = DzhzTheme.colors.muted
    RoundSheet(show = true, title = "分享材料", onDismissRequest = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(sendHint ?: "仅存本机，7 天后自动清理", style = DzhzTheme.type.note, color = summary)
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = windowHeight * .7f), state = listState,
                verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
                if (entries.isEmpty()) item {
                    Text("从其他应用分享或拖入文字、链接、图片、PDF 和 docx、pptx、xlsx 文档，会先收在这里。", style = DzhzTheme.type.small, color = summary,
                        modifier = Modifier.padding(vertical = 24.dp))
                }
                items(entries, key = { it.id }) { item ->
                    MaterialCard(
                        item = item, host = host, canSend = canSend, supportsImages = supportsImages,
                        onRemove = { store.remove(item.id); entries = store.all() },
                        onCopy = { text ->
                            copy(text); store.touch(item.id, text); entries = store.all()
                            scope.launch { listState.scrollToItem(0) }
                        },
                        onSend = { text -> store.touch(item.id, text); onSend(item.copy(text = text)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun MaterialCard(
    item: AgentSharedMaterial,
    host: AgentHost,
    canSend: Boolean,
    supportsImages: Boolean,
    onRemove: () -> Unit,
    onCopy: (String) -> Unit,
    onSend: (String) -> Unit,
) {
    var text by remember(item.id) { mutableStateOf(item.text) }
    var editing by remember(item.id) { mutableStateOf(false) }
    var confirmed by remember(item.id, text) { mutableStateOf(false) }
    val hints = remember(text) { sharePrivacyHints(text) }
    val ink = DzhzTheme.colors.ink
    val summary = DzhzTheme.colors.muted
    val lines = remember(text) { text.trim().lines().map { it.trim() }.filter { it.isNotEmpty() } }
    val allowed = canSend && (text.isNotBlank() || item.images.isNotEmpty()) &&
        (hints.isEmpty() || confirmed) && (item.images.isEmpty() || supportsImages)

    SolidCard(Modifier.fillMaxWidth(), color = AppInsetColor, corner = Corners.Block, padding = PaddingValues(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 6.dp)) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.padding(end = 6.dp), verticalAlignment = Alignment.Top) {
            Text(lines.firstOrNull() ?: "图片", style = DzhzTheme.type.small, fontWeight = FontWeight.Medium,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Text(shareTimeLabel(item.updatedAt), style = DzhzTheme.type.note, color = summary)
        }
        if (editing) {
            TextField(value = text, onValueChange = { text = it.take(30_000) }, maxLines = 10,
                textStyle = DzhzTheme.type.small, modifier = Modifier.fillMaxWidth().padding(end = 6.dp))
        } else if (lines.size > 1) {
            Text(lines.drop(1).joinToString("\n"), style = DzhzTheme.type.note, color = summary,
                maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 6.dp))
        }
        if (item.images.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item.images.forEach { AttachmentThumb(it, host, 52.dp) }
        }
        if (item.images.isNotEmpty() && !supportsImages) {
            Text("当前模型不支持图片，请先切换模型", style = DzhzTheme.type.note, color = summary)
        }
        if (hints.isNotEmpty()) AppCheckbox(
            confirmed, { confirmed = it }, "含${hints.joinToString("、")}，确认交给当前 AI 服务商",
            color = if (confirmed) summary else DzhzTheme.colors.danger, style = DzhzTheme.type.note,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            CardIcon(Icons.Outlined.DeleteOutline, "删除材料", onClick = onRemove)
            CardIcon(Icons.Outlined.ContentCopy, "复制材料", enabled = text.isNotBlank()) { onCopy(text) }
            CardIcon(if (editing) Icons.Outlined.EditOff else Icons.Outlined.Edit, if (editing) "完成编辑" else "编辑材料") {
                editing = !editing
            }
            Spacer(Modifier.weight(1f))
            PillButton("发给小岱", { onSend(text) }, primary = true, tonal = true, small = true, enabled = allowed)
        }
    }
}
}

@Composable
private fun CardIcon(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    AppIconButton(onClick = onClick, enabled = enabled) {
        Icon(icon, label, modifier = Modifier.size(18.dp),
            tint = DzhzTheme.colors.muted.copy(alpha = if (enabled) 1f else .35f))
    }
}

private fun shareTimeLabel(epochMs: Long): String {
    val at = campusDateTimeOf(epochMs)
    val today = campusDateTimeOf(Clock.System.now().toEpochMilliseconds()).date
    val time = at.time.toString().take(5)
    return if (at.date == today) time else "${at.monthNumber}月${at.dayOfMonth}日 $time"
}
