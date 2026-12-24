package com.xjtu.toolbox.platform

import com.xjtu.toolbox.archive.ArchivePaths

private const val ZIP_ENTRY_LIMIT = 2_000
private const val ZIP_TOTAL_LIMIT = 64L * 1024 * 1024
private const val SELECTED_TEXT_LIMIT = 2L * 1024 * 1024

/** 先校验整个压缩包目录与路径安全性，再仅对命中 [names] 的条目做解压、CRC32 校验与严格 UTF-8 解码。 */
fun selectedZipText(
    bytes: ByteArray,
    names: Set<String>,
    codec: BoundedZip.Codec,
): Map<String, String> {
    require(names.all(ArchivePaths::isSafeRelativePath)) { "无效的读取路径" }
    val zip = BoundedZip(bytes, ZIP_ENTRY_LIMIT, ZIP_TOTAL_LIMIT, codec)
    val selected = collectSelectedEntries(zip, names)
    return selected.associateWith { name -> readUtf8Entry(zip, name) }
}

/** 扫描压缩包全部条目，校验路径与总解压体积上限，并筛选出待读取条目。 */
private fun collectSelectedEntries(zip: BoundedZip, names: Set<String>): List<String> {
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
    return selected
}

/** 读取单个条目并按严格 UTF-8 解码为字符串。 */
private fun readUtf8Entry(zip: BoundedZip, name: String): String {
    val content = ByteArray(zip.size(name))
    var offset = 0
    zip.read(name) { chunk, count ->
        chunk.copyInto(content, offset, 0, count)
        offset += count
    }
    return try {
        content.decodeToString(throwOnInvalidSequence = true)
    } catch (error: CharacterCodingException) {
        throw IllegalArgumentException("所选文件不是有效的 UTF-8 文本", error)
    }
}
