package com.xjtu.toolbox.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.preferredFrameRate
import com.xjtu.toolbox.ui.glass.coui.couiEffectsSupported

internal actual val liquidShaderFrameRate: Modifier? =
    if (couiEffectsSupported) Modifier.preferredFrameRate(FrameRateCategory.Normal) else null
