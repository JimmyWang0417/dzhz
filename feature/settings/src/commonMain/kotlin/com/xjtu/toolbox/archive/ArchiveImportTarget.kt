package com.xjtu.toolbox.archive

/** 导入侧的端内写入缝（[ArchiveStoreBackend] 的写半边）。 */
interface ArchiveImportTarget {

    /** 本端某个端内 store 的现状（含旁挂时间戳）；端上没有它 ⇒ null。 */
    fun readStore(rawName: String): StoreSnapshot?

    /** 把一个键写进端内 store（[rawName] = 端内名，含后缀）。 */
    fun putKey(rawName: String, key: String, value: StoreValue, at: Long?)

    /** 本端 `files/` 里这个相对路径的现状；不存在 ⇒ null。 */
    fun readFile(suffix: String, relPath: String): String?

    /** 写一个 `files/` 条目（相对路径 = `files/` 之下的路径，目录名不带 suffix）。 */
    fun putFile(suffix: String, relPath: String, content: String)

    /** 二进制 `files/` 条目在本端的相对路径；返回 null 表示本端不接收该条目（跳过并计数）。 */
    fun binaryFileRelPath(relPath: String): String? = null

    /** 本端 `files/` 里这个二进制相对路径的现状；不存在 ⇒ null。 */
    fun readBinaryFile(suffix: String, relPath: String): ByteArray? = null

    /** 写一个二进制 `files/` 条目（原始字节，不经 UTF-8 编解码）。 */
    fun putBinaryFile(suffix: String, relPath: String, bytes: ByteArray) {}

    /**
     * **键名归一**：档案里这条 `files/` 相对路径在本端要落成的端内相对路径；默认原样。
     *
     * [accountId] = `accounts/<suffix>` 那一档在 `manifest.accounts` 里的账号（`global/` 下 ⇒ null）：
     * 端内名要学号的那一族（[ArchiveScoreReport]）靠它把学号拼回去，而学号**不进档案路径**。
     *
     * 返回 null = 本端拼不出这个端内名（档案里没那一档账号、本端也没登录）⇒ 这一条跳过并计入
     * [ImportResult.Ok.filesSkipped]，整次导入照常跑完（绝不抛）。
     */
    fun fileRelPath(suffix: String, accountId: String?, relPath: String): String? = relPath

    /**
     * **形状归一**：档案里的字节 → 本端要写的字节；默认原样。null = 转不动 ⇒ 跳过并计数。
     *
     * [relPath] 是**档案里**那条路径（族按它认出来），[content] 是档案里那份字节；
     * 落地路径用 [fileRelPath] 算出来的那个。
     */
    fun fileContent(suffix: String, accountId: String?, relPath: String, content: String): String? = content
    /**
     * **删键**（镜像档「以档案为准」要用）：端上不支持 ⇒ `false`，这一笔当「本端保留」。
     *
     * 红线清单上的店不会走到这里（[ArchiveRedLines] 在共享层先挡掉了）。
     */
    fun removeKey(rawName: String, key: String): Boolean = false

    /**
     * 端内某个账号档 `files/` 之下 `family` 那一族**真有的**相对路径（与 [readFile] 的入参同一套写法）。
     *
     * 镜像档只用它枚举「档案里出现过的族」在本端多出来的条目；默认空 = 这一端不可枚举 ⇒ 这一族一个都不删。
     */
    fun listFiles(suffix: String, family: String): List<String> = emptyList()

    /** 删掉端内一条 `files/`；默认 `false` = 这一端不删（保守口径：拿不准就留着）。 */
    fun removeFile(suffix: String, relPath: String): Boolean = false

    fun supportsRowFamily(relPath: String): Boolean = true

    /**
     * 行族当前落在哪个账号分区（桌面：当前绑定 / 活动账号，默认分区 = 空串）。
     * 回滚日志记下它，撤销时分区对不上就拒绝；默认 null = 这一端行族不按账号分区，不校验。
     */
    fun rowAccountPartition(): String? = null

    fun applyRowFile(suffix: String, relPath: String, content: String): Boolean {
        putFile(suffix, relPath, content)
        return true
    }

    fun deleteRowFile(suffix: String, relPath: String): Boolean = removeFile(suffix, relPath)

    /**
     * 行族（[ArchiveRowFamilies.Family]）落地：[add] 的行追加（本端重新分配自增主键），[replace] 的行按业务身份
     * 换掉本端那一行（保留本端主键），**一次写完**。返回撤销这一笔要用的记录，[undoRows] 认它。
     *
     * 默认实现给键值店载体（桌面、web）：整段读出来、算好、整段写回；撤销就是把整段写回原样。
     * 有数据库的端（Android Room）要覆盖成一个事务，并记下新插入行的主键，撤销时删掉它们。
     */
    fun writeRows(relPath: String, add: List<kotlinx.serialization.json.JsonObject>, replace: List<kotlinx.serialization.json.JsonObject>): RowsUndo {
        val family = requireNotNull(ArchiveRowFamilies.of(relPath)) { "不是行族：$relPath" } // l10n-ignore
        val before = readFile("", relPath)
        putFile("", relPath, ArchiveRowFamilies.applyRows(family, before, add, replace))
        return RowsUndo.Snapshot(before)
    }

    /** 撤销一次 [writeRows]。返回是否恢复成功。 */
    fun undoRows(relPath: String, undo: RowsUndo): Boolean = when (undo) {
        is RowsUndo.Snapshot -> {
            putFile("", relPath, undo.before ?: "[]")
            true
        }
        else -> false
    }
}

/** [ArchiveImportTarget.writeRows] 的撤销记录；各端可以有自己的形状（Android 记新插入行的主键）。 */
interface RowsUndo {
    /** 键值店载体：写之前整段的样子（原来没有 ⇒ null）。 */
    data class Snapshot(val before: String?) : RowsUndo
}
