package com.xjtu.toolbox.ui

import androidx.compose.ui.Modifier
import com.xjtu.toolbox.harmony.Host

private var nextSensitiveOwner = 0L

actual fun Modifier.sensitive(): Modifier = protectedWhileVisible(
    allocate = { (++nextSensitiveOwner).toString() },
    acquire = { Host.call("devicePrivacyOn", it) == "ok" },
    release = { Host.post("devicePrivacyOff", it) },
)
