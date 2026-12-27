package com.xjtu.toolbox.ios

import androidx.compose.ui.window.ComposeUIViewController
import platform.UIKit.UIViewController
import platform.WebKit.WKWebView

/** Swift 侧入口：`MainViewControllerKt.MainViewController()`（见 iosApp/iosApp/iOSApp.swift）。 */
fun MainViewController(): UIViewController = ComposeUIViewController { IosRoot() }

/** 由 Swift 持有 WebKit 的 KVO 令牌，页面隐藏时立即解除。 */
interface IosBrowserObservation {
    fun cancel()
}

/** Swift 侧的 App 生命周期从这里进 Kotlin。都在主线程调。 */
object IosEntry {
    /** 请系统重画主屏小组件。WidgetCenter 只有 Swift 能调，启动时由 iOSApp.swift 填上。 */
    var reloadWidgets: (() -> Unit)? = null

    /** 在 Swift 中用类型安全的 key path 观察网页，避免手动配对字符串键和 KVO 上下文。 */
    var observeBrowser: ((WKWebView, IosBrowserEvents) -> IosBrowserObservation)? = null

    /** 启动时调一次，早于第一帧。后台刷新、通知的登记只有这时候做才有效。 */
    fun didFinishLaunching() {
        com.xjtu.toolbox.ui.connectUiStore()
        IosNetwork.start()
        installIosServices()
        IosSystem.onLaunch()
    }

    /** 深链、点小组件。 */
    fun open(url: String) = IosLinks.offer(url)
}
