package com.xjtu.toolbox.platform

import androidx.compose.runtime.Composable
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.UIKit.UIScreen

/** iOS：物理屏幕短边（pt 即 dp），与 Android 的 smallestScreenWidthDp 同义；iPad 分屏时不变，符合「设备类别」的用法。 */
@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun smallestScreenWidthDp(): Int =
    UIScreen.mainScreen.bounds.useContents { minOf(size.width, size.height) }.toInt()
