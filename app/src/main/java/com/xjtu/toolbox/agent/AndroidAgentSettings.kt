package com.xjtu.toolbox.agent

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import com.xjtu.toolbox.BuildConfig
import com.xjtu.toolbox.agent.l10n.AgentStrings
import com.xjtu.toolbox.app.l10n.AppStrings
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.data.CredentialStore
import com.xjtu.toolbox.notification.ReminderKind
import com.xjtu.toolbox.notification.ReminderStore
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.settings.setAndroidReminder
import com.xjtu.toolbox.update.AppUpdater
import com.xjtu.toolbox.update.UpdateTrack
import io.github.dzhz.ui.theme.ThemeReveal

internal fun androidAgentSettings(context: Context, login: AppLoginState): AgentAppSettings {
    val credentials = CredentialStore(context)
    val store = SettingsStore()
    val updates = buildList {
        add(AgentSetting.Edit("update_channel", AppStrings.current.settingsUpdateMirror, { AppUpdater.channelKeys }, { credentials.updateChannel }) {
            credentials.updateChannel = AppUpdater.normalizeChannel(it)
        })
        if (!BuildConfig.IS_DEV_APP) {
            add(AgentSetting.Edit("update_track", AppStrings.current.settingsUpdateTrack, { listOf("stable", "beta") }, { credentials.updateTrack.key },
                restorePath = AgentStrings.current.settingUpdatesPath) { credentials.updateTrack = UpdateTrack.fromKey(it) })
            add(agentBooleanSetting("receive_preview_updates", AgentStrings.current.settingPreviewUpdates, { credentials.updateTrack == UpdateTrack.BETA },
                restorePath = AgentStrings.current.settingUpdatesPath) {
                credentials.updateTrack = if (it) UpdateTrack.BETA else UpdateTrack.STABLE
            })
        }
    }
    val reminders = agentReminderSettings(
        ReminderKind.entries.filterNot { it == ReminderKind.SELF_TODO },
        ReminderStore::isEnabled,
    ) { kind, enabled ->
        require(!enabled || NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            AgentStrings.current.settingNotificationPermissionRequired
        }
        setAndroidReminder(context, kind, enabled)
    }
    val permissions = AgentSetting.Page("notification_permission", AgentStrings.current.settingNotificationPermission) {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
    }
    return AgentAppSettings(
        store, login.accountType,
        networkChanged = { login.onNetworkChanged() },
        tabIds = { credentials.bottomTabs },
        extras = updates + reminders + agentLocalSettingsPages() + permissions,
        darkModeChanged = { value -> ThemeReveal.change(fromTouch = false, animate = value != store.darkMode) { store.darkMode = value } },
        proactiveChanged = { PidaiJobScheduler.apply(context) },
    )
}
