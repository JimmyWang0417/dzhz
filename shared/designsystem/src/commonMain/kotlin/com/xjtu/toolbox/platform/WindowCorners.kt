package com.xjtu.toolbox.platform

import androidx.compose.runtime.compositionLocalOf

/** Largest physical corner radius applicable to this window, in pixels. Zero if unavailable. */
val LocalWindowCornerRadiusPx = compositionLocalOf { 0f }
