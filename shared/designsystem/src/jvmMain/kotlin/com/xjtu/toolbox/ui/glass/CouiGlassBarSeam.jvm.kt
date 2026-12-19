package com.xjtu.toolbox.ui.glass

import androidx.compose.runtime.Composable

// 非 Android 平台没有 AGSL 浮层材质：玻璃底栏画不出来，`glassNavStyle` 据此让壳走经典底栏。
actual fun couiGlassBarPlatformSupported(): Boolean = false

// 桌面端没有 COUI 的 AGSL 渐变模糊：不提供页面采样源，顶栏走原来的 MIUIX 实现。
@Composable
actual fun rememberCouiPageBackdrop(parent: CouiPageBackdrop?): CouiPageBackdrop? = null
