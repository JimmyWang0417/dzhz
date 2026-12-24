package com.xjtu.toolbox.platform

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSData
import platform.Foundation.create
import platform.UIKit.UIApplication
import platform.UIKit.UIViewController
// UIKit 分类（category）上的属性在 Kotlin 里是扩展属性，要单独导入
import platform.UIKit.popoverPresentationController
import platform.posix.memcpy

/**
 * 当前最上层的 ViewController：UIKit 的分享面板、文件选择器都要挂在它上面弹出。
 * `keyWindow` 在 iOS 13+ 标了废弃，但单窗口 App 里仍然可靠；多窗口（iPad 分屏）以后再换 connectedScenes。
 */
internal fun topViewController(): UIViewController? {
    var vc = UIApplication.sharedApplication.keyWindow?.rootViewController
    while (true) {
        val next = vc?.presentedViewController ?: break
        vc = next
    }
    return vc
}

/** 弹一个 VC；iPad 上 UIActivityViewController 必须有 popover 锚点，否则直接崩，所以顺手挂到根视图中心。 */
@OptIn(ExperimentalForeignApi::class)
internal fun presentOnTop(controller: UIViewController) {
    val top = topViewController() ?: return
    controller.popoverPresentationController?.let { popover ->
        popover.sourceView = top.view
        popover.sourceRect = top.view.bounds.useContents { CGRectMake(origin.x + size.width / 2, origin.y + size.height / 2, 0.0, 0.0) }
    }
    top.presentViewController(controller, animated = true, completion = null)
}

@OptIn(ExperimentalForeignApi::class)
internal fun NSData.toByteArray(): ByteArray {
    val n = length.toInt()
    val out = ByteArray(n)
    if (n > 0) out.usePinned { memcpy(it.addressOf(0), bytes, length) }
    return out
}

@OptIn(ExperimentalForeignApi::class)
internal fun ByteArray.toNSData(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }
