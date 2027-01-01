package com.xjtu.toolbox.settings

import com.xjtu.toolbox.settings.l10n.SettingsStrings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Upload
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SmallTitle
import io.github.dzhz.ui.overlay.ElementSheet
import com.xjtu.toolbox.platform.showFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** 宿主注册系统文件选择器，只有用户点击「导入」才启动。取消或读取失败时不回传正文。 */
fun interface IcsPicker {
    suspend fun launch()
}

/** 嵌入外层 [ElementSheet]（如 [ScheduleCalendarSheet]）内的系统日历偏好与导入导出内容，避免嵌套弹层。 */
@Composable
fun SystemCalendarPanelContent(
    onIcs: (String) -> Unit,
    onDismiss: () -> Unit,
    rememberPicker: @Composable (onLoaded: (String) -> Unit) -> IcsPicker,
    onExport: (() -> Unit)? = null,
    preferences: @Composable () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val picker = rememberPicker { text ->
        onDismiss()
        onIcs(text)
    }
    Column(Modifier.fillMaxWidth()) {
        preferences()
        SmallTitle(if (onExport != null) SettingsStrings.current.systemCalendarPanelImportExport else SettingsStrings.current.actionImport)
        SettingsCard {
            onExport?.let { export ->
                ArrowPreference(
                    title = SettingsStrings.current.menuExportIcs,
                    summary = SettingsStrings.current.systemCalendarPanelCreateCalendarFileSemesterClasses,
                    startAction = { SettingsIcon(Icons.Default.Download, SettingsColors.Blue) },
                    enabled = !busy,
                    onClick = {
                        if (!busy) {
                            onDismiss()
                            export()
                        }
                    },
                )
            }
            ArrowPreference(
                title = SettingsStrings.current.settingsSyscalImportIcsTitle,
                summary = SettingsStrings.current.settingsSyscalImportIcsDesc,
                startAction = { SettingsIcon(Icons.Default.Upload, SettingsColors.Teal) },
                enabled = !busy,
                onClick = {
                    if (!busy) {
                        busy = true
                        scope.launch {
                            try {
                                picker.launch()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                showFailure(SettingsStrings.current.calendarPickerFailed)
                            } finally {
                                busy = false
                            }
                        }
                    }
                },
            )
        }
    }
}

/** 系统日历偏好和导入导出独立弹层。选择的文件只交给共享导入预览。 */
@Composable
fun SystemCalendarPanel(
    onIcs: (String) -> Unit,
    onDismiss: () -> Unit,
    rememberPicker: @Composable (onLoaded: (String) -> Unit) -> IcsPicker,
    onExport: (() -> Unit)? = null,
    preferences: @Composable () -> Unit = {},
) {
    var visible by remember { mutableStateOf(true) }
    var picked by remember { mutableStateOf<String?>(null) }
    var pendingExport by remember { mutableStateOf(false) }
    ElementSheet(
        visible = visible,
        onDismissRequest = { visible = false },
        onDismissed = {
            onDismiss()
            picked?.let(onIcs)
            if (pendingExport) onExport?.invoke()
        },
        anchor = null,
        title = if (onExport != null) SettingsStrings.current.menuCalendarIo else SettingsStrings.current.systemCalendarPanelSystemCalendarImport,
    ) {
        SystemCalendarPanelContent(
            onIcs = { picked = it },
            onDismiss = { visible = false },
            rememberPicker = rememberPicker,
            onExport = onExport?.let { { pendingExport = true } },
            preferences = preferences,
        )
    }
}
