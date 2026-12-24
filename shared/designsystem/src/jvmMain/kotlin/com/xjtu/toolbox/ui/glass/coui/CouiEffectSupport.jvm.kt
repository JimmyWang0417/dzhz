package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 桌面窗口此刻有没有显卡加速，由桌面入口按窗口实际用上的渲染后端登记。
 * 没登记就当软件渲染：离屏截图和测试都走 CPU，一帧流动头图要几百毫秒。
 */
object DesktopGraphics {
    var accelerated by mutableStateOf(false)
}

actual val couiEffectsSupported: Boolean get() = DesktopGraphics.accelerated
