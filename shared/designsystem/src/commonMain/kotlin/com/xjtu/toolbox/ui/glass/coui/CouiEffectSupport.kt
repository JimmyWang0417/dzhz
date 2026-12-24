package com.xjtu.toolbox.ui.glass.coui

/**
 * 这台设备画不画得动 COUI 的着色器特效（材质、光效、焦散、投影）和流动头图。
 *
 * 安卓看系统版本（15 起），桌面和网页看有没有显卡加速。为 false 时布局与手势不变，
 * 材质退成普通模糊或纯色，头图退成静态渐变。桌面换渲染后端时会变，读它的组合会跟着重组。
 */
expect val couiEffectsSupported: Boolean
