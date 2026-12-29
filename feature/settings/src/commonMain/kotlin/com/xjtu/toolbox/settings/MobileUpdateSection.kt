package com.xjtu.toolbox.settings

import com.xjtu.toolbox.settings.l10n.SettingsStrings
import androidx.compose.runtime.*
import com.xjtu.toolbox.bulletin.MobileUpdateStatus
import com.xjtu.toolbox.bulletin.MobileUpdates
import com.xjtu.toolbox.platform.showBriefMessage
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SmallTitle
import kotlinx.coroutines.launch

@Composable
fun MobileUpdateSection(updates: MobileUpdates) {
    val scope = rememberCoroutineScope()
    val status = updates.status.collectAsState().value
    var busy by remember(updates) { mutableStateOf(false) }
    val release = status as? MobileUpdateStatus.Available
    val summary = when (status) {
        MobileUpdateStatus.Unavailable -> SettingsStrings.current.mobileUpdateSectionNoUpdateChannelConfiguredBuild
        MobileUpdateStatus.Unchecked -> SettingsStrings.current.mobileUpdateSectionCurrentVersion(updates.version)
        MobileUpdateStatus.Current -> SettingsStrings.current.mobileUpdateSectionUpDate(updates.version)
        MobileUpdateStatus.Failed -> SettingsStrings.current.mobileUpdateSectionUpdateServiceUnavailableTapRetry
        is MobileUpdateStatus.Available -> SettingsStrings.current.mobileUpdateSectionNewVersion(status.release.version)
    }
    SmallTitle(SettingsStrings.current.pluginsActionUpdate)
    SettingsCard {
        ArrowPreference(
            title = if (release != null) SettingsStrings.current.noticeDetailScreenGetUpdate else SettingsStrings.current.mainCheckUpdateAction,
            summary = if (busy) SettingsStrings.current.webdavBusyDefault else summary,
            enabled = !busy && status != MobileUpdateStatus.Unavailable,
            onClick = {
                if (!busy) scope.launch {
                    busy = true
                    try {
                        if (release == null) updates.check()
                        else if (!updates.open() && updates.isCurrent()) showBriefMessage(SettingsStrings.current.mobileUpdateSectionCouldNotOpenUpdateChannel)
                    } finally {
                        busy = false
                    }
                }
            },
        )
    }
}
