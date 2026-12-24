package com.xjtu.toolbox.ios

import androidx.compose.ui.window.ComposeUIViewController
import platform.UIKit.UIViewController

/** Swift 侧入口：`MainViewControllerKt.MainViewController()`（见 iosApp/iosApp/iOSApp.swift）。 */
fun MainViewController(): UIViewController = ComposeUIViewController { ToolboxIosApp() }
