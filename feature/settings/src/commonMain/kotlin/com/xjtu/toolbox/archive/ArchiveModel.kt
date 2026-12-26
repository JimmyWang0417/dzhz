package com.xjtu.toolbox.archive

/** 统一存档层的数据模型。 */

/** 档案顶层的 `format` 固定值。 */
const val ARCHIVE_FORMAT = "xjtu-toolbox-archive"

/** 每个 store 文件的 `format` 固定值。 */
const val ARCHIVE_STORE_FORMAT = "xjtu-toolbox/store"

/** 普通档案和单个 store 沿用 v1。 */
const val ARCHIVE_VERSION = 1

/** 同一节次键对应多条日程时，旧端必须在导入前停下。只升级根目录的 manifest。 */
internal const val MINUTE_ARCHIVE_VERSION = 2

/** 值的类型标签（`t` ∈ s/b/i/l/f/set）。 */
sealed interface StoreValue {
    val tag: String
    data class S(val v: String) : StoreValue { override val tag get() = "s" }
    data class B(val v: Boolean) : StoreValue { override val tag get() = "b" }
    data class I(val v: Int) : StoreValue { override val tag get() = "i" }
    data class L(val v: Long) : StoreValue { override val tag get() = "l" }
    data class F(val v: Float) : StoreValue { override val tag get() = "f" }

    /** 字符串集合。 */
    data class SetValue(val v: List<String>) : StoreValue { override val tag get() = "set" }
}

/** 一个端内 store 的完整快照（端内名 + keys）。 */
data class StoreSnapshot(
    val rawName: String,
    val keys: Map<String, StoreValue>,
    val writtenAt: Map<String, Long> = emptyMap(),
)

/** `manifest.accounts[]` 的一项。 */
data class ArchiveAccount(
    val accountId: String,
    val suffix: String,
    val accountType: String,
    val lastUsedAt: Long,
)

/** `manifest.json`。 */
data class ArchiveManifest(
    val format: String = ARCHIVE_FORMAT,
    val version: Int = ARCHIVE_VERSION,
    val createdAt: String,
    val createdBy: String,
    val appVersion: String,
    val noAccount: Boolean = false,
    val accounts: List<ArchiveAccount> = emptyList(),
    val stores: List<String> = emptyList(),
    val files: List<String> = emptyList(),
    val redacted: List<String> = emptyList(),
    val ttlClass: Map<String, String> = emptyMap(),
)

/** `files/` 的一事一文件。 */
data class ArchiveFile(
    val suffix: String,
    val relPath: String,
    val content: String,
)

/** `files/` 的二进制文件条目（头像、主题资源等，按原始字节承载）。 */
data class ArchiveBinaryFile(
    val suffix: String,
    val relPath: String,
    val bytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ArchiveBinaryFile) return false
        return suffix == other.suffix && relPath == other.relPath && bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int {
        var result = suffix.hashCode()
        result = 31 * result + relPath.hashCode()
        result = 31 * result + bytes.contentHashCode()
        return result
    }
}

/** 二进制文件相对路径常量与后缀判定。 */
object ArchiveBinaryPaths {
    const val CUSTOM_AVATAR_REL = "profile/avatar_custom.jpg"
    const val THEMES_PREFIX = "themes/"

    private val binaryExtensions = listOf(
        ".jpg", ".jpeg", ".png", ".webp", ".gif",
        ".ttf", ".otf", ".woff2",
    )

    /** 后缀不区分大小写判断是否按原始字节承载。 */
    fun isBinaryRelPath(relPath: String): Boolean {
        val lower = relPath.lowercase()
        return binaryExtensions.any { lower.endsWith(it) }
    }
}
