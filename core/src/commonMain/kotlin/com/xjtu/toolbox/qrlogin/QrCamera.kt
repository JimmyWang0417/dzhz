package com.xjtu.toolbox.qrlogin

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.xjtu.toolbox.platform.SystemPermission

/** 扫码的平台差异只有系统授权、取景画面和系统栏。扫一扫、匹配交友、联机对战的页面都是公共的。 */
interface QrCamera {
    val permission: SystemPermission

    /** 只报第一个扫到的码；相机打不开时调 [onFailure]。 */
    @Composable fun Preview(modifier: Modifier, onResult: (String) -> Unit, onFailure: () -> Unit)
    @Composable fun NavigationAppearance(scanning: Boolean) {}
}
