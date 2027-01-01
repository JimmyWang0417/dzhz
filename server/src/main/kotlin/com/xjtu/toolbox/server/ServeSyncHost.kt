package com.xjtu.toolbox.server

import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.archive.*
import com.xjtu.toolbox.archive.ArchiveRegistry.DeviceFormFactor
import com.xjtu.toolbox.archive.remote.WebDavSyncStore
import com.xjtu.toolbox.archive.sync.*
import com.xjtu.toolbox.core.net.webdav.RemoteBackupMeta
import com.xjtu.toolbox.core.net.webdav.WebDavClient
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.StoreWriteGate
import com.xjtu.toolbox.platform.dataRootDir
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.secureKeyValueStore
import com.xjtu.toolbox.server.l10n.ServerStrings
import com.xjtu.toolbox.util.AppJson
import java.io.File

internal class SyncReadOnlyException(message: String) : IllegalStateException(message)

/** 开启自动同步前置条件（已测试当前目标）未满足。 */
internal class SyncPrerequisiteException(message: String) : IllegalStateException(message)

/** serve 端 WebDAV 自动同步宿主；密码仅留在实现内，绝不经 DTO 透出。 */
interface ServeSyncHost {
    fun getConfig(): SyncConfigDto
    fun saveConfig(
        serverUrl: String?, remoteDir: String?, username: String?,
        password: String?, keepPassword: Boolean, options: SyncOptions?,
    ): SyncConfigDto
    fun clearConfig(): SyncConfigDto
    suspend fun testConnection(): Result<RemoteBackupMeta>
    suspend fun runSync(trigger: SyncTrigger, force: Boolean): SyncOutcome
    suspend fun undoLastAutoSync(): Result<String>
    suspend fun listRemoteProfiles(): Result<Map<String, SyncProfileRef>>
    suspend fun copyProfileLayoutFrom(slot: DeviceFormFactor): Result<String>
}

/** 生产默认实现：凭据走 `SecureStore.jvm`，状态走 `webdav_sync`，引擎用 `DESKTOP_WEB` 槽位。 */
class DefaultServeSyncHost(
    private val dataRoot: File = dataRootDir(),
    private val configStore: KeyValueStore = keyValueStore(ArchiveRegistry.WEBDAV_SYNC_STORE),
    private val syncStore: WebDavSyncStore = WebDavSyncStore(
        configStore,
        secureKeyValueStore(ArchiveRegistry.WEBDAV_CREDENTIALS_STORE),
    ),
    private val webDavClient: WebDavClient = WebDavClient(),
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val destinationGuard: ServeWebDavDestinationGuard = ServeWebDavDestinationGuard(),
) : ServeSyncHost {
    private val baselineFile = File(dataRoot, "sync_baseline.json")
    private val rollbackFile = File(dataRoot, "sync_rollback/patches.json")
    private val engine = UnifiedSyncEngine(
        formFactor = DeviceFormFactor.DESKTOP_WEB,
        deviceId = "serve-${System.getProperty("user.name") ?: "host"}",
        client = webDavClient,
        loadConfig = { syncStore.toWebDavConfig() },
        loadOptions = { engineOptions() },
        provider = ServeSnapshotProvider(dataRoot),
        zipCodec = JvmSyncZipCodec,
        baselineStorage = JvmBaselineStorage(baselineFile),
        rollbackStorage = JvmRollbackStorage(rollbackFile),
        nowMs = nowMs,
        // 仅在此处记录一次 SyncOutcome，避免 runSync 重复累加失败次数。
        onOutcome = { if (StoreWriteGate.allowsWrites) syncStore.recordAutoSyncOutcome(it, nowMs()) },
    )

    /** Serve 的对话正文属服务器自有数据：仅当操作者显式保存过 `syncSessions=true` 才同步，缺省一律不同步。 */
    private fun effectiveOptions(): SyncOptions {
        val o = syncStore.loadAutoSyncState().options
        val optedIn = configStore.getString(KEY_SERVE_SESSIONS_OPT_IN) == "true"
        return if (o.syncSessions && !optedIn) o.copy(syncSessions = false) else o
    }

    /** 引擎在自己的互斥锁内读取：目标未通过测试时一律按“未开启自动同步”处理，与 runSync 的预检一致。 */
    private fun engineOptions(): SyncOptions {
        val o = effectiveOptions()
        return if (o.enabled && !syncStore.isCurrentDestinationTested()) o.copy(enabled = false) else o
    }

    override fun getConfig(): SyncConfigDto {
        val r = syncStore.load()
        val a = syncStore.loadAutoSyncState().copy(options = effectiveOptions())
        return SyncConfigDto(
            r.serverUrl, r.remoteDir, r.username, r.password.isNotEmpty(),
            r.lastUploadAtMs, r.lastUploadSizeBytes, r.lastDownloadAtMs, r.lastEtag,
            SyncAutoStateDto(
                a.options.enabled, a.options.intervalMinutes, a.options.syncSessions,
                a.options.syncMedia, a.options.syncProfile, a.pausedAuth,
                a.lastAtMs, a.lastRev, a.lastStatus, a.pendingConfirmReason,
                syncStore.isCurrentDestinationTested(), engine.canUndoLastSync(),
            ),
        )
    }

    override fun saveConfig(
        serverUrl: String?, remoteDir: String?, username: String?,
        password: String?, keepPassword: Boolean, options: SyncOptions?,
    ): SyncConfigDto {
        if (!StoreWriteGate.allowsWrites) throw readOnlyError()
        // 目的地约束独立于 API token：在写入任何内容之前拒绝回环/私网/元数据地址。
        if (serverUrl != null) destinationGuard.check(serverUrl).getOrThrow()
        val prev = syncStore.load()
        val newUrl = serverUrl ?: prev.serverUrl
        val newDir = remoteDir ?: prev.remoteDir
        val newUser = username ?: prev.username
        val destChanged = serverUrl != null &&
            WebDavSyncStore.destinationKey(newUrl, newDir, newUser) !=
            WebDavSyncStore.destinationKey(prev.serverUrl, prev.remoteDir, prev.username)
        // 与设置界面一致：目标地址必须先通过连接测试，才允许开启无人值守同步（在写入任何内容之前校验）。
        if (options?.enabled == true) {
            val testedKey = configStore.getString(KEY_TESTED_DEST).orEmpty()
            val tested = newUrl.isNotBlank() && testedKey == WebDavSyncStore.destinationKey(newUrl, newDir, newUser)
            if (!tested) throw SyncPrerequisiteException(ServerStrings.current.syncTestBeforeAuto)
        }
        if (destChanged) {
            // 先关闭自动同步再写新目标：并发的自动运行不会读到“新地址 + 仍开启”的中间状态。
            val cur = syncStore.loadAutoSyncState().options
            if (cur.enabled) syncStore.saveAutoSyncOptions(cur.copy(enabled = false))
        }
        if (serverUrl != null) {
            val resolvedPass = password ?: if (keepPassword) prev.password else ""
            syncStore.saveConfig(serverUrl, remoteDir ?: prev.remoteDir, username ?: prev.username, resolvedPass)
        }
        if (options != null) {
            configStore.putString(KEY_SERVE_SESSIONS_OPT_IN, options.syncSessions.toString())
            syncStore.saveAutoSyncOptions(options)
        } else if (destChanged && syncStore.loadAutoSyncState().options.enabled) {
            // 目标已变更而未重新测试：关闭自动同步，避免对未验证目标无人值守交换。
            syncStore.saveAutoSyncOptions(syncStore.loadAutoSyncState().options.copy(enabled = false))
        }
        return getConfig()
    }

    override fun clearConfig(): SyncConfigDto {
        if (!StoreWriteGate.allowsWrites) throw readOnlyError()
        syncStore.clear()
        configStore.remove(KEY_SERVE_SESSIONS_OPT_IN)
        runCatching { if (baselineFile.exists()) baselineFile.delete() }
        return getConfig()
    }

    override suspend fun testConnection(): Result<RemoteBackupMeta> {
        val cfg = syncStore.toWebDavConfig()
        if (cfg.serverUrl.isBlank()) return Result.failure(IllegalArgumentException(ServerStrings.current.syncServerUrlNotConfigured))
        guardStoredDestination()?.let { return Result.failure(it) }
        return webDavClient.testConnection(cfg).onSuccess {
            if (StoreWriteGate.allowsWrites) syncStore.markConnectionTested(cfg)
        }
    }

    /** 已保存目标在每次出站前复检（覆盖升级前遗留配置与 DNS 记录变化）。 */
    private fun guardStoredDestination(): IllegalArgumentException? =
        destinationGuard.check(syncStore.toWebDavConfig().serverUrl).exceptionOrNull() as? IllegalArgumentException

    override suspend fun runSync(trigger: SyncTrigger, force: Boolean): SyncOutcome =
        if (!StoreWriteGate.allowsWrites) SyncOutcome.Skipped(ServerStrings.current.syncReadOnly)
        else if (guardStoredDestination() != null) SyncOutcome.Skipped(ServeWebDavDestinationGuard.MSG_PRIVATE)
        else if (trigger.name.startsWith("AUTO_") && !syncStore.isCurrentDestinationTested()) SyncOutcome.Skipped(ServerStrings.current.syncSkippedUntested)
        else engine.syncNow(trigger, force)

    override suspend fun undoLastAutoSync(): Result<String> =
        if (!StoreWriteGate.allowsWrites) Result.failure(readOnlyError())
        else if (guardStoredDestination() != null) Result.failure(guardStoredDestination()!!)
        else engine.undoLastAutoSync()

    override suspend fun listRemoteProfiles(): Result<Map<String, SyncProfileRef>> =
        if (syncStore.toWebDavConfig().serverUrl.isBlank()) Result.failure(IllegalArgumentException(ServerStrings.current.syncServerUrlNotConfigured))
        else if (guardStoredDestination() != null) Result.failure(guardStoredDestination()!!)
        else engine.listRemoteProfiles()

    override suspend fun copyProfileLayoutFrom(slot: DeviceFormFactor): Result<String> =
        if (!StoreWriteGate.allowsWrites) Result.failure(readOnlyError())
        else if (guardStoredDestination() != null) Result.failure(guardStoredDestination()!!)
        else engine.copyProfileLayoutFrom(slot)

    private companion object {
        const val KEY_SERVE_SESSIONS_OPT_IN = "serve_sync_sessions_opt_in"
        const val KEY_TESTED_DEST = "auto_sync_tested_dest"
    }

    private fun readOnlyError() = SyncReadOnlyException(
        ServerStrings.current.syncReadOnlyWithReason(
            StoreWriteGate.readOnlyReason.orEmpty().ifBlank { ServerStrings.current.syncWritesDisallowed },
        ),
    )
}

private object JvmSyncZipCodec : SyncZipCodec {
    override fun encode(entries: Map<String, ByteArray>): ByteArray = ArchiveIo.zipBytes(entries)
    override suspend fun decode(bytes: ByteArray): Map<String, ByteArray> = ArchiveIo.unzipBytes(bytes)
}

private class JvmBaselineStorage(private val file: File) : SyncBaselineStorage {
    private fun loadAll(): MutableMap<String, SyncBaseline> =
        if (!file.isFile) linkedMapOf()
        else runCatching { AppJson.decodeFromString<Map<String, SyncBaseline>>(file.readText()).toMutableMap() }.getOrDefault(linkedMapOf())
    override fun load(destinationKey: String): SyncBaseline? = loadAll()[destinationKey]
    override fun save(destinationKey: String, baseline: SyncBaseline) {
        if (!StoreWriteGate.allowsWrites) return
        val all = loadAll().apply { put(destinationKey, baseline) }
        ArchiveIo.writeFile(file, AppJson.encodeToString(all).toByteArray(Charsets.UTF_8))
    }
    override fun clear(destinationKey: String) {
        if (!StoreWriteGate.allowsWrites) return
        val all = loadAll().apply { remove(destinationKey) }
        if (all.isEmpty()) runCatching { file.delete() }
        else ArchiveIo.writeFile(file, AppJson.encodeToString(all).toByteArray(Charsets.UTF_8))
    }
}

private class JvmRollbackStorage(private val file: File) : SyncRollbackStorage {
    override fun loadAll(): String? = if (file.isFile) runCatching { file.readText() }.getOrNull() else null
    override fun saveAll(json: String) { if (StoreWriteGate.allowsWrites) ArchiveIo.writeFile(file, json.toByteArray(Charsets.UTF_8)) }
}

internal fun discoverSessionSuffixes(dataRoot: File, accountSuffixes: List<String>): List<String> {
    val rootPath = runCatching { dataRoot.canonicalFile.toPath() }.getOrNull()
    val onDisk = if (rootPath == null) {
        emptyList()
    } else {
        dataRoot.listFiles()
            ?.asSequence()
            ?.filter { dir ->
                dir.isDirectory &&
                    dir.name.startsWith("agent_sessions") &&
                    ArchivePaths.isSafeSuffix(dir.name.removePrefix("agent_sessions")) &&
                    runCatching {
                        val path = dir.canonicalFile.toPath()
                        path.startsWith(rootPath) && path != rootPath
                    }.getOrDefault(false)
            }
            ?.map { it.name.removePrefix("agent_sessions") }
            ?.sorted()
            ?.toList()
            .orEmpty()
    }
    return (accountSuffixes + listOf("default", "_") + onDisk).distinct()
}

internal class ServeSnapshotProvider(
    private val dataRoot: File,
    private val fileBackend: () -> ArchiveFileBackend? = ::archiveFileBackend,
) : SyncSnapshotProvider {
    override val createdBy: String = "serve"
    override val appVersion: String = "serve"
    override val supportsBinaryFiles: Boolean = false
    override fun accounts(): List<ArchiveAccount> = AccountStore().list().map {
        ArchiveAccount(it.accountId, ArchiveNames.suffixFor(it.accountId), it.accountType.name, it.lastUsedAt)
    }

    /** 账号表里没有、但数据目录里有对话的也算：那是导入进来的。 */
    override fun ownsSuffix(suffix: String, accounts: List<ArchiveAccount>): Boolean =
        suffix in discoverSessionSuffixes(dataRoot, accounts.map { it.suffix })

    /** 课表缓存和书架这一端不读，也没有地方写。 */
    override fun acceptsFile(suffix: String, relPath: String): Boolean =
        relPath == ArchiveRowFamilies.CUSTOM_COURSES_REL || ArchivePaths.isJsonIn("agent_sessions", relPath)

    override fun readStores(): List<StoreSnapshot> = archiveStoreBackend().let { b -> b.storeNames().mapNotNull(b::readStore) }
    override fun snapshot(includeSessions: Boolean): SyncSourceSnapshot {
        val accounts = accounts()
        // 未授权同步会话时连目录和正文也不读。
        return SyncSourceSnapshot(accounts, readStores(), courseFiles() + if (includeSessions) sessionFiles(accounts) else emptyList())
    }

    override fun readFiles(): List<ArchiveFile> = courseFiles() + sessionFiles(accounts())

    private fun courseFiles(): List<ArchiveFile> {
        val courses = ArchiveRowFamilies.Family.CUSTOM_COURSES
        val rows = ArchiveRowFamilies.rowsForArchive(courses, secureKeyValueStore(courses.key).getString(courses.key))
        return listOfNotNull(rows?.let { ArchiveFile("", courses.relPath, it) })
    }

    private fun sessionFiles(accounts: List<ArchiveAccount>): List<ArchiveFile> {
        val fb = fileBackend() ?: return emptyList()
        return discoverSessionSuffixes(dataRoot, accounts.map { it.suffix }).flatMap { s ->
            fb.list(s, "agent_sessions").mapNotNull { rel -> fb.read(s, rel)?.let { ArchiveFile(s, rel, it) } }
        }
    }
    override fun readBinaryFiles(): List<ArchiveBinaryFile> = emptyList()
    override fun importTarget(): ArchiveImportTarget = ServeArchiveImportTarget(dataRoot)
}

internal class ServeArchiveImportTarget(
    private val dataRoot: File,
    private val storeOf: (String) -> KeyValueStore = { secureKeyValueStore(it) },
) : ArchiveImportTarget {
    /** 自建日程与桌面版是同一份键值存储；下载任务和书架这一端没有。 */
    override fun supportsRowFamily(relPath: String): Boolean = relPath == courses.relPath
    private val courses = ArchiveRowFamilies.Family.CUSTOM_COURSES

    override fun applyRowFile(suffix: String, relPath: String, content: String): Boolean {
        if (suffix.isNotEmpty() || !supportsRowFamily(relPath)) return false
        storeOf(courses.key).putString(courses.key, content)
        return true
    }

    override fun deleteRowFile(suffix: String, relPath: String): Boolean {
        if (suffix.isNotEmpty() || !supportsRowFamily(relPath)) return false
        storeOf(courses.key).remove(courses.key)
        return true
    }

    override fun readStore(rawName: String): StoreSnapshot? = archiveStoreBackend().readStore(rawName)
    override fun putKey(rawName: String, key: String, value: StoreValue, at: Long?) {
        val s = storeOf(rawName)
        when (value) {
            is StoreValue.S -> s.putString(key, value.v)
            is StoreValue.B -> s.putBoolean(key, value.v)
            is StoreValue.I -> s.putInt(key, value.v)
            is StoreValue.L -> s.putString(key, value.v.toString())
            is StoreValue.F -> s.putString(key, value.v.toString())
            is StoreValue.SetValue -> s.putStringSet(key, value.v.toSet())
        }
        val atKey = key + ArchiveCodec.WRITTEN_AT_SUFFIX
        if (at != null) s.putString(atKey, at.toString()) else s.remove(atKey)
    }
    override fun removeKey(rawName: String, key: String): Boolean = runCatching {
        storeOf(rawName).apply { remove(key); remove(key + ArchiveCodec.WRITTEN_AT_SUFFIX) }; true
    }.getOrDefault(false)
    override fun readFile(suffix: String, relPath: String): String? = when {
        ArchiveScoreReport.isFamily(relPath) -> null
        suffix.isEmpty() && supportsRowFamily(relPath) -> storeOf(courses.key).getString(courses.key)
        else -> archiveFileBackend()?.read(suffix, relPath)
    }
    override fun fileRelPath(suffix: String, accountId: String?, relPath: String): String? =
        if (relPath.startsWith("agent_sessions/") && ArchivePaths.isSafeSuffix(suffix)) relPath else null
    override fun putFile(suffix: String, relPath: String, content: String) {
        resolveSession(suffix, relPath)?.let { ArchiveIo.writeFile(it, content.toByteArray(Charsets.UTF_8)) }
    }
    override fun removeFile(suffix: String, relPath: String): Boolean =
        resolveSession(suffix, relPath)?.let { runCatching { !it.exists() || it.delete() }.getOrDefault(false) } ?: false
    private fun resolveSession(suffix: String, relPath: String): File? {
        if (!relPath.startsWith("agent_sessions/") || !ArchivePaths.isSafeSuffix(suffix)) return null
        val rel = relPath.removePrefix("agent_sessions/").takeIf(ArchivePaths::isSafeRelativePath) ?: return null
        val dir = File(dataRoot, "agent_sessions$suffix").canonicalFile
        return File(dir, rel).canonicalFile.takeIf { it.toPath().startsWith(dir.toPath()) && it.toPath() != dir.toPath() }
    }
}
