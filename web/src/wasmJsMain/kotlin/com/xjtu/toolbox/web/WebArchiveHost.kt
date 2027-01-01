package com.xjtu.toolbox.web

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.archive.ArchiveBinaryPaths
import com.xjtu.toolbox.archive.ArchiveFile
import com.xjtu.toolbox.archive.ArchivePaths
import com.xjtu.toolbox.archive.ArchiveRegistry
import com.xjtu.toolbox.archive.ArchiveScoreReport
import com.xjtu.toolbox.archive.ArchiveSource
import com.xjtu.toolbox.archive.ArchiveImportTarget
import com.xjtu.toolbox.archive.ArchiveInspection
import com.xjtu.toolbox.archive.ArchiveStoreBackend
import com.xjtu.toolbox.archive.ArchiveImportMode
import com.xjtu.toolbox.archive.ArchiveImportPlan
import com.xjtu.toolbox.archive.ArchivePlanOutcome
import com.xjtu.toolbox.archive.ArchiveImportPrompt
import com.xjtu.toolbox.archive.ExportOptions
import com.xjtu.toolbox.archive.ImportResult
import com.xjtu.toolbox.archive.StoreArchive
import com.xjtu.toolbox.archive.StoreSnapshot
import com.xjtu.toolbox.archive.StoreValue
import com.xjtu.toolbox.archive.archiveSourceOf
import com.xjtu.toolbox.archive.archiveSourceOfBytes
import com.xjtu.toolbox.archive.archiveStoreBackend
import com.xjtu.toolbox.archive.ArchiveRegistry.DeviceFormFactor
import com.xjtu.toolbox.archive.remote.RemoteBackupChannel
import com.xjtu.toolbox.archive.remote.RemoteBackupHost
import com.xjtu.toolbox.archive.remote.WebDavBackupChannel
import com.xjtu.toolbox.archive.remote.WebDavSyncStore
import com.xjtu.toolbox.archive.sync.SyncBaseline
import com.xjtu.toolbox.archive.sync.SyncBaselineStorage
import com.xjtu.toolbox.archive.sync.SyncRollbackStorage
import com.xjtu.toolbox.archive.sync.SyncSnapshotProvider
import com.xjtu.toolbox.archive.sync.SyncSourceSnapshot
import com.xjtu.toolbox.archive.sync.SyncZipCodec
import com.xjtu.toolbox.archive.sync.UnifiedSyncEngine
import com.xjtu.toolbox.core.net.webdav.WebDavClient
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.web.l10n.WebStrings
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock

/** Web 这一端的档案宿主装配；没有文件系统，`files/` 里只有自建日程（[WebArchiveRows]）与成绩缓存那一族（[ArchiveScoreReport]）。 */
internal object WebArchiveHost {

    /** `createdBy`：本端固定写 `web`。 */
    const val CREATED_BY = "web"

    /** `appVersion`：与 `WebSettingsHost.versionText` 同一个字面。 */
    val APP_VERSION: String get() = WebStrings.current.archiveAppVersion

    /** 读端内 store 投影（`localStorage` 的 `xjtu-toolbox.` 前缀）。 */
    fun readStores(backend: ArchiveStoreBackend = archiveStoreBackend()): List<StoreSnapshot> =
        backend.readAllStores()

    /** 纯组装：已投影的 stores 与行数组 → [StoreArchive.export] 的档案字节映射（本端没有账号，全在 `global/`）。 */
    fun buildArchive(
        stores: List<StoreSnapshot>,
        files: List<ArchiveFile> = WebArchiveRows.filesOf(),
        now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    ): Map<String, String> =
        StoreArchive.export(
            accounts = emptyList(),
            createdBy = CREATED_BY,
            appVersion = APP_VERSION,
            stores = stores,
            files = files,
            options = ExportOptions(now = now),
        )

    /** 端内 → 完整档案字节映射（只读端内，不写任何 store）。 */
    fun exportArchive(now: () -> Long = { Clock.System.now().toEpochMilliseconds() }): Map<String, String> {
        val stores = readStores()
        // 「成绩缓存」那一族：端内是店、档案里是文件 ⇒ 这一族的店**不进 `stores/`**
        // （否则同一份缓存会在档案里出现两份；Android 那边还会把它当 prefs 店落下来）。
        return buildArchive(
            stores = stores.filterNot { it.rawName == ArchiveScoreReport.WEB_STORE },
            files = WebArchiveRows.filesOf() + listOfNotNull(scoreFileOf(stores)),
            now = now,
        )
    }

    /** 端内 → 二进制档案映射（复用 [StoreArchive.exportBinary]，默认 `includeCredentials = false`）。 */
    fun exportArchiveBinary(
        now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    ): Map<String, ByteArray> {
        val stores = readStores()
        return StoreArchive.exportBinary(
            accounts = emptyList(),
            createdBy = CREATED_BY,
            appVersion = APP_VERSION,
            stores = stores.filterNot { it.rawName == ArchiveScoreReport.WEB_STORE },
            files = WebArchiveRows.filesOf() + listOfNotNull(scoreFileOf(stores, now)),
            binaryFiles = emptyList(),
            options = ExportOptions(includeCredentials = false, now = now),
        )
    }

    /** 端内 → STORE ZIP32 字节（纯 Kotlin 编码，确定性）。 */
    fun exportArchiveZipBytes(
        now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    ): ByteArray = WebArchiveIo.zipBytes(exportArchiveBinary(now))

    /** 远端 ZIP 预览：异步有界解压 + 安全路径校验 + 跳过网页端无法落地的条目并如实计数。 */
    suspend fun planZipBytes(
        zipBytes: ByteArray,
        mode: ArchiveImportMode = ArchiveImportMode.MERGE,
        target: ArchiveImportTarget = WebArchiveImportTarget(),
        allowCredentials: Boolean = true,
    ): ArchivePlanOutcome {
        val entries = WebArchiveIo.unzipBytes(zipBytes).getOrElse {
            return ArchivePlanOutcome.Failed(WebStrings.current.archiveZipReadFailed(it.message ?: it::class.simpleName.orEmpty()))
        }
        val source = UnlandedSkippingSource(archiveSourceOfBytes(entries))
        val validated = StoreArchive.inspect(source)
        if (validated is ArchiveInspection.Failed) return ArchivePlanOutcome.Failed(validated.reason)
        return StoreArchive.plan(source, NoBinaryTarget(target), mode, allowCredentials)
    }

    /** 远端计划落地：复用 [StoreArchive.apply]。 */
    fun applyPlan(
        plan: ArchiveImportPlan,
        target: ArchiveImportTarget = WebArchiveImportTarget(),
    ): ImportResult = StoreArchive.apply(plan, target)

    private const val AUTO_SYNC_ENABLED_KEY = "auto_sync_enabled"

    /** 构建网页端 WebDAV 远端备份宿主（凭据、同步基线与 auto_sync_enabled 仅存内存，绝不落 `localStorage`）。 */
    fun createWebRemoteBackupHost(
        configStore: KeyValueStore = keyValueStore(ArchiveRegistry.WEBDAV_SYNC_STORE),
        credentialStore: KeyValueStore = InMemoryKeyValueStore(),
        allowCredentials: Boolean = true,
    ): RemoteBackupHost {
        val scopedConfigStore = SessionScopedKeysStore(
            persistent = configStore,
            sessionKeys = setOf(AUTO_SYNC_ENABLED_KEY),
        )
        val syncStore = WebDavSyncStore(configStore = scopedConfigStore, credentialStore = credentialStore)
        val backupChannel = WebDavBackupChannel(syncStore)
        val baselineMem = InMemoryKeyValueStore()
        val rollbackMem = InMemoryKeyValueStore()
        val engine = UnifiedSyncEngine(
            formFactor = DeviceFormFactor.DESKTOP_WEB,
            deviceId = "web-browser",
            client = WebDavClient(),
            loadConfig = { syncStore.toWebDavConfig() },
            loadOptions = { syncStore.loadAutoSyncState().options.copy(syncSessions = false) },
            provider = WebSyncSnapshotProvider,
            zipCodec = WebSyncZipCodec,
            baselineStorage = InMemoryBaselineStorage(baselineMem),
            rollbackStorage = InMemoryRollbackStorage(rollbackMem),
            // WebDavSyncOperations.performSyncNow 会统一写回结果，避免失败计数翻倍。
            onOutcome = {},
        )
        return object : RemoteBackupHost {
            override val store: WebDavSyncStore = syncStore
            override val channel: RemoteBackupChannel = backupChannel
            override val syncEngine: UnifiedSyncEngine = engine
            override val formFactor: DeviceFormFactor = DeviceFormFactor.DESKTOP_WEB
            override val supportsWifiOnlyConstraint: Boolean = false
            override val supportsSessionSyncToggle: Boolean = false
            override val platformNotice: String
                get() = WebStrings.current.archiveWebdavNotice
            override val persistCredentialsSupported: Boolean = false

            override suspend fun exportArchiveZip(): Result<ByteArray> = try {
                Result.success(exportArchiveZipBytes())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Result.failure(e)
            }

            override suspend fun planRemoteZip(zipBytes: ByteArray, mode: ArchiveImportMode): ArchivePlanOutcome =
                planZipBytes(zipBytes, mode, allowCredentials = allowCredentials)

            override suspend fun applyRemotePlan(plan: ArchiveImportPlan): ImportResult = applyPlan(plan)
        }
    }

    internal object WebSyncSnapshotProvider : SyncSnapshotProvider {
        override val createdBy: String = CREATED_BY
        override val appVersion: String get() = APP_VERSION
        override val supportsBinaryFiles: Boolean = false
        override val supportsSessions: Boolean = false
        override fun accounts() = emptyList<com.xjtu.toolbox.archive.ArchiveAccount>()

        /** 网页没有账号表；它自己建的日程，账号写成 `web:` 开头的标识，见 [readScheduleOwner]。 */
        override fun ownsAccount(accountId: String, accounts: List<com.xjtu.toolbox.archive.ArchiveAccount>): Boolean =
            accountId.startsWith("web:")

        /** 成绩缓存走文件。 */
        override fun acceptsStore(base: String, suffix: String): Boolean = base != ArchiveScoreReport.WEB_STORE

        override fun acceptsFile(suffix: String, relPath: String): Boolean =
            suffix.isEmpty() && (ArchiveScoreReport.isFamily(relPath) || WebArchiveRows.of(relPath) != null)
        override fun snapshot(includeSessions: Boolean): SyncSourceSnapshot {
            val all = WebArchiveHost.readStores()
            return SyncSourceSnapshot(
                accounts = accounts(),
                stores = all.filterNot { it.rawName == ArchiveScoreReport.WEB_STORE },
                files = WebArchiveRows.filesOf() + listOfNotNull(scoreFileOf(all)),
            )
        }
        override fun readStores(): List<StoreSnapshot> =
            WebArchiveHost.readStores().filterNot { it.rawName == ArchiveScoreReport.WEB_STORE }
        override fun readFiles(): List<ArchiveFile> {
            val score = archiveStoreBackend().readStore(ArchiveScoreReport.WEB_STORE)
            return WebArchiveRows.filesOf() + listOfNotNull(scoreFileOf(listOfNotNull(score)))
        }
        override fun readBinaryFiles() = emptyList<com.xjtu.toolbox.archive.ArchiveBinaryFile>()
        override fun importTarget(): ArchiveImportTarget = WebArchiveImportTarget()
    }

    private object WebSyncZipCodec : SyncZipCodec {
        override fun encode(entries: Map<String, ByteArray>): ByteArray = WebArchiveIo.zipBytes(entries)
        override suspend fun decode(bytes: ByteArray): Map<String, ByteArray> = WebArchiveIo.unzipBytes(bytes).getOrThrow()
    }

    private class InMemoryBaselineStorage(private val store: KeyValueStore) : SyncBaselineStorage {
        override fun load(destinationKey: String): SyncBaseline? =
            store.getString(destinationKey)?.let { runCatching { AppJson.decodeFromString<SyncBaseline>(it) }.getOrNull() }
        override fun save(destinationKey: String, baseline: SyncBaseline) {
            store.putString(destinationKey, AppJson.encodeToString(baseline))
        }
        override fun clear(destinationKey: String) { store.remove(destinationKey) }
    }

    private class InMemoryRollbackStorage(private val store: KeyValueStore) : SyncRollbackStorage {
        override fun loadAll(): String? = store.getString("patches")
        override fun saveAll(json: String) { store.putString("patches", json) }
    }

    private fun isLandedFilePath(path: String): Boolean {
        val parsed = ArchivePaths.parseFilePath(path) ?: return true
        return !ArchiveBinaryPaths.isBinaryRelPath(parsed.first) &&
            (ArchiveScoreReport.isFamily(parsed.first) || parsed.second.isEmpty() && WebArchiveRows.of(parsed.first) != null)
    }

    private class UnlandedSkippingSource(private val delegate: ArchiveSource) : ArchiveSource by delegate {
        override fun isBinaryFile(rel: String): Boolean =
            delegate.isBinaryFile(rel) || !isLandedFilePath(rel)
    }

    private class NoBinaryTarget(delegate: ArchiveImportTarget) : ArchiveImportTarget by delegate {
        override fun binaryFileRelPath(relPath: String): String? = null
    }

    /**
     * 「成绩缓存」那一族：端内是店 `score_report_cache` 的 `all` 键（已无写入方，只搬旧数据），
     * 档案里是**文件** `schedule/score_report.json`，值是 `{"at":<ms>,"grades":[…]}`，名字里不带学号。
     *
     * 本端没有账号维度（全在 `global/`）。端内值已经带着 `at`；旧形状（裸数组）用导出时刻补上。
     * 没这份缓存 / 转不动 ⇒ null（不出这一条）。
     */
    private fun scoreFileOf(
        stores: List<StoreSnapshot>,
        now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    ): ArchiveFile? {
        val raw = stores.firstOrNull { it.rawName == ArchiveScoreReport.WEB_STORE }
            ?.keys?.get(ArchiveScoreReport.WEB_KEY) as? StoreValue.S ?: return null
        val canonical = ArchiveScoreReport.toCanonical(raw.v, now()) ?: return null
        return ArchiveFile("", ArchiveScoreReport.CANONICAL_REL, canonical)
    }

    /** 导出：组装 + 交给浏览器下载，返回结论文本。 */
    fun exportToDownload(now: () -> Long = { Clock.System.now().toEpochMilliseconds() }): String {
        val archive = exportArchive(now)
        WebArchiveIo.download(archive)
        return WebStrings.current.archiveExported(archive.size, archive.keys.count { it.contains("/stores/") })
    }

    /** 自校验一份已解出来的档案（纯读） */
    fun checkArchive(entries: Map<String, String>): WebArchiveCheck {
        return when (val inspection = StoreArchive.inspect(archiveSourceOf(entries))) {
            is ArchiveInspection.Failed -> WebArchiveCheck.Failed(inspection.reason)
            is ArchiveInspection.Ok -> WebArchiveCheck.Ok(
                version = inspection.manifest.version,
                stores = inspection.stores,
                files = inspection.files,
                redacted = inspection.manifest.redacted.size,
            )
        }
    }

    /** 导入那一行的结论文本（纯函数，供屏与「手工点一次」共用同一份措辞）。 */
    fun importStatusText(picked: PickedArchive): String = when (picked) {
        is PickedArchive.Failed -> WebStrings.current.archiveImportFailed(picked.reason)
        is PickedArchive.Entries -> importAndReport(picked)
    }

    /** 真导 + 结论文本。 */
    fun importArchive(
        entries: Map<String, String>,
        target: ArchiveImportTarget = WebArchiveImportTarget(),
        allowCredentials: Boolean = true,
    ): ImportResult = StoreArchive.import(
        archiveSourceOf(withoutUnlandedFiles(entries)),
        target,
        allowCredentials = allowCredentials,
    )

    /**
     * 第一步：解出来的档案只算差异，`localStorage` 一个字节不动（「显式镜像档」）。
     *
     * 屏上弹窗的话术全用 [com.xjtu.toolbox.archive.ArchiveImportPrompt]；差异那一行用
     * `ArchiveImportPrompt.diffSummary(mode, plan.diff)`（换档位重算一句就行，不用重新读 zip）。
     */
    fun planImport(
        entries: Map<String, String>,
        mode: ArchiveImportMode = ArchiveImportMode.MERGE,
        target: ArchiveImportTarget = WebArchiveImportTarget(),
        allowCredentials: Boolean = true,
    ): WebArchivePlanOutcome = when (
        val planned = StoreArchive.plan(
            archiveSourceOf(withoutUnlandedFiles(entries)),
            target,
            mode,
            allowCredentials = allowCredentials,
        )
    ) {
        is ArchivePlanOutcome.Failed -> WebArchivePlanOutcome.Failed(planned.reason)
        is ArchivePlanOutcome.Ok -> WebArchivePlanOutcome.Planned(planned.plan, target)
    }

    /** 第二步：用户确认后落地（镜像档中途失败已在共享层整体回滚）。 */
    fun applyImport(planned: WebArchivePlanOutcome.Planned): ImportResult =
        StoreArchive.apply(planned.plan, planned.target)

    private fun importAndReport(picked: PickedArchive.Entries): String {
        val unlandedFiles = unlandedFilesCount(picked.entries)
        val strings = WebStrings.current
        return when (val result = importArchive(picked.entries)) {
            is ImportResult.Failed -> strings.archiveCannotImport(picked.fileName, result.reason)
            // 浏览器没有文件系统，其余 files/ 条目没有落点：如实报个数
            is ImportResult.Ok -> strings.archiveImportedPrefix(picked.fileName, ArchiveImportPrompt.resultMessage(result)) +
                if (unlandedFiles > 0) strings.archiveUnlandedSuffix(unlandedFiles) else ""
        }
    }
}

/** 仅限当前浏览器标签页会话的内存键值存储（WebDAV 密码不落 `localStorage`）。 */
internal class InMemoryKeyValueStore : KeyValueStore {
    private val data = linkedMapOf<String, Any>()
    override fun getString(key: String): String? = data[key] as? String
    override fun putString(key: String, value: String?) { if (value == null) data.remove(key) else data[key] = value }
    override fun getBoolean(key: String, default: Boolean): Boolean = data[key] as? Boolean ?: default
    override fun putBoolean(key: String, value: Boolean) { data[key] = value }
    override fun getInt(key: String, default: Int): Int = data[key] as? Int ?: default
    override fun putInt(key: String, value: Int) { data[key] = value }
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String): Set<String>? = (data[key] as? Set<String>)?.toSet()
    override fun putStringSet(key: String, value: Set<String>) { data[key] = value.toSet() }
    override fun remove(key: String) { data.remove(key) }
    override fun contains(key: String): Boolean = key in data
    override fun keys(): Set<String> = data.keys.toSet()
    override fun clear() { data.clear() }
}

/** 将指定键限定在当前会话内存，其余键透传到底层持久存储（用于静态 Web 的 `auto_sync_enabled`）。 */
private class SessionScopedKeysStore(
    private val persistent: KeyValueStore,
    private val sessionKeys: Set<String>,
    private val session: KeyValueStore = InMemoryKeyValueStore(),
) : KeyValueStore {
    init {
        sessionKeys.forEach { key ->
            if (persistent.contains(key)) persistent.remove(key)
        }
    }

    private fun storeFor(key: String): KeyValueStore = if (key in sessionKeys) session else persistent

    override fun getString(key: String): String? = storeFor(key).getString(key)
    override fun putString(key: String, value: String?) = storeFor(key).putString(key, value)
    override fun putStringDurably(key: String, value: String?) = storeFor(key).putStringDurably(key, value)
    override fun getBoolean(key: String, default: Boolean): Boolean = storeFor(key).getBoolean(key, default)
    override fun putBoolean(key: String, value: Boolean) = storeFor(key).putBoolean(key, value)
    override fun getInt(key: String, default: Int): Int = storeFor(key).getInt(key, default)
    override fun putInt(key: String, value: Int) = storeFor(key).putInt(key, value)
    override fun getLong(key: String, default: Long): Long = storeFor(key).getLong(key, default)
    override fun putLong(key: String, value: Long) = storeFor(key).putLong(key, value)
    override fun getFloat(key: String, default: Float): Float = storeFor(key).getFloat(key, default)
    override fun putFloat(key: String, value: Float) = storeFor(key).putFloat(key, value)
    override fun getStringSet(key: String): Set<String>? = storeFor(key).getStringSet(key)
    override fun putStringSet(key: String, value: Set<String>) = storeFor(key).putStringSet(key, value)
    override fun keysForEviction(): Set<String> = (persistent.keysForEviction() - sessionKeys) + session.keysForEviction()
    override fun evictCachedValue(key: String) {
        if (key in sessionKeys) {
            session.evictCachedValue(key)
            if (persistent.contains(key)) persistent.evictCachedValue(key)
        } else {
            persistent.evictCachedValue(key)
        }
    }
    override fun remove(key: String) {
        if (key in sessionKeys) {
            session.remove(key)
            if (persistent.contains(key)) persistent.remove(key)
        } else {
            persistent.remove(key)
        }
    }
    override fun contains(key: String): Boolean = storeFor(key).contains(key)
    override fun keys(): Set<String> = (persistent.keys() - sessionKeys) + session.keys()
    override fun clear() {
        session.clear()
        persistent.clear()
    }
    override fun erasePartition() {
        session.erasePartition()
        persistent.erasePartition()
    }
}

/** 一份档案自校验的结果。 */
internal sealed interface WebArchiveCheck {

    /** 通过。 */
    data class Ok(
        val version: Int,
        /** 档案里 `stores/` 那一层的相对路径（码点升序）。 */
        val stores: List<String>,
        /** `files/` 那一层里的文件数（本端导出时最多 1 条：自建日程）。 */
        val files: Int,
        /** `manifest.redacted` 的条目数（凭据族没跟过来的那些，UI 只说数量）。 */
        val redacted: Int,
    ) : WebArchiveCheck

    /** 明确失败。 */
    data class Failed(val reason: String) : WebArchiveCheck
}

/** [WebArchiveHost.planImport] 的结论（第一步：`localStorage` 零改动）。 */
internal sealed interface WebArchivePlanOutcome {

    /** 差异算好了：弹窗用 [plan]，确认后交给 [WebArchiveHost.applyImport]。 */
    data class Planned(
        val plan: ArchiveImportPlan,
        /** 算差异时用的那一份写入缝（落地也用它）。 */
        val target: ArchiveImportTarget,
    ) : WebArchivePlanOutcome

    /** 档案本身不成立；本机零改动。 */
    data class Failed(val reason: String) : WebArchivePlanOutcome
}

/** 设置页那两个归档入口动作 + 它的一行结果文本。 */
internal class WebArchiveActions {

    /** 上一次动作的结论（`null` = 还没点过）。 */
    var status: String? by mutableStateOf(null)
        private set

    /**
     * 选完 zip 之后的两个档位方案（`null` 元素 = 那一档算不出来）。非空 ⇒ 屏上该弹“导入方式”单选。
     *
     * 两份都是 [WebArchiveHost.planImport] 算的（`localStorage` 一个字节没动），用户在单选之间切只换着看那句话，
     * 点确认才落地（[confirm]）。
     */
    var mergePlan: WebArchivePlanOutcome.Planned? by mutableStateOf(null)
        private set
    var mirrorPlan: WebArchivePlanOutcome.Planned? by mutableStateOf(null)
        private set

    /** 弹窗里选中的档位（默认 = 那一档，与共享层一致）。 */
    var mode: ArchiveImportMode by mutableStateOf(ArchiveImportMode.MERGE)

    /** 还有待确认的导入吗（屏上决定弹不弹窗）。 */
    val pending: Boolean get() = planFor(mode) != null


    private fun planFor(mode: ArchiveImportMode): WebArchivePlanOutcome.Planned? =
        if (mode == ArchiveImportMode.MIRROR) mirrorPlan else mergePlan
    /** 导出：组装（`localStorage` 投影 → 档案）→ 浏览器下载（同步，落在手势里）。 */
    fun export() {
        status = runCatching { WebArchiveHost.exportToDownload() }
            .getOrElse { WebStrings.current.archiveExportFailed(it.message ?: it::class.simpleName.orEmpty()) }
    }

    /** 导入：选 zip → 内存里解 → 自校验 → `StoreArchive.import` → 结论文本。 */
    fun import() {
        WebArchiveIo.pick { picked -> status = WebArchiveHost.importStatusText(picked) }
    }

    /**
     * 第一步（带档位选择的那一条）：选 zip → 解 → 把两个档位的差异都算出来（`localStorage` 零改动）。
     *
     * 屏上拿到非空的 [mergePlan] 就弹 [WebArchiveImportDialog]。
     */
    fun choose(allowCredentials: Boolean = true) {
        WebArchiveIo.pick { picked ->
            mergePlan = null
            mirrorPlan = null
            when (picked) {
                is PickedArchive.Failed -> status = WebStrings.current.archiveImportFailed(picked.reason)
                is PickedArchive.Entries -> {
                    mergePlan = WebArchiveHost.planImport(
                        picked.entries,
                        ArchiveImportMode.MERGE,
                        allowCredentials = allowCredentials,
                    ).plannedOrNull(picked.fileName)?.also { status = null }
                    if (mergePlan == null) return@pick
                    mirrorPlan = WebArchiveHost.planImport(
                        picked.entries,
                        ArchiveImportMode.MIRROR,
                        allowCredentials = allowCredentials,
                    ).plannedOrNull(picked.fileName)
                }
            }
        }
    }

    /** 第二步：真的落地当前选中的那一档（镜像档中途失败已在共享层整体回滚）。 */
    fun confirm() {
        val planned = planFor(mode) ?: return
        mergePlan = null
        mirrorPlan = null
        status = when (val result = WebArchiveHost.applyImport(planned)) {
            is ImportResult.Failed -> WebStrings.current.archiveImportFailedUnchanged(result.reason)
            is ImportResult.Ok -> ArchiveImportPrompt.resultMessage(result)
        }
    }

    /** 取消：本机零改动。 */
    fun cancel() {
        mergePlan = null
        mirrorPlan = null
        mode = ArchiveImportMode.MERGE
    }

    /** 算不出来的那一档把原因留在 [status] 上，给屏上一句明确的失败。 */
    private fun WebArchivePlanOutcome.plannedOrNull(fileName: String): WebArchivePlanOutcome.Planned? =
        when (this) {
            is WebArchivePlanOutcome.Planned -> this
            is WebArchivePlanOutcome.Failed -> {
                status = WebStrings.current.archiveCannotImport(fileName, reason)
                null
            }
        }
}
