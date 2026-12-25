package com.xjtu.toolbox.ui.effect

import com.kyant.backdrop.isRuntimeShaderSupported

internal actual val lightEffectsSupported: Boolean get() = isRuntimeShaderSupported()
