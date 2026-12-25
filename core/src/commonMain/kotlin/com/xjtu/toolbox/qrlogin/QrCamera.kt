package com.xjtu.toolbox.qrlogin

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** 唯一的平台差异是系统授权、预览和系统栏。扫码框、确认和跳转由共享页面负责。 */
interface QrCamera {
    @Composable fun RequestPermission(result: (Boolean) -> Unit)
    @Composable fun Preview(modifier: Modifier, onResult: (String) -> Unit, onFailure: () -> Unit)
    @Composable fun NavigationAppearance(scanning: Boolean) {}
}
