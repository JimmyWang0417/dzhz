package com.xjtu.toolbox.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import platform.Foundation.NSURL
import platform.UIKit.UIActivityViewController

/** iOS：系统分享面板。url 不合法时按纯文本分享，不静默吞掉。 */
@Composable
actual fun rememberShareLink(): (title: String, url: String) -> Unit = remember {
    { title, url ->
        val items: List<Any> = listOfNotNull(title.takeIf { it.isNotBlank() }, NSURL.URLWithString(url) ?: url)
        presentOnTop(UIActivityViewController(activityItems = items, applicationActivities = null))
    }
}
