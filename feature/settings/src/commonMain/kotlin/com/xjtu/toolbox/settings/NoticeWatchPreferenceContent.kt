package com.xjtu.toolbox.settings

import com.xjtu.toolbox.settings.l10n.SettingsStrings
import io.github.dzhz.ui.overlay.RoundSheet
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.theme.DzhzTheme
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
import io.github.dzhz.ui.platform.BackHandler
import com.xjtu.toolbox.platform.showBriefMessage
import io.github.dzhz.ui.controls.AppFilterChip
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SmallTitle
import io.github.dzhz.ui.lists.SwitchPreference
import io.github.dzhz.ui.fields.TextField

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
            showBriefMessage(SettingsStrings.current.noticeWatchPreferenceContentCouldNotSaveNotificationSettings)
            return
        }
        noticeWatchEnabled = enabled
        onApply(enabled)
    }

    val requestPermission = permissionLauncher { granted ->
        applyNoticeWatch(true)
        if (!granted) showBriefMessage(SettingsStrings.current.settingsNoNotifPermSystem)
    }
    SmallTitle(SettingsStrings.current.settingsGroupNotice)
    SettingsCard {
        SwitchPreference(
            title = SettingsStrings.current.settingsNoticeEnabled,
            checked = noticeWatchEnabled,
            startAction = { SettingsIcon(Icons.Default.Notifications, SettingsColors.Orange) },
            onCheckedChange = { on ->
                if (on) requestPermission() else applyNoticeWatch(false)
            }
        )
        ArrowPreference(
            title = SettingsStrings.current.settingsNoticeSources,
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
            showBriefMessage(SettingsStrings.current.noticeWatchPreferenceContentCouldNotSaveNotificationSettings)
            return
        }
        onDismiss()
    }
    BackHandler(enabled = show) { close() }
    RoundSheet(
        show = show,
        title = SettingsStrings.current.settingsNoticeSources,
        onDismissRequest = ::close,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
        ) {
            Text(
                (if (selected.isEmpty()) SettingsStrings.current.settingsSourcesNone else SettingsStrings.current.settingsSourcesSelected(selected.size)) + SettingsStrings.current.settingsSourcesBatteryNote,
                style = DzhzTheme.type.small,
                color = DzhzTheme.colors.muted,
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
                        style = DzhzTheme.type.body,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        if (all) SettingsStrings.current.settingsClearAll else SettingsStrings.current.settingsSelectAll,
                        style = DzhzTheme.type.small,
                        color = DzhzTheme.colors.accent,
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
                SettingsStrings.current.settingsKeywordOnly,
                style = DzhzTheme.type.body,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 20.dp, bottom = 4.dp)
            )
            Text(
                SettingsStrings.current.settingsKeywordHint,
                style = DzhzTheme.type.small,
                color = DzhzTheme.colors.muted,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            TextField(
                value = keywords,
                onValueChange = { keywords = it },
                label = SettingsStrings.current.settingsKeywordExample,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            SwitchPreference(
                title = SettingsStrings.current.settingsAiTagTitle,
                summary = when {
                    !agentConfigured -> SettingsStrings.current.settingsAiTagOffDesc
                    labelsUseIdentity -> SettingsStrings.current.noticeWatchPreferenceContentUseAiRateNoticeImportance
                    else -> SettingsStrings.current.noticeWatchPreferenceContentSendOnlyTitlesSourcesCategories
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
