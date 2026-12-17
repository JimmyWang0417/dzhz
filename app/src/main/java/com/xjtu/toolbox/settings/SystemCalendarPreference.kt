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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import com.xjtu.toolbox.calendar.SystemCalendar
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.util.readLimitedBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

/** 日程页「更多 → 系统日历与导入」。[onIcs] 收选中的 ICS 正文。 */
@Composable
internal fun SystemCalendarPanel(onIcs: (String) -> Unit, onDismiss: () -> Unit) {
    SystemCalendarPanel(
        onIcs = onIcs,
        onDismiss = onDismiss,
        rememberPicker = { onLoaded -> rememberAndroidIcsPicker(onLoaded) },
        preferences = { SystemCalendarPreference() },
    )
}

@Composable
private fun rememberAndroidIcsPicker(onLoaded: (String) -> Unit): IcsPicker {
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
                    } ?: error("无法读取所选文件")
                }
                onLoaded(text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                com.xjtu.toolbox.platform.showBriefMessage(FriendlyError.of(e, "读取日历文件"))
            }
        }
    }
    return IcsPicker {
        picker.launch(arrayOf("text/calendar", "application/ics", "application/octet-stream", "text/plain"))
    }
}

private const val MAX_ICS_BYTES = 5 * 1024 * 1024

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
