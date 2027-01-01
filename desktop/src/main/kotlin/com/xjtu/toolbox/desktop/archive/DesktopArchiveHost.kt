package com.xjtu.toolbox.desktop.archive

import com.xjtu.toolbox.archive.ArchiveIo
import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.archive.ArchiveAccount
import com.xjtu.toolbox.archive.StoreSnapshot
import com.xjtu.toolbox.archive.ArchiveInspection
import com.xjtu.toolbox.archive.ArchiveFile
import com.xjtu.toolbox.archive.ArchiveNames
import com.xjtu.toolbox.archive.ArchiveScoreReport
import com.xjtu.toolbox.archive.ArchiveStoreBackend
import com.xjtu.toolbox.archive.ArchiveFileBackend
import com.xjtu.toolbox.archive.ArchiveImportMode
import com.xjtu.toolbox.archive.ArchiveImportPlan
import com.xjtu.toolbox.archive.ArchivePlanOutcome
import com.xjtu.toolbox.archive.ArchiveRegistry
import com.xjtu.toolbox.archive.ArchiveRegistry.DeviceFormFactor
import com.xjtu.toolbox.archive.ArchiveImportTarget
import com.xjtu.toolbox.archive.ArchiveBinaryFile
import com.xjtu.toolbox.archive.ExportOptions
import com.xjtu.toolbox.archive.ImportResult
import com.xjtu.toolbox.archive.RowsUndo
import com.xjtu.toolbox.archive.StoreArchive
import com.xjtu.toolbox.archive.StoreValue
import com.xjtu.toolbox.archive.archiveSourceOf
import com.xjtu.toolbox.archive.archiveDataRoot
import com.xjtu.toolbox.archive.archiveFileBackend
import com.xjtu.toolbox.archive.archiveStoreBackend
import com.xjtu.toolbox.archive.remote.RemoteBackupChannel
import com.xjtu.toolbox.archive.remote.RemoteBackupHost
import com.xjtu.toolbox.archive.remote.WebDavBackupChannel
import com.xjtu.toolbox.archive.remote.WebDavSyncStore
import com.xjtu.toolbox.archive.ArchiveSyncZipCodec
import com.xjtu.toolbox.archive.FileSyncBaselineStorage
import com.xjtu.toolbox.archive.FileSyncRollbackStorage
import com.xjtu.toolbox.archive.sync.SyncOptions
import com.xjtu.toolbox.archive.sync.SyncOutcome
import com.xjtu.toolbox.archive.sync.SyncSnapshotProvider
import com.xjtu.toolbox.archive.sync.SyncSourceSnapshot
import com.xjtu.toolbox.archive.sync.UnifiedSyncEngine
import com.xjtu.toolbox.archive.sync.WebDavSyncTransport
import com.xjtu.toolbox.core.net.webdav.WebDavClient
import com.xjtu.toolbox.desktop.DesktopBuildConfig
import com.xjtu.toolbox.desktop.DesktopScheduleHost
import com.xjtu.toolbox.desktop.l10n.DesktopStrings
import com.xjtu.toolbox.desktop.accountScopedStoreName
import com.xjtu.toolbox.desktop.jiaocai1.DesktopJiaocai1ShelfStore
import com.xjtu.toolbox.desktop.media.DesktopDownloadTaskStore
import com.xjtu.toolbox.platform.AnonymousId
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.StoreWriteGate
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.keyValueStoreRoot
import com.xjtu.toolbox.platform.secureKeyValueStore
import com.xjtu.toolbox.ui.PrivateThings
import java.io.File
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/** 桌面端的档案宿主装配：数据根扫描 + 一次性导入的闸门 + 导出到目录/zip。 */
object DesktopArchiveHost {

    /** 数据根下的档案落地目录（目录即档案本体）。 */
    const val ARCHIVE_DIR = "archive"

    /** 目录形态旁边的运输形态：`archive.zip`。 */
    const val ARCHIVE_ZIP_NAME = "archive.zip"

    /**
     * 本机导出放在 `<数据根>/export/` 下，**不在**待导入扫描的位置（数据根下的 `archive/` 与 `*.zip`）：
     * 放在扫描位置的话，自己导出的那份会挡住手机拷来的存档，还会在下次启动被自己导回来（#1014）。
     */
    const val EXPORT_DIR = "export"

    private const val TAG = "DesktopArchive"
    private const val BASELINE_FILE = "sync_baseline.json"
    private const val PIN_TTL_MS = 120_000L
    private const val ROLLBACK_PATH = "sync_rollback/patches.json"

    @Volatile
    private var cachedSyncEngine: UnifiedSyncEngine? = null

    /** 两个匿名档：未登录 / 登出中间态在档案里也占目录。 */
    private val ANONYMOUS_SUFFIXES = listOf("default", "_")

    /**
     * 桌面 `files/` 层里要扫的族（B-9）：会话记录 + 课表缓存族。
     * 三族行数组与成绩缓存族是另外两条路（[readRowFiles] / [readScoreFiles]），不在这里。
     */
    private val FILES_PREFIXES = listOf("agent_sessions", "schedule")

    /** 以文件为规范表示的两族（成绩缓存 / 课表缓存）：端内那份店不进 `stores/`（理由见 [exportArchive]）。 */
    private val FILE_FAMILY_STORES = setOf(ArchiveScoreReport.KEY, DesktopScheduleHost.SCHEDULE_CACHE_STORE)

    /** `createdBy`：`desktop-linux` / `desktop-windows` / `desktop-macos`。 */
    val createdBy: String
        get() {
            val os = (System.getProperty("os.name") ?: "").lowercase()
            return when {
                os.contains("win") -> "desktop-windows"
                os.startsWith("mac") -> "desktop-macos"
                else -> "desktop-linux"
            }
        }

    /** `appVersion`：与 `DesktopSettingsHost.versionText` 同一个字面（桌面包的版本 + `(desktop)`）。 */
    val appVersion: String get() = "v${DesktopBuildConfig.VERSION_NAME} (desktop)"

    /** 数据根（`archiveDataRoot()`；jvm 上恒非 null）。 */
    fun dataRoot(): File = File(archiveDataRoot() ?: error("这一端没有数据根")) // l10n-ignore

    /** 本机导出的目录形态：`<数据根>/export/archive/`。 */
    fun archiveRoot(): File = File(File(dataRoot(), EXPORT_DIR), ARCHIVE_DIR)

    /** 本机导出的运输形态：`<数据根>/export/archive.zip`。 */
    fun archiveZip(): File = File(File(dataRoot(), EXPORT_DIR), ARCHIVE_ZIP_NAME)

    // ── 装配（只读端内） ────────────────────────────────────────────────────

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

    /**
     * 读端内 `files` 那一层（缝 B）：`agent_sessions<suffix>/` 与课表缓存族 `schedule/` 下的 ` *.json`
     * （B-9，桌面那一族的真身是键值店，`JvmFileBackend` 直接读 `schedule_cache<suffix>.properties`）；
     * 三族行数组见 [readRowFiles]，成绩缓存族见 [readScoreFiles]。
     */
    fun readFiles(backend: ArchiveFileBackend?, suffixes: List<String>, includeSessions: Boolean = true): List<ArchiveFile> {
        val fb = backend ?: return emptyList()
        val prefixes = if (includeSessions) FILES_PREFIXES else FILES_PREFIXES - "agent_sessions"
        return suffixes.flatMap { suffix ->
            prefixes.flatMap { prefix ->
                fb.list(suffix, prefix).mapNotNull { rel ->
                    fb.read(suffix, rel)?.let { ArchiveFile(suffix, rel, it) }
                }
            }
        }
    }

    /** 纯组装：已投影的 stores + files + accounts → [StoreArchive.export] 的档案字节映射。 */
    fun buildArchive(
        accounts: List<ArchiveAccount>,
        stores: List<StoreSnapshot>,
        files: List<ArchiveFile>,
        now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    ): Map<String, String> =
        StoreArchive.export(accounts, createdBy, appVersion, stores, files, ExportOptions(now = now))

    /**
     * 端内 → 完整档案字节映射（导出动作；只读端内，不写任何 store / 文件）。
     *
     * 「成绩缓存」与「课表缓存」两族：这两族端内都是键值店、档案里都是 `files/` 下的文件
     * （`schedule/score_report.json`、`schedule/<key>.json`）⇒ **单一表示**：这两族的店**不进 `stores/`**
     * （否则同一份缓存会在档案里出现两遍，Android 那边还会把 `schedule_cache` 当 prefs 店落下来）。
     * 族名按 base 认，用的就是 [StoreArchive.export] 自己的拆分口径（[ArchiveNames.split]）。
     *
     * 代价（如实记一笔）：文件层没有逐键 `at`，课表缓存族在档案里的年龄就只剩「导入时刻」
     * （见 [DesktopArchiveImport]）—— 这一族是 `rebuildable` 缓存，年龄丢了只是「重拉一次」，不丢用户数据。
     */
    fun exportArchive(
        now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
        storeOf: (String) -> KeyValueStore = { secureKeyValueStore(it) },
        accountId: String? = AccountContext.activeAccountId,
    ): Map<String, String> {
        val snapshot = collectExportSnapshot(now, storeOf, accountId)
        return buildArchive(
            accounts = snapshot.accounts,
            stores = snapshot.stores,
            files = snapshot.files,
            now = now,
        )
    }

    /** 端内 → 二进制档案映射（复用 [StoreArchive.exportBinary]，默认 `includeCredentials = false`）。 */
    fun exportArchiveBinary(
        now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
        storeOf: (String) -> KeyValueStore = { secureKeyValueStore(it) },
        accountId: String? = AccountContext.activeAccountId,
        options: ExportOptions = ExportOptions(includeCredentials = false, now = now),
    ): Map<String, ByteArray> {
        val snapshot = collectExportSnapshot(options.now, storeOf, accountId)
        return StoreArchive.exportBinary(
            accounts = snapshot.accounts,
            createdBy = createdBy,
            appVersion = appVersion,
            stores = snapshot.stores,
            files = snapshot.files,
            binaryFiles = emptyList(),
            options = options,
        )
    }

    /** 端内 → zip 压缩字节（默认不含凭据、`webdav_credentials` 与 `webdav_sync`）。 */
    fun exportArchiveZipBytes(
        now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
        storeOf: (String) -> KeyValueStore = { secureKeyValueStore(it) },
        accountId: String? = AccountContext.activeAccountId,
    ): ByteArray = ArchiveIo.zipBytes(
        exportArchiveBinary(now = now, storeOf = storeOf, accountId = accountId),
    )

    /** 创建与非导出配置仓/加密凭据仓绑定的桌面 [WebDavSyncStore]。 */
    internal fun createDesktopSyncStore(): WebDavSyncStore = WebDavSyncStore(
        configStore = keyValueStore(ArchiveRegistry.WEBDAV_SYNC_STORE),
        credentialStore = secureKeyValueStore(ArchiveRegistry.WEBDAV_CREDENTIALS_STORE),
    )

    /** 进程内共享的桌面统一同步引擎，保证后台服务与手动操作共用同一把 Mutex。 */
    internal fun sharedDesktopSyncEngine(syncStore: WebDavSyncStore = createDesktopSyncStore()): UnifiedSyncEngine {
        cachedSyncEngine?.let { return it }
        return synchronized(this) {
            cachedSyncEngine ?: createDesktopSyncEngine(syncStore).also { cachedSyncEngine = it }
        }
    }

    /**
     * 删账号、用备份替换本机之后调用：忘掉上次同步时的样子，下次按两边都保留来合并。
     * 不清的话，本机少掉的内容会被当成用户删除，从云端和其他设备上一起删掉。
     */
    internal fun forgetSyncBaseline() {
        val file = File(dataRoot(), BASELINE_FILE)
        check(!file.exists() || file.delete()) { "同步记录没删干净" } // l10n-ignore
    }

    /** 构建桌面端 [UnifiedSyncEngine]；`onOutcome` 不记账，避免与 `performSyncNow` 重复。 */
    fun createDesktopSyncEngine(syncStore: WebDavSyncStore): UnifiedSyncEngine {
        val root = dataRoot()
        return UnifiedSyncEngine(
            formFactor = DeviceFormFactor.DESKTOP_WEB,
            deviceId = AnonymousId.get(),
            transport = WebDavSyncTransport(WebDavClient()),
            loadConfig = { syncStore.toWebDavConfig() },
            loadOptions = { syncStore.loadAutoSyncState().options },
            provider = desktopSnapshotProvider(),
            zipCodec = ArchiveSyncZipCodec,
            baselineStorage = FileSyncBaselineStorage(File(root, BASELINE_FILE)) { StoreWriteGate.allowsWrites },
            rollbackStorage = FileSyncRollbackStorage(File(root, ROLLBACK_PATH)) { StoreWriteGate.allowsWrites },
            // 同步直接改存储，隐藏开关要重读
            onOutcome = { if (it is SyncOutcome.Synced && it.changedLocal) PrivateThings.reload() },
        )
    }

    /** 构建桌面端 WebDAV 远端备份宿主。 */
    fun createDesktopRemoteBackupHost(allowCredentials: Boolean = true): RemoteBackupHost {
        val syncStore = createDesktopSyncStore()
        val backupChannel = WebDavBackupChannel(syncStore)
        val engine = sharedDesktopSyncEngine(syncStore)
        return object : RemoteBackupHost {
            override val store: WebDavSyncStore = syncStore
            override val channel: RemoteBackupChannel = backupChannel
            override val platformNotice: String? = null
            override val persistCredentialsSupported: Boolean = true
            override val syncEngine: UnifiedSyncEngine = engine
            override val formFactor: DeviceFormFactor = DeviceFormFactor.DESKTOP_WEB
            override val supportsWifiOnlyConstraint: Boolean = false

            override suspend fun exportArchiveZip(): Result<ByteArray> = withContext(Dispatchers.IO) {
                try {
                    Result.success(exportArchiveZipBytes())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Result.failure(e)
                }
            }

            override suspend fun planRemoteZip(zipBytes: ByteArray, mode: ArchiveImportMode): ArchivePlanOutcome =
                withContext(Dispatchers.IO) {
                    DesktopArchiveImport.planZipBytes(zipBytes, mode, allowCredentials = allowCredentials)
                }

            override suspend fun applyRemotePlan(plan: ArchiveImportPlan): ImportResult =
                withContext(Dispatchers.IO) {
                    if (plan.mode == ArchiveImportMode.MIRROR) forgetSyncBaseline()
                    DesktopArchiveImport.applyPlan(plan)
                        .also { if (it is ImportResult.Ok && it.changedLocal) PrivateThings.reload() }
                }

            override fun onAutoSyncConfigChanged(options: SyncOptions) {
                DesktopAutoSyncService.refreshActive()
            }

            override fun onUserLocalDataChanged() {
                PrivateThings.reload()
                DesktopAutoSyncService.markDirtyActive()
            }
        }
    }

    internal fun desktopSnapshotProvider(
        collect: (String?, Boolean) -> SyncSourceSnapshot = { account, sessions ->
            collectExportSnapshot(
                now = { Clock.System.now().toEpochMilliseconds() },
                storeOf = { secureKeyValueStore(it) },
                accountId = account,
                includeSessions = sessions,
            )
        },
    ): SyncSnapshotProvider = object : SyncSnapshotProvider {
        override val createdBy: String = DesktopArchiveHost.createdBy
        override val appVersion: String = DesktopArchiveHost.appVersion
        override val supportsBinaryFiles: Boolean = false

        /** [collectExportSnapshot] 不读的那几份：成绩和课表缓存走文件，没有账号后缀的书架和下载记录归属不明。 */
        override fun acceptsStore(base: String, suffix: String): Boolean = when (base) {
            in FILE_FAMILY_STORES -> false
            DesktopDownloadTaskStore.STORE_NAME, DesktopJiaocai1ShelfStore.STORE_NAME -> suffix.isNotEmpty()
            else -> true
        }

        /** 本轮同步在取快照时钉住的账号；回写目标绑定它，落地前再核对（切号 / 删号 ⇒ 中止）。 */
        @Volatile private var pinnedAccountId: String? = null
        @Volatile private var pinnedAtMs: Long = 0L

        override fun snapshot(includeSessions: Boolean): SyncSourceSnapshot {
            val account = AccountContext.activeAccountId
            val result = collect(account, includeSessions)
            check(account == AccountContext.activeAccountId) { "采集期间账号已变更，已中止同步" } // l10n-ignore
            pinnedAccountId = account
            pinnedAtMs = System.currentTimeMillis()
            return result
        }

        override fun accounts(): List<ArchiveAccount> = snapshot(includeSessions = true).accounts

        override fun readStores(): List<StoreSnapshot> = snapshot(includeSessions = true).stores

        override fun readFiles(): List<ArchiveFile> = snapshot(includeSessions = true).files

        override fun readBinaryFiles(): List<ArchiveBinaryFile> = emptyList()

        override fun importTarget(): ArchiveImportTarget {
            // 钉住只对刚取过快照的这一轮同步有效；撤销 / 单独预览等没有快照的调用按当下账号绑定。
            val pinned = if (System.currentTimeMillis() - pinnedAtMs <= PIN_TTL_MS) pinnedAccountId else AccountContext.activeAccountId
            val delegate = DesktopArchiveImportTarget(boundAccountId = pinned?.takeIf { it.isNotBlank() })
            return if (StoreWriteGate.allowsWrites) {
                SyncSuppressedArchiveImportTarget(AccountPinnedArchiveImportTarget(delegate, pinned) { AccountContext.activeAccountId })
            } else {
                ReadOnlyArchiveImportTarget(delegate)
            }
        }
    }

    /** 每次写入前核对当前账号仍是快照时钉住的那个；切号 / 删号后不再往别的账号分区落数据。 */
    internal class AccountPinnedArchiveImportTarget(
        private val delegate: ArchiveImportTarget,
        private val pinned: String?,
        private val currentAccount: () -> String?,
    ) : ArchiveImportTarget by delegate {
        private fun check() {
            val now = currentAccount()?.takeIf { it.isNotBlank() }
            if (now != pinned?.takeIf { it.isNotBlank() }) error("账号已变更，已中止本次同步写回") // l10n-ignore
        }
        /** 引擎在发布前复查分区：取当前账号（而不是钉住的），切号才会被发现。 */
        override fun rowAccountPartition(): String? = currentAccount().orEmpty()
        override fun putKey(rawName: String, key: String, value: StoreValue, at: Long?) { check(); delegate.putKey(rawName, key, value, at) }
        override fun putFile(suffix: String, relPath: String, content: String) { check(); delegate.putFile(suffix, relPath, content) }
        override fun putBinaryFile(suffix: String, relPath: String, bytes: ByteArray) { check(); delegate.putBinaryFile(suffix, relPath, bytes) }
        override fun applyRowFile(suffix: String, relPath: String, content: String): Boolean { check(); return delegate.applyRowFile(suffix, relPath, content) }
        override fun deleteRowFile(suffix: String, relPath: String): Boolean { check(); return delegate.deleteRowFile(suffix, relPath) }
        override fun removeKey(rawName: String, key: String): Boolean { check(); return delegate.removeKey(rawName, key) }
        override fun removeFile(suffix: String, relPath: String): Boolean { check(); return delegate.removeFile(suffix, relPath) }
        override fun writeRows(relPath: String, add: List<JsonObject>, replace: List<JsonObject>): RowsUndo { check(); return delegate.writeRows(relPath, add, replace) }
        override fun undoRows(relPath: String, undo: RowsUndo): Boolean { check(); return delegate.undoRows(relPath, undo) }
    }

    private class ReadOnlyArchiveImportTarget(private val delegate: ArchiveImportTarget) : ArchiveImportTarget {
        override fun readStore(rawName: String): StoreSnapshot? = delegate.readStore(rawName)
        override fun readFile(suffix: String, relPath: String): String? = delegate.readFile(suffix, relPath)
        override fun binaryFileRelPath(relPath: String): String? = delegate.binaryFileRelPath(relPath)
        override fun readBinaryFile(suffix: String, relPath: String): ByteArray? = delegate.readBinaryFile(suffix, relPath)
        override fun fileRelPath(suffix: String, accountId: String?, relPath: String): String? =
            delegate.fileRelPath(suffix, accountId, relPath)
        override fun fileContent(suffix: String, accountId: String?, relPath: String, content: String): String? =
            delegate.fileContent(suffix, accountId, relPath, content)
        override fun listFiles(suffix: String, family: String): List<String> = delegate.listFiles(suffix, family)
        override fun supportsRowFamily(relPath: String): Boolean = delegate.supportsRowFamily(relPath)
        override fun rowAccountPartition(): String? = delegate.rowAccountPartition()
        override fun putKey(rawName: String, key: String, value: StoreValue, at: Long?) =
            error(DesktopStrings.current.archiveReadOnlyForbidden)
        override fun putFile(suffix: String, relPath: String, content: String) =
            error(DesktopStrings.current.archiveReadOnlyForbidden)
        override fun putBinaryFile(suffix: String, relPath: String, bytes: ByteArray) =
            error(DesktopStrings.current.archiveReadOnlyForbidden)
        override fun applyRowFile(suffix: String, relPath: String, content: String): Boolean = false
        override fun deleteRowFile(suffix: String, relPath: String): Boolean = false
        override fun removeKey(rawName: String, key: String): Boolean = false
        override fun removeFile(suffix: String, relPath: String): Boolean = false
        override fun writeRows(relPath: String, add: List<JsonObject>, replace: List<JsonObject>): RowsUndo =
            error(DesktopStrings.current.archiveReadOnlyForbidden)
        override fun undoRows(relPath: String, undo: RowsUndo): Boolean = false
    }

    private fun collectExportSnapshot(
        now: () -> Long,
        storeOf: (String) -> KeyValueStore,
        accountId: String?,
        includeSessions: Boolean = true,
    ): SyncSourceSnapshot {
        val accounts = accountsFrom(AccountStore().list())
        val suffixes = (accounts.map { it.suffix } + ANONYMOUS_SUFFIXES).distinct()
        // 无账号后缀的旧书架、下载记录没有可靠的归属；保留本地文件，但不随普通 store 导出。
        val stores = readStores(archiveStoreBackend()).filterNot {
            it.rawName == DesktopDownloadTaskStore.STORE_NAME || it.rawName == DesktopJiaocai1ShelfStore.STORE_NAME
        }
        val fileFamilyStores = ArchiveNames.split(stores.map { it.rawName }, suffixes)
            .filter { it.base in FILE_FAMILY_STORES }
            .map { it.raw }
            .toSet()
        return SyncSourceSnapshot(
            accounts = accounts,
            stores = stores.filterNot { it.rawName in fileFamilyStores },
            files = readFiles(archiveFileBackend(), suffixes, includeSessions) +
                readRowFiles(storeOf, accountId, accounts.map { it.accountId }) +
                readScoreFiles(accounts.map { it.accountId }, now = now),
        )
    }

    /** 三族行数组（桌面上是键值店），写成与 Android 同形的行数组；没有行的族不写。 */
    fun readRowFiles(
        storeOf: (String) -> KeyValueStore = { secureKeyValueStore(it) },
        accountId: String? = AccountContext.activeAccountId,
        accountIds: List<String> = emptyList(),
    ): List<ArchiveFile> = DesktopArchiveRows.filesOf(storeOf, accountId, accountIds)

    /**
     * 「成绩缓存」那一族：端内是键值店 `score_report<账号后缀>` 的 `score_report_<学号>`
     * （报表页并入成绩查询后已无写入方，这里只搬旧数据），档案里是**文件** `schedule/score_report.json`，值是 `{"at":<ms>,"grades":[…]}`，
     * 名字里不带学号（账号维度由 `accounts/<suffix>/` 承担）。
     *
     * 读不到这一族的缓存 ⇒ 不出这一条。旧端内形状（裸数组）用那份 properties 的 mtime 补 `at`；
     * 连 mtime 也没有 ⇒ 用导出时刻。转不动的那份跳过（导出不报错）。
     */
    fun readScoreFiles(
        accountIds: List<String>,
        now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
        storeOf: (String) -> KeyValueStore = { keyValueStore(it) },
    ): List<ArchiveFile> = accountIds.mapNotNull { id ->
        val rawName = accountScopedStoreName(ArchiveScoreReport.KEY, id)
        val key = ArchiveScoreReport.desktopKey(id)
        val legacyName = ArchiveScoreReport.KEY
        val raw = runCatching { storeOf(rawName).getString(key) }.getOrNull()
            ?: runCatching { storeOf(legacyName).getString(key) }.getOrNull()
            ?: return@mapNotNull null
        val at = scoreStoreMtime(rawName) ?: scoreStoreMtime(legacyName) ?: now()
        ArchiveScoreReport.toCanonical(raw, at)?.let {
            ArchiveFile(ArchiveNames.suffixFor(id), ArchiveScoreReport.CANONICAL_REL, it)
        }
    }

    /** 端内那份店的落盘文件的 mtime（没有这一份 / 取不到 ⇒ null）。 */
    private fun scoreStoreMtime(rawName: String): Long? = runCatching {
        File(keyValueStoreRoot(), "$rawName.properties").takeIf { it.isFile }?.lastModified()
    }.getOrNull()

    /** 导出：目录形态（`<数据根>/export/archive/`，可整拷）+ zip 形态（`<数据根>/export/archive.zip`，给另一台机器 / 给 Android）。 */
    fun exportToDataRoot(now: () -> Long = { Clock.System.now().toEpochMilliseconds() }): ExportOutcome {
        val archive = exportArchive(now)
        val directory = archiveRoot()
        ArchiveIo.writeDirectory(archive, directory)
        val zip = archiveZip()
        ArchiveIo.writeFile(zip, ArchiveIo.zip(archive))
        return ExportOutcome(directory, zip, archive.size, archive.values.sumOf { it.encodeToByteArray().size.toLong() })
    }

    // ── 数据根扫描 + 一次性导入的闸门 ───────────────────────────────

    /** 数据根下的待导入档案：`<数据根>/archive/`（里面真有 `manifest.json` 的目录形态）与数据根下的 `*.zip`。 */
    fun pendingArchives(): List<File> {
        val root = dataRoot()
        val dir = File(root, ARCHIVE_DIR)
        val fromDirectory = if (dir.isDirectory && File(dir, "manifest.json").isFile) listOf(dir) else emptyList()
        val fromZip = root.listFiles()
            ?.filter { it.isFile && it.name.endsWith(DesktopArchiveIo.ZIP_SUFFIX) }
            ?: emptyList()
        // 新拷进来的在前：调用方只取第一份，不能让一份旧目录永远挡在前面（#1014）
        return (fromDirectory + fromZip).sortedWith(compareByDescending<File> { it.lastModified() }.thenBy { it.name })
    }

    /**
     * 第一步：找到待导入档案并**只算差异**（端内零改动，「显式镜像档」）。
     *
     * 设置页拿 [PendingArchivePlan] 弹窗（话术全用 [com.xjtu.toolbox.archive.ArchiveImportPrompt]），
     * 用户选完档位、点了确认之后调 [confirmImport] 落地。与 [maybeImportPendingArchive] 的区别只是多了一步
     * “先看后写”：不弹窗的老路径（`Main.kt` 启动钩子）照旧直接合并。
     */
    fun planPendingArchive(
        mode: ArchiveImportMode = ArchiveImportMode.MERGE,
        allowCredentials: Boolean = true,
    ): PendingArchivePlan? {
        val path = pendingArchives().firstOrNull() ?: return null
        val entries = runCatching { ArchiveIo.read(path) }.getOrElse {
            Log.w(TAG, "待导入档案 ${path.name} 读不出来：${it.message ?: it::class.simpleName}（端内零变化）") // l10n-ignore
            val reason = DesktopStrings.current.archiveReadFailed(it.message ?: it::class.simpleName.orEmpty())
            return PendingArchivePlan(path, ArchiveCheck.Failed(reason), DesktopArchivePlanOutcome.Failed(reason))
        }
        return when (val check = checkArchive(entries)) {
            is ArchiveCheck.Failed -> PendingArchivePlan(path, check, DesktopArchivePlanOutcome.Failed(check.reason))
            is ArchiveCheck.Ok -> PendingArchivePlan(
                path = path,
                check = check,
                plan = DesktopArchiveImport.plan(
                    path,
                    archiveSourceOf(entries),
                    DesktopArchiveImportTarget(),
                    mode,
                    allowCredentials = allowCredentials,
                ),
            )
        }
    }

    /** 第二步：用户确认后才落地（镜像档中途失败已在共享层整体回滚）。 */
    fun confirmImport(planned: DesktopArchivePlanOutcome.Planned): DesktopImportOutcome {
        if (planned.plan.mode == ArchiveImportMode.MIRROR) forgetSyncBaseline()
        return DesktopArchiveImport.apply(planned).also {
            if (it is DesktopImportOutcome.Imported && it.result.changedLocal) PrivateThings.reload()
        }
    }

    /** 导入的触发点（`Main.kt` 启动时调一次，设置页那一行也走它）：有档案才跑，没有就静默返回 `null`。 */
    fun maybeImportPendingArchive(accountId: String? = null): PendingArchive? {
        val path = pendingArchives().firstOrNull() ?: return null
        val entries = runCatching { ArchiveIo.read(path) }.getOrElse {
            Log.w(TAG, "待导入档案 ${path.name} 读不出来：${it.message ?: it::class.simpleName}（端内零变化）") // l10n-ignore
            val reason = DesktopStrings.current.archiveReadFailed(it.message ?: it::class.simpleName.orEmpty())
            return PendingArchive(path, ArchiveCheck.Failed(reason), DesktopImportOutcome.Failed(reason))
        }
        val check = checkArchive(entries)
        val outcome = when (check) {
            is ArchiveCheck.Failed -> {
                Log.w(TAG, "待导入档案 ${path.name} 不可用：${check.reason}（端内零变化）") // l10n-ignore
                DesktopImportOutcome.Failed(check.reason)
            }
            is ArchiveCheck.Ok -> DesktopArchiveImport.run(
                path,
                entries,
                DesktopArchiveImportTarget(boundAccountId = accountId),
            )
        }
        return PendingArchive(path, check, outcome)
    }

    /** 自校验一份档案（纯读） */
    fun checkArchive(path: File): ArchiveCheck {
        val entries = runCatching { ArchiveIo.read(path) }.getOrElse {
            return ArchiveCheck.Failed(DesktopStrings.current.archiveReadFailed(it.message ?: it::class.simpleName.orEmpty()))
        }
        return checkArchive(entries)
    }

    /** 同上，但调用方已经把目录/zip 解好了（[maybeImportPendingArchive] 只读一次档案）。 */
    fun checkArchive(entries: Map<String, String>): ArchiveCheck {
        return when (val inspection = StoreArchive.inspect(archiveSourceOf(entries))) {
            is ArchiveInspection.Failed -> ArchiveCheck.Failed(inspection.reason)
            is ArchiveInspection.Ok -> {
                val root = dataRoot()
                ArchiveCheck.Ok(
                    format = inspection.manifest.format,
                    version = inspection.manifest.version,
                    stores = inspection.stores,
                    files = inspection.files,
                    targets = inspection.stores.mapNotNull { DesktopArchiveIo.dataRootTarget(root, it) },
                )
            }
        }
    }
}

/** 导出动作的结果（目录形态 + zip 形态 + 条目数 + 内容总字节数）。 */
data class ExportOutcome(val directory: File, val zip: File, val entries: Int, val contentBytes: Long)

/** 数据根里发现的一份待导入档案 + 它的自校验结果 + 这一次合并的结论。 */
data class PendingArchive(
    val path: File,
    val check: ArchiveCheck,
    val outcome: DesktopImportOutcome,
)

/** 数据根里发现的一份待导入档案 + 自校验结果 + **只有差异、还没落地**的结论（镜像档）。 */
data class PendingArchivePlan(
    val path: File,
    val check: ArchiveCheck,
    val plan: DesktopArchivePlanOutcome,
)

/** 一份档案的自校验结果。 */
sealed interface ArchiveCheck {

    /** 自校验通过。 */
    data class Ok(
        val format: String,
        val version: Int,
        /** 档案里 `stores/` 那一层的相对路径（码点升序）。 */
        val stores: List<String>,
        /** `files/` 那一层里的文件数。 */
        val files: Int,
        /** 每个 store 的档案路径映射到的数据根文件（只列，不落地）。 */
        val targets: List<File>,
    ) : ArchiveCheck

    /** 明确失败（`manifest` 缺 / `format` 不对 / `version` 不认识 / JSON 解不开 / 后缀碰撞）。 */
    data class Failed(val reason: String) : ArchiveCheck
}
