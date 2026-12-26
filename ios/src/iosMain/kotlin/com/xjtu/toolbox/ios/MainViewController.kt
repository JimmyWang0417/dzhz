package com.xjtu.toolbox.ios

import androidx.compose.ui.window.ComposeUIViewController
import platform.UIKit.UIViewController

/** Swift 侧入口：`MainViewControllerKt.MainViewController()`（见 iosApp/iosApp/iOSApp.swift）。 */
fun MainViewController(): UIViewController = ComposeUIViewController { IosRoot() }

/** Swift 侧的 App 生命周期从这里进 Kotlin。都在主线程调。 */
object IosEntry {
    /** 请系统重画主屏小组件。WidgetCenter 只有 Swift 能调，启动时由 iOSApp.swift 填上。 */
    var reloadWidgets: (() -> Unit)? = null

    /** 启动时调一次，早于第一帧。后台刷新、通知的登记只有这时候做才有效。 */
    fun didFinishLaunching() {
        IosNetwork.start()
        installIosServices()
        IosSystem.onLaunch()
    }

    /** 深链、点小组件。 */
    fun open(url: String) = IosLinks.offer(url)
}
