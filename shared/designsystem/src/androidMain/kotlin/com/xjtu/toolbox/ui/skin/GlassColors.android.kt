package com.xjtu.toolbox.ui.skin

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import com.xjtu.toolbox.ui.glass.coui.CouiPresets
import com.xjtu.toolbox.ui.glass.coui.CouiTheme

@Composable
actual fun ProvideGlassColors(tone: SkinTone?, dark: Boolean, content: @Composable () -> Unit) {
    val preset = if (dark) CouiPresets.Dark else CouiPresets.Light
    val colors = remember(tone, preset) {
        if (tone == null) preset else preset.copy(
            accent = tone.primary,
            surface = tone.card,
            container = tone.card,
            onSurface = tone.ink,
            onSurfaceVariant = tone.summary,
            outlineVariant = tone.ink.copy(alpha = 0.12f),
            accentOnSurface = tone.primary,
            menuSurface = tone.card,
            checkboxAccent = tone.primary,
            menuCheckboxAccent = tone.primary,
            background = tone.background,
            card = tone.card,
        )
    }
    // 染色只改玻璃的色相、不改明暗，字不会因此看不清
    val tint = tone?.accent?.copy(alpha = if (dark) 0.26f else 0.34f) ?: Color.Transparent
    CouiTheme(darkTheme = dark, colorScheme = colors, materialTint = tint, content = content)
}
