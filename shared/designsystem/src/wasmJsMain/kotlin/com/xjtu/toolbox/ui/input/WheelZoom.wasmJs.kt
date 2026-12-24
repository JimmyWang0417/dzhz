package com.xjtu.toolbox.ui.input

/** 触控板捏合每次只报几个像素，累计这么多算一格。 */
private const val PIXELS_PER_NOTCH = 14f

/** 鼠标滚轮一格约 100 像素，封顶在一格；触控板捏合按像素连续缩放。 */
internal actual fun wheelNotches(delta: Float): Float = (delta / PIXELS_PER_NOTCH).coerceIn(-1f, 1f)
