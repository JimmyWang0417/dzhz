package com.xjtu.toolbox.notification

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.controls.PillButton
import io.github.xjtudzhz.pinyin.matchesSearch
import io.github.dzhz.ui.platform.BackHandler
import io.github.dzhz.ui.fields.SearchField
import io.github.dzhz.ui.controls.AppCheckRow
import io.github.dzhz.ui.controls.AppOptionGroup
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.overlay.RoundSheet

/** 多选先保存在面板内，确认后只重新加载一次。搜索不受分类限制。来源入口在通知页顶栏右上角，当前来源写在副标题里。 */
@Composable
internal fun NoticeSourceSheet(
    show: Boolean,
    sources: Set<NotificationSource>,
    onDismiss: () -> Unit,
    onConfirm: (Set<NotificationSource>) -> Unit,
) {
    var selected by remember { mutableStateOf(sources) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(show) {
        if (show) {
            selected = sources
            query = ""
        }
    }
    val colors = DzhzTheme.colors
    BackHandler(enabled = show) { onDismiss() }
    RoundSheet(
        halfFirst = false,
        show = show,
        title = "通知来源",
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            SearchField(query = query, onQueryChange = { query = it }, label = "搜索学院或部门", modifier = Modifier.padding(top = 2.dp))
            Text(
                if (selected.isEmpty()) "还没选来源" else "已选：" + selected.joinToString("、") { it.displayName },
                style = DzhzTheme.type.note,
                color = colors.muted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 10.dp),
            )
            // 定高：搜索时条目变少，弹窗不跟着跳
            Column(Modifier.fillMaxWidth().height(380.dp).verticalScroll(rememberScrollState())) {
                val keyword = query.trim()
                var anyMatch = false
                SourceCategory.entries.forEach { category ->
                    val matching = NotificationSource.byCategory(category)
                        .filter { keyword.isEmpty() || it.displayName.matchesSearch(keyword) }
                    if (matching.isNotEmpty()) {
                        anyMatch = true
                        val allOn = selected.containsAll(matching)
                        Row(
                            Modifier.fillMaxWidth().padding(start = 4.dp, top = 14.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(category.displayName, style = DzhzTheme.type.note, fontWeight = FontWeight.SemiBold, color = colors.muted, modifier = Modifier.weight(1f))
                            TextLink(if (allOn) "清空" else "全选", { selected = if (allOn) selected - matching.toSet() else selected + matching })
                        }
                        AppOptionGroup {
                            matching.forEach { item ->
                                AppCheckRow(item.displayName, item in selected) {
                                    selected = if (item in selected) selected - item else selected + item
                                }
                            }
                        }
                    }
                }
                if (!anyMatch) Text("没有匹配的来源", modifier = Modifier.padding(20.dp), color = colors.muted)
            }
            Spacer(Modifier.height(12.dp))
            PillButton(
                text = if (selected.isEmpty()) "请至少选择一个来源" else "查看 ${selected.size} 个来源",
                onClick = { onConfirm(selected) },
                enabled = selected.isNotEmpty(),
                primary = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
        }
    }
}

/** 只编辑当前已选来源的规则；没选的来源规则原样保留。点保存才生效，划走等于取消。 */
@Composable
internal fun NoticeRuleSheet(
    show: Boolean,
    sources: Set<NotificationSource>,
    rules: Map<NotificationSource, NoticeRule>,
    onDismiss: () -> Unit,
    onSave: (Map<NotificationSource, NoticeRule>) -> Unit,
) {
    var draft by remember { mutableStateOf(rules) }
    LaunchedEffect(show) { if (show) draft = rules }
    val colors = DzhzTheme.colors
    BackHandler(enabled = show) { onDismiss() }
    RoundSheet(
        halfFirst = false,
        show = show,
        title = "通知规则",
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Text(
                "按标题过滤，列表和站内搜索都生效。多个词用空格或逗号隔开。",
                style = DzhzTheme.type.note,
                color = colors.muted,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                sources.sorted().forEach { source ->
                    val rule = draft[source] ?: NoticeRule()
                    fun update(new: NoticeRule) { draft = draft + (source to new) }
                    Row(
                        Modifier.fillMaxWidth().padding(start = 4.dp, top = 16.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(source.displayName, style = DzhzTheme.type.small, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        if (!rule.isEmpty) TextLink(text = "清空", onClick = { update(NoticeRule()) })
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextField(
                            value = rule.only,
                            onValueChange = { update(rule.copy(only = it)) },
                            label = "只看含这些词（留空不限）",
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        TextField(
                            value = rule.block,
                            onValueChange = { update(rule.copy(block = it)) },
                            label = "屏蔽含这些词",
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            PillButton(
                text = "保存",
                onClick = {
                    onSave(draft)
                    onDismiss()
                },
                primary = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
        }
    }
}
