package com.xjtu.toolbox.settings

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
import com.xjtu.toolbox.ui.components.ArrowPreference
import com.xjtu.toolbox.ui.components.CouiSettingsCard
import com.xjtu.toolbox.ui.components.SmallTitle
import com.xjtu.toolbox.ui.overlay.MorphSheet
import kotlinx.coroutines.launch

/** 宿主注册系统文件选择器，只有用户点击「导入」才启动。取消或读取失败时不回传正文。 */
fun interface IcsPicker {
    suspend fun launch()
}

/** 嵌入外层 [MorphSheet]（如 [ScheduleCalendarSheet]）内的系统日历偏好与导入导出内容，避免嵌套弹层。 */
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
        SmallTitle(if (onExport != null) "导入导出" else "导入")
        CouiSettingsCard {
            onExport?.let { export ->
                ArrowPreference(
                    title = "导出日历 (ICS)",
                    summary = "生成本学期课表与日程文件，可导入系统日历",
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
                title = "导入日历文件 (ICS)",
                summary = "存成本学期可编辑的自建日程；全天和跨天的跳过",
                startAction = { SettingsIcon(Icons.Default.Upload, SettingsColors.Teal) },
                enabled = !busy,
                onClick = {
                    if (!busy) {
                        busy = true
                        scope.launch {
                            try {
                                picker.launch()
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
    MorphSheet(
        visible = visible,
        onDismissRequest = { visible = false },
        onDismissed = {
            onDismiss()
            picked?.let(onIcs)
            if (pendingExport) onExport?.invoke()
        },
        anchor = null,
        title = if (onExport != null) "系统日历与导入导出" else "系统日历与导入",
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
