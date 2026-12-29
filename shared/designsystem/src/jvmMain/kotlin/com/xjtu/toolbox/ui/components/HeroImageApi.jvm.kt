package com.xjtu.toolbox.ui.components

import com.xjtu.toolbox.ui.l10n.CommonStrings
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal actual suspend fun pickImageBytes(): ByteArray? {
    val chooser = JFileChooser().apply {
        fileFilter = FileNameExtensionFilter(CommonStrings.current.fileFilterImages, "png", "jpg", "jpeg", "webp", "bmp", "gif")
        isAcceptAllFileFilterUsed = true
    }
    if (chooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) return null
    val file = chooser.selectedFile
    return withContext(Dispatchers.IO) { runCatching { file.readBytes() }.getOrNull() }
}
