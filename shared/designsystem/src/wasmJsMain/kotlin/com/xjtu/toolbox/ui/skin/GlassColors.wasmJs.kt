package com.xjtu.toolbox.ui.skin

import androidx.compose.runtime.Composable

@Composable
actual fun ProvideGlassColors(tone: SkinTone?, dark: Boolean, content: @Composable () -> Unit) = content()
