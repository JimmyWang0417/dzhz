package com.xjtu.toolbox.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HapticsTest {
    @Test fun eachGestureKeepsItsOwnSemantic() {
        val events = mutableListOf<HapticFeel>()
        val controller = object : SemanticHaptics() {
            override fun play(feel: HapticFeel) { events += feel }
        }
        with(controller) { tick(); click(); lowTick(); success(); error() }
        assertEquals(HapticFeel.entries.toList(), events)
    }

    private companion object {
        const val RINGER_MODE_SILENT = 0
        const val RINGER_MODE_VIBRATE = 1
        const val RINGER_MODE_NORMAL = 2
    }

    @Test
    fun disabledInPrefs_neverPlays() {
        assertFalse(shouldPlayHaptic(prefsEnabled = false, ringerMode = RINGER_MODE_NORMAL))
        assertFalse(shouldPlayHaptic(prefsEnabled = false, ringerMode = null))
    }

    @Test
    fun enabledAndNormalRinger_plays() {
        assertTrue(shouldPlayHaptic(prefsEnabled = true, ringerMode = RINGER_MODE_NORMAL))
    }

    @Test
    fun enabledAndVibrateRinger_stillPlays() {
        // 勿扰/静音开关很多机型映射成 VIBRATE 而不是 SILENT，这种情况下用户是主动要振动反馈的。
        assertTrue(shouldPlayHaptic(prefsEnabled = true, ringerMode = RINGER_MODE_VIBRATE))
    }

    @Test
    fun enabledAndSilentRinger_doesNotPlay() {
        assertFalse(shouldPlayHaptic(prefsEnabled = true, ringerMode = RINGER_MODE_SILENT))
    }

    @Test
    fun enabledAndUnknownRingerState_playsByDefault() {
        // 拿不到 AudioManager 时不该因为读不到状态就拒绝震动。
        assertTrue(shouldPlayHaptic(prefsEnabled = true, ringerMode = null))
    }
}
