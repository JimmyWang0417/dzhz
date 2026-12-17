package com.xjtu.toolbox.desktop.archive

import com.xjtu.toolbox.archive.ArchiveNames
import com.xjtu.toolbox.archive.ArchivePaths
import java.io.File

/** 桌面端档案的传输那一半（`ArchiveSource` 在这一端的落点）。 */
object DesktopArchiveIo {

    /** 桌面数据根下的文件名后缀（`<name>.properties`）。 */
    const val STORE_FILE_SUFFIX = ".properties"

    /** zip 运输形态的扩展名。 */
    const val ZIP_SUFFIX = ".zip"

    // zip / 目录形态的读写在 `:data` 的 [com.xjtu.toolbox.archive.ArchiveIo]（与 Android 同一份）。

    /** 档案里 `stores/` 的相对路径 → 数据根下的文件（唯一映射规则）。 */
    fun dataRootTarget(dataRoot: File, archivePath: String): File? {
        val (base, suffix) = ArchivePaths.parseStorePath(archivePath) ?: return null
        val fileName = ArchivePaths.rawStoreName(base, suffix) + STORE_FILE_SUFFIX
        if (!ArchivePaths.isSafeSegment(fileName)) return null
        val rootCanonical = runCatching { dataRoot.canonicalFile }.getOrNull() ?: return null
        val targetCanonical = runCatching { File(rootCanonical, fileName).canonicalFile }.getOrNull() ?: return null
        val rootPath = rootCanonical.toPath()
        val targetPath = targetCanonical.toPath()
        if (targetPath == rootPath || !targetPath.startsWith(rootPath)) return null
        return File(dataRoot, fileName)
    }

    /** 反向：数据根下的 store 文件名（不含 `.properties`）→ 档案里 `stores/` 的相对路径。 */
    fun storeArchivePath(rawName: String, suffixes: List<String>): String {
        val id = ArchiveNames.split(listOf(rawName), suffixes).first()
        return ArchivePaths.storePath(id.base, id.suffix)
    }
}
