package com.xjtu.toolbox.archive.sync

import com.xjtu.toolbox.archive.ArchiveAccount
import com.xjtu.toolbox.archive.ArchiveBinaryFile
import com.xjtu.toolbox.archive.ArchiveFile
import com.xjtu.toolbox.archive.ArchiveImportTarget
import com.xjtu.toolbox.archive.StoreSnapshot
import com.xjtu.toolbox.core.net.webdav.RemoteBackupMeta
import com.xjtu.toolbox.core.net.webdav.WebDavClient
import com.xjtu.toolbox.core.net.webdav.WebDavConfig
import com.xjtu.toolbox.core.net.webdav.WebDavObjectResult
import com.xjtu.toolbox.core.net.webdav.deleteObject
import com.xjtu.toolbox.core.net.webdav.getObject
import com.xjtu.toolbox.core.net.webdav.headObject
import com.xjtu.toolbox.core.net.webdav.putObject
import io.ktor.http.ContentType
import kotlinx.serialization.Serializable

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

@Serializable
data class SyncState(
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
    ) : SyncOutcome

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

interface SyncSnapshotProvider {
    val createdBy: String
    val appVersion: String
    val supportsBinaryFiles: Boolean get() = true
    val supportsSessions: Boolean get() = true
    fun accounts(): List<ArchiveAccount>
    fun readStores(): List<StoreSnapshot>
    fun readFiles(): List<ArchiveFile>
    fun readBinaryFiles(): List<ArchiveBinaryFile>
    fun importTarget(): ArchiveImportTarget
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
