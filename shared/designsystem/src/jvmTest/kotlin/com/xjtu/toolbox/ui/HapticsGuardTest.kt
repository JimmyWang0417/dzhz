package com.xjtu.toolbox.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** 震动都过同一道开关（触感反馈、手机静音），一下操作只震一次。 */
class HapticsGuardTest {
    private val sources by lazy {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() }
        listOf("app/src", "core/src", "data/src", "desktop/src", "web/src", "ios/src", "feature", "shared").flatMap { path ->
            File(root, path).walkTopDown().onEnter { it.name != "build" }.filter { it.extension == "kt" && "Test" !in it.name }
        }.map { it.name to it.readText() }
    }

    /** 直接调系统的，静音、关了开关也会震。 */
    @Test fun nobodyCallsTheSystemDirectly() {
        val direct = sources.filter { (name, text) ->
            name != "Haptics.android.kt" && ("HapticFeedbackConstants" in text && "hapticsAllowed(" !in text || "VibrationEffect." in text)
        }.map { it.first }
        assertEquals(emptyList(), direct, "用 rememberHaptics() 或 LocalHapticFeedback；不在 Compose 里的先问 hapticsAllowed()")
    }

    /** `combinedClickable` 的长按自带一次震动，回调里再震就是连着两下。 */
    @Test fun longClickDoesNotBuzzTwice() {
        val twice = sources.filter { (_, text) -> Regex("""onLongClick\s*=[^\n]*\n?[^\n]*\n?[^\n]*performHapticFeedback""").containsMatchIn(text) }.map { it.first }
        assertEquals(emptyList(), twice, "长按的震动已经有了，去掉回调里的")
    }
}
