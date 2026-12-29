package com.xjtu.toolbox.desktop.dzpz

import com.xjtu.toolbox.desktop.DesktopZyxfSaver
import com.xjtu.toolbox.desktop.l10n.DesktopStrings
import com.xjtu.toolbox.desktop.userDownloadsDir
import com.xjtu.toolbox.dzpz.TranscriptSaveSink
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 成绩单 PDF 在桌面端的落盘 —— `:feature:score` 的 [TranscriptSaveSink] 在桌面侧的填法。 */
object DesktopTranscriptSaver : TranscriptSaveSink {

    override val actionLabel: String get() = DesktopStrings.current.transcriptSaveToDownloads

    override val hint: String get() = DesktopStrings.current.transcriptSaveHint(userDownloadsDir())

    override val locationLabel: String get() = DesktopStrings.current.transcriptLocationLabel

    /** 和资料下载同一种存法：写完才出现在下载目录里，同名的加序号，不覆盖之前下的那一份。 */
    override suspend fun save(filename: String, bytes: ByteArray) {
        val strings = DesktopStrings.current
        val path = withContext(Dispatchers.IO) {
            DesktopZyxfSaver().save(filename.ifBlank { strings.transcriptDefaultFilename }, "application/pdf") { out ->
                out.write(bytes)
                bytes.size.toLong()
            }
        }
        if (path != null) showBriefMessage(strings.savedToPath(path)) else showFailure(strings.transcriptSaveFailed)
    }
}
