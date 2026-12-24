package com.kyant.backdrop.internal

import androidx.compose.ui.graphics.Paint
import com.kyant.backdrop.RuntimeShader

/** [vendor] 高斯模糊画出来的边，[radius] 是标准差（像素）；0 为不模糊。 */
expect fun Paint.blur(radius: Float)

internal expect fun Paint.setRuntimeShader(runtimeShader: RuntimeShader?)
