package com.xjtu.toolbox.platform

import platform.Foundation.NSURL
import platform.UIKit.UIApplication

/** iOS：交给系统 `tel:`。模拟器 / 没有电话功能的 iPad 打不开时返回 null，交由 skikoMain 回退复制号码。 */
internal actual suspend fun openSkikoDialer(number: String): DialResult? {
    // 号码里常带空格、横线、括号，tel: 只认数字与 + * #
    val digits = number.filter { it.isDigit() || it == '+' || it == '*' || it == '#' }
    val url = NSURL.URLWithString("tel:$digits")
    val app = UIApplication.sharedApplication
    if (url == null || !app.canOpenURL(url)) return null
    app.openURL(url, options = emptyMap<Any?, Any?>(), completionHandler = null)
    return DialResult.OPENED
}
