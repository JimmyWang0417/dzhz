package com.xjtu.toolbox.platform

import platform.Foundation.NSURL
import platform.UIKit.UIActivityViewController

/** iOS：系统分享面板。url 不合法时按纯文本分享，不静默吞掉。 */
internal actual suspend fun shareSkikoLink(title: String, url: String): ShareResult {
    if (topViewController() == null) return ShareResult.FAILED
    val items: List<Any> = listOfNotNull(title.takeIf { it.isNotBlank() }, NSURL.URLWithString(url) ?: url)
    presentOnTop(UIActivityViewController(activityItems = items, applicationActivities = null))
    return ShareResult.HANDED_OFF
}
