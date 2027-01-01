package com.xjtu.toolbox.social

import android.content.Context
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.app.l10n.AppStrings
import com.xjtu.toolbox.qrlogin.rememberAndroidQrCamera
import com.xjtu.toolbox.util.QrBitmap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 公共的匹配交友页接上安卓的相机和系统图库。 */
@Composable
fun AppMatchScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val account = remember { AccountContext.activeAccountId }
    // 系统图库还在前台时挂在这上面
    val picking = remember { arrayOfNulls<CompletableDeferred<Uri?>>(1) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> picking[0]?.complete(uri) }
    MobileMatchScreen(
        host = remember(context) { AppMatchHost(context) },
        camera = rememberAndroidQrCamera(),
        onBack = onBack,
        pickCodeFromImage = {
            val waiting = CompletableDeferred<Uri?>().also { picking[0] = it }
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            val uri = waiting.await()
            val code = uri?.let { withContext(Dispatchers.IO) { runCatching { readCodeFromImage(context, it) }.getOrNull() } }
            when {
                uri == null -> MatchScanOutcome()
                code == null -> MatchScanOutcome(reason = AppStrings.current.socialNoQrFound)
                else -> MatchScanOutcome(code = code)
            }
        },
        isCurrent = { AccountContext.activeAccountId == account },
    )
}

/** 从一张相册截图里读二维码。 */
private fun readCodeFromImage(context: Context, uri: Uri): String? {
    val source = ImageDecoder.createSource(context.contentResolver, uri)
    val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val edge = maxOf(info.size.width, info.size.height)
        if (edge > 1600) {
            val ratio = 1600f / edge
            decoder.setTargetSize(
                (info.size.width * ratio).toInt().coerceAtLeast(1),
                (info.size.height * ratio).toInt().coerceAtLeast(1),
            )
        }
    }
    return QrBitmap.read(bitmap).also { bitmap.recycle() }
}
