package com.xjtu.toolbox.harmony

private var nextBrightnessOwner = 0L

/** Called from the UI thread. Never changes device-wide display settings. */
internal fun acquireWindowBrightness(): () -> Unit {
    val owner = (++nextBrightnessOwner).toString()
    Host.post("deviceBrightnessOn", owner)
    return { Host.post("deviceBrightnessOff", owner) }
}
