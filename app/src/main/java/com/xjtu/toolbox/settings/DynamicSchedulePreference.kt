package com.xjtu.toolbox.settings

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.EventNote
import androidx.compose.material.icons.filled.EventSeat
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.xjtu.toolbox.notification.DynamicScheduleScheduler
import com.xjtu.toolbox.notification.DynamicScheduleNotifier
import com.xjtu.toolbox.notification.LibraryCountdownNotifier
import com.xjtu.toolbox.notification.AutoDndScheduler
import io.github.dzhz.ui.lists.SmallTitle
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SwitchPreference
import com.xjtu.toolbox.app.l10n.AppStrings

@Composable
internal fun DynamicSchedulePreference() {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(DynamicScheduleScheduler.isEnabled(context)) }
    var exact by remember { mutableStateOf(DynamicScheduleScheduler.canScheduleExactly(context)) }
    var canPost by remember { mutableStateOf(DynamicScheduleNotifier.canPost(context)) }
    var libraryCountdownOn by remember { mutableStateOf(LibraryCountdownNotifier.isEnabled(context)) }
    var libraryCanPost by remember { mutableStateOf(LibraryCountdownNotifier.canPost(context)) }
    var dndOn by remember { mutableStateOf(AutoDndScheduler.isEnabled(context)) }
    var dndGranted by remember { mutableStateOf(AutoDndScheduler.hasAccess(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        exact = DynamicScheduleScheduler.canScheduleExactly(context)
        canPost = DynamicScheduleNotifier.canPost(context)
        libraryCountdownOn = LibraryCountdownNotifier.isEnabled(context)
        libraryCanPost = LibraryCountdownNotifier.canPost(context)
        dndOn = AutoDndScheduler.isEnabled(context)
        dndGranted = AutoDndScheduler.hasAccess(context)
        DynamicScheduleScheduler.requestRefresh(context)
        LibraryCountdownNotifier.syncFromStore(context)
    }
    fun commit(value: Boolean) {
        enabled = value
        DynamicScheduleScheduler.setEnabled(context, value)
    }
    fun commitLibraryCountdown(value: Boolean) {
        libraryCountdownOn = value
        LibraryCountdownNotifier.setEnabled(context, value)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        canPost = DynamicScheduleNotifier.canPost(context)
        if (granted) commit(true)
        else com.xjtu.toolbox.platform.showBriefMessage(AppStrings.current.settingsDynNoPermMain)
    }
    val libraryPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        libraryCanPost = LibraryCountdownNotifier.canPost(context)
        if (granted) commitLibraryCountdown(true)
        else com.xjtu.toolbox.platform.showBriefMessage(AppStrings.current.settingsDynNoPermLib)
    }
    fun openSettings(intent: Intent) {
        if (runCatching { context.startActivity(intent) }.isFailure) {
            com.xjtu.toolbox.platform.showFailure(AppStrings.current.settingsDynOpenSettingsFailed)
        }
    }
    SmallTitle(AppStrings.current.settingsDynGroup)
    SettingsCard {
            SwitchPreference(
                title = AppStrings.current.settingsDynScheduleTitle,
                summary = AppStrings.current.settingsDynScheduleDesc,
                checked = enabled,
                startAction = { SettingsIcon(Icons.Default.EventNote, SettingsColors.Blue) },
                onCheckedChange = { on ->
                    if (on && !canPost) {
                        permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else commit(on)
                },
            )
            SwitchPreference(
                title = AppStrings.current.settingsDynLibTitle,
                summary = AppStrings.current.settingsDynLibDesc,
                checked = libraryCountdownOn,
                startAction = { SettingsIcon(Icons.Default.EventSeat, SettingsColors.Orange) },
                onCheckedChange = { on ->
                    if (on && !libraryCanPost) {
                        libraryPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else commitLibraryCountdown(on)
                },
            )
            if (enabled) {
                var walkOn by remember { mutableStateOf(DynamicScheduleScheduler.isWalkHintOn(context)) }
                SwitchPreference(
                    title = AppStrings.current.settingsDynWalkTitle,
                    summary = AppStrings.current.settingsDynWalkDesc,
                    checked = walkOn,
                    startAction = { SettingsIcon(Icons.Default.EventNote, SettingsColors.Green) },
                    onCheckedChange = { on ->
                        walkOn = on
                        DynamicScheduleScheduler.setWalkHintOn(context, on)
                    },
                )
                ArrowPreference(
                    title = AppStrings.current.settingsDynExactTitle,
                    summary = if (exact) AppStrings.current.settingsDynExactOn else AppStrings.current.settingsDynExactOff,
                    startAction = { SettingsIcon(Icons.Default.Alarm, SettingsColors.Orange) },
                    onClick = {
                        openSettings(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")))
                    },
                )
                ArrowPreference(
                    title = AppStrings.current.settingsDynSysTitle,
                    summary = if (canPost) AppStrings.current.settingsDynSysOn else AppStrings.current.settingsDynSysOff,
                    startAction = { SettingsIcon(Icons.Default.Notifications, SettingsColors.Teal) },
                    onClick = {
                        openSettings(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                    },
                )
            }
    }
    SmallTitle(AppStrings.current.settingsDndGroup)
    SettingsCard {
            SwitchPreference(
                title = AppStrings.current.settingsDndTitle,
                summary = if (dndGranted) AppStrings.current.settingsDndOn
                    else AppStrings.current.settingsDndOff,
                checked = dndOn,
                startAction = { SettingsIcon(Icons.Default.Notifications, SettingsColors.Purple) },
                onCheckedChange = { on ->
                    if (!dndGranted) openSettings(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                    else {
                        dndOn = on
                        AutoDndScheduler.setEnabled(context, on)
                        DynamicScheduleScheduler.requestRefresh(context)
                    }
                },
            )
            // 只开自动勿扰、没开动态通知的人，以前看不到上面那一行精确闹钟的入口
            if (dndOn && !exact) {
                ArrowPreference(
                    title = AppStrings.current.settingsDndExactTitle,
                    summary = AppStrings.current.settingsDndExactOff,
                    startAction = { SettingsIcon(Icons.Default.Alarm, SettingsColors.Orange) },
                    onClick = {
                        openSettings(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")))
                    },
                )
            }
    }
}
