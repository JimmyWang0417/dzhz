package com.xjtu.toolbox.platform

import android.os.Handler
import android.os.Looper
import android.widget.Toast

/** 有外壳的 Snackbar 就交给它；App 在后台（或还没起界面）时退回系统 Toast。调用方可能在后台线程，统一切回主线程。 */
actual fun showBriefMessage(message: String) {
    val show = {
        BriefMessages.sink?.invoke(message) ?: androidPlatformContext()?.let {
            Toast.makeText(it, message, Toast.LENGTH_SHORT).show()
        }
        Unit
    }
    if (Looper.myLooper() == Looper.getMainLooper()) show() else Handler(Looper.getMainLooper()).post(show)
}
