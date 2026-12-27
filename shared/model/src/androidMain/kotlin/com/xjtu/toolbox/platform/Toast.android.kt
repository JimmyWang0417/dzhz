package com.xjtu.toolbox.platform

import android.os.Handler
import android.os.Looper
import android.widget.Toast

/** 外壳挂了 `BannerHost` 就交给它；App 在后台（或还没起界面）时退回系统 Toast。调用方可能在后台线程，统一切回主线程。 */
actual fun showBrief(brief: Brief) {
    val show = {
        BriefMessages.sink?.invoke(brief) ?: androidPlatformContext()?.let {
            Toast.makeText(it, brief.text, Toast.LENGTH_SHORT).show()
        }
        Unit
    }
    if (Looper.myLooper() == Looper.getMainLooper()) show() else Handler(Looper.getMainLooper()).post(show)
}
