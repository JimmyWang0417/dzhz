package com.xjtu.toolbox.platform

import androidx.compose.runtime.compositionLocalOf

/** 当前窗口适用的最大物理圆角半径（像素）；不可用时为 0。 */
val LocalWindowCornerRadiusPx = compositionLocalOf { 0f }
