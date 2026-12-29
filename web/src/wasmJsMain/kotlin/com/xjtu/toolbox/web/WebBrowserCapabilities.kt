@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.xjtu.toolbox.web

import com.xjtu.toolbox.web.l10n.WebStrings

/** 浏览器这一端的能力体检：逐条回答「这一份部署里那几样浏览器能力在不在」。 */
internal object WebBrowserCapabilities {

    /** 安全上下文：`window.isSecureContext === true`。 */
    val secureContext: Boolean get() = webIsSecureContext()

    /** `navigator.clipboard.writeText` 在不在 —— 本端在用。 */
    val clipboardWriteText: Boolean get() = webHasClipboardWriteText()

    /** 相机：`navigator.mediaDevices.getUserMedia` 在不在 —— 本端在用。 */
    val camera: Boolean get() = webHasCamera()

    /** 浏览器自带的二维码识别器 `BarcodeDetector` 在不在 —— 这一端不靠它。 */
    val qrDetector: Boolean get() = webHasQrDetector()

    /** `crypto.subtle` 在不在 —— 本端没有消费方。 */
    val webCrypto: Boolean get() = webHasWebCrypto()

    /** 自检屏要画的那几行（顺序就是屏上的顺序）。 */
    fun rows(): List<BrowserCapabilityRow> {
        val strings = WebStrings.current
        return listOf(
            BrowserCapabilityRow(
                label = strings.capSecureContextLabel,
                present = secureContext,
                note = strings.capSecureContextNote,
            ),
            BrowserCapabilityRow(
                label = strings.capClipboardLabel,
                present = clipboardWriteText,
                note = strings.capClipboardNote,
            ),
            BrowserCapabilityRow(
                label = strings.capCameraLabel,
                present = camera,
                note = strings.capCameraNote,
            ),
            BrowserCapabilityRow(
                label = strings.capQrDetectorLabel,
                present = qrDetector,
                note = strings.capQrDetectorNote,
            ),
            BrowserCapabilityRow(
                label = strings.capWebcryptoLabel,
                present = webCrypto,
                note = strings.capWebcryptoNote,
            ),
        )
    }
}

/** 自检屏上的一行：一句人话 + 在不在 + 本端谁在用 / 差什么。 */
internal data class BrowserCapabilityRow(
    val label: String,
    val present: Boolean,
    val note: String,
)

@JsFun("() => window.isSecureContext === true")
private external fun webIsSecureContext(): Boolean

@JsFun("() => !!(window.navigator.clipboard && window.navigator.clipboard.writeText)")
private external fun webHasClipboardWriteText(): Boolean

@JsFun("() => !!(window.navigator.mediaDevices && window.navigator.mediaDevices.getUserMedia)")
private external fun webHasCamera(): Boolean

@JsFun("() => typeof BarcodeDetector !== 'undefined'")
private external fun webHasQrDetector(): Boolean

@JsFun("() => !!(window.crypto && window.crypto.subtle)")
private external fun webHasWebCrypto(): Boolean
