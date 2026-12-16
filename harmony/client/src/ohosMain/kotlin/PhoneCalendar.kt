package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.settings.IcsPicker

/** Only the document chosen by the user goes to the shared import preview. */
internal fun phoneIcsPicker(onLoaded: (String) -> Unit) = IcsPicker {
    val text = try {
        Host.call("calendarPick", "")
    } catch (error: HostError) {
        if (!error.message.orEmpty().startsWith("已取消")) Host.notify(error.message ?: "无法读取日历文件")
        return@IcsPicker
    }
    onLoaded(text)
}
