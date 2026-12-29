package com.xjtu.toolbox.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Log
import com.xjtu.toolbox.account.PROFILE_AVATAR_DECODE_EDGE
import kotlin.math.max

/** 解码待裁剪的图片：EXIF 摆正 + 降采样。失败返回 null（已记日志）。 */
internal fun decodeAvatarForCrop(context: Context, uri: Uri): Bitmap? = runCatching {
    val src = ImageDecoder.createSource(context.contentResolver, uri)
    ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
        // 硬件 Bitmap 读不到像素，createBitmap / compress 都会失败。
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.isMutableRequired = false
        val longest = max(info.size.width, info.size.height)
        if (longest > PROFILE_AVATAR_DECODE_EDGE) {
            val scale = PROFILE_AVATAR_DECODE_EDGE.toFloat() / longest
            decoder.setTargetSize(
                (info.size.width * scale).toInt().coerceAtLeast(1),
                (info.size.height * scale).toInt().coerceAtLeast(1),
            )
        }
    }
}.onFailure { Log.w("AvatarCropper", "头像解码失败（${it.javaClass.simpleName}）") }.getOrNull() // l10n-ignore — 内部诊断
