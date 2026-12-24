package com.xjtu.toolbox.ui.components

import androidx.compose.ui.Modifier
import com.xjtu.toolbox.ui.glass.coui.couiEffectsSupported

internal actual val liquidShaderFrameRate: Modifier? get() = if (couiEffectsSupported) Modifier else null
