package com.xjtu.toolbox.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import platform.Foundation.NSURL
import platform.UIKit.UIApplication

/** iOS：交给系统 `tel:`。模拟器 / 没有电话功能的 iPad 打不开，退回复制号码。 */
@Composable
actual fun rememberPhoneDialer(): (String) -> Unit {
    val copy = rememberCopyText()
    return remember(copy) {
        { number ->
            // 号码里常带空格、横线、括号，tel: 只认数字与 + * #
            val digits = number.filter { it.isDigit() || it == '+' || it == '*' || it == '#' }
            val url = NSURL.URLWithString("tel:$digits")
            val app = UIApplication.sharedApplication
            if (url != null && app.canOpenURL(url)) {
                app.openURL(url, options = emptyMap<Any?, Any?>(), completionHandler = null)
            } else {
                copy(number)
            }
        }
    }
}
