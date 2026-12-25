package com.xjtu.toolbox.ui.effect

/**
 * 这台设备跑不跑得动小块的模糊和简单着色器（文字由糊变清、切主题铺开、隐私颗粒）。
 * 比 COUI 那套材质宽松：安卓 13 起就行，桌面和网页看有没有显卡加速。为 false 时退成普通的淡入淡出。
 */
internal expect val lightEffectsSupported: Boolean
