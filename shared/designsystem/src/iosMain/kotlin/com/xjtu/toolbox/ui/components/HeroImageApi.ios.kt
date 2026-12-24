package com.xjtu.toolbox.ui.components

import com.xjtu.toolbox.platform.presentOnTop
import com.xjtu.toolbox.platform.toByteArray
import com.xjtu.toolbox.platform.topViewController
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation
import platform.UIKit.UIImagePickerController
import platform.UIKit.UIImagePickerControllerDelegateProtocol
import platform.UIKit.UIImagePickerControllerOriginalImage
import platform.UIKit.UIImagePickerControllerSourceType
import platform.UIKit.UINavigationControllerDelegateProtocol
import platform.darwin.NSObject

/** UIKit 对 delegate 只持弱引用，选择器存活期间要自己攥着。 */
private var activeImageDelegate: NSObject? = null

private class HeroImageDelegate(
    private val onResult: (ByteArray?) -> Unit,
) : NSObject(), UIImagePickerControllerDelegateProtocol, UINavigationControllerDelegateProtocol {
    override fun imagePickerController(picker: UIImagePickerController, didFinishPickingMediaWithInfo: Map<Any?, *>) {
        activeImageDelegate = null
        picker.dismissViewControllerAnimated(true, completion = null)
        val image = didFinishPickingMediaWithInfo[UIImagePickerControllerOriginalImage] as? UIImage
        val bytes = image?.let { UIImageJPEGRepresentation(it, 0.95)?.toByteArray() }
        onResult(bytes)
    }

    override fun imagePickerControllerDidCancel(picker: UIImagePickerController) {
        activeImageDelegate = null
        picker.dismissViewControllerAnimated(true, completion = null)
        onResult(null)
    }
}

/** iOS：系统相册选择器；统一转成 JPEG 字节交给上层（上层再按需解码 / 压成 WebP）。 */
internal actual suspend fun pickImageBytes(): ByteArray? = suspendCancellableCoroutine { cont ->
    if (topViewController() == null) {
        cont.resume(null)
        return@suspendCancellableCoroutine
    }
    val delegate = HeroImageDelegate { if (cont.isActive) cont.resume(it) }
    activeImageDelegate = delegate
    cont.invokeOnCancellation {
        if (activeImageDelegate === delegate) activeImageDelegate = null
    }
    val picker = UIImagePickerController()
    picker.sourceType = UIImagePickerControllerSourceType.UIImagePickerControllerSourceTypePhotoLibrary
    picker.delegate = delegate
    presentOnTop(picker)
}
