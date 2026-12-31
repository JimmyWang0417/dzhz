package com.xjtu.toolbox.guard

import kotlin.test.Test

/** 震动都过同一道开关（触感反馈、手机静音），一下操作只震一次。 */
class HapticsGuardTest {
    private val buzzInLongClick =
        Regex("""onLongClick\s*=[^\n]*\n?[^\n]*\n?[^\n]*performHapticFeedback""")

    @Test
    fun `不直接调系统震动`() {
        val direct = Repo.production.filter { file ->
            val code = file.source.code
            !file.path.endsWith("/Haptics.android.kt") &&
                ("HapticFeedbackConstants" in code && "hapticsAllowed(" !in code || "VibrationEffect." in code)
        }
        assertNoViolations(
            "直接调系统的，静音、关了开关也会震。用 rememberHaptics() 或 LocalHapticFeedback；不在 Compose 里的先问 hapticsAllowed()：",
            direct.map { it.path },
        )
    }

    @Test
    fun `长按不重复震动`() {
        assertNoViolations(
            "combinedClickable 的长按自带一次震动，去掉回调里的：",
            Repo.production.filter { buzzInLongClick.containsMatchIn(it.source.code) }.map { it.path },
        )
    }
}
