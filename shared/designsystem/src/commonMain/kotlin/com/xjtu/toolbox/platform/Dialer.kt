package com.xjtu.toolbox.platform

import androidx.compose.runtime.Composable

/** 平台能力：拨号（把号码交给系统拨号盘）。 */
@Composable
expect fun rememberPhoneDialer(): (String) -> Unit

internal enum class DialResult { OPENED, INVALID, UNAVAILABLE }

internal fun DialResult.report() {
    when (this) {
        DialResult.OPENED -> Unit
        DialResult.INVALID -> showBriefMessage("无法识别电话号码，请核对号码")
        DialResult.UNAVAILABLE -> showBriefMessage("无法打开拨号盘，请复制号码后手动拨号")
    }
}
