package com.xjtu.toolbox.platform

// TODO：用 CoreImage 的 CIQRCodeGenerator / CICode128BarcodeGenerator 出图，再 CGBitmapContext 读像素还原模块阵列。
// 骨架阶段返回 null，调用方（校园卡二维码 / 条码）会走各自的无码降级。
actual fun qrCodeModules(text: String): CodeMatrix? = null

actual fun code128Modules(text: String): CodeMatrix? = null
