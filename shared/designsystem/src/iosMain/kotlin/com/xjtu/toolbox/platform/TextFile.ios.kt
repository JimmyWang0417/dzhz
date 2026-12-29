@file:OptIn(ExperimentalForeignApi::class)

package com.xjtu.toolbox.platform

import com.xjtu.toolbox.ui.l10n.CommonStrings
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSString
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.stringWithContentsOfURL
import platform.Foundation.writeToURL
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UniformTypeIdentifiers.UTTypeData
import platform.UniformTypeIdentifiers.UTTypeJSON
import platform.UniformTypeIdentifiers.UTTypePlainText
import platform.darwin.NSObject

/**
 * iOS 保存：先写进临时目录，再弹系统分享面板（「存储到文件」就在里面）。
 * 面板弹出后返回 null，避免误报「已保存」。
 */
internal actual suspend fun saveSkikoText(name: String, text: String): TextSave? {
    // 文件名来自调用方，去掉路径分隔符免得写到临时目录之外
    val safeName = name.replace('/', '_').ifBlank { "export.txt" }
    val url = NSURL.fileURLWithPath(NSTemporaryDirectory() + safeName)
    val ok = NSString.create(string = text).writeToURL(url, atomically = true, encoding = NSUTF8StringEncoding, error = null)
    if (!ok) return TextSave.Failed(CommonStrings.current.textFileSaveFailedTempDir)
    if (topViewController() == null) return TextSave.Failed(CommonStrings.current.shareUnavailable)
    presentOnTop(UIActivityViewController(activityItems = listOf(url), applicationActivities = null))
    return null
}

/** UIKit 对 delegate 只持弱引用，选择器存活期间要自己攥着。 */
private var activePickerDelegate: NSObject? = null

private class TextPickerDelegate(
    private val onResult: (String?) -> Unit,
    private val onError: (Throwable) -> Unit,
) : NSObject(), UIDocumentPickerDelegateProtocol {
    override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
        activePickerDelegate = null
        val url = didPickDocumentsAtURLs.firstOrNull() as? NSURL
        if (url == null) {
            onResult(null)
            return
        }
        // asCopy = true：系统已拷进沙盒，不需要 security-scoped 访问
        val text = NSString.stringWithContentsOfURL(url, encoding = NSUTF8StringEncoding, error = null)
        if (text == null) onError(IllegalStateException(textReadFailure())) else onResult(text)
    }

    override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
        activePickerDelegate = null
        onResult(null)
    }
}

internal actual suspend fun pickSkikoText(): String? = suspendCancellableCoroutine { cont ->
    if (topViewController() == null) {
        cont.resume(null)
        return@suspendCancellableCoroutine
    }
    val delegate = TextPickerDelegate(
        onResult = { if (cont.isActive) cont.resume(it) },
        onError = { if (cont.isActive) cont.resumeWithException(it) },
    )
    activePickerDelegate = delegate
    cont.invokeOnCancellation {
        if (activePickerDelegate === delegate) activePickerDelegate = null
    }
    val picker = UIDocumentPickerViewController(
        forOpeningContentTypes = listOf(UTTypePlainText, UTTypeJSON, UTTypeData),
        asCopy = true,
    )
    picker.delegate = delegate
    presentOnTop(picker)
}
