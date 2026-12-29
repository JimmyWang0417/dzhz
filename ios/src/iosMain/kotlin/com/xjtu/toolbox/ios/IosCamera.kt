package com.xjtu.toolbox.ios

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import com.xjtu.toolbox.qrlogin.QrCamera
import kotlin.coroutines.resume
import kotlinx.cinterop.useContents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.AVFoundation.AVAuthorizationStatusAuthorized
import platform.AVFoundation.AVAuthorizationStatusNotDetermined
import platform.AVFoundation.AVCaptureConnection
import platform.AVFoundation.AVCaptureDevice
import platform.AVFoundation.AVCaptureDeviceInput
import platform.AVFoundation.AVCaptureMetadataOutput
import platform.AVFoundation.AVCaptureMetadataOutputObjectsDelegateProtocol
import platform.AVFoundation.AVCaptureOutput
import platform.AVFoundation.AVCaptureSession
import platform.AVFoundation.AVCaptureVideoPreviewLayer
import platform.AVFoundation.AVLayerVideoGravityResizeAspectFill
import platform.AVFoundation.AVMediaTypeVideo
import platform.AVFoundation.AVMetadataMachineReadableCodeObject
import platform.AVFoundation.AVMetadataObjectTypeQRCode
import platform.AVFoundation.authorizationStatusForMediaType
import platform.AVFoundation.requestAccessForMediaType
import platform.CoreGraphics.CGRectMake
import platform.CoreImage.CIDetector
import platform.CoreImage.CIDetectorAccuracy
import platform.CoreImage.CIDetectorAccuracyHigh
import platform.CoreImage.CIDetectorTypeQRCode
import platform.CoreImage.CIImage
import platform.CoreImage.CIQRCodeFeature
import platform.Foundation.NSData
import platform.QuartzCore.CATransaction
import platform.UIKit.UIAlertAction
import platform.UIKit.UIAlertActionStyleCancel
import platform.UIKit.UIAlertActionStyleDefault
import platform.UIKit.UIAlertController
import platform.UIKit.UIAlertControllerStyleAlert
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.UIKit.UIColor
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation
import platform.UIKit.UIImagePickerController
import platform.UIKit.UIImagePickerControllerDelegateProtocol
import platform.UIKit.UIImagePickerControllerOriginalImage
import platform.UIKit.UIImagePickerControllerSourceType
import platform.UIKit.UINavigationControllerDelegateProtocol
import platform.UIKit.UIView
import platform.UIKit.modalInPresentation
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_queue_create
import com.xjtu.toolbox.ios.l10n.IosStrings

internal object IosCameraAccess {
    private val status get() = AVCaptureDevice.authorizationStatusForMediaType(AVMediaTypeVideo)

    /** 用户还没被问过。问过一次之后系统不再弹窗，只能去系统设置里改。 */
    val undecided: Boolean get() = status == AVAuthorizationStatusNotDetermined

    /** 第一次用时弹系统授权，之后直接返回结果。 */
    suspend fun request(): Boolean {
        if (!undecided) return status == AVAuthorizationStatusAuthorized
        return suspendCancellableCoroutine { waiting ->
            AVCaptureDevice.requestAccessForMediaType(AVMediaTypeVideo) { granted ->
                if (waiting.isActive) waiting.resume(granted)
            }
        }
    }

    /** 系统设置里岱宗盒子那一页，相机、蓝牙的开关都在上面。 */
    fun openSettings() = openInSafari(UIApplicationOpenSettingsURLString)

    fun explainDenied() {
        val alert = UIAlertController.alertControllerWithTitle(
            title = IosStrings.current.cameraUnavailableTitle,
            message = IosStrings.current.cameraPermissionSettings,
            preferredStyle = UIAlertControllerStyleAlert,
        )
        alert.addAction(UIAlertAction.actionWithTitle(IosStrings.current.commonCancel, UIAlertActionStyleCancel, null))
        alert.addAction(UIAlertAction.actionWithTitle(IosStrings.current.commonOpenSettings, UIAlertActionStyleDefault) { openSettings() })
        presentIos(alert)
    }
}

/** 扫二维码用的相机：扫一扫、匹配交友、联机对战共用。 */
internal object IosQrCamera : QrCamera {

    @Composable
    override fun RequestPermission(result: (Boolean) -> Unit) {
        val reply by rememberUpdatedState(result)
        LaunchedEffect(Unit) {
            val askedBefore = !IosCameraAccess.undecided
            val granted = IosCameraAccess.request()
            // 以前拒绝过的，系统不会再弹窗，这里给一条去系统设置的路
            if (!granted && askedBefore) IosCameraAccess.explainDenied()
            reply(granted)
        }
    }

    @Composable
    override fun Preview(modifier: Modifier, onResult: (String) -> Unit, onFailure: () -> Unit) {
        val decoded by rememberUpdatedState(onResult)
        val failed by rememberUpdatedState(onFailure)
        val capture = remember { QrCapture() }
        DisposableEffect(capture) {
            capture.start(onResult = { decoded(it) }, onFailure = { failed() })
            onDispose { capture.stop() }
        }
        // 触摸留给 Compose：取景画面上面还盖着取景框和按钮
        UIKitView(
            factory = { capture.view },
            modifier = modifier,
            properties = UIKitInteropProperties(isInteractive = false, isNativeAccessibilityEnabled = false),
        )
    }
}

/** 开着的一次取景。[start]、[stop] 和两个回调都在主线程；只报第一个扫到的码。 */
private class QrCapture {
    private val session = AVCaptureSession()
    private val queue = dispatch_queue_create("com.xjtu.toolbox.camera", null)
    private var onResult: ((String) -> Unit)? = null
    private var onFailure: (() -> Unit)? = null

    // AVFoundation 只弱引用它，得自己留着
    private val delegate = QrMetadataDelegate { code ->
        val reply = onResult
        onResult = null
        reply?.invoke(code)
    }

    val view: UIView = QrPreviewView(session)

    fun start(onResult: (String) -> Unit, onFailure: () -> Unit) {
        this.onResult = onResult
        this.onFailure = onFailure
        // 配置和开始取景都会卡一会儿，不能放主线程
        dispatch_async(queue) {
            val running = configure().also { if (it) session.startRunning() } && session.running
            if (!running) dispatch_async(dispatch_get_main_queue()) { this.onFailure?.invoke() }
        }
    }

    fun stop() {
        onResult = null
        onFailure = null
        dispatch_async(queue) { session.stopRunning() }
    }

    private fun configure(): Boolean {
        val device = AVCaptureDevice.defaultDeviceWithMediaType(AVMediaTypeVideo) ?: return false
        val input = AVCaptureDeviceInput.deviceInputWithDevice(device, error = null) ?: return false
        val output = AVCaptureMetadataOutput()
        session.beginConfiguration()
        val ready = session.canAddInput(input) && session.canAddOutput(output)
        if (ready) {
            session.addInput(input)
            session.addOutput(output)
            output.setMetadataObjectsDelegate(delegate, queue = dispatch_get_main_queue())
            // 要在接进会话之后设，接之前可识别的类型是空的，设了会抛异常
            output.metadataObjectTypes = listOf(AVMetadataObjectTypeQRCode)
        }
        session.commitConfiguration()
        return ready
    }
}

private class QrMetadataDelegate(private val onCode: (String) -> Unit) : NSObject(), AVCaptureMetadataOutputObjectsDelegateProtocol {
    override fun captureOutput(
        output: AVCaptureOutput,
        didOutputMetadataObjects: List<*>,
        fromConnection: AVCaptureConnection,
    ) {
        didOutputMetadataObjects.firstNotNullOfOrNull { (it as? AVMetadataMachineReadableCodeObject)?.stringValue }?.let(onCode)
    }
}

private class QrPreviewView(session: AVCaptureSession) : UIView(frame = CGRectMake(0.0, 0.0, 0.0, 0.0)) {
    private val preview = AVCaptureVideoPreviewLayer(session = session)

    init {
        backgroundColor = UIColor.blackColor
        clipsToBounds = true
        preview.videoGravity = AVLayerVideoGravityResizeAspectFill
        layer.addSublayer(preview)
    }

    override fun layoutSubviews() {
        super.layoutSubviews()
        // 单独的图层改大小自带动画，关掉
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        preview.setFrame(bounds.useContents { CGRectMake(0.0, 0.0, size.width, size.height) })
        CATransaction.commit()
        // iPad 能横过来。界面方向与取景方向的取值是一样的，0 是未知
        val orientation = window?.windowScene?.interfaceOrientation ?: 0L
        preview.connection?.let { if (orientation != 0L && it.supportsVideoOrientation) it.videoOrientation = orientation }
    }
}

/** UIKit 只弱引用 delegate，选择器开着时要自己留着。 */
private var qrPhotoDelegate: NSObject? = null

private class QrPhotoDelegate(private val onResult: (NSData?) -> Unit) :
    NSObject(), UIImagePickerControllerDelegateProtocol, UINavigationControllerDelegateProtocol {

    override fun imagePickerController(picker: UIImagePickerController, didFinishPickingMediaWithInfo: Map<Any?, *>) {
        val image = didFinishPickingMediaWithInfo[UIImagePickerControllerOriginalImage] as? UIImage
        close(picker, image?.let { UIImageJPEGRepresentation(it, 0.95) })
    }

    override fun imagePickerControllerDidCancel(picker: UIImagePickerController) = close(picker, null)

    private fun close(picker: UIImagePickerController, data: NSData?) {
        qrPhotoDelegate = null
        picker.dismissViewControllerAnimated(true, completion = null)
        onResult(data)
    }
}

internal class IosPhotoCode(
    /** 选了图没有；没选就是用户取消了。 */
    val picked: Boolean,
    val code: String?,
)

/** 从相册选一张图，认里面的二维码。系统选择器只交出选中的那一张，不用相册权限。 */
internal suspend fun readQrFromPhoto(): IosPhotoCode {
    val photo = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine<NSData?> { waiting ->
            val delegate = QrPhotoDelegate { if (waiting.isActive) waiting.resume(it) }
            val picker = UIImagePickerController()
            picker.sourceType = UIImagePickerControllerSourceType.UIImagePickerControllerSourceTypePhotoLibrary
            picker.delegate = delegate
            // 不让下拉关掉：那样收不到「取消」，这边会一直等
            picker.modalInPresentation = true
            qrPhotoDelegate = delegate
            if (!presentIos(picker)) {
                qrPhotoDelegate = null
                waiting.resume(null)
            }
        }
    } ?: return IosPhotoCode(picked = false, code = null)
    val code = withContext(Dispatchers.Default) {
        val detector = CIDetector.detectorOfType(
            CIDetectorTypeQRCode, context = null, options = mapOf(CIDetectorAccuracy to CIDetectorAccuracyHigh),
        )
        CIImage.imageWithData(photo)?.let { image ->
            detector?.featuresInImage(image)?.firstNotNullOfOrNull { (it as? CIQRCodeFeature)?.messageString }
        }
    }
    return IosPhotoCode(picked = true, code = code)
}
