package com.xjtu.toolbox.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import com.xjtu.toolbox.platform.presentOnTop
import com.xjtu.toolbox.platform.toByteArray
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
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
    private val onImage: (UIImage) -> Unit,
) : NSObject(), UIImagePickerControllerDelegateProtocol, UINavigationControllerDelegateProtocol {
    override fun imagePickerController(picker: UIImagePickerController, didFinishPickingMediaWithInfo: Map<Any?, *>) {
        activeImageDelegate = null
        picker.dismissViewControllerAnimated(true, completion = null)
        (didFinishPickingMediaWithInfo[UIImagePickerControllerOriginalImage] as? UIImage)?.let(onImage)
    }

    override fun imagePickerControllerDidCancel(picker: UIImagePickerController) {
        activeImageDelegate = null
        picker.dismissViewControllerAnimated(true, completion = null)
    }
}

/** iOS：系统相册选择器；统一转成 JPEG 字节交给上层（上层再按需解码 / 压成 WebP）。 */
@Composable
actual fun rememberHeroImagePicker(onPicked: (ByteArray) -> Unit): () -> Unit {
    val latest = rememberUpdatedState(onPicked)
    return remember {
        {
            val delegate = HeroImageDelegate { image ->
                UIImageJPEGRepresentation(image, 0.95)?.let { latest.value(it.toByteArray()) }
            }
            activeImageDelegate = delegate
            val picker = UIImagePickerController()
            picker.sourceType = UIImagePickerControllerSourceType.UIImagePickerControllerSourceTypePhotoLibrary
            picker.delegate = delegate
            presentOnTop(picker)
        }
    }
}

actual fun encodeHeroImage(bitmap: ImageBitmap): ByteArray? = runCatching {
    Image.makeFromBitmap(bitmap.asSkiaBitmap()).encodeToData(EncodedImageFormat.WEBP, 86)?.bytes
}.getOrNull()
