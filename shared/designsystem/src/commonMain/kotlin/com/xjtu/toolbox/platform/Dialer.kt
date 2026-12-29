package com.xjtu.toolbox.platform

import androidx.compose.runtime.Composable
import com.xjtu.toolbox.ui.l10n.CommonStrings

/** 平台能力：拨号（把号码交给系统拨号盘）。 */
@Composable
expect fun rememberPhoneDialer(): (String) -> Unit

internal enum class DialResult { OPENED, INVALID, UNAVAILABLE }

internal fun DialResult.report() {
    val strings = CommonStrings.current
    when (this) {
        DialResult.OPENED -> Unit
        DialResult.INVALID -> showFailure(strings.dialInvalidNumber)
        DialResult.UNAVAILABLE -> showFailure(strings.dialUnavailable)
    }
}
