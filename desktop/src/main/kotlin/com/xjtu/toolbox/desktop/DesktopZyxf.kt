package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.platform.dataRootOverride
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.desktop.media.openWithSystemProgram
import com.xjtu.toolbox.zyxf.ZyxfApi
import com.xjtu.toolbox.zyxf.JvmZyxfBrowseHost
import com.xjtu.toolbox.zyxf.ZyxfBrowseScreen
import com.xjtu.toolbox.zyxf.ZyxfBrowseViewModel
import com.xjtu.toolbox.zyxf.ZyxfSaver
import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** 学辅资料落进 `~/Downloads`（下载管理那一页直接扫这个目录）；同名不覆盖，往后加 ` (1)`。 */
internal class DesktopZyxfSaver(
    private val dir: () -> File = ::userDownloadsDir,
) : ZyxfSaver {

    override fun save(fileName: String, mimeType: String, write: (OutputStream) -> Long): String? = runCatching {
        val root = dir().apply { mkdirs() }
        // 先独占占住目标文件名：两个同名下载可能同时开工，只靠「存在性检查」会挑中同一个名字，
        // 后完成的一次把先完成的覆盖掉
        val target = reserveUniqueFile(root, fileName)
        // 占位文件也可能要在临时文件建不出来时清掉（空间 / inode 用尽时 createTempFile 会直接抛）
        var part: File? = null
        try {
            // 先写临时文件再改名：下载中断不会留下一个残缺的同名文件。
            // 临时名由 createTempFile 独占创建 —— 不能沿用 `<目标>.part`，那个名字可能已经是别人的下载
            part = File.createTempFile(".xjtu-download-", ".part", root)
            part.outputStream().use { write(it) }
            Files.move(part.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (e: Exception) {
            // 失败时把占位文件也带走，别留一个 0 字节的同名文件
            target.delete()
            throw e
        } finally {
            part?.delete()
        }
        target.absolutePath
    }.getOrNull()
}

/**
 * 独占创建一个不重名的目标文件：`a.pdf` 已存在就试 `a (1).pdf`、`a (2).pdf`……
 * 用 `createNewFile()` 占位（原子），并发保存也不会挑中同一个名字。
 */
internal fun reserveUniqueFile(dir: File, fileName: String): File {
    val name = fileName.substringAfterLast('/').substringAfterLast('\\').ifBlank { "download" }
    val first = File(dir, name)
    if (first.createNewFile()) return first
    val dot = name.lastIndexOf('.')
    val base = if (dot > 0) name.substring(0, dot) else name
    val ext = if (dot > 0) name.substring(dot) else ""
    var n = 1
    while (true) {
        val candidate = File(dir, "$base ($n)$ext")
        if (candidate.createNewFile()) return candidate
        n++
    }
}

/** [dir] 下不重名的路径：`a.pdf` 已有就试 `a (1).pdf`、`a (2).pdf`……。 */
internal fun uniqueFile(dir: File, fileName: String): File {
    val name = fileName.substringAfterLast('/').substringAfterLast('\\').ifBlank { "download" }
    var candidate = File(dir, name)
    if (!candidate.exists()) return candidate
    val dot = name.lastIndexOf('.')
    val base = if (dot > 0) name.substring(0, dot) else name
    val ext = if (dot > 0) name.substring(dot) else ""
    var n = 1
    while (candidate.exists()) candidate = File(dir, "$base ($n)$ext").also { n++ }
    return candidate
}

private object DesktopZyxfHost : JvmZyxfBrowseHost() {
    override val saver: ZyxfSaver = DesktopZyxfSaver()

    /** 点一份已经下好的资料：交给系统里关联的程序打开（[ref] 是 [DesktopZyxfSaver] 返回的绝对路径）。 */
    override fun openDownloaded(ref: String): Boolean = File(ref).isFile && openWithSystemProgram(ref)

    /** 桌面没有系统分享面板：长按菜单不画「分享」，要发给别人就从下载目录里拿文件。 */
    override val share: ((ZyxfApi.Entry, String) -> Unit)? = null
}

/** 桌面的学辅页（dock 的「学辅」那一格）。 */
@Composable
internal fun DesktopZyxfPage(auth: DesktopAuth, bottomPadding: Dp) {
    val vm: ZyxfBrowseViewModel = viewModel(key = "zyxf") { ZyxfBrowseViewModel(DesktopZyxfHost) }
    ZyxfBrowseScreen(
        vm = vm,
        contentPadding = PaddingValues(bottom = bottomPadding),
    )
}

/**
 * 桌面存下载文件的目录：`$HOME/Downloads`（与系统约定的默认值一致，不额外查 xdg 配置）。
 * 设了数据根覆盖（测试、便携模式）时落在 `<数据根>/Downloads`，与课堂回放的下载目录同一条规则。
 */
internal fun userDownloadsDir(): File {
    val override = dataRootOverride
    if (override != null) return File(override, "Downloads")
    return File(System.getProperty("user.home") ?: ".", "Downloads")
}
