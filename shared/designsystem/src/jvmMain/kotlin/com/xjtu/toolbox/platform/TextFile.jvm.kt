package com.xjtu.toolbox.platform

import com.xjtu.toolbox.ui.l10n.CommonStrings
import java.io.File
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

internal actual suspend fun saveSkikoText(name: String, text: String): TextSave? {
    val chooser = JFileChooser().apply { selectedFile = File(name) }
    if (chooser.showSaveDialog(null) != JFileChooser.APPROVE_OPTION) return null
    val target = chooser.selectedFile
    return try {
        target.writeText(text, Charsets.UTF_8)
        TextSave.Saved(target.absolutePath)
    } catch (_: Exception) {
        TextSave.Failed(CommonStrings.current.textFileSaveFailedLocation)
    }
}

internal actual suspend fun pickSkikoText(): String? {
    val chooser = JFileChooser().apply {
        fileFilter = FileNameExtensionFilter(CommonStrings.current.textFileFilterLayout, "txt", "json", "md")
        isAcceptAllFileFilterUsed = true
    }
    if (chooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) return null
    return try {
        chooser.selectedFile.readText(Charsets.UTF_8)
    } catch (_: Exception) {
        throw IllegalStateException(textReadFailure())
    }
}
