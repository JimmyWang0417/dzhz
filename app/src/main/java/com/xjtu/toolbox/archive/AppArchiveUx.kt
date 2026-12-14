package com.xjtu.toolbox.archive

import android.content.Context
import android.net.Uri
import com.xjtu.toolbox.BuildConfig
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.data.AppDatabase
import com.xjtu.toolbox.platform.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** `:app` 侧的导入/导出入口与通道：SAF 通道 + 导出动作 + 一次性导入触发点。 */
object AppArchiveUx {
    private const val TAG = "AppArchive"

    /** SAF 导出/导入的 MIME：zip 是档案的运输形态。 */
    const val ARCHIVE_MIME = "application/zip"

    /** zip 解压允许的最大条目数（防目录项洪水）。 */
    const val MAX_ZIP_ENTRIES = 2_000

    /** zip 解压允许的最大总字节数（64 MiB，防高压缩比 zip bomb OOM）。 */
    const val MAX_ZIP_TOTAL_BYTES = 64L * 1024 * 1024

    /** 档案字节映射 → zip 字节（运输形态；纯函数，可测）。 */
    fun zipArchive(archive: Map<String, String>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zos ->
            archive.forEach { (rel, content) ->
                zos.putNextEntry(ZipEntry(rel))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    /**
     * zip 字节 → 档案字节映射（[zipArchive] 的反向；目录条目跳过，条目名就是档案内相对路径）。
     *
     * 带条目数与总解压字节上限，并拒绝非法路径条目（`..`、`.`、`\`、绝对路径、空字节）。
     */
    fun unzipArchive(
        bytes: ByteArray,
        maxEntries: Int = MAX_ZIP_ENTRIES,
        maxTotalBytes: Long = MAX_ZIP_TOTAL_BYTES,
    ): Map<String, String> {
        val out = linkedMapOf<String, String>()
        var entryCount = 0
        var totalBytes = 0L
        val buffer = ByteArray(8192)
        ZipInputStream(bytes.inputStream()).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entryCount++
                require(entryCount <= maxEntries) { "压缩包条目数超过上限：$maxEntries" }
                val entryOut = if (entry.isDirectory) {
                    null
                } else {
                    require(ArchivePaths.isSafeRelativePath(entry.name)) { "压缩包包含非法路径：${entry.name}" }
                    ByteArrayOutputStream()
                }
                // 所有条目（含目录条目）都在总字节预算内读取，防止恶意目录条目携带大体积压缩数据在 closeEntry() 绕过上限。
                while (true) {
                    val n = zis.read(buffer)
                    if (n <= 0) break
                    totalBytes += n
                    require(totalBytes <= maxTotalBytes) { "压缩包解压总大小超过上限：$maxTotalBytes 字节" }
                    entryOut?.write(buffer, 0, n)
                }
                if (entryOut != null) {
                    out[entry.name] = entryOut.toString(Charsets.UTF_8.name())
                }
                zis.closeEntry()
            }
        }
        return out
    }

    /** 一份待导入档案 → 档案字节映射。 */
    fun readArchive(path: File): Map<String, String>? = runCatching {
        if (path.isDirectory) AppArchiveHost.readDirectory(path) else unzipArchive(path.readBytes())
    }.getOrNull()

    /** 端内 → 完整档案字节映射（导出动作的核心；只读端内，不写任何 store / Room 数据）。 */
    suspend fun exportArchive(context: Context): Map<String, String> {
        val db = AppDatabase.getInstance(context)
        val accounts = AppArchiveHost.accountsFrom(AccountStore().list())
        return AppArchiveHost.buildArchive(
            db = db,
            backend = archiveStoreBackend(),
            filesBackend = archiveFileBackend(),
            accounts = accounts,
            appVersion = appVersionText(),
        )
    }

    /**
     * 导出时同时落的那一份**目录副本**（B-15）：固定落 `<filesDir>/archive_export/`。
     *
     * SAF 的 `CreateDocument` 一次只能选一个**文件**（选整棵目录要另一套 `OpenDocumentTree` 与
     * 树形 Uri 权限，本仓库没有那套依赖），所以“也能给出一棵目录”这件事只能落在端内自己的目录里：
     * 用户用数据线 / 文件管理器把整个 `archive_export/` 拷走，它就是一份合法的目录形态档案
     * （[AppArchiveHost.readDirectory] 能读、桌面端也认）。
     *
     * 每次导出**先清空**：否则上一份导出里才有的条目（比如那时还有的课程）会混进这一份里，
     * 而拿到它的人无从分辨哪一条是新的。
     */
    fun exportToDirectory(context: Context, archive: Map<String, String>): File {
        val root = AppArchiveHost.exportRoot(context)
        runCatching { root.deleteRecursively() }
        AppArchiveHost.writeToDirectory(archive, root)
        return root
    }

    /**
     * 把 zip 字节写进 SAF 选中的目标文档，并**同时**落一份目录副本（B-15）。
     *
     * 顺序有意如此：先落目录、再写 SAF。zip 那一步失败（用户选的 Uri 写不了、U 盘掉了）时，
     * 目录副本已经在了 —— “导出了但没落地”这种空手而归少一种。返回目录副本的根（给提示文案用）。
     */
    fun writeExportToUri(context: Context, uri: Uri, archive: Map<String, String>): File {
        val dir = exportToDirectory(context, archive)
        val bytes = zipArchive(archive)
        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
            ?: throw IllegalStateException("无法打开导出目标：$uri")
        return dir
    }

    /**
     * SAF 导入通道：把选中的文档复制进预览目录（[AppArchiveHost.previewRoot]），只用来算差异、弹窗。
     * 先清掉上一份预览；启动时绝不会导入这个目录里的东西。
     */
    fun copyImportToPreview(context: Context, uri: Uri): File? {
        val preview = AppArchiveHost.previewRoot(context)
        runCatching { preview.deleteRecursively() }
        preview.mkdirs()
        val rawName = documentName(context, uri)
        val name = if (rawName != null && ArchivePaths.isSafeSegment(rawName)) rawName else "archive.zip"
        val previewCanonical = preview.canonicalFile
        val target = File(previewCanonical, name).canonicalFile
        if (!target.toPath().startsWith(previewCanonical.toPath()) || target.toPath() == previewCanonical.toPath()) {
            return null
        }
        context.contentResolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        } ?: return null
        return target
    }

    /** 预览用完（导入了、取消了）：删掉那份副本。 */
    fun discardPreview(context: Context) {
        runCatching { AppArchiveHost.previewRoot(context).deleteRecursively() }
    }

    /**
     * 启动时的导入（`XjtuApp.attachBaseContext` 里调用，顺序在 `DataCache.clearIfPackageChanged` 之后）。
     *
     * 只认迁移队列 `filesDir/archive/`：逐份按默认档导入，处理完的挪进 `processed/`、失败的挪进 `failed/`——
     * 下次启动不再重读、重解压，坏的那份也不会挡住后面的。预览目录和旧版本的暂存目录只清理、不导入：
     * 那里是用户还没点确认的档案。平时队列是空的，这里只是列一下目录。
     */
    fun maybeImportPendingArchive(context: Context): List<ArchiveImportOutcome> {
        runCatching { AppArchiveHost.previewRoot(context).deleteRecursively() }
        runCatching { AppArchiveHost.legacyStagingRoot(context).deleteRecursively() }
        val queue = AppArchiveHost.archiveRoot(context)
        val ledger = AppArchiveHost.importedLedger(context)
        return pendingArchiveCandidates(listOf(queue)).map { archive ->
            val outcome = readArchive(archive)?.let { entries ->
                AppArchiveImport.run(archive, entries, ledger) { manifest ->
                    AppArchiveImportTarget.of(context, archiveAccountIds = manifest.accounts.map { it.accountId })
                }
            } ?: ArchiveImportOutcome.Failed("读不出来：${archive.name}")
            retire(queue, archive, if (outcome is ArchiveImportOutcome.Failed) AppArchiveHost.FAILED_DIR else AppArchiveHost.PROCESSED_DIR)
            log(outcome)
        }
    }

    /** 把处理过的一份档案挪出队列（队列根本身就是一份目录档案时，把它的内容挪走）。 */
    internal fun retire(queue: File, archive: File, into: String) {
        val dest = File(queue, into).apply { mkdirs() }
        runCatching {
            if (archive.canonicalFile == queue.canonicalFile) {
                val box = File(dest, "archive-${System.currentTimeMillis()}").apply { mkdirs() }
                queue.listFiles()?.filter { it.name != AppArchiveHost.PROCESSED_DIR && it.name != AppArchiveHost.FAILED_DIR }
                    ?.forEach { it.renameTo(File(box, it.name)) }
            } else {
                var target = File(dest, archive.name)
                if (target.exists()) target = File(dest, "${System.currentTimeMillis()}-${archive.name}")
                archive.renameTo(target)
                AppArchiveImport.markerFileFor(archive).takeIf { it.exists() }?.delete()
            }
        }.onFailure { Log.w(TAG, "没能把 ${archive.name} 挪出导入队列：${it.message}") }
    }

    /** 设置页那份导入的第一步：读出预览副本算差异，**端内一个字节不动**。 */
    fun planImport(context: Context, archive: File, mode: ArchiveImportMode): AppArchivePlanOutcome {
        val entries = readArchive(archive)
            ?: return AppArchivePlanOutcome.Failed("读不出来：${archive.name}")
        return AppArchiveImport.plan(archive, entries, mode, AppArchiveHost.importedLedger(context)) { manifest ->
            AppArchiveImportTarget.of(context, archiveAccountIds = manifest.accounts.map { it.accountId })
        }
    }

    /** 第二步：用户确认之后才落地。 */
    fun finishImport(planned: AppArchivePlanOutcome.Planned): ArchiveImportOutcome =
        log(AppArchiveImport.apply(planned))

    private fun log(outcome: ArchiveImportOutcome): ArchiveImportOutcome {
        when (outcome) {
            is ArchiveImportOutcome.Imported -> Log.i(TAG, "导入 ${outcome.archive.name}：${ArchiveImportPrompt.resultMessage(outcome.result)}")
            is ArchiveImportOutcome.AlreadyImported -> Log.i(TAG, "${outcome.archive.name} 已经导过，跳过")
            is ArchiveImportOutcome.Failed -> Log.w(TAG, "导入失败：${outcome.reason}")
        }
        return outcome
    }

    /** 根目录列表里待导入的档案：根本身是目录档案、或根下的 zip、或根下带 manifest 的子目录（处理过的不算）。 */
    fun pendingArchiveCandidates(roots: List<File>): List<File> = roots.flatMap { root ->
        when {
            !root.isDirectory -> emptyList()
            File(root, "manifest.json").isFile -> listOf(root)
            else -> {
                val zips = root.listFiles { f -> f.isFile && f.name.endsWith(".zip") }
                    ?.sortedBy { it.name }
                    ?: emptyList()
                zips.ifEmpty {
                    root.listFiles { f ->
                        f.isDirectory && f.name != AppArchiveHost.PROCESSED_DIR && f.name != AppArchiveHost.FAILED_DIR &&
                            File(f, "manifest.json").isFile
                    }?.sortedBy { it.name } ?: emptyList()
                }
            }
        }
    }

    private fun appVersionText(): String = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"

    private fun documentName(context: Context, uri: Uri): String? {
        if (uri.scheme == "content") {
            val name = runCatching {
                context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            }.getOrNull()
            if (!name.isNullOrBlank()) return name
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }
}
