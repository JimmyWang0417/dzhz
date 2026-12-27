package com.xjtu.toolbox.settings

import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.theme.DzhzTheme
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.Forum
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SmallTitle
import io.github.dzhz.ui.lists.SwitchPreference

@Composable
fun CommunityWatchPreferenceContent(
    reply: Boolean,
    mention: Boolean,
    onReplyChange: (Boolean) -> Unit,
    onMentionChange: (Boolean) -> Unit,
) {
    SmallTitle("社区")
    SettingsCard {
        SwitchPreference(
            title = "帖子被回复",
            summary = "自己发的帖子有新回复，需先登录社区",
            checked = reply,
            startAction = { SettingsIcon(Icons.Default.Forum, SettingsColors.Purple) },
            onCheckedChange = onReplyChange,
        )
        SwitchPreference(
            title = "被 @ 提及",
            summary = "任意帖子或评论里 @ 了我",
            checked = mention,
            startAction = { SettingsIcon(Icons.Default.AlternateEmail, SettingsColors.Indigo) },
            onCheckedChange = onMentionChange,
        )
    }
    Text(
        "开启任一提醒后，应用会在后台每 4 小时尝试用已登录的社区账号检查一次。新消息只放入消息收纳，不弹系统通知。",
        style = DzhzTheme.type.small,
        color = DzhzTheme.colors.muted,
        modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp),
    )
}
