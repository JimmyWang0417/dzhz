package com.xjtu.toolbox.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import com.xjtu.toolbox.harmony.Host

private var nextScreenOwner = 0L

@Composable
actual fun KeepScreenOn(enabled: Boolean) {
    if (enabled) DisposableEffect(Unit) {
        val owner = (++nextScreenOwner).toString()
        Host.post("deviceAwakeOn", owner)
        onDispose { Host.post("deviceAwakeOff", owner) }
    }
}
