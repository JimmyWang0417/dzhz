package com.xjtu.toolbox.ui.glass

import com.xjtu.toolbox.ui.glass.coui.couiEffectsSupported

/** 有显卡加速才开玻璃；软件渲染时壳走经典底栏，顶栏是实底。 */
actual fun couiGlassBarPlatformSupported(): Boolean = couiEffectsSupported
