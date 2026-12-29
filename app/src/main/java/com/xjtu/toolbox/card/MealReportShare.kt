package com.xjtu.toolbox.card

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.core.content.FileProvider
import com.xjtu.toolbox.platform.showFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import com.xjtu.toolbox.app.l10n.AppStrings

/** 「干饭人账单」海报在 Android 上的存图。 */
fun appMealReportExport(context: Context): MealReportExport = MealReportExport(AppStrings.current.cardSaveAndShare) { image ->
    shareImage(context, image, "meal-report.png", AppStrings.current.cardShareMealReport)
}

/** 把一张图写进 cache/exports，再弹系统分享。 */
suspend fun shareImage(context: Context, image: ImageBitmap, fileName: String, chooserTitle: String) {
    val bitmap = image.asAndroidBitmap()
    val file = runCatching {
        withContext(Dispatchers.IO) {
            File(File(context.cacheDir, "exports").apply { mkdirs() }, fileName).also { f ->
                f.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }.getOrNull()
    if (file == null) {
        showFailure(AppStrings.current.cardSaveImageFailed)
        return
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, chooserTitle).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
