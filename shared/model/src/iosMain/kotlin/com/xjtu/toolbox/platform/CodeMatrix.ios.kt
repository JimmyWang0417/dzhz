package com.xjtu.toolbox.platform

// 用公共层那份纯 Kotlin 编码器，与 zxing 逐模块相同（见 CodeMatrixParityJvmTest）。
// 系统的 CIQRCodeGenerator 要出图再读像素，选的版本和掩码也可能与别的端不一样。
actual fun qrCodeModules(text: String): CodeMatrix? = QrCodec.encode(text)

actual fun code128Modules(text: String): CodeMatrix? = Code128Codec.encode(text)
