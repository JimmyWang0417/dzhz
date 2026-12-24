@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.xjtu.toolbox.platform

internal actual suspend fun openSkikoDialer(number: String): DialResult? {
    if (!webIsTouchDevice()) return null
    webOpenTel(number)
    return DialResult.OPENED
}

@JsFun("() => (navigator.maxTouchPoints || 0) > 0 && window.matchMedia('(pointer: coarse)').matches")
private external fun webIsTouchDevice(): Boolean

@JsFun("(number) => { window.location.href = 'tel:' + number; }")
private external fun webOpenTel(number: String)
