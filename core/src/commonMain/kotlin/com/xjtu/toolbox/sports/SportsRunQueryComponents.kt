package com.xjtu.toolbox.sports

import com.xjtu.toolbox.ui.components.TextLinkDefaults
import com.xjtu.toolbox.ui.components.TextLink
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.fitness.*
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.theme.SemanticColors
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.xjtu.toolbox.ui.overlay.ElementAnchor
import com.xjtu.toolbox.ui.overlay.MorphDialog
import com.xjtu.toolbox.ui.overlay.morphSource
import com.xjtu.toolbox.ui.overlay.rememberElementAnchor
import com.xjtu.toolbox.ui.overlay.rememberMorphSharedText

/**
 * 卡片标题行：左标题，右侧可点的展开/收起。
 * 给了 [anchor] 时这一行交出自己的样子：点开的对话框从这一行长出来，标题一路飞成对话框标题。
 */
@Composable
internal fun RunCardHeader(
    title: String, action: String? = null, expanded: Boolean = false, anchor: ElementAnchor? = null, onAction: (() -> Unit)? = null,
) {
    val sharedTitle = rememberMorphSharedText(anchor)
    Row(Modifier.then(if (anchor != null) Modifier.morphSource(anchor, cornerRadius = 12.dp) else Modifier)
        .fillMaxWidth().clip(RoundedCornerShape(12.dp))
        .then(if (onAction != null) Modifier.clickable(role = Role.Button, onClick = onAction) else Modifier),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f).then(sharedTitle.modifier), style = MiuixTheme.textStyles.body1,
            fontWeight = FontWeight.SemiBold, onTextLayout = sharedTitle.onTextLayout)
        if (action != null) Text(action, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        if (onAction != null) Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null,
            Modifier.size(20.dp), tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}

/** 一个月的记录收在一张卡里：标题带 A/B 次数，下面逐条。 */
@Composable
internal fun RunMonthCard(label: String, rows: List<SportsRunRecord>, onDetail: (SportsRunRecord) -> Unit) {
    val summary = MiuixTheme.colorScheme.onSurfaceVariantSummary
    Card(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)), cornerRadius = 24.dp,
        colors = CardDefaults.defaultColors(color = AppCardColor)) {
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f), style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.SemiBold)
                val a = rows.filter { it.kind == SportsRunKind.A }.sumOf { it.count ?: 0 }
                val b = rows.filter { it.kind == SportsRunKind.B }.sumOf { it.count ?: 0 }
                if (a > 0) RunCountBadge(SportsRunKind.A, a)
                if (b > 0) RunCountBadge(SportsRunKind.B, b)
                if (a == 0 && b == 0) Text("${rows.size} 条", style = MiuixTheme.textStyles.footnote1, color = summary)
            }
            rows.forEachIndexed { index, record -> RunRecordItem(record, divider = index < rows.lastIndex) { onDetail(record) } }
        }
    }
}

@Composable
private fun RunCountBadge(kind: SportsRunKind, count: Int) {
    val color = runKindColor(kind)
    Text("${kind.name} $count 次", Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = .12f))
        .padding(horizontal = 8.dp, vertical = 3.dp), style = MiuixTheme.textStyles.footnote2, color = color,
        fontWeight = FontWeight.Medium)
}

@Composable
private fun runKindColor(kind: SportsRunKind?) = when (kind) {
    SportsRunKind.A -> MiuixTheme.colorScheme.primary
    SportsRunKind.B -> SemanticColors.current.success.foreground
    null -> MiuixTheme.colorScheme.onSurfaceVariantSummary
}

@Composable
internal fun RunOptionPicker(
    label: String, title: String, options: List<Pair<String, String>>, selected: String,
    onSelect: (String) -> Unit, modifier: Modifier = Modifier, leadingCalendar: Boolean = false,
) {
    var show by remember { mutableStateOf(false) }
    // 选项框从这个下拉行长出来、选完缩回去
    val anchor = rememberElementAnchor()
    Row(modifier.morphSource(anchor, cornerRadius = 8.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp))
        .clickable(enabled = options.isNotEmpty(), role = Role.Button) { show = true }
        .padding(horizontal = 8.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (leadingCalendar) Icon(Icons.Outlined.CalendarMonth, null, Modifier.size(20.dp),
            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        Text(label, if (leadingCalendar) Modifier.weight(1f) else Modifier,
            style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium)
        Icon(Icons.Outlined.ExpandMore, null, Modifier.size(18.dp), tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
    MorphDialog(show = show, title = title, anchor = anchor, onDismissRequest = { show = false }) {
        Column(Modifier.fillMaxWidth().heightIn(max = 440.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                options.forEach { (value, name) ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.RadioButton) { show = false; if (selected != value) onSelect(value) }
                        .padding(horizontal = 12.dp, vertical = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(name, Modifier.weight(1f), style = MiuixTheme.textStyles.body2,
                            color = if (value == selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface)
                        if (value == selected) Icon(Icons.Outlined.Check, "当前选择", Modifier.size(20.dp),
                            tint = MiuixTheme.colorScheme.primary)
                    }
                }
            }
            TextButton("关闭", { show = false }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
        }
    }
}

@Composable
internal fun RunQueryNotice(title: String, message: String, onRetry: () -> Unit) {
    val tone = SemanticColors.current.warning
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(tone.container).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Info, null, Modifier.size(20.dp), tint = tone.foreground)
            Text(title, style = MiuixTheme.textStyles.body2, color = tone.foreground, fontWeight = FontWeight.SemiBold)
        }
        Text(message, style = MiuixTheme.textStyles.footnote1, color = tone.foreground)
        TextLink("重试", onRetry, modifier = Modifier.align(Alignment.End), color = tone.foreground,
            contentPadding = TextLinkDefaults.TouchPadding)
    }
}

@Composable
internal fun RunClassLabel(kind: SportsRunKind?, modifier: Modifier = Modifier) {
    val color = runKindColor(kind)
    Box(modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(color.copy(alpha = .1f)),
        contentAlignment = Alignment.Center) {
        Text(kind?.name ?: "—", style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.SemiBold, color = color)
    }
}

@Composable
internal fun RunRecordItem(record: SportsRunRecord, divider: Boolean = true, onDetail: () -> Unit) {
    var summary by remember(record) { mutableStateOf(false) }
    val remote = record.detailAvailable && record.id.isNotBlank() && record.year.isNotBlank()
    // 记录摘要从这一行长出来、关掉时缩回去。行本身没底色和圆角，底是所在月卡的；
    // 月卡上下各留了 8dp、上面还有标题行，行不贴卡片圆角，轮廓按直角给
    val anchor = rememberElementAnchor()
    Column(Modifier.morphSource(anchor, containerColor = AppCardColor).fillMaxWidth()
        .clickable(role = Role.Button) { if (remote) onDetail() else summary = true }) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            RunClassLabel(record.kind)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(record.dayLabel.ifBlank { record.title }, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium)
                val details = record.fields.filter { it.label != "类型" }.joinToString(" · ") { it.value }
                if (details.isNotBlank()) Text(details, style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
            Icon(Icons.Outlined.ChevronRight, null, Modifier.size(20.dp), tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
        if (divider) HorizontalDivider(Modifier.padding(start = 64.dp, end = 16.dp))
    }
    MorphDialog(show = summary, title = "记录摘要", anchor = anchor, onDismissRequest = { summary = false }) {
        Column(Modifier.fillMaxWidth().heightIn(max = 440.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                RunInformationFields(listOf(SportsField("日期",
                    record.title.ifBlank { "${record.monthLabel} ${record.dayLabel}".trim() })) + record.fields)
            }
            TextButton("关闭", { summary = false }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
        }
    }
}

@Composable
internal fun RunInformationFields(fields: List<SportsField>, title: String = "") {
    val stacked = LocalDensity.current.fontScale > 1.3f
    // 名称和值都短的（次数、分数、时长）两两并排成网格，不再一项占一整行
    fun short(field: SportsField) = !stacked && field.label.length <= 6 && field.value.length <= 10 && '\n' !in field.value
    val rows = fields.fold(mutableListOf<MutableList<SportsField>>()) { acc, field ->
        val last = acc.lastOrNull()
        if (short(field) && last != null && last.size == 1 && short(last[0])) last += field else acc += mutableListOf(field)
        acc
    }
    Column(Modifier.fillMaxWidth()) {
        if (title.isNotBlank()) Text(title, Modifier.padding(top = 12.dp, bottom = 8.dp),
            style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.SemiBold)
        rows.forEachIndexed { index, row ->
            if (index > 0) HorizontalDivider()
            val field = row.first()
            if (row.size == 2 || short(field)) {
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    row.forEach { cell -> Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(cell.label, style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                        Text(cell.value, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium)
                    } }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            } else if (stacked || field.value.length > 24 || '\n' in field.value) {
                Column(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(field.label, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    Text(field.value, style = MiuixTheme.textStyles.body2)
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(field.label, Modifier.weight(1f), style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    Text(field.value, Modifier.weight(1f), style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium)
                }
            }
        }
        if (fields.isEmpty()) Text("学校暂未返回可展示的信息", Modifier.padding(vertical = 16.dp),
            style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}

@Composable
internal fun RunInformation(information: SportsInformation, rules: Boolean) {
    val notes = information.fields.filter { it.label in setOf("跑步须知", "跑步提示") }
    val data = information.fields - notes.toSet()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        RunInformationFields(data, if (rules) "计次与进度" else "本次运动")
        notes.forEach { field ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(field.label, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.SemiBold)
                Text(field.value, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
        }
    }
}
