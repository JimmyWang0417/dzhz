package com.xjtu.toolbox.settings

import androidx.compose.runtime.*
import com.xjtu.toolbox.bulletin.MobileUpdateStatus
import com.xjtu.toolbox.bulletin.MobileUpdates
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.ui.components.ArrowPreference
import com.xjtu.toolbox.ui.components.CouiSettingsCard
import com.xjtu.toolbox.ui.components.SmallTitle
import kotlinx.coroutines.launch

@Composable
fun MobileUpdateSection(updates: MobileUpdates) {
    val scope = rememberCoroutineScope()
    val status by updates.status.collectAsState()
    var busy by remember(updates) { mutableStateOf(false) }
    val release = status as? MobileUpdateStatus.Available
    val summary = when (status) {
        MobileUpdateStatus.Unavailable -> "当前版本未配置更新渠道"
        MobileUpdateStatus.Unchecked -> "当前版本 ${updates.version}"
        MobileUpdateStatus.Current -> "已是最新版本 ${updates.version}"
        MobileUpdateStatus.Failed -> "更新服务暂不可用，点击重试"
        is MobileUpdateStatus.Available -> "新版本 ${release?.release?.version}"
    }
    SmallTitle("更新")
    CouiSettingsCard {
        ArrowPreference(
            title = if (release != null) "前往更新" else "检查更新",
            summary = if (busy) "正在处理…" else summary,
            enabled = !busy && status != MobileUpdateStatus.Unavailable,
            onClick = {
                if (!busy) scope.launch {
                    busy = true
                    try {
                        if (release == null) updates.check()
                        else if (!updates.open() && updates.isCurrent()) showBriefMessage("未能打开更新渠道")
                    } finally {
                        busy = false
                    }
                }
            },
        )
    }
}
