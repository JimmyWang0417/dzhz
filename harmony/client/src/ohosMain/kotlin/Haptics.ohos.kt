package com.xjtu.toolbox.ui

import androidx.compose.runtime.Composable
import com.xjtu.toolbox.harmony.Host

@Composable
actual fun rememberHaptics(): HapticsController = HarmonyHaptics

private object HarmonyHaptics : HapticsController {
    private fun play(feel: HapticFeel) {
        // The device side also checks silent mode and uses the system's "touch" usage.
        if (HapticsPrefs.isEnabled()) Host.post("deviceHaptic", feel.name)
    }
    override fun tick() = play(HapticFeel.TICK)
    override fun click() = play(HapticFeel.CLICK)
    override fun lowTick() = play(HapticFeel.LOW_TICK)
    override fun success() = play(HapticFeel.SUCCESS)
    override fun error() = play(HapticFeel.ERROR)
}
