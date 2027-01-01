package com.xjtu.toolbox.archive

/** 端内名 ↔ 档案路径的唯一映射规则（docs/archive-format.md）。 */
object ArchivePaths {

    /** 端内 base + suffix → 档案里 `stores/` 下的相对路径。 */
    fun storePath(base: String, suffix: String): String =
        if (suffix.isEmpty()) "global/stores/$base.json"
        else "accounts/$suffix/stores/$base.json"

    /** 档案路径的反向：base + suffix = 端内 store 名。 */
    fun rawStoreName(base: String, suffix: String): String = base + suffix

    /** `files/` 的相对路径 → 档案里的完整相对路径。 */
    fun filePath(suffix: String, relPath: String): String =
        if (suffix.isEmpty()) "global/files/$relPath"
        else "accounts/$suffix/files/$relPath"

    /** 单个路径段是否安全：非空、非 `.`/`..`、不含 `/`、`\`、空字节 `\u0000`。 */
    fun isSafeSegment(segment: String): Boolean =
        segment.isNotEmpty() &&
            segment != "." &&
            segment != ".." &&
            '/' !in segment &&
            '\\' !in segment &&
            '\u0000' !in segment

    /** 账号后缀是否安全：空串（global）或单个安全路径段。 */
    fun isSafeSuffix(suffix: String): Boolean =
        suffix.isEmpty() || isSafeSegment(suffix)

    /**
     * 档案内相对路径是否安全：
     * - 拒绝空串、前导/尾随 `/`（含绝对路径与空段 `//`）
     * - 拒绝反斜杠 `\` 与空字节 `\u0000`
     * - 拒绝 Windows 盘符前缀（如 `C:/...`、`C:foo`）
     * - 每一段均须满足 [isSafeSegment]（拒绝 `.`、`..`）
     */
    fun isSafeRelativePath(path: String): Boolean {
        if (path.isEmpty() || path.startsWith('/') || path.endsWith('/')) return false
        if ('\\' in path || '\u0000' in path) return false
        val segments = path.split('/')
        if (segments.isEmpty()) return false
        val first = segments[0]
        if (first.length >= 2 && first[1] == ':' && first[0].isLetter()) return false
        return segments.all { isSafeSegment(it) }
    }

    /** `<folder>/<名字>.json`；多一层目录、别的扩展名都不算。 */
    fun isJsonIn(folder: String, relPath: String): Boolean {
        val name = relPath.removePrefix("$folder/")
        return name != relPath && name.endsWith(".json") && isSafeSegment(name)
    }

    /** 档案路径 → `(base, suffix)`（[storePath] 的反向）；不是 `stores/` 那一层或含非法段 ⇒ `null`。 */
    fun parseStorePath(path: String): Pair<String, String>? {
        if (!isSafeRelativePath(path)) return null
        val segments = path.split('/')
        val suffix = when {
            segments.size == 3 && segments[0] == "global" && segments[1] == "stores" -> ""
            segments.size == 4 && segments[0] == "accounts" && segments[2] == "stores" -> segments[1]
            else -> return null
        }
        val fileName = segments.last()
        if (!fileName.endsWith(".json")) return null
        val base = fileName.removeSuffix(".json")
        if (!isSafeSegment(base) || !isSafeSuffix(suffix)) return null
        return base to suffix
    }

    /** 档案路径 → `(files/ 之下的相对路径, suffix)`（[filePath] 的反向）；不是 `files/` 那层或含非法段 ⇒ `null`。 */
    fun parseFilePath(path: String): Pair<String, String>? {
        if (!isSafeRelativePath(path)) return null
        val segments = path.split('/')
        val suffix: String
        val relSegments: List<String>
        when {
            segments.size >= 3 && segments[0] == "global" && segments[1] == "files" -> {
                suffix = ""
                relSegments = segments.drop(2)
            }
            segments.size >= 4 && segments[0] == "accounts" && segments[2] == "files" -> {
                suffix = segments[1]
                relSegments = segments.drop(3)
            }
            else -> return null
        }
        if (relSegments.isEmpty() || !isSafeSuffix(suffix)) return null
        if (!relSegments.all { isSafeSegment(it) }) return null
        val relPath = relSegments.joinToString("/")
        return relPath to suffix
    }
}
