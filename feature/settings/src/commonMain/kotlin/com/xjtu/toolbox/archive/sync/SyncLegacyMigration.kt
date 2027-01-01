package com.xjtu.toolbox.archive.sync

import com.xjtu.toolbox.archive.ArchiveAccount
import com.xjtu.toolbox.archive.ArchiveBinaryFile
import com.xjtu.toolbox.archive.ArchiveBinaryPaths
import com.xjtu.toolbox.archive.ArchiveCodec
import com.xjtu.toolbox.archive.ArchiveFile
import com.xjtu.toolbox.archive.ArchivePaths
import com.xjtu.toolbox.archive.ArchiveRegistry
import com.xjtu.toolbox.archive.ArchiveRegistry.SyncClass
import com.xjtu.toolbox.archive.ArchiveRowFamilies
import com.xjtu.toolbox.archive.ExportOptions
import com.xjtu.toolbox.archive.StoreArchive
import com.xjtu.toolbox.archive.StoreSnapshot
import com.xjtu.toolbox.archive.StoreValue
import com.xjtu.toolbox.settings.l10n.SettingsStrings
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.Sha256

/** 远端快照 / 旧版 `dzhz-archive.zip` 与 [SyncBundle]、标准预览包之间的转换。 */
internal object SyncLegacyMigration {

    fun bundleFromArchiveEntries(
        entries: Map<String, ByteArray>,
        profilePayload: SyncProfilePayload?,
        remoteState: SyncState?,
        downloadedBlobs: Map<String, ByteArray>,
        syncMedia: Boolean,
        includeBinaryFiles: Boolean = syncMedia,
    ): SyncBundle {
        val manifest = entries["manifest.json"]?.decodeToString()
            ?.let { runCatching { ArchiveCodec.decodeManifest(it) }.getOrNull() }
        val accounts = manifest?.accounts.orEmpty()
        val suffixes = accounts.map { it.suffix } + listOf("default", "_")
        val blobBytes = linkedMapOf<String, ByteArray>().apply { putAll(downloadedBlobs) }
        val blobRefs = linkedMapOf<String, SyncBlobRef>()
        remoteState?.blobs?.let { blobRefs.putAll(it) }

        val rawStores = entries.entries.mapNotNull { (path, bytes) ->
            val (base, suffix) = ArchivePaths.parseStorePath(path) ?: return@mapNotNull null
            if (SyncValueCodec.isForbiddenStore(base, ArchivePaths.rawStoreName(base, suffix))) return@mapNotNull null
            decodeStoreOrThrow(path, bytes)
        }
        val stores = SyncBundleBuilder.normalizeStores(
            rawStores,
            suffixes,
            syncMedia,
            blobBytes,
            blobRefs,
            preserveMediaEntries = true,
        )
        val profileKeys = if (profilePayload != null) {
            decodeProfilePayload(profilePayload)
        } else {
            SyncBundleBuilder.extractProfileKeys(rawStores, suffixes)
        }

        val files = mutableListOf<ArchiveFile>()
        val binaryFiles = mutableListOf<ArchiveBinaryFile>()
        entries.forEach { (path, bytes) ->
            val (relPath, suffix) = ArchivePaths.parseFilePath(path) ?: return@forEach
            if (ArchiveBinaryPaths.isBinaryRelPath(relPath)) {
                if (includeBinaryFiles) {
                    binaryFiles += ArchiveBinaryFile(suffix, relPath, bytes)
                    val hash = Sha256.hex(bytes)
                    if (!blobBytes.containsKey(hash)) blobBytes[hash] = bytes
                }
            } else if (!SyncBundleBuilder.isExcludedFileFamily(relPath)) {
                files += ArchiveFile(suffix, relPath, bytes.decodeToString())
            }
        }
        if (includeBinaryFiles && remoteState != null) {
            val strings = SettingsStrings.current
            remoteState.blobs.values.filter { it.kind == SyncValueCodec.KIND_BINARY_FILE }.forEach { ref ->
                val (relPath, suffix) = ArchivePaths.parseFilePath(ref.key)
                    ?: throw IllegalStateException(strings.syncErrInvalidBinaryPath(ref.key))
                val bytes = blobBytes[ref.sha256]
                    ?: throw IllegalStateException(strings.syncErrMissingBinary(ref.key))
                if (binaryFiles.none { it.suffix == suffix && it.relPath == relPath }) {
                    binaryFiles += ArchiveBinaryFile(suffix, relPath, bytes)
                }
            }
        }
        val accountIds = remoteState?.accountIds?.ifEmpty { null }
            ?: accounts.map { it.accountId }.filter { it.isNotBlank() }.distinct().sorted()
        return SyncBundle(accounts, accountIds, stores, profileKeys, files, binaryFiles, blobRefs, blobBytes)
    }

    fun encodeSharedSnapshotEntries(
        accounts: List<ArchiveAccount>,
        createdBy: String,
        appVersion: String,
        stores: List<StoreSnapshot>,
        files: List<ArchiveFile>,
        nowMs: Long,
    ): Map<String, ByteArray> = StoreArchive.exportBinary(
        accounts = accounts,
        createdBy = createdBy,
        appVersion = appVersion,
        stores = stores,
        files = files,
        binaryFiles = emptyList(),
        options = ExportOptions(includeCredentials = false, now = { nowMs }),
        now = nowMs,
    )

    fun encodeProfilePayload(
        slotId: String,
        updatedAt: Long,
        updatedBy: String,
        keys: Map<String, Pair<StoreValue, Long?>>,
    ): SyncProfilePayload = SyncProfilePayload(
        slotId = slotId,
        updatedAt = updatedAt,
        updatedBy = updatedBy,
        keys = keys.entries.sortedBy { it.key }.associate { (k, pair) ->
            k to SyncValueCodec.encodeValueJson(pair.first, pair.second)
        },
    )

    fun decodeProfilePayload(payload: SyncProfilePayload): Map<String, Pair<StoreValue, Long?>> =
        payload.keys.entries.mapNotNull { (k, raw) ->
            if (ArchiveRegistry.syncClassForKey("app_settings", k) != SyncClass.PROFILE_SLOT) return@mapNotNull null
            val decoded = SyncValueCodec.decodeValueJson(raw)
                ?: throw IllegalStateException(SettingsStrings.current.syncErrInvalidProfileKey(k))
            k to decoded
        }.toMap()

    /** 把远端统一目录重组为标准 zip 条目，供 `ArchiveImportDialog` 预览。 */
    fun reassembleArchiveEntries(
        sharedEntries: Map<String, ByteArray>,
        profilePayload: SyncProfilePayload?,
        remoteState: SyncState,
        blobs: Map<String, ByteArray>,
        createdBy: String,
        appVersion: String,
        nowMs: Long,
    ): Map<String, ByteArray> {
        val manifest = sharedEntries["manifest.json"]?.decodeToString()
            ?.let { runCatching { ArchiveCodec.decodeManifest(it) }.getOrNull() }
        val accounts = manifest?.accounts.orEmpty()
        // 旧桌面版把自建日程整段又存了一份。新版只更新按行的那份，这份可能是旧的，不能盖回去。
        val rowsByFile = ArchivePaths.filePath("", ArchiveRowFamilies.CUSTOM_COURSES_REL) in sharedEntries
        val stores = sharedEntries.entries.mapNotNull { (path, bytes) ->
            val (base, suffix) = ArchivePaths.parseStorePath(path) ?: return@mapNotNull null
            if (rowsByFile && base == ArchiveRowFamilies.Family.CUSTOM_COURSES.key) return@mapNotNull null
            if (SyncValueCodec.isForbiddenStore(base, ArchivePaths.rawStoreName(base, suffix))) return@mapNotNull null
            decodeStoreOrThrow(path, bytes)
        }.map { materializeMediaMarkers(it, blobs) }.toMutableList()
        mergeProfileIntoStores(stores, profilePayload)

        val files = sharedEntries.entries.mapNotNull { (path, bytes) ->
            val (relPath, suffix) = ArchivePaths.parseFilePath(path) ?: return@mapNotNull null
            if (ArchiveBinaryPaths.isBinaryRelPath(relPath)) return@mapNotNull null
            ArchiveFile(suffix, relPath, bytes.decodeToString())
        }
        val strings = SettingsStrings.current
        val binaries = remoteState.blobs.values.filter { it.kind == SyncValueCodec.KIND_BINARY_FILE }.map { ref ->
            val (relPath, suffix) = ArchivePaths.parseFilePath(ref.key)
                ?: throw IllegalStateException(strings.syncErrInvalidBinaryPath(ref.key))
            val bytes = blobs[ref.sha256]
                ?: throw IllegalStateException(strings.syncErrMissingBinary(ref.key))
            ArchiveBinaryFile(suffix, relPath, bytes)
        }
        return StoreArchive.exportBinary(
            accounts = accounts,
            createdBy = createdBy,
            appVersion = appVersion,
            stores = stores,
            files = files,
            binaryFiles = binaries,
            options = ExportOptions(includeCredentials = false, now = { nowMs }),
            now = nowMs,
        )
    }

    /** 快照清单里的账号。 */
    fun accountIdsOf(entries: Map<String, ByteArray>): List<String> = entries[SyncScope.MANIFEST]?.decodeToString()
        ?.let { runCatching { ArchiveCodec.decodeManifest(it) }.getOrNull() }
        ?.accounts.orEmpty().map { it.accountId }

    fun decodeState(bytes: ByteArray): SyncState? =
        runCatching { AppJson.decodeFromString<SyncState>(bytes.decodeToString()) }.getOrNull()

    fun decodeProfile(bytes: ByteArray): SyncProfilePayload? =
        runCatching { AppJson.decodeFromString<SyncProfilePayload>(bytes.decodeToString()) }.getOrNull()

    fun extractBlobShasFromEntries(entries: Map<String, ByteArray>): Set<String> {
        val shas = linkedSetOf<String>()
        entries.forEach { (path, bytes) ->
            val (base, _) = ArchivePaths.parseStorePath(path) ?: return@forEach
            if (base != "app_settings") return@forEach
            val snap = decodeStoreOrThrow(path, bytes)
            snap.keys.values.filterIsInstance<StoreValue.S>().forEach { v ->
                SyncValueCodec.blobShaOfMarker(v.v)?.let(shas::add)
            }
        }
        return shas
    }

    /** 写到哪份存储由内容里的名字决定，和路径对不上的当作坏了。 */
    private fun decodeStoreOrThrow(path: String, bytes: ByteArray): StoreSnapshot =
        runCatching {
            val record = ArchiveCodec.decodeStore(bytes.decodeToString())
            check(ArchivePaths.parseStorePath(path) == record.base to record.suffix)
            record.snapshot
        }
            .getOrElse { throw IllegalStateException(SettingsStrings.current.syncErrStoreDecode(path), it) }

    private fun mergeProfileIntoStores(stores: MutableList<StoreSnapshot>, profilePayload: SyncProfilePayload?) {
        val profileKeys = profilePayload?.let(::decodeProfilePayload).orEmpty()
        if (profileKeys.isEmpty()) return
        val idx = stores.indexOfFirst { it.rawName == "app_settings" }
        val keys = linkedMapOf<String, StoreValue>()
        val at = linkedMapOf<String, Long>()
        if (idx >= 0) {
            keys.putAll(stores[idx].keys)
            at.putAll(stores[idx].writtenAt)
        }
        profileKeys.forEach { (k, pair) ->
            keys[k] = pair.first
            pair.second?.let { at[k] = it }
        }
        val updated = StoreSnapshot("app_settings", keys, at)
        if (idx >= 0) stores[idx] = updated else stores += updated
    }

    private fun materializeMediaMarkers(snap: StoreSnapshot, blobs: Map<String, ByteArray>): StoreSnapshot {
        if (snap.rawName != "app_settings") return snap
        val keys = snap.keys.mapValues { (k, v) ->
            val sha = (v as? StoreValue.S)?.let { SyncValueCodec.blobShaOfMarker(it.v) }
            if (sha != null && ArchiveRegistry.syncClassForKey("app_settings", k) == SyncClass.OPTIONAL_HEAVY) {
                val bytes = blobs[sha] ?: throw IllegalStateException(SettingsStrings.current.syncErrMissingMedia(sha))
                StoreValue.S(SyncValueCodec.encodeBase64(bytes))
            } else v
        }
        return snap.copy(keys = keys)
    }
}
