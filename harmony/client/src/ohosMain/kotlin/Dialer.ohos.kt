package com.xjtu.toolbox.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.xjtu.toolbox.harmony.Host
import com.xjtu.toolbox.harmony.HostError
import kotlinx.coroutines.launch

@Composable
actual fun rememberPhoneDialer(): (String) -> Unit {
    val scope = rememberCoroutineScope()
    return remember(scope) {
        { number: String ->
            scope.launch {
                val result = try {
                    val digits = number.trim().replace(" ", "").replace("-", "")
                    when (Host.call("deviceDial", digits)) {
                        "ok" -> DialResult.OPENED
                        "invalid" -> DialResult.INVALID
                        else -> DialResult.UNAVAILABLE
                    }
                } catch (_: HostError) {
                    DialResult.UNAVAILABLE
                }
                result.report()
            }
        }
    }
}
