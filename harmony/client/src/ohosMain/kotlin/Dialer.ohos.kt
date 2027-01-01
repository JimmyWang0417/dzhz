package com.xjtu.toolbox.platform

import com.xjtu.toolbox.harmony.Host
import com.xjtu.toolbox.harmony.HostError

internal actual suspend fun openSkikoDialer(number: String): DialResult? = try {
    val digits = number.trim().replace(" ", "").replace("-", "")
    when (Host.call("deviceDial", digits)) {
        "ok" -> DialResult.OPENED
        "invalid" -> DialResult.INVALID
        else -> DialResult.UNAVAILABLE
    }
} catch (_: HostError) {
    DialResult.UNAVAILABLE
}
