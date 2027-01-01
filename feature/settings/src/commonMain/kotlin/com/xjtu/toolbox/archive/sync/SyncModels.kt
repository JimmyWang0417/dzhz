package com.xjtu.toolbox.archive.sync

import com.xjtu.toolbox.archive.ArchiveAccount
import com.xjtu.toolbox.archive.ArchiveBinaryFile
import com.xjtu.toolbox.archive.ArchiveFile
import com.xjtu.toolbox.archive.ArchiveRegistry.DeviceFormFactor
import com.xjtu.toolbox.archive.StoreSnapshot
import com.xjtu.toolbox.archive.StoreValue
import kotlinx.serialization.json.JsonObject

data class SyncBundle(
    val accounts: List<ArchiveAccount> = emptyList(),
    val accountIds: List<String> = accounts.map { it.accountId }.filter { it.isNotBlank() }.distinct().sorted(),
    val stores: List<StoreSnapshot> = emptyList(),
    val profileKeys: Map<String, Pair<StoreValue, Long?>> = emptyMap(),
    val files: List<ArchiveFile> = emptyList(),
    val binaryFiles: List<ArchiveBinaryFile> = emptyList(),
    val blobRefs: Map<String, SyncBlobRef> = emptyMap(),
    val blobBytes: Map<String, ByteArray> = emptyMap(),
    /** 读云端时摘出来的、不归本机管的内容，不参与合并。 */
    val held: SyncHeld = SyncHeld(),
)

data class MergeConfig(
    val formFactor: DeviceFormFactor,
    val syncSessions: Boolean = true,
    val syncMedia: Boolean = true,
    val syncProfile: Boolean = true,
    val force: Boolean = false,
    val supportsBinaryFiles: Boolean = true,
    val supportsSessions: Boolean = true,
    val supportsRowFamily: (String) -> Boolean = { true },
)

data class KeyMutation(val rawName: String, val key: String, val value: StoreValue?, val at: Long?)

data class FileMutation(val suffix: String, val relPath: String, val content: String?)

data class BinaryMutation(val suffix: String, val relPath: String, val bytes: ByteArray?) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is BinaryMutation && suffix == other.suffix && relPath == other.relPath &&
            ((bytes == null && other.bytes == null) || (bytes != null && other.bytes != null && bytes.contentEquals(other.bytes))))

    override fun hashCode(): Int =
        31 * (31 * suffix.hashCode() + relPath.hashCode()) + (bytes?.contentHashCode() ?: 0)
}

data class RowMutation(
    val relPath: String,
    val add: List<JsonObject>,
    val replace: List<JsonObject>,
    val removeBusinessKeys: Set<String>,
    /** 上传后需重试时，按本轮已解析的键还原尚未写入本地的行基线。null 代表旧基线没有这行。 */
    internal val previousHashes: Map<String, String?> = emptyMap(),
)

sealed interface MergeOutcome {
    data class Ok(
        val mergedAccounts: List<ArchiveAccount>,
        val mergedAccountIds: List<String>,
        val mergedSharedStores: List<StoreSnapshot>,
        val mergedSharedFiles: List<ArchiveFile>,
        val mergedProfile: Map<String, Pair<StoreValue, Long?>>,
        val mergedBlobs: Map<String, SyncBlobRef>,
        val blobsToUpload: Map<String, ByteArray>,
        val localKeyMutations: List<KeyMutation>,
        val localFileMutations: List<FileMutation>,
        val localBinaryMutations: List<BinaryMutation>,
        val localRowMutations: List<RowMutation>,
        val remoteChanged: Boolean,
        val localChanged: Boolean,
        val nextBaseline: SyncBaseline,
        val deletedKeysCount: Int,
    ) : MergeOutcome

    data class NeedsConfirmation(
        val reason: String,
        val deletedKeysCount: Int = 0,
        val localTotalKeys: Int = 0,
        val localAccounts: List<String> = emptyList(),
        val remoteAccounts: List<String> = emptyList(),
    ) : MergeOutcome
}
