@file:OptIn(ExperimentalForeignApi::class)

package com.xjtu.toolbox.platform

import androidx.compose.runtime.Composable
import kotlinx.cinterop.ExperimentalForeignApi
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import platform.Foundation.NSString
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.stringWithContentsOfURL
import platform.Foundation.writeToURL
import platform.Foundation.create
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UniformTypeIdentifiers.UTTypeData
import platform.UniformTypeIdentifiers.UTTypeJSON
import platform.UniformTypeIdentifiers.UTTypePlainText
import platform.darwin.NSObject

/**
 * iOS 保存：先写进临时目录，再弹系统分享面板（「存储到文件」就在里面）。
 * 没有「另存为」对话框这一档，分享面板是最接近的通道。
 */
@Composable
actual fun rememberSaveTextFile(): (fileName: String, text: String) -> Unit = remember {
    { fileName, text ->
        // 文件名来自调用方，去掉路径分隔符免得写到临时目录之外
        val safeName = fileName.replace('/', '_').ifBlank { "export.txt" }
        val url = NSURL.fileURLWithPath(NSTemporaryDirectory() + safeName)
        val ok = NSString.create(string = text).writeToURL(url, atomically = true, encoding = NSUTF8StringEncoding, error = null)
        if (ok) {
            presentOnTop(UIActivityViewController(activityItems = listOf(url), applicationActivities = null))
        } else {
            showBriefMessage("保存失败：写不进临时目录")
        }
    }
}

/** UIKit 对 delegate 只持弱引用，选择器存活期间要自己攥着。 */
private var activePickerDelegate: NSObject? = null

private class TextPickerDelegate(
    private val onUrl: (NSURL) -> Unit,
) : NSObject(), UIDocumentPickerDelegateProtocol {
    override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
        activePickerDelegate = null
        (didPickDocumentsAtURLs.firstOrNull() as? NSURL)?.let(onUrl)
    }

    override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
        activePickerDelegate = null
    }
}

@Composable
actual fun rememberPickTextFile(onLoaded: (String) -> Unit, onError: (String) -> Unit): () -> Unit {
    val loaded = rememberUpdatedState(onLoaded)
    val failed = rememberUpdatedState(onError)
    return remember {
        {
            val delegate = TextPickerDelegate { url ->
                // asCopy = true：系统已拷进沙盒，不需要 security-scoped 访问
                val text = NSString.stringWithContentsOfURL(url, encoding = NSUTF8StringEncoding, error = null)
                if (text == null) failed.value("读不出这个文件") else loaded.value(text)
            }
            activePickerDelegate = delegate
            val picker = UIDocumentPickerViewController(
                forOpeningContentTypes = listOf(UTTypePlainText, UTTypeJSON, UTTypeData),
                asCopy = true,
            )
            picker.delegate = delegate
            presentOnTop(picker)
        }
    }
}
