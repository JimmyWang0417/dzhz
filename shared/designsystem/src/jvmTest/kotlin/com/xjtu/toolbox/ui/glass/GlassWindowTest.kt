package com.xjtu.toolbox.ui.glass

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import com.xjtu.toolbox.ui.components.LocalReducedEffects
import com.xjtu.toolbox.ui.input.InputProfile
import com.xjtu.toolbox.ui.input.InputScene
import kotlin.test.Test
import kotlin.test.assertEquals

class GlassWindowTest {
    @Test fun reducedEffectsCanBeToggledWithoutRecreatingTheWindow() {
        val reduced = mutableStateOf(false)
        var observed: Boolean? = null
        InputScene.run(InputProfile.Pointer, {
            GlassWindow(glass = true, reducedEffects = reduced.value) {
                observed = LocalReducedEffects.current
            }
        }) {
            assertEquals(false, observed)
            reduced.value = true
            advance(50)
            assertEquals(true, observed)
            reduced.value = false
            advance(50)
            assertEquals(false, observed)
        }
    }

    @Test fun defaultInheritsReducedEffectsFromTheHost() {
        var observed: Boolean? = null
        InputScene.run(InputProfile.Pointer, {
            CompositionLocalProvider(LocalReducedEffects provides true) {
                GlassWindow(glass = false) { observed = LocalReducedEffects.current }
            }
        }) {
            assertEquals(true, observed)
        }
    }
}
