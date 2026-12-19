package com.xjtu.toolbox.ui.glass


// 非 Android 平台没有 AGSL 浮层材质：玻璃底栏画不出来，`glassNavStyle` 据此让壳走经典底栏。
actual fun couiGlassBarPlatformSupported(): Boolean = false
