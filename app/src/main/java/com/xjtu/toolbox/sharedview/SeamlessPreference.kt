package com.xjtu.toolbox.sharedview

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Animation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.xjtu.toolbox.data.CredentialStore
import com.xjtu.toolbox.settings.SettingsColors
import com.xjtu.toolbox.settings.SettingsIcon
import com.xjtu.toolbox.ui.components.SwitchPreference

/**
 * 设置里的「一镜到底（实验性）」：本机支不支持直接写在说明里；默认关，支持时可以打开，不支持时开关是灰的。
 * 改了下次点开立即生效（判断在 [SeamlessOpener.canHost] 里每次现读）。
 */
@Composable
internal fun SeamlessPreference() {
    val context = LocalContext.current
    val store = remember { CredentialStore(context) }
    val protocol = remember { KitOneTake.protocol }
    var enabled by remember { mutableStateOf(store.seamlessTransition) }
    val supported = protocol > 0
    SwitchPreference(
        title = "一镜到底（实验性）",
        summary = if (supported) {
            "本机支持（金标联盟共享元素协议 v$protocol）。打开后卡片由系统放大成页面；各家系统效果不一，默认关闭"
        } else {
            "本机不支持：系统没有提供金标联盟共享元素能力，卡片点开用 App 自己的放大转场"
        },
        checked = supported && enabled,
        enabled = supported,
        startAction = { SettingsIcon(Icons.Default.Animation, SettingsColors.Purple) },
        onCheckedChange = { v ->
            enabled = v
            store.seamlessTransition = v
        },
    )
}
