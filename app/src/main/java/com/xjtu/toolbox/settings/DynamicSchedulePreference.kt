package com.xjtu.toolbox.settings

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.xjtu.toolbox.notification.DynamicScheduleScheduler
import com.xjtu.toolbox.notification.DynamicScheduleNotifier
import com.xjtu.toolbox.notification.AutoDndScheduler
import com.xjtu.toolbox.ui.components.SmallTitle
import com.xjtu.toolbox.ui.components.ArrowPreference
import com.xjtu.toolbox.ui.components.CouiSettingsCard
import com.xjtu.toolbox.ui.components.SwitchPreference

@Composable
internal fun DynamicSchedulePreference() {
    val context = LocalContext.current
    fun newControls() = DynamicScheduleControls(
        enabled = DynamicScheduleScheduler.isEnabled(context),
        walkHint = DynamicScheduleScheduler.isWalkHintOn(context),
        saveEnabled = { DynamicScheduleScheduler.setEnabled(context, it) },
        saveWalkHint = { DynamicScheduleScheduler.setWalkHintOn(context, it) },
    )
    // ActivityResultRegistry 会恢复系统回执。仅保存是否在等待，开关仍以当前偏好为准。
    val controls = rememberSaveable(context, saver = Saver<DynamicScheduleControls, Boolean>(
        save = { it.waitingForPermission },
        restore = { waiting -> newControls().also { if (waiting) it.restorePermissionRequest() } },
    )) { newControls() }
    var exact by remember { mutableStateOf(DynamicScheduleScheduler.canScheduleExactly(context)) }
    var canPost by remember { mutableStateOf(DynamicScheduleNotifier.canPost(context)) }
    var dndOn by remember { mutableStateOf(AutoDndScheduler.isEnabled(context)) }
    var dndGranted by remember { mutableStateOf(AutoDndScheduler.hasAccess(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        exact = DynamicScheduleScheduler.canScheduleExactly(context)
        canPost = DynamicScheduleNotifier.canPost(context)
        dndOn = AutoDndScheduler.isEnabled(context)
        dndGranted = AutoDndScheduler.hasAccess(context)
        DynamicScheduleScheduler.requestRefresh(context)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        canPost = DynamicScheduleNotifier.canPost(context)
        controls.finishPermission(result[Manifest.permission.POST_NOTIFICATIONS])
    }
    fun openSettings(intent: Intent) {
        if (runCatching { context.startActivity(intent) }.isFailure) {
            com.xjtu.toolbox.platform.showBriefMessage("无法打开系统设置，请在应用信息中调整")
        }
    }
    DynamicSchedulePreferenceContent(
        controls = controls,
        canPost = canPost,
        requestPermission = { permission.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) },
        timing = if (exact) ScheduleTiming.EXACT else ScheduleTiming.APPROXIMATE,
        openTimingSettings = {
            openSettings(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")))
        },
        openNotificationSettings = {
            openSettings(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        },
    )
    SmallTitle("自动勿扰")
    CouiSettingsCard {
            SwitchPreference(
                title = "上课、在馆时自动开启勿扰",
                summary = if (dndGranted) "上课及图书馆入座期间自动勿扰（亮屏时延后开启）"
                    else "需在系统设置中授予勿扰权限（不读取通知内容）",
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
                    title = "准时切换勿扰",
                    summary = "还没允许精确闹钟，不打开应用时可能要晚很久才切换，建议允许",
                    startAction = { SettingsIcon(Icons.Default.Alarm, SettingsColors.Orange) },
                    onClick = {
                        openSettings(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")))
                    },
                )
            }
    }
}
