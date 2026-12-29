package com.xjtu.toolbox.ios

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.xjtu.toolbox.agent.AgentImagePicker
import com.xjtu.toolbox.agent.AgentVision
import com.xjtu.toolbox.platform.showFailure
import kotlinx.cinterop.useContents
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.NSData
import platform.Foundation.NSItemProvider
import platform.PhotosUI.PHPickerConfiguration
import platform.PhotosUI.PHPickerFilter
import platform.PhotosUI.PHPickerResult
import platform.PhotosUI.PHPickerViewController
import platform.PhotosUI.PHPickerViewControllerDelegateProtocol
import platform.UIKit.UIColor
import platform.UIKit.UIGraphicsBeginImageContextWithOptions
import platform.UIKit.UIGraphicsEndImageContext
import platform.UIKit.UIGraphicsGetImageFromCurrentImageContext
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation
import platform.UIKit.UIRectFill
import platform.darwin.NSObject
import kotlin.coroutines.resume
import com.xjtu.toolbox.ios.l10n.IosStrings

/** 送给模型的图：长边 1300，和服务端自己缩到的尺寸一致，再大只是白费流量。 */
private const val MODEL_IMAGE_EDGE = 1300.0
private const val MODEL_IMAGE_QUALITY = 0.88
private const val IMAGE_TYPE = "public.image"

/** UIKit 对 delegate 只持弱引用，选择器存活期间要自己攥着。 */
private var activePicker: NSObject? = null

private class PhotoDelegate(private val onResult: (List<NSItemProvider>) -> Unit) :
    NSObject(), PHPickerViewControllerDelegateProtocol {
    override fun picker(picker: PHPickerViewController, didFinishPicking: List<*>) {
        activePicker = null
        picker.dismissViewControllerAnimated(true, completion = null)
        onResult(didFinishPicking.filterIsInstance<PHPickerResult>().map { it.itemProvider })
    }
}

/**
 * 系统相册选图，最多 [limit] 张，返回原始字节；取消时是空表。
 * 选择器跑在系统进程里，App 只拿到选中的那几张，不需要相册权限。
 */
internal suspend fun pickIosPhotos(limit: Int): List<ByteArray> {
    if (limit <= 0) return emptyList()
    val providers = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine<List<NSItemProvider>> { continuation ->
            val delegate = PhotoDelegate { if (continuation.isActive) continuation.resume(it) }
            val configuration = PHPickerConfiguration()
            configuration.selectionLimit = limit.toLong()
            configuration.filter = PHPickerFilter.imagesFilter
            val picker = PHPickerViewController(configuration = configuration)
            picker.delegate = delegate
            activePicker = delegate
            continuation.invokeOnCancellation { if (activePicker === delegate) activePicker = null }
            if (!presentIos(picker)) {
                activePicker = null
                continuation.resume(emptyList())
            }
        }
    }
    return providers.mapNotNull { it.imageBytes() }
}

private suspend fun NSItemProvider.imageBytes(): ByteArray? = suspendCancellableCoroutine { continuation ->
    val progress = loadDataRepresentationForTypeIdentifier(IMAGE_TYPE) { data: NSData?, _ ->
        if (continuation.isActive) continuation.resume(data?.toByteArray())
    }
    continuation.invokeOnCancellation { progress.cancel() }
}

/** 缩到长边不超过 [maxEdge] 像素再压成 JPEG，方向按照片自带的信息转正；解不开时是 null。 */
internal fun iosJpeg(bytes: ByteArray, maxEdge: Double = MODEL_IMAGE_EDGE, quality: Double = MODEL_IMAGE_QUALITY): ByteArray? =
    UIImage.imageWithData(bytes.toNSData())?.let { iosJpeg(it, maxEdge, quality) }

internal fun iosJpeg(image: UIImage, maxEdge: Double = MODEL_IMAGE_EDGE, quality: Double = MODEL_IMAGE_QUALITY): ByteArray? {
    // size 的单位是点，乘上 scale 才是像素
    val (width, height) = image.size.useContents { this.width * image.scale to this.height * image.scale }
    if (width < 1.0 || height < 1.0) return null
    val ratio = minOf(1.0, maxEdge / maxOf(width, height))
    val target = CGSizeMake((width * ratio).coerceAtLeast(1.0), (height * ratio).coerceAtLeast(1.0))
    val bounds = target.useContents { CGRectMake(0.0, 0.0, this.width, this.height) }
    // 几千万像素的照片整张解开要几百兆内存，先让系统边解边缩
    val small = if (ratio < 1.0) image.imageByPreparingThumbnailOfSize(target) ?: image else image
    // JPEG 没有透明通道，先铺白底，免得透明的截图变黑
    UIGraphicsBeginImageContextWithOptions(target, true, 1.0)
    val flat = try {
        UIColor.whiteColor.setFill()
        UIRectFill(bounds)
        small.drawInRect(bounds)
        UIGraphicsGetImageFromCurrentImageContext()
    } finally {
        UIGraphicsEndImageContext()
    }
    return flat?.let { UIImageJPEGRepresentation(it, quality) }?.toByteArray()
}

/** 小岱输入栏的「加图片」：选图、压缩、存进这个账号的附图目录，再把路径交回去。 */
@Composable
internal fun rememberIosAgentImagePicker(host: IosAgentHost): AgentImagePicker {
    val scope = rememberCoroutineScope()
    return remember(host, scope) {
        AgentImagePicker { room, onPicked ->
            scope.launch {
                val picked = pickIosPhotos(minOf(room, AgentVision.MAX_IMAGES_PER_MESSAGE))
                if (picked.isEmpty()) return@launch
                val saved = try {
                    withContext(Dispatchers.IO) { host.saveImages(picked.mapNotNull { iosJpeg(it) }) }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    // 手机空间不够，图片目录建不出来
                    showFailure(IosStrings.current.photoAddFailed)
                    return@launch
                }
                if (saved.size < picked.size) showFailure(IosStrings.current.photoSomeAddFailed(picked.size - saved.size))
                if (saved.isNotEmpty()) onPicked(saved)
            }
        }
    }
}
