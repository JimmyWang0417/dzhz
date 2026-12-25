package com.xjtu.toolbox.settings

import androidx.compose.material.icons.Icons
import com.xjtu.toolbox.ui.components.SwitchPreference
import androidx.compose.material.icons.filled.Animation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/** The system protocol is optional. An unsupported device still uses the shared Compose transition. */
internal data class SeamlessPreferenceState(val protocol: Int, val selected: Boolean) {
    val supported get() = protocol > 0
    val checked get() = supported && selected
}

@Composable
internal fun SeamlessPreference(store: SettingsStore, protocol: Int) {
    var selected by remember(store) { mutableStateOf(store.seamlessTransition) }
    val state = SeamlessPreferenceState(protocol, selected)
    SwitchPreference(
        title = "一镜到底（实验性）",
        summary = if (state.supported) {
            "本机支持（金标联盟共享元素协议 v$protocol）。打开后卡片由系统放大成页面；各家系统效果不一，默认关闭"
        } else {
            "本机不支持：系统没有提供金标联盟共享元素能力，卡片点开用 App 自己的放大转场"
        },
        checked = state.checked,
        enabled = state.supported,
        startAction = { SettingsIcon(Icons.Default.Animation, SettingsColors.Purple) },
        onCheckedChange = { v ->
            if (state.supported) {
                store.seamlessTransition = v
                selected = v
            }
        },
    )
}
