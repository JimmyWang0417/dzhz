package com.xjtu.toolbox.platform

import com.xjtu.toolbox.archive.ArchivePaths

private const val ZIP_ENTRY_LIMIT = 2_000
private const val ZIP_TOTAL_LIMIT = 64L * 1024 * 1024
private const val SELECTED_TEXT_LIMIT = 2L * 1024 * 1024

/** Check the entire directory first. Only requested files that exist are inflated and CRC-checked. */
internal fun selectedZipText(
    bytes: ByteArray,
    names: Set<String>,
    codec: BoundedZip.Codec,
): Map<String, String> {
    require(names.all(ArchivePaths::isSafeRelativePath)) { "无效的读取路径" }
    val zip = BoundedZip(bytes, ZIP_ENTRY_LIMIT, ZIP_TOTAL_LIMIT, codec)
    val selected = mutableListOf<String>()
    var totalBytes = 0L
    var selectedBytes = 0L
    for (name in zip.names) {
        require(ArchivePaths.isSafeRelativePath(name.removeSuffix("/"))) { "压缩包包含非法路径" }
        val size = zip.size(name)
        totalBytes += size
        require(totalBytes <= ZIP_TOTAL_LIMIT) { "压缩包解压总大小超过上限" }
        if (name !in names) continue
        selectedBytes += size
        require(selectedBytes <= SELECTED_TEXT_LIMIT) { "所选文件总大小超过上限" }
        selected += name
    }
    return selected.associateWith { name ->
        val content = ByteArray(zip.size(name))
        var offset = 0
        zip.read(name) { chunk, count ->
            chunk.copyInto(content, offset, 0, count)
            offset += count
        }
        try {
            content.decodeToString(throwOnInvalidSequence = true)
        } catch (error: CharacterCodingException) {
            throw IllegalArgumentException("所选文件不是有效的 UTF-8 文本", error)
        }
    }
}
