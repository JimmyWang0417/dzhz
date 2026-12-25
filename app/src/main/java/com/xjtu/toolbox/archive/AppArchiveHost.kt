package com.xjtu.toolbox.archive

import android.content.Context
import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.data.AppDatabase
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.time.Clock

/** `:app` 侧的档案宿主装配。 */
object AppArchiveHost {
    /**
     * 启动导入的队列 =`filesDir/archive/`（迁移用：adb 推进来、或换机工具放进来的档案）。
     * 启动时只认这里；处理完挪到 [PROCESSED_DIR]，失败挪到 [FAILED_DIR]，不再重读，也不挡后面的档案。
     */
    const val ARCHIVE_DIR = "archive"
    const val PROCESSED_DIR = "processed"
    const val FAILED_DIR = "failed"

    /**
     * 设置页「导入数据存档」选中的文件只复制到这里预览（算差异、弹窗），**启动时绝不导入它**：
     * 用户没点确认就退出，下次启动只把它清掉。
     */
    const val PREVIEW_DIR = "archive_preview"

    /** 旧版本的预览暂存目录：以前启动时会扫它，导致只预览过的档案被自动导入。现在启动时清掉。 */
    const val LEGACY_STAGING_DIR = "archive_staging"

    /** 已导入档案的身份清单（一行一个），「这份已经导过」只认它。 */
    const val IMPORTED_LEDGER = "archive_imported.txt"

    /**
     * 导出的**目录副本**落在这里（B-15）。
     *
     * ⚠️ 不能复用 [ARCHIVE_DIR]：那个目录是**导入的投放口**（`pendingArchiveRoots` 会扫它，
     * 见到 `manifest.json` 就当一份待导入档案），导出写进去 = 下次启动自己导自己一遍。
     * 名字分开就不必指望「导入幂等」把这件事撮合过去。
     */
    const val EXPORT_DIR = "archive_export"

    /** 自定义头像单文件上限（5 MiB）。 */
    const val MAX_CUSTOM_AVATAR_BYTES = 5L * 1024 * 1024

    fun archiveRoot(context: Context): File = File(context.filesDir, ARCHIVE_DIR)

    fun previewRoot(context: Context): File = File(context.filesDir, PREVIEW_DIR)

    fun legacyStagingRoot(context: Context): File = File(context.filesDir, LEGACY_STAGING_DIR)

    fun importedLedger(context: Context): File = File(context.filesDir, IMPORTED_LEDGER)

    /** 导出时落的那一份目录的根（[EXPORT_DIR]）。 */
    fun exportRoot(context: Context): File = File(context.filesDir, EXPORT_DIR)

    /** `manifest.accounts[]` 的纯映射：账号表 → [ArchiveAccount]。 */
    fun accountsFrom(accounts: List<Account>): List<ArchiveAccount> = accounts.map { a ->
        ArchiveAccount(
            accountId = a.accountId,
            suffix = ArchiveNames.suffixFor(a.accountId),
            accountType = a.accountType.name,
            lastUsedAt = a.lastUsedAt,
        )
    }

    /** 读端内 store 投影：全部 store 名 → 快照。 */
    fun readStores(backend: ArchiveStoreBackend): List<StoreSnapshot> =
        backend.storeNames().mapNotNull { backend.readStore(it) }

    /** 纯组装：把已投影的 stores + files + accounts 交给 [StoreArchive.export]。 */
    fun assemble(
        accounts: List<ArchiveAccount>,
        stores: List<StoreSnapshot>,
        files: List<ArchiveFile>,
        appVersion: String,
        createdBy: String = "android",
        now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    ): Map<String, String> =
        StoreArchive.export(accounts, createdBy, appVersion, stores, files, ExportOptions(now = now))

    /** 端内 → 完整档案字节映射（导出动作；只读，不写端内任何数据）。 */
    suspend fun buildArchive(
        db: AppDatabase,
        backend: ArchiveStoreBackend,
        filesBackend: ArchiveFileBackend?,
        accounts: List<ArchiveAccount>,
        appVersion: String,
        now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    ): Map<String, String> {
        val stores = readStores(backend)
        val files = collectRoomFiles(db, accounts) + collectBackendFiles(filesBackend, accounts)
        return assemble(accounts, stores, files, appVersion, now = now)
    }

    /** 二进制导出：复用 [StoreArchive.exportBinary] 并仅附加各账号自定义头像（绝不含系统证件照）。 */
    fun exportBinary(
        context: Context,
        accounts: List<ArchiveAccount>,
        appVersion: String,
        stores: List<StoreSnapshot>,
        fileBackend: ArchiveFileBackend? = null,
        options: ExportOptions = ExportOptions(),
        createdBy: String = "android",
        extraFiles: List<ArchiveFile> = emptyList(),
    ): Map<String, ByteArray> {
        val files = extraFiles + collectBackendFiles(fileBackend, accounts)
        val binaryFiles = collectCustomAvatars(context, accounts)
        return StoreArchive.exportBinary(
            accounts = accounts,
            createdBy = createdBy,
            appVersion = appVersion,
            stores = stores,
            files = files,
            binaryFiles = binaryFiles,
            options = options,
        )
    }

    /** 端内 → 完整二进制档案映射（含 Room 三表、文件族及自定义头像；默认不含凭据）。 */
    suspend fun buildArchiveBinary(
        context: Context,
        db: AppDatabase,
        backend: ArchiveStoreBackend,
        filesBackend: ArchiveFileBackend?,
        accounts: List<ArchiveAccount>,
        appVersion: String,
        options: ExportOptions = ExportOptions(),
    ): Map<String, ByteArray> = exportBinary(
        context = context,
        accounts = accounts,
        appVersion = appVersion,
        stores = readStores(backend),
        fileBackend = filesBackend,
        options = options,
        extraFiles = collectRoomFiles(db, accounts),
    )

    /** 仅收集各账号 `filesDir/avatar_custom<suffix>.jpg`（与 HelloProfileStore.customAvatarFileFor 同路径口径）。 */
    private fun collectCustomAvatars(context: Context, accounts: List<ArchiveAccount>): List<ArchiveBinaryFile> =
        collectCustomAvatars(context.filesDir, accounts)

    /** 供单测直接以临时 `filesDir` 校验自定义头像筛选、边界与大小上限。 */
    internal fun collectCustomAvatars(filesDir: File, accounts: List<ArchiveAccount>): List<ArchiveBinaryFile> {
        val rootCanonical = runCatching { filesDir.canonicalFile }.getOrNull() ?: return emptyList()
        val rootPath = rootCanonical.toPath()
        return accounts.mapNotNull { account ->
            // 与 HelloProfileStore.customAvatarFileFor 保持完全一致（该函数为 private，不跨文件改动）。
            val suffix = ArchiveNames.suffixFor(account.accountId.takeIf { it.isNotBlank() })
            if (!ArchivePaths.isSafeSuffix(suffix)) return@mapNotNull null
            val name = "avatar_custom$suffix.jpg"
            if (!ArchivePaths.isSafeRelativePath(name)) return@mapNotNull null
            val target = runCatching { File(rootCanonical, name).canonicalFile }.getOrNull() ?: return@mapNotNull null
            val targetPath = target.toPath()
            if (targetPath == rootPath || !targetPath.startsWith(rootPath)) return@mapNotNull null
            val bytes = readBounded(target, MAX_CUSTOM_AVATAR_BYTES) ?: return@mapNotNull null
            ArchiveBinaryFile(suffix = suffix, relPath = ArchiveBinaryPaths.CUSTOM_AVATAR_REL, bytes = bytes)
        }.distinctBy { it.suffix }
    }

    private suspend fun collectRoomFiles(db: AppDatabase, accounts: List<ArchiveAccount>): List<ArchiveFile> = listOf(
        RoomArchiveFamilies.customCoursesFile(
            RoomArchiveFamilies.readCustomCourses(db.customCourseDao(), accounts.map { it.accountId }),
        ),
        RoomArchiveFamilies.downloadTasksFile(RoomArchiveFamilies.readDownloadTasks(db.downloadTaskDao())),
        RoomArchiveFamilies.jiaocaiShelfFile(RoomArchiveFamilies.readJiaocaiShelf(db.jiaocai1ShelfDao())),
    )

    private fun collectBackendFiles(
        filesBackend: ArchiveFileBackend?,
        accounts: List<ArchiveAccount>,
    ): List<ArchiveFile> {
        val fb = filesBackend ?: return emptyList()
        val suffixes = (accounts.map { it.suffix } + listOf("default", "_")).distinct()
        return buildList {
            suffixes.forEach { suffix ->
                fb.list(suffix, "agent_sessions").forEach { rel ->
                    fb.read(suffix, rel)?.let { add(ArchiveFile(suffix, rel, it)) }
                }
                // `schedule/` 之下的条目里，成绩缓存那一族要转形状 + 归一名字（专到 [scheduleFileOf]）
                fb.list(suffix, "schedule").forEach { rel ->
                    scheduleFileOf(fb, suffix, rel)?.let { add(it) }
                }
            }
        }
    }

    private fun readBounded(file: File, maxBytes: Long): ByteArray? {
        if (!file.isFile || file.length() <= 0L || file.length() > maxBytes) return null
        return runCatching {
            file.inputStream().use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > maxBytes) return null
                    out.write(buf, 0, n)
                }
                out.toByteArray().takeIf { it.isNotEmpty() }
            }
        }.getOrNull()
    }

    /**
     * `files/schedule/` 之下的一个端内条目 → 档案条目。
     *
     * 不属于迁移族的照原样搬；成绩缓存那一族（[ArchiveScoreReport]）端内是**裸数组 + mtime**，
     * 档案里统一成 `{"at":<mtime>,"grades":[…]}` 与不含学号的规范名。转不动 ⇒ null（这一条不进档案，
     * 与导入侧的「跳过并计数」同一句话；导出不因此抛）。
     */
    private fun scheduleFileOf(
        filesBackend: ArchiveFileBackend,
        suffix: String,
        relPath: String,
    ): ArchiveFile? {
        val content = filesBackend.read(suffix, relPath) ?: return null
        if (!ArchiveScoreReport.isFamily(relPath)) return ArchiveFile(suffix, relPath, content)
        val canonical = ArchiveScoreReport.toCanonical(content, filesBackend.mtimeMs(suffix, relPath) ?: 0L)
            ?: return null
        return ArchiveFile(suffix, ArchiveScoreReport.CANONICAL_REL, canonical)
    }
}
