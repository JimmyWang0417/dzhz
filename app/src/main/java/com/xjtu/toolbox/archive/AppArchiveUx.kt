package com.xjtu.toolbox.archive

import android.content.Context
import android.net.Uri
import com.xjtu.toolbox.BuildConfig
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.archive.remote.RemoteBackupChannel
import com.xjtu.toolbox.archive.remote.RemoteBackupHost
import com.xjtu.toolbox.archive.remote.WebDavBackupChannel
import com.xjtu.toolbox.archive.remote.WebDavSyncStore
import com.xjtu.toolbox.data.AppDatabase
import com.xjtu.toolbox.data.readSessionIndex
import com.xjtu.toolbox.data.recordPreferenceNames
import com.xjtu.toolbox.data.recordPreferences
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.secureKeyValueStore
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** `:app` 侧的导入/导出入口与通道：SAF 通道 + 导出动作 + 一次性导入触发点 + WebDAV 远端宿主。 */
object AppArchiveUx {
    private const val TAG = "AppArchive"

    /** SAF 导出/导入的 MIME：zip 是档案的运输形态。 */
    const val ARCHIVE_MIME = "application/zip"

    /** 一份待导入档案 → 档案文本映射（保留给既有调用/单测）。 */
    fun readArchive(path: File): Map<String, String>? = runCatching {
        if (path.isDirectory) ArchiveIo.readDirectory(path) else ArchiveIo.unzip(path.readBytes())
    }.getOrNull()

    /** 一份待导入档案 → 二进制档案映射（支持自定义头像等二进制条目）。 */
    fun readArchiveBytes(path: File): Map<String, ByteArray>? = runCatching {
        if (path.isDirectory) ArchiveIo.readDirectoryBytes(path) else ArchiveIo.unzipBytes(path.readBytes())
    }.getOrNull()

    /** 已迁移的数据可能没有对应的 XML。导入预览与导出共用同一份旧格式投影。 */
    internal fun stores(context: Context) = AndroidPrefsBackend(
        prefsOf = { name -> recordPreferences(context, name) },
        namesOf = { (archiveStoreBackend().storeNames() + recordPreferenceNames()).distinct() },
    )

    /** 端内 → 完整档案字节映射（导出动作的核心；只读端内，不写任何 store / Room 数据）。 */
    suspend fun exportArchive(context: Context): Map<String, String> {
        val db = AppDatabase.getInstance(context)
        val accounts = AppArchiveHost.accountsFrom(AccountStore().list())
        return AppArchiveHost.buildArchive(
            db = db,
            backend = stores(context),
            filesBackend = AndroidFileBackend(context.filesDir, context.cacheDir, ::readSessionIndex),
            accounts = accounts,
            appVersion = appVersionText(),
        )
    }

    /** 端内 → 二进制档案映射（含自定义头像，默认 `includeCredentials = false`）。 */
    suspend fun exportArchiveBinary(context: Context): Map<String, ByteArray> {
        val db = AppDatabase.getInstance(context)
        val accounts = AppArchiveHost.accountsFrom(AccountStore().list())
        return AppArchiveHost.buildArchiveBinary(
            context = context,
            db = db,
            backend = stores(context),
            filesBackend = AndroidFileBackend(context.filesDir, context.cacheDir, ::readSessionIndex),
            accounts = accounts,
            appVersion = appVersionText(),
            options = ExportOptions(includeCredentials = false),
        )
    }

    /** 端内 → zip 压缩字节（走 [AppArchiveHost.exportBinary]，默认不含凭据）。 */
    suspend fun exportArchiveZipBytes(context: Context): ByteArray =
        ArchiveIo.zipBytes(exportArchiveBinary(context))

    /** 导出时同时落 `<filesDir>/archive_export/` 目录副本（B-15），每次先清空再写。 */
    fun exportToDirectory(context: Context, archive: Map<String, String>): File =
        exportToDirectoryBytes(context, archive.mapValues { it.value.toByteArray(Charsets.UTF_8) })

    /** 二进制目录副本导出：调用 [ArchiveIo.writeDirectoryBytes]。 */
    fun exportToDirectoryBytes(context: Context, archive: Map<String, ByteArray>): File {
        val root = AppArchiveHost.exportRoot(context)
        runCatching { root.deleteRecursively() }
        ArchiveIo.writeDirectoryBytes(root, archive)
        return root
    }

    /** 先落目录副本再写 SAF 目标文档（兼容文本调用）。 */
    fun writeExportToUri(context: Context, uri: Uri, archive: Map<String, String>): File =
        writeExportBytesToUri(context, uri, archive.mapValues { it.value.toByteArray(Charsets.UTF_8) })

    /** 先落目录副本（[ArchiveIo.writeDirectoryBytes]），再以 [ArchiveIo.zipBytes] 写入 SAF 目标文档。 */
    fun writeExportBytesToUri(context: Context, uri: Uri, archive: Map<String, ByteArray>): File {
        val dir = exportToDirectoryBytes(context, archive)
        val bytes = ArchiveIo.zipBytes(archive)
        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
            ?: throw IllegalStateException("无法打开导出目标：$uri")
        return dir
    }

    /** 构建 Android 端 WebDAV 远端备份宿主。 */
    fun createAndroidRemoteBackupHost(
        context: Context,
        allowCredentials: Boolean = true,
    ): RemoteBackupHost {
        val appContext = context.applicationContext
        val syncStore = WebDavSyncStore(
            configStore = keyValueStore(ArchiveRegistry.WEBDAV_SYNC_STORE),
            credentialStore = secureKeyValueStore(ArchiveRegistry.WEBDAV_CREDENTIALS_STORE),
        )
        val backupChannel = WebDavBackupChannel(syncStore)
        return object : RemoteBackupHost {
            @Volatile
            private var lastAccountIds: List<String> = emptyList()

            override val store: WebDavSyncStore = syncStore
            override val channel: RemoteBackupChannel = backupChannel
            override val platformNotice: String =
                "Android 默认仅允许 HTTPS 连接（系统网络安全配置会拦截非白名单明文 HTTP）。"
            override val persistCredentialsSupported: Boolean = true

            override suspend fun exportArchiveZip(): Result<ByteArray> = withContext(Dispatchers.IO) {
                try {
                    Result.success(exportArchiveZipBytes(appContext))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Result.failure(e)
                }
            }

            override suspend fun planRemoteZip(zipBytes: ByteArray, mode: ArchiveImportMode): ArchivePlanOutcome =
                withContext(Dispatchers.IO) {
                    val (outcome, accountIds) = AppArchiveImport.planZipBytesWithAccounts(
                        appContext,
                        zipBytes,
                        mode,
                        allowCredentials = allowCredentials,
                    )
                    lastAccountIds = if (outcome is ArchivePlanOutcome.Ok) accountIds else emptyList()
                    outcome
                }

            override suspend fun applyRemotePlan(plan: ArchiveImportPlan): ImportResult =
                withContext(Dispatchers.IO) {
                    AppArchiveImport.applyPlan(appContext, plan, lastAccountIds)
                }

            override fun discardRemotePreview() {
                lastAccountIds = emptyList()
            }
        }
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
            val outcome = readArchiveBytes(archive)?.let { entries ->
                AppArchiveImport.runBytes(archive, entries, ledger) { manifest ->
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

    /** 设置页导入第一步：读出预览副本算差异，**端内一个字节不动**。 */
    fun planImport(
        context: Context,
        archive: File,
        mode: ArchiveImportMode,
        allowCredentials: Boolean = true,
    ): AppArchivePlanOutcome {
        val entries = readArchiveBytes(archive)
            ?: return AppArchivePlanOutcome.Failed("读不出来：${archive.name}")
        return AppArchiveImport.planBytes(
            archive = archive,
            entries = entries,
            mode = mode,
            ledger = AppArchiveHost.importedLedger(context),
            targetOf = { manifest ->
                AppArchiveImportTarget.of(context, archiveAccountIds = manifest.accounts.map { it.accountId })
            },
            allowCredentials = allowCredentials,
        )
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
