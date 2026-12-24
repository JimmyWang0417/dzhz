package com.xjtu.toolbox.ios

import platform.Foundation.NSURL
import platform.UIKit.UIApplication

/** 用系统浏览器（Safari）打开外链。 */
internal fun openInSafari(url: String) {
    val target = NSURL.URLWithString(url) ?: return
    UIApplication.sharedApplication.openURL(target, emptyMap<Any?, Any?>(), null)
}
