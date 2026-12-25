package com.xjtu.toolbox.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.notification.NoticeWatchState
import com.xjtu.toolbox.notification.NotificationSource
import com.xjtu.toolbox.notification.SourceCategory
import com.xjtu.toolbox.platform.BackHandler
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.ui.components.AppFilterChip
import com.xjtu.toolbox.ui.components.ArrowPreference
import com.xjtu.toolbox.ui.components.CouiSettingsCard
import com.xjtu.toolbox.ui.components.SmallTitle
import com.xjtu.toolbox.ui.components.SwitchPreference
import top.yukonga.miuix.kmp.basic.Text
import com.xjtu.toolbox.ui.components.TextField
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun NoticeWatchPreferenceContent(
    state: NoticeWatchState,
    configured: () -> Boolean,
    onApply: (Boolean) -> Unit,
    labelsUseIdentity: Boolean = true,
    permissionLauncher: @Composable ((Boolean) -> Unit) -> () -> Unit,
) {
    var noticeWatchEnabled by remember { mutableStateOf(state.enabled) }
    var noticeWatchSummary by remember { mutableStateOf(state.sourceSummary()) }
    var showNoticeSources by remember { mutableStateOf(false) }

    fun applyNoticeWatch(enabled: Boolean = noticeWatchEnabled) {
        try {
            if (state.enabled != enabled) state.enabled = enabled
        } catch (_: Exception) {
            showBriefMessage("通知设置保存失败，请重试")
            return
        }
        noticeWatchEnabled = enabled
        onApply(enabled)
    }

    val requestPermission = permissionLauncher { granted ->
        applyNoticeWatch(true)
        if (!granted) showBriefMessage("未授予通知权限，不会弹出系统通知")
    }
    SmallTitle("教务通知")
    CouiSettingsCard {
        SwitchPreference(
            title = "新通知提醒",
            checked = noticeWatchEnabled,
            startAction = { SettingsIcon(Icons.Default.Notifications, SettingsColors.Orange) },
            onCheckedChange = { on ->
                if (on) requestPermission() else applyNoticeWatch(false)
            }
        )
        ArrowPreference(
            title = "推送来源",
            summary = noticeWatchSummary,
            startAction = { SettingsIcon(Icons.Default.CloudSync, SettingsColors.Blue) },
            onClick = { showNoticeSources = true }
        )
    }
    NoticeSourceSheet(
        state = state, configured = configured, show = showNoticeSources, labelsUseIdentity = labelsUseIdentity,
        onDismiss = {
            showNoticeSources = false
            noticeWatchSummary = state.sourceSummary()
            applyNoticeWatch()
        },
    )
}

/**
 * 推送来源：按分类勾选，每组可全选 / 清空；再加关键词过滤。
 * 写法与「更新日志」等弹窗一致：内容整列滚动，高度交给弹窗自己。
 * 选择和关键词都在关弹窗时一次写回，调用方的 [onDismiss] 随后按存储刷新摘要。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NoticeSourceSheet(
    state: NoticeWatchState,
    configured: () -> Boolean,
    show: Boolean,
    labelsUseIdentity: Boolean,
    onDismiss: () -> Unit,
) {
    var selected by remember(show) { mutableStateOf(state.sources()) }
    var keywords by remember(show) { mutableStateOf(state.keywordsRaw()) }
    var aiTags by remember(show) { mutableStateOf(state.aiTagsEnabled) }
    val agentConfigured = remember(show) { configured() }
    fun close() {
        try {
            state.configure(selected, keywords, aiTags)
        } catch (_: Exception) {
            showBriefMessage("通知设置保存失败，请重试")
            return
        }
        onDismiss()
    }
    BackHandler(enabled = show) { close() }
    OverlayBottomSheet(
        show = show,
        title = "推送来源",
        onDismissRequest = ::close,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
        ) {
            Text(
                (if (selected.isEmpty()) "还没选来源" else "已选 ${selected.size} 个") + " · 选得越多越费电",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            SourceCategory.entries.forEach { category ->
                val sources = NotificationSource.byCategory(category)
                val all = selected.containsAll(sources)
                Row(
                    Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        category.displayName,
                        style = MiuixTheme.textStyles.subtitle,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        if (all) "清空" else "全选",
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.primary,
                        modifier = Modifier.clickable { selected = if (all) selected - sources.toSet() else selected + sources },
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    sources.forEach { source ->
                        val checked = source in selected
                        AppFilterChip(
                            selected = checked,
                            onClick = { selected = if (checked) selected - source else selected + source },
                            label = source.displayName
                        )
                    }
                }
            }

            Text(
                "只推含关键词的",
                style = MiuixTheme.textStyles.subtitle,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 20.dp, bottom = 4.dp)
            )
            Text(
                "逗号分隔，留空则全推。",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            TextField(
                value = keywords,
                onValueChange = { keywords = it },
                label = "如：保研, 奖学金, 补考, 停电",
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            SwitchPreference(
                title = "小岱给推送加标签",
                summary = when {
                    !agentConfigured -> "需先配置小岱模型"
                    labelsUseIdentity -> "由 AI 标注通知重要性（会发送通知标题与身份信息给所选模型，消耗额度）"
                    else -> "每次仅向所选模型发送最多 5 条通知的标题、来源和分类，消耗额度"
                },
                checked = aiTags && agentConfigured,
                onCheckedChange = { aiTags = it },
                enabled = agentConfigured,
                modifier = Modifier.padding(top = 12.dp),
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}
