// l10n-ignore-file (internal archive path & storage invariants)
package com.xjtu.toolbox.archive

import android.content.Context
import android.content.SharedPreferences
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.data.AppDatabase
import com.xjtu.toolbox.data.readSessionIndex
import com.xjtu.toolbox.data.recordPreferences
import com.xjtu.toolbox.data.writeSessionIndex
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import androidx.room.withTransaction
import com.xjtu.toolbox.jiaocai1.Jiaocai1ShelfEntity
import com.xjtu.toolbox.jiaocai1.isLocalPdfSsno
import com.xjtu.toolbox.media.DownloadTaskEntity
import com.xjtu.toolbox.platform.AndroidWrittenAtStore
import com.xjtu.toolbox.schedule.CustomCourseEntity
import com.xjtu.toolbox.util.AppJson
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** `:app` 侧的导入写入缝：`:feature:settings` 的 [ArchiveImportTarget] 在 Android 上的落点。 */
class AppArchiveImportTarget(
    /** 写侧：按端内名取已有的那个 prefs 句柄。 */
    private val prefsOf: (String) -> SharedPreferences,
    /** 读侧现状（`archiveStoreBackend()`）。 */
    private val storeBackend: ArchiveStoreBackend,
    /** `files/` 那一层的写侧（两族真文件；Room 三族只读现状）。 */
    private val files: AppArchiveFileWriter?,
    /** Room 三族的事务写侧。 */
    private val rows: RoomRowWriter? = null,
    /**
     * `accounts/<suffix>` → 学号（= 账号 id，`AppLoginState` 的 `activeUsername`）：
     * 键名归一要用它把端内原名拼回来（[ArchiveScoreReport]）。
     */
    private val studentIdOf: (String, String?) -> String? = { suffix, accountId -> defaultStudentIdOf(suffix, accountId) },
    /** 写侧：记录某个键的写入时间戳（[AndroidWrittenAtStore.record]）。 */
    private val recordWrittenAt: (String, String, Long) -> Unit = { _, _, _ -> },
    /** 写侧：移除某个键的写入时间戳（[AndroidWrittenAtStore.remove]）。 */
    private val removeWrittenAt: (String, String) -> Unit = { _, _ -> },
) : ArchiveImportTarget {

    private class RowSnapshot(val content: String?)

    // 记录同一 target 上最近一次 readFile 读到的行族快照，供随后的 applyRowFile/deleteRowFile 区分显式删除与并发新增。
    private val lastReadRowFiles = ConcurrentHashMap<String, RowSnapshot>()

    override fun readStore(rawName: String): StoreSnapshot? = storeBackend.readStore(rawName)

    /** 把一个键写进端内 store：类型照 [StoreValue] 的标签。落盘失败（`commit` 返回 false）就抛，算这一笔没写成。 */
    override fun putKey(rawName: String, key: String, value: StoreValue, at: Long?) {
        val preferences = prefsOf(rawName)
        AndroidWrittenAtStore.withLock {
            val editor = preferences.edit()
            when (value) {
                is StoreValue.S -> editor.putString(key, value.v)
                is StoreValue.B -> editor.putBoolean(key, value.v)
                is StoreValue.I -> editor.putInt(key, value.v)
                is StoreValue.L -> editor.putLong(key, value.v)
                is StoreValue.F -> editor.putFloat(key, value.v)
                is StoreValue.SetValue -> editor.putStringSet(key, LinkedHashSet(value.v))
            }
            check(editor.commit()) { "$rawName 的 $key 没写进磁盘" }
            // `at` 落在旁挂时间戳表；回滚或源端缺 `at` 时移除，避免残留伪造的时间戳。
            if (at != null) recordWrittenAt(rawName, key, at) else removeWrittenAt(rawName, key)
        }
    }

    override fun readFile(suffix: String, relPath: String): String? {
        val result = files?.read(suffix, relPath)
        if (files != null && rows != null && suffix.isEmpty() && ArchiveRowFamilies.of(relPath) != null) {
            lastReadRowFiles[relPath] = RowSnapshot(result)
        }
        return result
    }

    override fun supportsRowFamily(relPath: String): Boolean =
        ArchiveRowFamilies.of(relPath) != null && rows != null

    /** 行族走 Room 事务（见 [AppRoomRows.writeRows]），不经文件那一层。 */
    override fun writeRows(relPath: String, add: List<JsonObject>, replace: List<JsonObject>): RowsUndo =
        checkNotNull(rows) { "这一端没有数据库" }.writeRows(relPath, add, replace)

    override fun undoRows(relPath: String, undo: RowsUndo): Boolean =
        rows?.undoRows(relPath, undo) ?: false

    override fun applyRowFile(suffix: String, relPath: String, content: String): Boolean {
        if (suffix.isNotEmpty() || ArchiveRowFamilies.of(relPath) == null) return false
        val rowWriter = rows ?: return false
        val snapshot = lastReadRowFiles.remove(relPath)
        return if (snapshot != null) {
            rowWriter.applyRowFile(relPath, content, snapshot.content)
        } else {
            rowWriter.applyRowFile(relPath, content)
        }
    }

    override fun deleteRowFile(suffix: String, relPath: String): Boolean {
        if (suffix.isNotEmpty() || ArchiveRowFamilies.of(relPath) == null) return false
        val rowWriter = rows ?: return false
        val snapshot = lastReadRowFiles.remove(relPath)
        return if (snapshot != null) {
            rowWriter.deleteRowFile(relPath, snapshot.content)
        } else {
            rowWriter.deleteRowFile(relPath)
        }
    }

    override fun putFile(suffix: String, relPath: String, content: String) {
        files?.write(suffix, relPath, content)
    }

    override fun binaryFileRelPath(relPath: String): String? = files?.binaryFileRelPath(relPath)

    override fun readBinaryFile(suffix: String, relPath: String): ByteArray? = files?.readBinary(suffix, relPath)

    override fun putBinaryFile(suffix: String, relPath: String, bytes: ByteArray) {
        files?.writeBinary(suffix, relPath, bytes)
    }

    /**
     * 键名归一：档案里那一族的名字**不含学号**，端内原名（`score_report_<学号>.json`）在这里拼回去。
     *
     * 档案里那一档账号先查（[ArchiveImportTarget.fileRelPath] 的 `accountId`）；档案里没有（`global/` /
     * `default` / `_`）时用本机当前登录的账号。两边都拼不出 ⇒ null（这一条跳过并计数，绝不抛）。
     */
    override fun fileRelPath(suffix: String, accountId: String?, relPath: String): String? {
        if (!ArchiveScoreReport.isFamily(relPath)) return relPath
        val studentId = studentIdOf(suffix, accountId) ?: return null
        return ArchiveScoreReport.endRelPath(studentId)
    }

    /**
     * 形状归一：档案里是 `{"at","grades"}`，`:app` 端内是**裸数组**（年龄交给文件 mtime）。
     * 转不动 ⇒ null（跳过并计数；端内一个字节不改）。
     */
    override fun fileContent(suffix: String, accountId: String?, relPath: String, content: String): String? =
        if (!ArchiveScoreReport.isFamily(relPath)) content else ArchiveScoreReport.toBareGrades(content)

    /**
     * 删键（镜像档）：Android 的 store 就是一份 SharedPreferences，`remove` + `commit` 就是删掉。
     *
     * 红线清单（[ArchiveRedLines]）上的店在共享层就被挡下了，走不到这里。
     */
    override fun removeKey(rawName: String, key: String): Boolean = runCatching {
        val preferences = prefsOf(rawName)
        AndroidWrittenAtStore.withLock {
            val removed = preferences.edit().remove(key).commit()
            if (removed) runCatching { removeWrittenAt(rawName, key) }
            removed
        }
    }.getOrDefault(false)

    /** 镜像档：枚举真文件族（`agent_sessions/`、`schedule/`、`profile/`），Room 三族保守不枚举。 */
    override fun listFiles(suffix: String, family: String): List<String> =
        files?.list(suffix, family) ?: emptyList()

    override fun removeFile(suffix: String, relPath: String): Boolean = files?.delete(suffix, relPath) ?: false

    companion object {
        /** 默认装配：`Context` 的 prefs + `:core` 的 store 投影 + [AndroidArchiveFileWriter] （Room 三表现状按 [AccountStore] 的账号列表 + 档案里的账号列表枚举）。 */
        fun of(context: Context, archiveAccountIds: List<String> = emptyList()): AppArchiveImportTarget {
            val room = AppRoomRows(
                db = AppDatabase.getInstance(context),
                accountIdsOf = { localAccountIds() + archiveAccountIds },
            )
            return AppArchiveImportTarget(
                prefsOf = { name -> recordPreferences(context, name) },
                storeBackend = AppArchiveUx.stores(context),
                files = AndroidArchiveFileWriter(filesRoot = context.filesDir, cacheRoot = context.cacheDir, room = room, roomIndex = true),
                rows = room,
                recordWrittenAt = { storeName, key, atMs ->
                    AndroidWrittenAtStore.record(context, storeName, key, atMs)
                },
                removeWrittenAt = { storeName, key ->
                    AndroidWrittenAtStore.remove(context, storeName, key)
                },
            )
        }

        /** 档案里的账号 → 学号；档案里没有那一档时用本机当前账号（本机也没登录 ⇒ null）。 */
        private fun defaultStudentIdOf(suffix: String, accountId: String?): String? =
            ArchiveScoreReport.studentIdOf(suffix, accountId)
                ?: runCatching { AccountContext.activeAccountId }.getOrNull()?.takeIf { it.isNotBlank() }


        /** 端内的账号列表（`AccountStore` 的既有读法）；取不到就当没有（不抛）。 */
        private fun localAccountIds(): List<String> =
            runCatching { AccountStore().list().map { it.accountId } }.getOrDefault(emptyList())
    }
}

/** 端内 `files/` 那一层的写侧。 */
interface AppArchiveFileWriter {
    /**
     * 镜像档：这一族在本端**真有的**相对路径。默认空 = 这一端不可枚举 ⇒ 这一族一个都不删
     * （保守口径：枚举不出来就是“拿不准”，拿不准就不删）。
     */
    fun list(suffix: String, family: String): List<String> = emptyList()

    /** 镜像档：删掉一条。默认 `false` = 这一端不删。 */
    fun delete(suffix: String, relPath: String): Boolean = false
    /** 本端这一个 `files/` 相对路径现在的内容；**本端没有这一族 ⇒ null**（文件层：本端有 ⇒ 保持不变）。 */
    fun read(suffix: String, relPath: String): String?

    /** 把一个 `files/` 条目写回端内（先写临时文件再换名）。 */
    fun write(suffix: String, relPath: String, content: String)

    /** 校验二进制相对路径映射；不支持的条目返回 null。 */
    fun binaryFileRelPath(relPath: String): String? = null

    /** 读取本端二进制条目（如自定义头像）；不存在或越界返回 null。 */
    fun readBinary(suffix: String, relPath: String): ByteArray? = null

    /** 原子写入本端二进制条目（如自定义头像）。 */
    fun writeBinary(suffix: String, relPath: String, bytes: ByteArray) {}
}

/** Room 三张表（`files/courses` / `files/media` / `files/jiaocai` 三条相对路径）的读与事务写。 */
interface RoomRowWriter {

    /** 这一个相对路径现在的行数组；空表 ⇒ null（本端没有这一族）。 */
    fun read(relPath: String): String?

    /** 一族行一次写完（一个事务），见 [ArchiveImportTarget.writeRows]。 */
    fun writeRows(relPath: String, add: List<JsonObject>, replace: List<JsonObject>): RowsUndo

    /** 撤销一次 [writeRows]。 */
    fun undoRows(relPath: String, undo: RowsUndo): Boolean

    /** 按完整行数组快照替换整族（单事务，用于同步删除与回滚）；失败返回 false。 */
    fun applyRowFile(relPath: String, content: String): Boolean = false

    /** 在已知事务前快照 [expectedBefore] 时按差量应用行族：保留并发新增行与未被同步修改的本地行。 */
    fun applyRowFile(relPath: String, content: String, expectedBefore: String?): Boolean =
        applyRowFile(relPath, content)

    /** 清空该行族的可同步行（单事务，保留本地 PDF 等非档案行）；失败返回 false。 */
    fun deleteRowFile(relPath: String): Boolean = false

    /** 在已知事务前快照 [expectedBefore] 时仅删除该快照中的行，保留并发新增行。 */
    fun deleteRowFile(relPath: String, expectedBefore: String?): Boolean =
        deleteRowFile(relPath)
}

/** Android 的 `files/` 写侧：三条 Room 行数组相对路径走 [room]，真文件（含自定义头像）走文件系统。 */
class AndroidArchiveFileWriter(
    private val filesRoot: File,
    private val cacheRoot: File?,
    private val room: RoomRowWriter,
    private val roomIndex: Boolean = false,
) : AppArchiveFileWriter {

    override fun binaryFileRelPath(relPath: String): String? =
        relPath.takeIf { it == ArchiveBinaryPaths.CUSTOM_AVATAR_REL }

    override fun readBinary(suffix: String, relPath: String): ByteArray? {
        if (relPath != ArchiveBinaryPaths.CUSTOM_AVATAR_REL) return null
        val file = customAvatarFile(suffix) ?: return null
        if (!file.isFile || file.length() <= 0L || file.length() > AppArchiveHost.MAX_CUSTOM_AVATAR_BYTES) return null
        return runCatching {
            file.inputStream().use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > AppArchiveHost.MAX_CUSTOM_AVATAR_BYTES) return@runCatching null
                    out.write(buf, 0, n)
                }
                out.toByteArray().takeIf { it.isNotEmpty() }
            }
        }.getOrNull()
    }

    override fun writeBinary(suffix: String, relPath: String, bytes: ByteArray) {
        require(relPath == ArchiveBinaryPaths.CUSTOM_AVATAR_REL) { "不支持的二进制档案路径：$relPath" }
        require(bytes.isNotEmpty() && bytes.size.toLong() <= AppArchiveHost.MAX_CUSTOM_AVATAR_BYTES) {
            "自定义头像大小不合法：${bytes.size}"
        }
        val target = customAvatarFile(suffix)
            ?: throw IllegalArgumentException("非法的自定义头像后缀：$suffix")
        writeBytesAtomically(target, bytes)
    }

    override fun read(suffix: String, relPath: String): String? = when {
        relPath in ROOM_ROW_FAMILIES -> room.read(relPath)
        relPath.startsWith(AGENT_SESSIONS_PREFIX) -> {
            val dir = agentSessionsDir(suffix) ?: return null
            val file = resolveWithin(dir, relPath.removePrefix(AGENT_SESSIONS_PREFIX)) ?: return null
            if (roomIndex && relPath == INDEX) return readSessionIndex(file)
            if (file.isFile) runCatching { file.readText() }.getOrNull() else null
        }
        relPath.startsWith(SCHEDULE_PREFIX) -> {
            val dir = scheduleDir(suffix) ?: return null
            val file = resolveWithin(dir, relPath.removePrefix(SCHEDULE_PREFIX)) ?: return null
            if (file.isFile) runCatching { file.readText() }.getOrNull() else null
        }
        else -> null
    }

    override fun write(suffix: String, relPath: String, content: String) {
        when {
            // Room 三族逐行写（ArchiveImportTarget.writeRows），不整段写
            relPath in ROOM_ROW_FAMILIES -> error("Room 行族不按整段写：$relPath")
            relPath.startsWith(AGENT_SESSIONS_PREFIX) -> {
                val dir = agentSessionsDir(suffix)
                    ?: throw IllegalArgumentException("非法的会话目录后缀：$suffix")
                val target = resolveWithin(dir, relPath.removePrefix(AGENT_SESSIONS_PREFIX))
                    ?: throw IllegalArgumentException("非法的会话文件路径：$relPath")
                if (roomIndex && relPath == INDEX) writeSessionIndex(target, content)
                else writeAtomically(target, content)
            }
            relPath.startsWith(SCHEDULE_PREFIX) -> {
                if (cacheRoot == null) return
                val dir = scheduleDir(suffix)
                    ?: throw IllegalArgumentException("非法的缓存目录后缀：$suffix")
                val target = resolveWithin(dir, relPath.removePrefix(SCHEDULE_PREFIX))
                    ?: throw IllegalArgumentException("非法的缓存文件路径：$relPath")
                writeAtomically(target, content)
            }
        }
    }

    /**
     * 镜像档只枚举**真文件**族：`agent_sessions/`、`schedule/` 与自定义头像 `profile/`。
     *
     * Room 三族的「多余条目」等价于删库里的行（还要区分别人的账号），口径没定死前一律不枚举 ⇒ 那三族不删。
     * 子目录一律不返回：少列一条只是少删一条，拿不准就不删。
     */
    override fun list(suffix: String, family: String): List<String> = when (family) {
        AGENT_SESSIONS_FAMILY -> agentSessionsDir(suffix)?.let { dir ->
            val paths = entriesOf(dir, AGENT_SESSIONS_PREFIX)
            if (!roomIndex) paths else if (read(suffix, INDEX) == null) paths - INDEX
            else (paths + INDEX).distinct().sorted()
        }.orEmpty()
        SCHEDULE_FAMILY -> scheduleDir(suffix)?.let { entriesOf(it, SCHEDULE_PREFIX) } ?: emptyList()
        PROFILE_FAMILY -> customAvatarFile(suffix)?.takeIf { it.isFile }?.let { listOf(ArchiveBinaryPaths.CUSTOM_AVATAR_REL) } ?: emptyList()
        else -> emptyList()
    }

    override fun delete(suffix: String, relPath: String): Boolean = runCatching {
        when {
            relPath.startsWith(AGENT_SESSIONS_PREFIX) -> {
                val dir = agentSessionsDir(suffix) ?: return@runCatching false
                val target = resolveWithin(dir, relPath.removePrefix(AGENT_SESSIONS_PREFIX)) ?: return@runCatching false
                if (roomIndex && relPath == INDEX) {
                    writeSessionIndex(target, null)
                    true
                } else target.delete()
            }
            relPath.startsWith(SCHEDULE_PREFIX) -> {
                val dir = scheduleDir(suffix) ?: return@runCatching false
                val target = resolveWithin(dir, relPath.removePrefix(SCHEDULE_PREFIX)) ?: return@runCatching false
                target.delete()
            }
            relPath == ArchiveBinaryPaths.CUSTOM_AVATAR_REL -> {
                val target = customAvatarFile(suffix) ?: return@runCatching false
                target.delete()
            }
            else -> false
        }
    }.getOrDefault(false)

    /** 一层目录里的真文件 → 端内相对路径（子目录跳过）。 */
    private fun entriesOf(dir: File, prefix: String): List<String> =
        (dir.listFiles() ?: emptyArray())
            .filter { it.isFile }
            .map { prefix + it.name }
            .sorted()

    private fun agentSessionsDir(suffix: String): File? {
        if (!ArchivePaths.isSafeSuffix(suffix)) return null
        return resolveWithin(filesRoot, "agent_sessions$suffix")
    }

    private fun scheduleDir(suffix: String): File? {
        if (!ArchivePaths.isSafeSuffix(suffix)) return null
        return cacheRoot?.let { resolveWithin(it, "data_cache$suffix") }
    }

    private fun customAvatarFile(suffix: String): File? {
        if (!ArchivePaths.isSafeSuffix(suffix)) return null
        return resolveWithin(filesRoot, "avatar_custom$suffix.jpg")
    }

    /** 校验目标文件经 canonicalFile 归一化后仍严格位于 [root] 目录之内，防止路径穿越与符号链接逃逸。 */
    private fun resolveWithin(root: File, relative: String): File? {
        if (!ArchivePaths.isSafeRelativePath(relative)) return null
        val rootCanonical = runCatching { root.canonicalFile }.getOrNull() ?: return null
        val targetCanonical = runCatching { File(rootCanonical, relative).canonicalFile }.getOrNull() ?: return null
        val rootPath = rootCanonical.toPath()
        val targetPath = targetCanonical.toPath()
        if (targetPath == rootPath || !targetPath.startsWith(rootPath)) return null
        return targetCanonical
    }

    /** 先写 `<name>.tmp` 再原子换名：任一步失败都不留下半个文件。 */
    private fun writeAtomically(target: File, content: String) {
        writeBytesAtomically(target, content.toByteArray(Charsets.UTF_8))
    }

    private fun writeBytesAtomically(target: File, bytes: ByteArray) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".tmp")
        try {
            tmp.writeBytes(bytes)
            Files.move(
                tmp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (e: Throwable) {
            runCatching { if (tmp.exists()) tmp.delete() }
            throw e
        }
    }

    private companion object {
        val ROOM_ROW_FAMILIES = setOf(
            RoomArchiveFamilies.CUSTOM_COURSES_REL,
            RoomArchiveFamilies.DOWNLOAD_TASKS_REL,
            RoomArchiveFamilies.JIAOCAI_SHELF_REL,
        )
        const val INDEX = "agent_sessions/index.json"
        const val AGENT_SESSIONS_PREFIX = "agent_sessions/"
        const val SCHEDULE_PREFIX = "schedule/"

        /** 镜像档枚举用的族名（= 相对路径里的第一段）。 */
        const val AGENT_SESSIONS_FAMILY = "agent_sessions"
        const val SCHEDULE_FAMILY = "schedule"
        const val PROFILE_FAMILY = "profile"
    }
}

/**
 * Room 三张表：读走行适配器；写是一族一个事务（[writeRows]），新行用本机自增主键插入，
 * 替换的行保留本机主键；撤销记录里存新插入行的主键和被替换行的原样，[undoRows] 照着删、照着写回。
 */
class AppRoomRows(
    private val db: AppDatabase,
    private val accountIdsOf: () -> List<String>,
) : RoomRowWriter {

    override fun read(relPath: String): String? = runBlocking {
        when (relPath) {
            RoomArchiveFamilies.CUSTOM_COURSES_REL -> {
                val rows = RoomArchiveFamilies.readCustomCourses(db.customCourseDao(), accountIdsOf().distinct())
                if (rows.isEmpty()) null else RoomArchiveFamilies.customCoursesFile(rows).content
            }
            RoomArchiveFamilies.DOWNLOAD_TASKS_REL -> {
                val rows = RoomArchiveFamilies.readDownloadTasks(db.downloadTaskDao())
                if (rows.isEmpty()) null else RoomArchiveFamilies.downloadTasksFile(rows).content
            }
            RoomArchiveFamilies.JIAOCAI_SHELF_REL -> {
                val rows = RoomArchiveFamilies.readJiaocaiShelf(db.jiaocai1ShelfDao())
                if (rows.isEmpty()) null else RoomArchiveFamilies.jiaocaiShelfFile(rows).content
            }
            else -> null
        }
    }

    /** 一族行一次写完（一个事务）：任何一行失败整族回到写之前。 */
    override fun writeRows(relPath: String, add: List<JsonObject>, replace: List<JsonObject>): RoomRowsUndo = runBlocking {
        val family = requireNotNull(ArchiveRowFamilies.of(relPath)) { "不是行族：$relPath" }
        db.withTransaction {
            when (family) {
                ArchiveRowFamilies.Family.CUSTOM_COURSES -> {
                    val dao = db.customCourseDao()
                    val local = RoomArchiveFamilies.readCustomCourses(dao, accountIdsOf().distinct())
                    val updates = ArchiveRowFamilies.courseReplacements(local.map { it.toArchiveJson() }, replace)
                    val old = updates.map { (index, row) ->
                        val mine = local[index]
                        dao.insert(RoomArchiveFamilies.customCourseOf(row).copy(id = mine.id))
                        mine
                    }
                    val ids = add.map { dao.insert(RoomArchiveFamilies.customCourseOf(it).copy(id = 0)) }
                    RoomRowsUndo(insertedIds = ids, replacedCourses = old)
                }
                ArchiveRowFamilies.Family.DOWNLOAD_TASKS -> {
                    val dao = db.downloadTaskDao()
                    val local = dao.getAll().associateBy { ArchiveRowFamilies.businessKey(family, it.toArchiveJson()) }
                    val old = replace.mapNotNull { row ->
                        val mine = local[ArchiveRowFamilies.businessKey(family, row)] ?: return@mapNotNull null
                        dao.insert(RoomArchiveFamilies.downloadTaskOf(row).copy(id = mine.id))
                        mine
                    }
                    val ids = add.map { dao.insert(RoomArchiveFamilies.downloadTaskOf(it).copy(id = 0)) }
                    RoomRowsUndo(insertedIds = ids, replacedTasks = old)
                }
                ArchiveRowFamilies.Family.JIAOCAI_SHELF -> {
                    val dao = db.jiaocai1ShelfDao()
                    val local = RoomArchiveFamilies.readJiaocaiShelf(dao).associateBy { it.ssno }
                    val old = replace.mapNotNull { row ->
                        val shelf = RoomArchiveFamilies.jiaocaiShelfOf(row)
                        val mine = local[shelf.ssno] ?: return@mapNotNull null
                        dao.upsert(shelf)
                        mine
                    }
                    val added = add.map(RoomArchiveFamilies::jiaocaiShelfOf).filterNot { isLocalPdfSsno(it.ssno) }
                    added.forEach { dao.upsert(it) }
                    RoomRowsUndo(insertedSsnos = added.map { it.ssno }, replacedShelf = old)
                }
            }
        }
    }

    /** 撤销一次 [writeRows]：删掉新插入的行，被替换的行写回原样（也是一个事务）。 */
    override fun undoRows(relPath: String, undo: RowsUndo): Boolean {
        val u = undo as? RoomRowsUndo ?: return false
        return runCatching {
            runBlocking {
                db.withTransaction {
                    when (relPath) {
                        RoomArchiveFamilies.CUSTOM_COURSES_REL -> {
                            u.insertedIds.forEach { db.customCourseDao().deleteById(it) }
                            u.replacedCourses.forEach { db.customCourseDao().insert(it) }
                        }
                        RoomArchiveFamilies.DOWNLOAD_TASKS_REL -> {
                            u.insertedIds.forEach { db.downloadTaskDao().deleteById(it) }
                            u.replacedTasks.forEach { db.downloadTaskDao().insert(it) }
                        }
                        RoomArchiveFamilies.JIAOCAI_SHELF_REL -> {
                            u.insertedSsnos.forEach { db.jiaocai1ShelfDao().delete(it) }
                            u.replacedShelf.forEach { db.jiaocai1ShelfDao().upsert(it) }
                        }
                    }
                }
            }
            true
        }.getOrDefault(false)
    }

    /** 按完整行数组快照替换整族（单事务，保留命中业务键的本机主键并跳过本地 PDF 书架项）。 */
    override fun applyRowFile(relPath: String, content: String): Boolean =
        applyRowFileInternal(relPath, content, expectedBefore = null, hasExpected = false)

    override fun applyRowFile(relPath: String, content: String, expectedBefore: String?): Boolean =
        applyRowFileInternal(relPath, content, expectedBefore = expectedBefore, hasExpected = true)

    override fun deleteRowFile(relPath: String): Boolean = applyRowFile(relPath, "[]")

    override fun deleteRowFile(relPath: String, expectedBefore: String?): Boolean =
        applyRowFile(relPath, "[]", expectedBefore)

    private fun parseRowObjects(content: String): List<JsonObject>? = runCatching {
        val array = AppJson.parseToJsonElement(content) as? JsonArray ?: return null
        array.mapNotNull { it as? JsonObject }
    }.getOrNull()

    private fun applyRowFileInternal(
        relPath: String,
        content: String,
        expectedBefore: String?,
        hasExpected: Boolean,
    ): Boolean {
        val family = ArchiveRowFamilies.of(relPath) ?: return false
        val incomingObjects = parseRowObjects(content) ?: return false
        val expectedObjects = if (!hasExpected) {
            null
        } else if (expectedBefore == null) {
            emptyList()
        } else {
            parseRowObjects(expectedBefore) ?: return false
        }
        return runCatching {
            runBlocking {
                db.withTransaction {
                    when (family) {
                        ArchiveRowFamilies.Family.CUSTOM_COURSES ->
                            applyCustomCourses(family, incomingObjects, expectedObjects)
                        ArchiveRowFamilies.Family.DOWNLOAD_TASKS ->
                            applyDownloadTasks(family, incomingObjects, expectedObjects)
                        ArchiveRowFamilies.Family.JIAOCAI_SHELF ->
                            applyJiaocaiShelf(incomingObjects, expectedObjects)
                    }
                }
            }
            true
        }.getOrDefault(false)
    }

    private fun <T> mapByBusinessKey(
        family: ArchiveRowFamilies.Family,
        objects: List<JsonObject>,
        filterIncoming: (JsonObject) -> Boolean,
        parseIncoming: (JsonObject) -> T,
    ): LinkedHashMap<String, T> = linkedMapOf<String, T>().also { map ->
        for (obj in objects) {
            if (!filterIncoming(obj)) continue
            val key = ArchiveRowFamilies.businessKey(family, obj) ?: continue
            map[key] = parseIncoming(obj)
        }
    }

    private suspend fun <T> syncByBusinessKey(
        family: ArchiveRowFamilies.Family,
        incomingObjects: List<JsonObject>,
        expectedObjects: List<JsonObject>?,
        filterIncoming: (JsonObject) -> Boolean = { true },
        parseIncoming: (JsonObject) -> T,
        loadLocal: suspend (Collection<T>) -> List<T>,
        jsonOf: (T) -> JsonObject,
        idOf: (T) -> Long,
        withId: (T, Long) -> T,
        insert: suspend (T) -> Unit,
        deleteById: suspend (Long) -> Unit,
    ) {
        val expectedByKey = expectedObjects?.let { mapByBusinessKey(family, it, filterIncoming, parseIncoming) }
        val incomingByKey = mapByBusinessKey(family, incomingObjects, filterIncoming, parseIncoming)
        val localByKey = linkedMapOf<String, T>()
        val extraLocalByKey = mutableListOf<Pair<String, Long>>()
        for (row in loadLocal(incomingByKey.values + expectedByKey?.values.orEmpty())) {
            val key = ArchiveRowFamilies.businessKey(family, jsonOf(row)) ?: continue
            if (key !in localByKey) localByKey[key] = row else extraLocalByKey += key to idOf(row)
        }
        val unchangedKeys = mutableSetOf<String>()
        for ((key, incoming) in incomingByKey) {
            val expected = expectedByKey?.get(key)
            if (expected != null && withId(incoming, 0) == withId(expected, 0)) {
                // 同步未修改此行：保留事务前快照之后发生的本地并发修改或删除。
                unchangedKeys += key
                continue
            }
            val mine = localByKey[key]
            if (mine != null) {
                val candidate = withId(incoming, idOf(mine))
                if (candidate != mine) insert(candidate)
            } else {
                insert(withId(incoming, 0))
            }
        }
        for ((key, id) in extraLocalByKey) {
            if (expectedByKey == null || (key in expectedByKey && key !in unchangedKeys)) {
                deleteById(id)
            }
        }
        for ((key, row) in localByKey) {
            // 有事务前快照时仅删除原本存在且不在新快照中的行，避免误删并发新增行。
            if (key !in incomingByKey && (expectedByKey == null || key in expectedByKey)) {
                deleteById(idOf(row))
            }
        }
    }

    private suspend fun applyCustomCourses(
        family: ArchiveRowFamilies.Family,
        incomingObjects: List<JsonObject>,
        expectedObjects: List<JsonObject>?,
    ) {
        val dao = db.customCourseDao()
        syncByBusinessKey(
            family = family,
            incomingObjects = incomingObjects,
            expectedObjects = expectedObjects,
            filterIncoming = { obj -> family.requiredColumns.all { obj[it] != null } },
            parseIncoming = RoomArchiveFamilies::customCourseOf,
            loadLocal = { rowsToCover ->
                RoomArchiveFamilies.readCustomCourses(dao, (accountIdsOf() + rowsToCover.map { it.accountId }).distinct())
            },
            jsonOf = { it.toArchiveJson() },
            idOf = { it.id },
            withId = { row, id -> row.copy(id = id) },
            insert = { dao.insert(it) },
            deleteById = { dao.deleteById(it) },
        )
    }

    private suspend fun applyDownloadTasks(
        family: ArchiveRowFamilies.Family,
        incomingObjects: List<JsonObject>,
        expectedObjects: List<JsonObject>?,
    ) {
        val dao = db.downloadTaskDao()
        syncByBusinessKey(
            family = family,
            incomingObjects = incomingObjects,
            expectedObjects = expectedObjects,
            parseIncoming = RoomArchiveFamilies::downloadTaskOf,
            loadLocal = { RoomArchiveFamilies.readDownloadTasks(dao) },
            jsonOf = { it.toArchiveJson() },
            idOf = { it.id },
            withId = { row, id -> row.copy(id = id) },
            insert = { dao.insert(it) },
            deleteById = { dao.deleteById(it) },
        )
    }

    private fun parseJiaocaiShelfBySsno(objects: List<JsonObject>): LinkedHashMap<String, Jiaocai1ShelfEntity> =
        linkedMapOf<String, Jiaocai1ShelfEntity>().also { out ->
            for (obj in objects) {
                val row = RoomArchiveFamilies.jiaocaiShelfOf(obj)
                if (row.ssno.isBlank() || isLocalPdfSsno(row.ssno)) continue
                out[row.ssno] = row
            }
        }

    private suspend fun applyJiaocaiShelf(
        incomingObjects: List<JsonObject>,
        expectedObjects: List<JsonObject>?,
    ) {
        val dao = db.jiaocai1ShelfDao()
        val expectedBySsno = expectedObjects?.let { parseJiaocaiShelfBySsno(it) }
        val incomingBySsno = parseJiaocaiShelfBySsno(incomingObjects)
        val local = RoomArchiveFamilies.readJiaocaiShelf(dao)
        val localBySsno = local.associateBy { it.ssno }
        for ((ssno, incoming) in incomingBySsno) {
            val expected = expectedBySsno?.get(ssno)
            if (expected != null && incoming == expected) continue
            if (localBySsno[ssno] != incoming) dao.upsert(incoming)
        }
        for (row in local) {
            if (row.ssno !in incomingBySsno && (expectedBySsno == null || row.ssno in expectedBySsno)) {
                dao.delete(row.ssno)
            }
        }
    }
}

/** Room 行族写入的撤销记录：新插入行的主键（书架是 ssno）和被替换行的原样。 */
class RoomRowsUndo(
    val insertedIds: List<Long> = emptyList(),
    val insertedSsnos: List<String> = emptyList(),
    val replacedCourses: List<CustomCourseEntity> = emptyList(),
    val replacedTasks: List<DownloadTaskEntity> = emptyList(),
    val replacedShelf: List<Jiaocai1ShelfEntity> = emptyList(),
) : RowsUndo
