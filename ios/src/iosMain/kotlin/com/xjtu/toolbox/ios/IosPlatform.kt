package com.xjtu.toolbox.ios

import com.xjtu.toolbox.platform.showFailure
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSURL
import platform.Foundation.create
import platform.Network.nw_path_get_status
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Network.nw_path_status_satisfied
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UIKit.popoverPresentationController
import platform.darwin.dispatch_async
import platform.darwin.dispatch_queue_create
import platform.posix.memcpy
import com.xjtu.toolbox.ios.l10n.IosStrings

/** 用系统浏览器（Safari）或对应的 App 打开外链。要在主线程调。 */
internal fun openInSafari(url: String) {
    val target = NSURL.URLWithString(url)
    if (target == null) {
        showFailure(IosStrings.current.commonUrlOpenFailed)
        return
    }
    UIApplication.sharedApplication.openURL(target, emptyMap<Any?, Any?>()) { opened ->
        if (!opened) showFailure(IosStrings.current.commonUrlOpenFailed)
    }
}

internal val iosKeyWindow: UIWindow?
    get() = UIApplication.sharedApplication.connectedScenes
        .filterIsInstance<UIWindowScene>()
        .flatMap { it.windows }
        .filterIsInstance<UIWindow>()
        .let { windows -> windows.firstOrNull { it.isKeyWindow() } ?: windows.firstOrNull() }

/** 当前最上层的界面，系统面板要挂在它上面弹。只能在主线程调。 */
internal fun iosTopViewController(): UIViewController? {
    var top = iosKeyWindow?.rootViewController
    while (true) top = top?.presentedViewController ?: return top
}

/** 弹系统面板；iPad 上没有锚点会直接崩，统一锚在屏幕中央。弹不出来返回 false。 */
internal fun presentIos(controller: UIViewController): Boolean {
    val top = iosTopViewController() ?: return false
    controller.popoverPresentationController?.let { popover ->
        popover.sourceView = top.view
        popover.sourceRect = top.view.bounds.useContents {
            CGRectMake(origin.x + size.width / 2, origin.y + size.height / 2, 0.0, 0.0)
        }
        popover.permittedArrowDirections = 0uL
    }
    top.presentViewController(controller, animated = true, completion = null)
    return true
}

/** 系统分享面板，「存储到文件」「打印」也在里面。 */
internal suspend fun shareIosFile(path: String): Boolean = withContext(Dispatchers.Main) {
    presentIos(UIActivityViewController(activityItems = listOf(NSURL.fileURLWithPath(path)), applicationActivities = null))
}

internal fun ByteArray.toNSData(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.convert()) }

internal fun NSData.toByteArray(): ByteArray {
    val out = ByteArray(length.toInt())
    if (out.isNotEmpty()) out.usePinned { memcpy(it.addressOf(0), bytes, length) }
    return out
}

private fun infoText(key: String): String = NSBundle.mainBundle.objectForInfoDictionaryKey(key) as? String ?: ""

internal val IOS_VERSION: String get() = infoText("CFBundleShortVersionString").ifBlank { "0.0.0" }
internal val IOS_BUILD: Int get() = infoText("CFBundleVersion").toIntOrNull() ?: 0

/** 有没有网。系统还没回报时是 null，按有网处理。 */
internal object IosNetwork {
    private val state = MutableStateFlow<Boolean?>(null)
    val online: StateFlow<Boolean?> = state.asStateFlow()
    private val queue = dispatch_queue_create("com.xjtu.toolbox.network", null)
    private var started = false

    /** 还没回报时当作有网。 */
    fun isOnline(): Boolean = online.value != false

    fun start() {
        if (started) return
        started = true
        val monitor = nw_path_monitor_create()
        nw_path_monitor_set_queue(monitor, queue)
        nw_path_monitor_set_update_handler(monitor) { path ->
            val available = nw_path_get_status(path) == nw_path_status_satisfied
            state.value = available
            // Wi-Fi 与蜂窝网络切换时可能连续两次在线，不能只订阅去重后的 online。
            onIosNetworkChanged(available)
        }
        nw_path_monitor_start(monitor)
        // 从系统设置或 VPN 应用切回时，分流规则可能已变，但默认路径仍是同一个 Wi-Fi。
        NSNotificationCenter.defaultCenter.addObserverForName(
            UIApplicationDidBecomeActiveNotification, `object` = null, queue = NSOperationQueue.mainQueue,
        ) { _ -> recheckPath() }
    }

    /** 和系统换网回调同队列读取最新状态，不用排队前的在线状态覆盖断网事件。 */
    fun recheckPath() {
        dispatch_async(queue) { onIosNetworkChanged(state.value == true) }
    }
}

/** 从外面进来的链接：深链、点通知、点小组件。外壳准备好之后取走，只取一次。 */
internal object IosLinks {
    private val state = MutableStateFlow<String?>(null)
    val pending: StateFlow<String?> = state.asStateFlow()

    fun offer(url: String) {
        state.value = url
    }

    fun consume(url: String) {
        state.compareAndSet(url, null)
    }
}
