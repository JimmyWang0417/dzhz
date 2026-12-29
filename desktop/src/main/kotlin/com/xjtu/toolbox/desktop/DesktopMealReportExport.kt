package com.xjtu.toolbox.desktop

import androidx.compose.ui.graphics.asSkiaBitmap
import com.xjtu.toolbox.card.MealReportExport
import com.xjtu.toolbox.desktop.l10n.DesktopStrings
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

/** 「干饭人账单」海报在桌面上的存图：弹保存对话框，写成 PNG。 */
val DesktopMealReportExport: MealReportExport get() = MealReportExport(DesktopStrings.current.mealReportSaveImage) { image ->
    val strings = DesktopStrings.current
    val dialog = FileDialog(null as Frame?, strings.mealReportSaveTitle, FileDialog.SAVE).apply { file = "meal-report.png" }
    dialog.isVisible = true
    val name = dialog.file ?: return@MealReportExport
    val target = File(dialog.directory, if (name.endsWith(".png", ignoreCase = true)) name else "$name.png")
    val ok = runCatching {
        val png = Image.makeFromBitmap(image.asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)?.bytes
            ?: error("PNG 编码失败") // l10n-ignore
        withContext(Dispatchers.IO) { target.writeBytes(png) }
    }.isSuccess
    if (ok) showBriefMessage(strings.savedToPath(target.path)) else showFailure(strings.mealReportSaveFailed)
}