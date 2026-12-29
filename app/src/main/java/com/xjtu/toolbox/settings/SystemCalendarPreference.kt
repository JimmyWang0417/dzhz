package com.xjtu.toolbox.settings

import com.xjtu.toolbox.app.l10n.AppStrings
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
import androidx.compose.material.icons.filled.Upload
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import com.xjtu.toolbox.calendar.SystemCalendar
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.util.readLimitedBytes
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SmallTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.dzhz.ui.overlay.ElementSheet

/** 原系统日历入口的 Android 授权及读取绑定。 */
@Composable
internal fun SystemCalendarPreference() {
    val context = LocalContext.current
    val preferences = remember(context) { SystemCalendar.preferences(context) }
    SystemCalendarPreferencesContent(
        preferences = preferences,
        initialPermission = SystemCalendar.hasPermission(context),
        hasPermission = { SystemCalendar.hasPermission(context) },
        calendarsForSelection = { withContext(Dispatchers.IO) { SystemCalendar.calendars(context) } },
        rememberRequest = { onResult ->
            val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
                val result = when {
                    ok -> CalendarReadPermission.GRANTED
                    context.findActivity()?.let {
                        ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.READ_CALENDAR)
                    } == false -> CalendarReadPermission.OPEN_SETTINGS
                    else -> CalendarReadPermission.DENIED
                }
                onResult(result)
            }
            val request: () -> Unit = { launcher.launch(Manifest.permission.READ_CALENDAR) }
            request
        },
        openAppSettings = {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        },
        showWidgetPreference = true,
        showAgentPreference = true,
    )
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
                    } ?: error(AppStrings.current.jiaocaiCannotReadFile)
                }
                onDismiss()
                onIcs(text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                com.xjtu.toolbox.platform.showBriefMessage(FriendlyError.of(e, AppStrings.current.settingsSyscalReadIcsAction))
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
