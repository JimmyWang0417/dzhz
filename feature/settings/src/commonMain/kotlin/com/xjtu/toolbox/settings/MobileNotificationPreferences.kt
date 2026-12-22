package com.xjtu.toolbox.settings

import androidx.compose.runtime.Composable
import com.xjtu.toolbox.community.CommunityActivityKind
import com.xjtu.toolbox.notification.NoticeWatchState

/** Both mobile hosts supply their permission launchers and scheduling capabilities here. */
@Composable
fun MobileNotificationPreferences(
    state: NoticeWatchState,
    configured: () -> Boolean,
    onApply: (Boolean) -> Unit,
    permissionLauncher: @Composable ((Boolean) -> Unit) -> () -> Unit,
    dynamicSchedule: @Composable () -> Unit,
    calendar: @Composable () -> Unit,
    subscribed: (CommunityActivityKind) -> Boolean,
    subscribe: (CommunityActivityKind, Boolean) -> Unit,
    labelsUseIdentity: Boolean,
    backgroundChecks: @Composable (@Composable ((Boolean) -> Unit) -> () -> Unit) -> Unit,
) {
    NoticeWatchPreferenceContent(state, configured, onApply, labelsUseIdentity, permissionLauncher)
    dynamicSchedule()
    calendar()
    backgroundChecks(permissionLauncher)
    // Community changes are inbox-only. They must never trigger the notification permission launcher.
    CommunityWatchPreferenceContent(
        reply = subscribed(CommunityActivityKind.REPLY),
        mention = subscribed(CommunityActivityKind.MENTION),
        onReplyChange = { subscribe(CommunityActivityKind.REPLY, it) },
        onMentionChange = { subscribe(CommunityActivityKind.MENTION, it) },
    )
}
