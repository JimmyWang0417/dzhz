package com.xjtu.toolbox.archive.sync

import com.xjtu.toolbox.archive.ArchiveAccount
import com.xjtu.toolbox.archive.ArchiveBinaryFile
import com.xjtu.toolbox.archive.ArchiveBinaryPaths
import com.xjtu.toolbox.archive.ArchiveFile
import com.xjtu.toolbox.archive.ArchiveImportTarget
import com.xjtu.toolbox.archive.ArchivePaths
import com.xjtu.toolbox.archive.ArchiveRowFamilies
import com.xjtu.toolbox.archive.StoreSnapshot
import com.xjtu.toolbox.core.net.webdav.RemoteBackupMeta
import com.xjtu.toolbox.core.net.webdav.WebDavClient
import com.xjtu.toolbox.core.net.webdav.WebDavConfig
import com.xjtu.toolbox.core.net.webdav.WebDavObjectResult
import com.xjtu.toolbox.core.net.webdav.deleteObject
import com.xjtu.toolbox.core.net.webdav.getObject
import com.xjtu.toolbox.core.net.webdav.headObject
import com.xjtu.toolbox.core.net.webdav.putObject
import com.xjtu.toolbox.settings.l10n.SettingsStrings
import io.ktor.http.ContentType
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer

/** 统一同步目录内的固定相对路径约定（全部位于 `<rootUrl>/<remoteDir>/` 下）。 */
object SyncPaths {
    const val STATE_FILE = "state.json"
    const val LEGACY_ARCHIVE_FILE = "dzhz-archive.zip"
    const val SHARED_DIR = "shared"
    const val PROFILES_DIR = "profiles"
    const val BLOBS_DIR = "blobs"

    fun sharedSnapshotPath(rev: Long, deviceShort: String, sharedSha: String = ""): String {
        val cleanSha = sharedSha.trim()
        return if (cleanSha.isEmpty()) "$SHARED_DIR/snapshot-$rev-$deviceShort.zip"
        else "$SHARED_DIR/snapshot-$rev-$deviceShort-$cleanSha.zip"
    }

    fun profilePath(slotId: String): String = "$PROFILES_DIR/$slotId.json"

    fun profilePath(slotId: String, sha256: String): String =
        if (sha256.isBlank()) profilePath(slotId) else "$PROFILES_DIR/$slotId-$sha256.json"

    fun blobPath(sha256: String): String = "$BLOBS_DIR/$sha256.bin"
}

@Serializable
data class SyncProfileRef(
    val sha256: String,
    val updatedAt: Long,
    val updatedBy: String,
    val path: String = "",
)

@Serializable
data class SyncBlobRef(
    val kind: String,
    val key: String,
    val sha256: String,
    val size: Long,
    val mime: String = "application/octet-stream",
)

internal const val MINUTE_SYNC_VERSION = 2

/**
 * v1 的读取器只解码 Int，从不检查它的值。直接写数字 2 仍会让旧端合并并覆盖多条预约。
 * v2 开始用结构化版本号，旧端在读取 state.json 时即停止，不能进入合并或发布阶段。
 */
private object SyncVersionSerializer : JsonTransformingSerializer<Int>(Int.serializer()) {
    private val legacy = JsonPrimitive(1)
    private val current = JsonPrimitive(MINUTE_SYNC_VERSION)
    private val header = JsonObject(mapOf("major" to current))

    override fun transformSerialize(element: JsonElement): JsonElement = when (element) {
        legacy -> legacy
        current -> header
        else -> error(SettingsStrings.current.syncErrUnsupportedVersion)
    }

    override fun transformDeserialize(element: JsonElement): JsonElement = when (element) {
        legacy -> legacy
        header -> current
        else -> error(SettingsStrings.current.syncErrUnsupportedVersion)
    }
}

@Serializable
data class SyncState(
    @Serializable(with = SyncVersionSerializer::class)
    val schemaVersion: Int = 1,
    val rev: Long = 0L,
    val updatedAt: Long = 0L,
    val updatedBy: String = "",
    val sharedPath: String = "",
    val sharedSha256: String = "",
    val profiles: Map<String, SyncProfileRef> = emptyMap(),
    val blobs: Map<String, SyncBlobRef> = emptyMap(),
    val accountIds: List<String> = emptyList(),
    val previousSharedPaths: List<String> = emptyList(),
)

/** 单个形态槽位（mobile-compact / tablet-wide / desktop-web）的布局配置载荷。 */
@Serializable
data class SyncProfilePayload(
    val slotId: String,
    val updatedAt: Long = 0L,
    val updatedBy: String = "",
    val keys: Map<String, String> = emptyMap(),
)

@Serializable
data class BaselineKeyEntry(
    val hash: String,
    val at: Long? = null,
)

/** 上次成功同步后的共同祖先摘要（仅存哈希与时间戳，不存明文大对象或凭据）。 */
@Serializable
data class SyncBaseline(
    val rev: Long = 0L,
    val remoteEtag: String? = null,
    val sharedSha256: String = "",
    val profileSha256: String = "",
    val keys: Map<String, BaselineKeyEntry> = emptyMap(),
    val profileKeys: Map<String, BaselineKeyEntry> = emptyMap(),
    val files: Map<String, String> = emptyMap(),
    val binaryHashes: Map<String, String> = emptyMap(),
    val rowHashes: Map<String, String> = emptyMap(),
    val accountIds: List<String> = emptyList(),
    val sessionsSkipped: Boolean = false,
    /** 存的时候本机有哪些账号。旧版本没有记（null），那时的基线里可能混着别的账号的内容，见 [SyncScope.rebase]。 */
    val localAccountIds: List<String>? = null,
    /** 已确认的远端版本下限。旧快照缺失的预约不能当成用户删除。 */
    val minimumSchemaVersion: Int = 1,
)

@Serializable
data class SyncOptions(
    val enabled: Boolean = false,
    val intervalMinutes: Int = 120,
    val wifiOnly: Boolean = true,
    val syncSessions: Boolean = true,
    val syncMedia: Boolean = true,
    val syncProfile: Boolean = true,
)

enum class SyncTrigger {
    MANUAL_SYNC,
    MANUAL_UPLOAD,
    AUTO_APP_START,
    AUTO_BACKGROUND,
    AUTO_CHANGE_DEBOUNCE,
}

sealed interface SyncOutcome {
    data class Synced(
        val rev: Long,
        val uploaded: Boolean,
        val appliedKeys: Int,
        val deletedKeys: Int,
        val appliedFiles: Int,
        val blobsUploaded: Int = 0,
        val migratedLegacy: Boolean = false,
        val summary: String = "",
    ) : SyncOutcome {
        /** 本机数据真的动了，界面和小组件要重读。 */
        val changedLocal: Boolean get() = appliedKeys + deletedKeys + appliedFiles > 0
    }

    data class UpToDate(val rev: Long) : SyncOutcome

    data class NeedsConfirmation(
        val reason: String,
        val deletedKeysCount: Int = 0,
        val localTotalKeys: Int = 0,
        val localAccounts: List<String> = emptyList(),
        val remoteAccounts: List<String> = emptyList(),
    ) : SyncOutcome

    data class PausedAuthError(
        val message: String,
        val statusCode: Int = 401,
    ) : SyncOutcome

    data class Skipped(val reason: String) : SyncOutcome

    data class Failed(
        val message: String,
        val retryAfterMs: Long = 0L,
        val cause: Throwable? = null,
    ) : SyncOutcome
}

interface SyncZipCodec {
    fun encode(entries: Map<String, ByteArray>): ByteArray
    suspend fun decode(bytes: ByteArray): Map<String, ByteArray>
}

interface SyncBaselineStorage {
    fun load(destinationKey: String): SyncBaseline?
    fun save(destinationKey: String, baseline: SyncBaseline)
    fun clear(destinationKey: String)
}

interface SyncRollbackStorage {
    fun loadAll(): String?
    fun saveAll(json: String)
}

/** 一次本地打包的原始数据。摘要复核和下次同步都要重新采集。 */
data class SyncSourceSnapshot(
    val accounts: List<ArchiveAccount>,
    val stores: List<StoreSnapshot>,
    val files: List<ArchiveFile>,
)

/** 各端都有的两类文件：小岱对话、课表缓存。都按账号分目录，没登录时的也有自己的后缀。 */
private val SYNCED_FOLDERS = listOf("agent_sessions", "schedule")

interface SyncSnapshotProvider {
    val createdBy: String
    val appVersion: String
    val supportsBinaryFiles: Boolean get() = true
    val supportsSessions: Boolean get() = true
    /** 能整批读取的端可在此复用同一份数据，并在关闭会话同步时跳过正文读取。 */
    fun snapshot(includeSessions: Boolean): SyncSourceSnapshot =
        SyncSourceSnapshot(accounts(), readStores(), readFiles())

    fun accounts(): List<ArchiveAccount>
    fun readStores(): List<StoreSnapshot>
    fun readFiles(): List<ArchiveFile>
    fun readBinaryFiles(): List<ArchiveBinaryFile>
    fun importTarget(): ArchiveImportTarget

    /** 这个账号是不是本机的。没有账号表的端自己认。 */
    fun ownsAccount(accountId: String, accounts: List<ArchiveAccount>): Boolean = accounts.any { it.accountId == accountId }

    /** 这个后缀的存储和文件是不是本机的。 */
    fun ownsSuffix(suffix: String, accounts: List<ArchiveAccount>): Boolean = accounts.any { it.suffix == suffix }

    /**
     * 本机认不认识这份存储、这个文件：写得进去，下次也读得出来才算。
     * 不认识的不参与合并，在云端原样留着，所以拿不准时宁可说不认识。[base] 是去掉账号后缀的存储名。
     */
    fun acceptsStore(base: String, suffix: String): Boolean = true
    fun acceptsFile(suffix: String, relPath: String): Boolean =
        if (suffix.isEmpty()) ArchiveRowFamilies.of(relPath) != null
        else relPath == ArchiveBinaryPaths.CUSTOM_AVATAR_REL || SYNCED_FOLDERS.any { ArchivePaths.isJsonIn(it, relPath) }

    fun isNetworkAllowed(wifiOnly: Boolean): Boolean = true
}

/** 可替换的同步对象传输接口，生产环境由 [WebDavSyncTransport] 包装 [WebDavClient]。 */
interface SyncTransport {
    suspend fun getObject(
        config: WebDavConfig,
        relativePath: String,
        maxBytes: Long = WebDavClient.DEFAULT_MAX_DOWNLOAD_BYTES,
    ): Result<WebDavObjectResult>

    suspend fun headObject(
        config: WebDavConfig,
        relativePath: String,
    ): Result<RemoteBackupMeta>

    suspend fun putObject(
        config: WebDavConfig,
        relativePath: String,
        bytes: ByteArray,
        contentType: ContentType = ContentType.Application.OctetStream,
        ifMatch: String? = null,
        ifNoneMatch: String? = null,
        maxBytes: Long = WebDavClient.DEFAULT_MAX_DOWNLOAD_BYTES,
    ): Result<RemoteBackupMeta>

    suspend fun deleteObject(
        config: WebDavConfig,
        relativePath: String,
    ): Result<Boolean>
}

class WebDavSyncTransport(private val client: WebDavClient) : SyncTransport {
    override suspend fun getObject(
        config: WebDavConfig,
        relativePath: String,
        maxBytes: Long,
    ): Result<WebDavObjectResult> = client.getObject(config, relativePath, maxBytes)

    override suspend fun headObject(
        config: WebDavConfig,
        relativePath: String,
    ): Result<RemoteBackupMeta> = client.headObject(config, relativePath)

    override suspend fun putObject(
        config: WebDavConfig,
        relativePath: String,
        bytes: ByteArray,
        contentType: ContentType,
        ifMatch: String?,
        ifNoneMatch: String?,
        maxBytes: Long,
    ): Result<RemoteBackupMeta> = client.putObject(
        config = config,
        relativePath = relativePath,
        bytes = bytes,
        contentType = contentType,
        ifMatch = ifMatch,
        ifNoneMatch = ifNoneMatch,
        maxBytes = maxBytes,
    )

    override suspend fun deleteObject(
        config: WebDavConfig,
        relativePath: String,
    ): Result<Boolean> = client.deleteObject(config, relativePath)
}
