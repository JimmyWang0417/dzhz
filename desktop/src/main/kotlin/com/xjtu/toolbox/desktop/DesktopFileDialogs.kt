package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.platform.showBriefMessage
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

/**
 * 桌面端的几个「系统文件对话框」——AWT 的 [FileDialog]，三个用途共用一份：
 * 导出 ICS（保存）、请假附件（选文件）、屁岱挑图（选图）。
 *
 * ### 为什么是 AWT 而不是 Compose 的文件选择器
 * Compose Desktop 没有自带的选择器，而 AWT 的 [FileDialog] 是**系统原生**那一个（Linux 走 GTK、
 * macOS 走面板、Windows 走 Win32），用户看到的是自己熟悉的那一版。先例见
 * `DesktopMealReportExport`（干饭人账单存图）。
 *
 * ### 约好的几件事
 * - 取消 = `null` / 空表（**不当成失败**：调用方那一侧不该因为用户按了取消就报错）。
 * - 只挑文件不挑目录，也不做"另存为"的覆盖确认以外的加工。
 * - 这里只负责挑/存，内容怎么来怎么去由调用方决定。
 */
internal object DesktopFileDialogs {

    /** 「保存」：弹保存框，把 [bytes] 写成 [suggestedName]（用户可以改名、换目录）；返回写成的文件，取消是 null，写不进去是失败。 */
    fun saveBytes(title: String, suggestedName: String, bytes: ByteArray): Result<File?> {
        val dialog = FileDialog(null as Frame?, title, FileDialog.SAVE).apply { file = suggestedName }
        dialog.isVisible = true
        val name = dialog.file ?: return Result.success(null)
        val target = File(dialog.directory, name)
        return runCatching {
            target.writeBytes(bytes)
            target
        }
    }

    /**
     * 「打开」：多选/单选若干**已存在**的文件。
     *
     * @param extensions 只要这些后缀（`null` = 全都收）。AWT 的过滤是
     *   `*.pdf;*.png` 这种一份通配串；过滤器只是**初始视图**，用户可以切到「全部文件」，
     *   所以调用方那一侧仍然要自己判一遍（见 `isAccepted`）。
     */
    fun pickFiles(title: String, multi: Boolean, extensions: List<String>? = null): List<File> {
        val dialog = FileDialog(null as Frame?, title, FileDialog.LOAD).apply {
            isMultipleMode = multi
            extensions?.takeIf { it.isNotEmpty() }?.let { setFilenameFilter { _, name -> isAccepted(name, it) } }
        }
        dialog.isVisible = true
        val files = dialog.files?.toList().orEmpty()
        if (files.isEmpty()) return emptyList()
        // 过滤器之外的照样能选中（用户切到「全部文件」），这里再筛一遍，免得挑进来的东西用不了
        return if (extensions.isNullOrEmpty()) files else files.filter { isAccepted(it.name, extensions) }
    }

    /** 这个文件名是不是这些后缀之一（大小写不敏感，后缀串不带点）。 */
    private fun isAccepted(name: String, extensions: List<String>): Boolean =
        extensions.any { name.endsWith(".$it", ignoreCase = true) }
}
