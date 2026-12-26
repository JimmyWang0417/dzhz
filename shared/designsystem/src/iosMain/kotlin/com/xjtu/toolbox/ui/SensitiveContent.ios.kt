package com.xjtu.toolbox.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationWillResignActiveNotification
import platform.UIKit.UIScreen
import platform.UIKit.UIScreenCapturedDidChangeNotification

/**
 * iOS 没有「录屏时遮住这一块」的系统接口：自己看着录屏、投屏的状态，开着就不画。
 * 切到后台前也不画，免得留在多任务界面的缩略图里。系统截屏拦不住。
 */
private object ScreenShield {
    private var captured by mutableStateOf(UIScreen.mainScreen.captured)
    private var inactive by mutableStateOf(false)
    val hidden: Boolean get() = captured || inactive

    init {
        observe(UIScreenCapturedDidChangeNotification) { captured = UIScreen.mainScreen.captured }
        observe(UIApplicationWillResignActiveNotification) { inactive = true }
        observe(UIApplicationDidBecomeActiveNotification) { inactive = false }
    }

    // 跟着进程走，不用注销
    private fun observe(name: String?, block: () -> Unit) {
        NSNotificationCenter.defaultCenter.addObserverForName(name, null, NSOperationQueue.mainQueue) { block() }
    }
}

actual fun Modifier.sensitive(): Modifier = drawWithContent { if (!ScreenShield.hidden) drawContent() }
