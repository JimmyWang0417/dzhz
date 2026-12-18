package com.xjtu.toolbox.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EventSeat
import androidx.compose.runtime.*
import com.xjtu.toolbox.ui.components.CouiSettingsCard
import com.xjtu.toolbox.ui.components.SmallTitle
import com.xjtu.toolbox.ui.components.SwitchPreference

@Composable
fun MobileDataPrivacySection(
    readExamPlace: () -> Boolean,
    writeExamPlace: (Boolean) -> Unit,
    cacheAndDiagnostics: @Composable () -> Unit = {},
    archive: @Composable () -> Unit = {},
) {
    var visible by remember { mutableStateOf(runCatching { readExamPlace() }.getOrNull()) }
    SmallTitle("数据与隐私")
    CouiSettingsCard {
        cacheAndDiagnostics()
        SwitchPreference(
            title = "桌面小组件显示考场与座位号",
            summary = if (visible == null) "暂时无法读取设置，请重试" else "关闭时小组件仅显示考试名称与时间",
            checked = visible == true,
            startAction = { SettingsIcon(Icons.Default.EventSeat, SettingsColors.Teal) },
            onCheckedChange = {
                try {
                    if (visible != null) writeExamPlace(it)
                    visible = readExamPlace()
                } catch (_: Exception) {
                    visible = null
                    com.xjtu.toolbox.platform.showBriefMessage("无法确认设置，请重试")
                }
            },
        )
        archive()
    }
}
