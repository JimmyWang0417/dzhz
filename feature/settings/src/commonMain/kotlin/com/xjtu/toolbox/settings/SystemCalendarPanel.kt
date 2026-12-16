package com.xjtu.toolbox.settings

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
import com.xjtu.toolbox.ui.components.ArrowPreference
import com.xjtu.toolbox.ui.components.CouiSettingsCard
import com.xjtu.toolbox.ui.components.SmallTitle
import com.xjtu.toolbox.ui.overlay.MorphSheet
import kotlinx.coroutines.launch

/** 宿主注册系统文件选择器，只有用户点击「导入」才启动。取消或读取失败时不回传正文。 */
fun interface IcsPicker {
    suspend fun launch()
}

/** 系统日历偏好和导入入口。选择的文件只交给共享导入预览。 */
@Composable
fun SystemCalendarPanel(
    onIcs: (String) -> Unit,
    onDismiss: () -> Unit,
    rememberPicker: @Composable (onLoaded: (String) -> Unit) -> IcsPicker,
    preferences: @Composable () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var visible by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<String?>(null) }
    val picker = rememberPicker { text ->
        picked = text
        visible = false
    }
    MorphSheet(
        visible = visible,
        onDismissRequest = { visible = false },
        onDismissed = {
            onDismiss()
            picked?.let(onIcs)
        },
        anchor = null,
        allowDismiss = !busy,
        title = "系统日历与导入",
    ) {
        Column(Modifier.fillMaxWidth()) {
            preferences()
            SmallTitle("导入")
            CouiSettingsCard {
                ArrowPreference(
                    title = "导入日历文件 (ICS)",
                    summary = "存成本学期可编辑的自建日程；全天和跨天的跳过",
                    startAction = { SettingsIcon(Icons.Default.Upload, SettingsColors.Teal) },
                    enabled = !busy,
                    onClick = {
                        if (visible && !busy) {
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
}
