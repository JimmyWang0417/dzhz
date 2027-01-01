package com.xjtu.toolbox.archive

/** 档案的传输缝：目录 / zip / SAF / 下载都只露这两个窄接口。 */
interface ArchiveSource {
    /** Optional projections never participate in store or file enumeration. */
    fun readOptional(path: String): String? = null
    fun readManifest(): String?
    fun storeNames(): List<String>
    fun readStore(name: String): String?
    fun filePaths(): List<String>
    fun readFile(rel: String): String?
    /** 文本投影不包含二进制清单，未列出的资源不能据此判为已删除。 */
    val includesBinaryFiles: Boolean get() = false
    fun isBinaryFile(rel: String): Boolean = false
    fun readBinaryFile(rel: String): ByteArray? = null
}

/** 把「档案内相对路径 → 字节」的内存映射当成 [ArchiveSource]。 */
fun archiveSourceOf(entries: Map<String, String>): ArchiveSource = InMemoryArchiveSource(entries)

/** 把「档案内相对路径 → 原始字节」的内存映射当成 [ArchiveSource]（文本按 UTF-8 解码，二进制保持原字节）。 */
fun archiveSourceOfBytes(entries: Map<String, ByteArray>): ArchiveSource = InMemoryBytesArchiveSource(entries)

private class InMemoryArchiveSource(private val entries: Map<String, String>) : ArchiveSource {

    private val storeNames = entries.keys.filter { ArchivePaths.parseStorePath(it) != null }.sorted()
    private val filePaths = entries.keys.filter { ArchivePaths.parseFilePath(it) != null }.sorted()

    override fun readOptional(path: String): String? = entries[path]
    override fun readManifest(): String? = entries["manifest.json"]

    override fun storeNames(): List<String> = storeNames

    override fun readStore(name: String): String? = entries[name]

    override fun filePaths(): List<String> = filePaths

    override fun readFile(rel: String): String? = entries[rel]
}

private class InMemoryBytesArchiveSource(private val entries: Map<String, ByteArray>) : ArchiveSource {

    private val storeNames = entries.keys.filter { ArchivePaths.parseStorePath(it) != null }.sorted()
    private val filePaths = entries.keys.filter { ArchivePaths.parseFilePath(it) != null }.sorted()

    override fun readOptional(path: String): String? = entries[path]?.decodeToString()
    override fun readManifest(): String? = entries["manifest.json"]?.decodeToString()

    override fun storeNames(): List<String> = storeNames

    override fun readStore(name: String): String? = entries[name]?.decodeToString()

    override fun filePaths(): List<String> = filePaths

    override fun readFile(rel: String): String? =
        if (isBinaryFile(rel)) null else entries[rel]?.decodeToString()

    override val includesBinaryFiles: Boolean get() = true
    override fun isBinaryFile(rel: String): Boolean = ArchiveBinaryPaths.isBinaryRelPath(rel)

    override fun readBinaryFile(rel: String): ByteArray? = entries[rel]
}
