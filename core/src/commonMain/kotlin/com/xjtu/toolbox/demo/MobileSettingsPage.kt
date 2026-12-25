package com.xjtu.toolbox.demo

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalUriHandler
import com.xjtu.toolbox.settings.*

internal fun usesGuestSettings(hasCredentials: Boolean, demo: Boolean) = !demo && !hasCredentials

/** A guest only needs the appearance controls. Keep account-specific services out of that composition. */
@Composable
fun MobileSettingsPage(
    store: SettingsStore,
    versionName: String,
    hasCredentials: Boolean,
    demo: Boolean,
    onBack: () -> Unit,
    guestOptions: (SettingsHost) -> SettingsHost = { it },
    onAppearanceChanged: () -> Unit = {},
    openDeveloperPage: Boolean = false,
    onDeveloperPageOpened: () -> Unit = {},
    dataPrivacySection: (@Composable () -> Unit)? = null,
    fullHost: @Composable () -> SettingsHost,
) {
    val guest = usesGuestSettings(hasCredentials, demo)
    key(guest, demo) {
        val host = if (guest) {
            guestOptions(rememberGuestSettingsHost("v$versionName", onAppearanceChanged, dataPrivacySection = dataPrivacySection))
        } else fullHost()
        SettingsScreen(
            store = store, host = host, onBack = onBack,
            openDeveloperPage = openDeveloperPage, onDeveloperPageOpened = onDeveloperPageOpened,
        )
    }
}

@Composable
fun rememberGuestSettingsHost(
    version: String,
    onAppearanceChanged: () -> Unit = {},
    dataPrivacySection: (@Composable () -> Unit)? = null,
): SettingsHost {
    val uri = LocalUriHandler.current
    val notify by rememberUpdatedState(onAppearanceChanged)
    return remember(version, uri, dataPrivacySection) {
        object : SettingsHost {
            override val versionText = version
            override val honoredRows = setOf(SettingsRow.DARK_MODE, SettingsRow.DYNAMIC_COLOR, SettingsRow.NAV_STYLE)
            override val changelog = emptyList<ChangelogEntry>()
            override val scheduleSourceOptions = emptyList<ScheduleSourceOption>()
            override val noticeSection = null
            override val dataPrivacySection = dataPrivacySection
            override val updateSection = null
            override val onNetworkModeChanged = null
            override val onOpenUrl: (String) -> Unit = { uri.openUri(it) }
            override fun onAppearanceChanged() = notify()
        }
    }
}
