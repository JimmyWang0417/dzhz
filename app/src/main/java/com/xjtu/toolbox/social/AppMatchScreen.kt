package com.xjtu.toolbox.social

import android.content.Context
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.nav.MobileMatch
import com.xjtu.toolbox.qrlogin.AndroidQrCamera
import com.xjtu.toolbox.util.QrBitmap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 匹配交友的系统选图与相机绑定。 */
@Composable
fun rememberAppMatch(): MobileMatch {
    val epoch = AccountContext.switchEpoch
    return key(epoch) {
        val context = LocalContext.current
        val host = remember(context) { AppMatchHost(context) }
        var picking by remember { mutableStateOf<CompletableDeferred<Uri?>?>(null) }
        val picker = rememberLauncherForActivityResult(
            ActivityResultContracts.PickVisualMedia()
        ) { uri -> picking?.complete(uri) }
        MobileMatch(host = host, camera = AndroidQrCamera, epoch = epoch,
            isCurrent = { AccountContext.switchEpoch == epoch },
        ) pick@{
            if (picking != null) return@pick MatchScanOutcome()
            val waiter = CompletableDeferred<Uri?>()
            picking = waiter
            val uri = try {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                waiter.await()
            } finally {
                if (picking === waiter) picking = null
            } ?: return@pick MatchScanOutcome()
            val scanned = withContext(Dispatchers.IO) {
                runCatching { readCodeFromImage(context, uri) }.getOrNull()
            }
            matchImageScanOutcome(scanned)
        }
    }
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
    return try { QrBitmap.read(bitmap) } finally { bitmap.recycle() }
}
