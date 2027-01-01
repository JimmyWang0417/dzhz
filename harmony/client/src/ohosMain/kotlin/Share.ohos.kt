package com.xjtu.toolbox.platform

import com.xjtu.toolbox.harmony.Host
import com.xjtu.toolbox.harmony.HostError

internal actual suspend fun shareSkikoLink(title: String, url: String): ShareResult = try {
    Host.call("share", shareLinkText(title, url))
    ShareResult.HANDED_OFF
} catch (e: HostError) {
    if (e.message.orEmpty().startsWith("已取消")) ShareResult.CANCELLED else ShareResult.FAILED
}
