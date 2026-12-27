package com.xjtu.toolbox.desktop.dzpz

import com.xjtu.toolbox.desktop.DesktopZyxfSaver
import com.xjtu.toolbox.desktop.userDownloadsDir
import com.xjtu.toolbox.dzpz.TranscriptSaveSink
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 成绩单 PDF 在桌面端的落盘 —— `:feature:score` 的 [TranscriptSaveSink] 在桌面侧的填法。 */
object DesktopTranscriptSaver : TranscriptSaveSink {

    override val actionLabel: String = "保存到下载"

    override val hint: String = "保存到「下载」目录（${userDownloadsDir()}/），可用任意 PDF 阅读器打开。"

    override val locationLabel: String = "下载/"

    /** 和资料下载同一种存法：写完才出现在下载目录里，同名的加序号，不覆盖之前下的那一份。 */
    override suspend fun save(filename: String, bytes: ByteArray) {
        val path = withContext(Dispatchers.IO) {
            DesktopZyxfSaver().save(filename.ifBlank { "成绩单.pdf" }, "application/pdf") { out ->
                out.write(bytes)
                bytes.size.toLong()
            }
        }
        if (path != null) showBriefMessage("已保存到 $path") else showFailure("保存失败，请检查下载目录能否写入")
    }
}
