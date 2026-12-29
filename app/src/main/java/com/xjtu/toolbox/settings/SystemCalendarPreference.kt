package com.xjtu.toolbox.settings

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.xjtu.toolbox.calendar.SystemCalendar
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.util.readLimitedBytes
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SmallTitle
import io.github.dzhz.ui.lists.SwitchPreference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.dzhz.ui.overlay.ElementSheet
import com.xjtu.toolbox.app.l10n.AppStrings

/**
 * 「日程里显示系统日历」（#462）及它的细项。默认关；打开时才申请「读取日历」权限，拒绝了就不打开。
 * 权限之后在系统设置里被收回时开关显示为关，再点一次会重新申请；已经不再询问的带去系统设置。
 */
@Composable
internal fun SystemCalendarPreference() {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(SystemCalendar.hasPermission(context)) }
    var enabled by remember { mutableStateOf(SystemCalendar.isEnabled(context)) }
    var widget by remember { mutableStateOf(SystemCalendar.showInWidget(context)) }
    var agent by remember { mutableStateOf(SystemCalendar.shareWithAgent(context)) }
    var hidden by remember { mutableStateOf(SystemCalendar.hiddenCalendars(context)) }
    var calendars by remember { mutableStateOf<List<SystemCalendar.Source>>(emptyList()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        granted = SystemCalendar.hasPermission(context)
        enabled = SystemCalendar.isEnabled(context)
    }
    LaunchedEffect(granted, enabled) {
        calendars = if (granted && enabled) withContext(Dispatchers.IO) { SystemCalendar.calendars(context) } else emptyList()
    }
    fun commit(on: Boolean) {
        enabled = on
        SystemCalendar.setEnabled(context, on)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        when {
            ok -> commit(true)
            // 拒绝后系统不再弹窗：带去应用设置，回来时 ON_RESUME 会重读权限
            context.findActivity()?.let { ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.READ_CALENDAR) } == false -> {
                com.xjtu.toolbox.platform.showBriefMessage(AppStrings.current.settingsSyscalAllowRead)
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }
            else -> com.xjtu.toolbox.platform.showFailure(AppStrings.current.settingsSyscalNoPerm)
        }
    }
    SmallTitle(AppStrings.current.settingsSyscalTitle)
    SettingsCard {
        SwitchPreference(
            title = AppStrings.current.settingsSyscalShowTitle,
            summary = if (enabled && !granted) AppStrings.current.settingsSyscalRevoked
                else AppStrings.current.settingsSyscalReadonly,
            checked = enabled && granted,
            startAction = { SettingsIcon(Icons.Default.Event, SettingsColors.Teal) },
            onCheckedChange = { on ->
                if (on && !granted) permission.launch(Manifest.permission.READ_CALENDAR) else commit(on)
            },
        )
        if (enabled && granted) {
            SwitchPreference(
                title = AppStrings.current.settingsSyscalWidgetTitle,
                summary = AppStrings.current.settingsSyscalWidgetDesc,
                checked = widget,
                startAction = { SettingsIcon(Icons.Default.Widgets, SettingsColors.Blue) },
                onCheckedChange = { widget = it; SystemCalendar.setShowInWidget(context, it) },
            )
            SwitchPreference(
                title = AppStrings.current.settingsSyscalAgentTitle,
                summary = AppStrings.current.settingsSyscalAgentDesc,
                checked = agent,
                startAction = { SettingsIcon(Icons.Default.SmartToy, SettingsColors.Blue) },
                onCheckedChange = { agent = it; SystemCalendar.setShareWithAgent(context, it) },
            )
        }
    }
    if (calendars.size > 1) {
        SmallTitle(AppStrings.current.settingsSyscalPickGroup)
        SettingsCard {
            calendars.forEach { calendar ->
                SwitchPreference(
                    title = calendar.name,
                    summary = calendar.account,
                    checked = calendar.id !in hidden,
                    onCheckedChange = { on ->
                        hidden = if (on) hidden - calendar.id else hidden + calendar.id
                        SystemCalendar.setHiddenCalendars(context, hidden)
                    },
                )
            }
        }
    }
}

/** 日程页「更多 → 系统日历」中嵌入的 Android 特有部分（叠加显示与 ICS 导入导出）。[onIcs] 收选中的 ICS 正文。 */
@Composable
internal fun SystemCalendarAndroidExtras(onIcs: (String) -> Unit, onExport: (() -> Unit)?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val text = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        // readNBytes 仅 API 33 可用；API 31–32 用循环读取，避免 NoSuchMethodError（#750）。
                        val bytes = readLimitedBytes(input, MAX_ICS_BYTES)
                        bytes.toString(Charsets.UTF_8)
                    } ?: error(AppStrings.current.settingsSyscalReadIcsFailed)
                }
                onDismiss()
                onIcs(text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                com.xjtu.toolbox.platform.showFailure(FriendlyError.of(e, AppStrings.current.settingsSyscalReadIcsAction))
            }
        }
    }
    Column(Modifier.fillMaxWidth()) {
        SystemCalendarPreference()
        SmallTitle(AppStrings.current.settingsSyscalIoGroup)
        SettingsCard {
            ArrowPreference(
                title = AppStrings.current.settingsSyscalImportIcsTitle,
                summary = AppStrings.current.settingsSyscalImportIcsDesc,
                startAction = { SettingsIcon(Icons.Default.Upload, SettingsColors.Teal) },
                onClick = { picker.launch(arrayOf("text/calendar", "application/ics", "application/octet-stream", "text/plain")) },
            )
            onExport?.let { com.xjtu.toolbox.schedule.ExportIcsPreference(it) }
        }
    }
}

/** 独立弹层入口，保留供兼容调用。 */
@Composable
internal fun SystemCalendarPanel(onIcs: (String) -> Unit, onDismiss: () -> Unit) {
    // 同窗口弹层：关掉时先演完滑出再交给调用方移出（返回键、跟手返回、点外部、下拉都走这里）；
    // 正文的滚动、导航条避让由弹层自己做
    var visible by remember { mutableStateOf(true) }
    ElementSheet(
        visible = visible,
        onDismissRequest = { visible = false },
        onDismissed = onDismiss,
        anchor = null,
        title = AppStrings.current.settingsSyscalTitle,
    ) {
        SystemCalendarAndroidExtras(onIcs = onIcs, onExport = null, onDismiss = { visible = false })
    }
}

private const val MAX_ICS_BYTES = 5 * 1024 * 1024

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
