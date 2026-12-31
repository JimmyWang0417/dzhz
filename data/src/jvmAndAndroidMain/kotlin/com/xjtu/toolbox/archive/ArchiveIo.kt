package com.xjtu.toolbox.archive

import com.xjtu.toolbox.data.l10n.DataStrings
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 档案的文件读写（Android 与桌面共用一份）：zip 运输形态与目录形态之间互转。
 *
 * - 导出的 zip 可复现：不压缩、条目时间固定，同一份档案两次导出字节一样。
 * - 写盘都是先写 `.tmp` 再原子换名，写到一半断电不会留下半个文件。
 * - 解压有条目数与总字节上限，拒绝 `..`、绝对路径等非法条目。
 */
object ArchiveIo {

    /** zip 解压允许的最大条目数（防目录项洪水）。 */
    const val MAX_ZIP_ENTRIES = 2_000

    /** zip 解压允许的最大总字节数（64 MiB，防高压缩比 zip bomb OOM）。 */
    const val MAX_ZIP_TOTAL_BYTES = 64L * 1024 * 1024

    /** 这份存档超过了导入上限：导得出去，导不回来，导出时要告诉用户。 */
    fun tooBigToImport(entries: Int, bytes: Long): Boolean = entries > MAX_ZIP_ENTRIES || bytes > MAX_ZIP_TOTAL_BYTES

    /** 导出成功但 [tooBigToImport] 时接在提示后面的一句。 */
    val TOO_BIG_NOTE: String get() = DataStrings.current.archiveTooBigNote

    /** zip 条目的固定时间戳：`ZipEntry` 不设时间会写「现在」，两次导出的字节就不一样了。 */
    private const val FIXED_ZIP_TIME_MS = 0L

    // ── zip 形态（运输） ────────────────────────────────────────────────────

    /** 档案字节映射 → zip 字节（纯函数；条目顺序 = 映射的迭代顺序，时间是固定值 ⇒ 可复现）。 */
    fun zip(archive: Map<String, String>): ByteArray =
        zipBytes(archive.mapValues { it.value.toByteArray(Charsets.UTF_8) })

    /** 档案原始字节映射 → zip 字节（纯函数；不压缩、时间固定 ⇒ 可复现，并校验相对路径合法性）。 */
    fun zipBytes(archive: Map<String, ByteArray>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zos ->
            zos.setLevel(Deflater.NO_COMPRESSION)
            archive.forEach { (rel, content) ->
                require(ArchivePaths.isSafeRelativePath(rel)) { DataStrings.current.archiveInvalidRelPath(rel) }
                val entry = ZipEntry(rel)
                entry.time = FIXED_ZIP_TIME_MS
                zos.putNextEntry(entry)
                zos.write(content)
                zos.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    /**
     * zip 字节 → 档案字节映射（目录条目跳过；条目名就是档案内相对路径）。
     *
     * 带条目数与总解压字节上限，并拒绝非法路径条目（`..`、`.`、`\`、绝对路径、空字节）。
     */
    fun unzip(
        bytes: ByteArray,
        maxEntries: Int = MAX_ZIP_ENTRIES,
        maxTotalBytes: Long = MAX_ZIP_TOTAL_BYTES,
    ): Map<String, String> =
        unzipBytes(bytes, maxEntries, maxTotalBytes).mapValues { it.value.toString(Charsets.UTF_8) }

    /** zip 字节 → 档案原始字节映射（目录条目跳过；带条目数、总字节上限与路径合法性校验）。 */
    fun unzipBytes(
        bytes: ByteArray,
        maxEntries: Int = MAX_ZIP_ENTRIES,
        maxTotalBytes: Long = MAX_ZIP_TOTAL_BYTES,
    ): Map<String, ByteArray> {
        val out = linkedMapOf<String, ByteArray>()
        var entryCount = 0
        var totalBytes = 0L
        val buffer = ByteArray(8192)
        ZipInputStream(bytes.inputStream()).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entryCount++
                require(entryCount <= maxEntries) { DataStrings.current.archiveZipTooManyEntries(maxEntries) }
                val entryOut = if (entry.isDirectory) {
                    null
                } else {
                    require(ArchivePaths.isSafeRelativePath(entry.name)) { DataStrings.current.archiveZipInvalidPath(entry.name) }
                    ByteArrayOutputStream()
                }
                // 所有条目（含目录条目）都在总字节预算内读取，防止恶意目录条目携带大体积压缩数据在 closeEntry() 绕过上限。
                while (true) {
                    val n = zis.read(buffer)
                    if (n <= 0) break
                    totalBytes += n
                    require(totalBytes <= maxTotalBytes) { DataStrings.current.archiveZipTooLarge(maxTotalBytes) }
                    entryOut?.write(buffer, 0, n)
                }
                if (entryOut != null) {
                    out[entry.name] = entryOut.toByteArray()
                }
                zis.closeEntry()
            }
        }
        return out
    }

    // ── 目录形态（档案本体） ────────────────────────────────────────────────

    /** 档案字节映射 → 目录（每个条目一个文件，父目录按需建；每个条目先 `.tmp` 再原子换名）。 */
    fun writeDirectory(archive: Map<String, String>, root: File) =
        writeDirectoryBytes(root, archive.mapValues { it.value.toByteArray(Charsets.UTF_8) })

    /** 档案原始字节映射 → 目录（校验相对路径与 `canonicalFile` 边界，每个条目经 `.tmp` 原子替换）。 */
    fun writeDirectoryBytes(dir: File, archive: Map<String, ByteArray>) {
        dir.mkdirs()
        val rootCanonical = dir.canonicalFile
        val rootPath = rootCanonical.toPath()
        archive.forEach { (rel, content) ->
            require(ArchivePaths.isSafeRelativePath(rel)) { DataStrings.current.archiveInvalidRelPath(rel) }
            val target = File(rootCanonical, rel).canonicalFile
            val targetPath = target.toPath()
            require(targetPath != rootPath && targetPath.startsWith(rootPath)) { DataStrings.current.archivePathOutsideDir(rel) }
            writeFile(target, content)
        }
    }

    /** 目录 → 档案字节映射（相对路径用 `/` 连接，按码点升序；空目录 = 空映射）。 */
    fun readDirectory(root: File): Map<String, String> =
        readDirectoryBytes(root).mapValues { it.value.toString(Charsets.UTF_8) }

    /** 目录 → 档案原始字节映射（相对路径用 `/` 连接，按码点升序；空目录 = 空映射）。 */
    fun readDirectoryBytes(dir: File): Map<String, ByteArray> {
        if (!dir.isDirectory) return emptyMap()
        val out = linkedMapOf<String, ByteArray>()
        dir.walkTopDown()
            .filter { it.isFile && !it.name.startsWith(".") && !it.name.endsWith(".tmp") }
            .sortedBy { it.relativeTo(dir).invariantSeparatorsPath }
            .forEach { file ->
                val rel = file.relativeTo(dir).invariantSeparatorsPath
                out[rel] = file.readBytes()
            }
        return out
    }

    /** 一个单文件的原子落盘（zip 运输形态用它）。 */
    fun writeFile(target: File, bytes: ByteArray) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeBytes(bytes)
        Files.move(
            tmp.toPath(),
            target.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE,
        )
    }

    /** 一个**待导入**的档案路径 → 档案字节映射：目录按目录读，`.zip` 按 zip 解。 */
    fun read(path: File): Map<String, String> = when {
        path.isDirectory -> readDirectory(path)
        path.name.endsWith(".zip") -> unzip(path.readBytes())
        else -> emptyMap()
    }
}
