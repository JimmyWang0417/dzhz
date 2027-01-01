package com.xjtu.toolbox.settings

import com.xjtu.toolbox.settings.l10n.SettingsStrings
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
    SmallTitle(SettingsStrings.current.settingsGroupCommunity)
    SettingsCard {
        SwitchPreference(
            title = SettingsStrings.current.communityWatchPreferenceContentRepliesPosts,
            summary = SettingsStrings.current.communityWatchPreferenceContentNewRepliesPostsSignCommunity,
            checked = reply,
            startAction = { SettingsIcon(Icons.Default.Forum, SettingsColors.Purple) },
            onCheckedChange = onReplyChange,
        )
        SwitchPreference(
            title = SettingsStrings.current.communityWatchPreferenceContentMentions,
            summary = SettingsStrings.current.settingsCommunityMentionDesc,
            checked = mention,
            startAction = { SettingsIcon(Icons.Default.AlternateEmail, SettingsColors.Indigo) },
            onCheckedChange = onMentionChange,
        )
    }
    Text(
        SettingsStrings.current.communityWatchPreferenceContentEitherAlertEnabledAppChecks,
        style = DzhzTheme.type.small,
        color = DzhzTheme.colors.muted,
        modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp),
    )
}
