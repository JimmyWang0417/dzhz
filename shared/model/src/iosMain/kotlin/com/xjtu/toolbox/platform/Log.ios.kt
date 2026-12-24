package com.xjtu.toolbox.platform

import platform.Foundation.NSLog

/** iOS：NSLog（Xcode 控制台与设备日志都能看到）。 */
actual fun platformLog(level: LogLevel, tag: String, message: String, error: Throwable?) {
    val text = buildString {
        append('[').append(level.name.lowercase()).append("] ").append(tag).append(": ").append(message)
        if (error != null) append('\n').append(error.stackTraceToString())
    }
    // NSLog 第一个参数是格式串：消息里的 % 要转义
    NSLog(text.replace("%", "%%"))
}
