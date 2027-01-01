package com.xjtu.toolbox.archive.sync

import com.xjtu.toolbox.archive.ArchiveNames
import com.xjtu.toolbox.archive.ArchivePaths
import com.xjtu.toolbox.archive.ArchiveRegistry
import com.xjtu.toolbox.archive.ArchiveRegistry.DeviceFormFactor
import com.xjtu.toolbox.archive.ArchiveRegistry.SyncClass
import com.xjtu.toolbox.archive.StoreArchive
import com.xjtu.toolbox.archive.StoreSnapshot
import com.xjtu.toolbox.archive.StoreValue
import com.xjtu.toolbox.util.Sha256

/** 将本地快照投影为无凭据、分槽位、媒体去重后的 [SyncBundle] 并判定快速 UpToDate。 */
internal object SyncBundleBuilder {

    /** [knownAccountIds]：云端和基线里出现过的账号。旧版本把它们的内容写进过本机，不归本机管的在这里就滤掉。 */
    fun buildLocalBundle(
        provider: SyncSnapshotProvider,
        options: SyncOptions,
        knownAccountIds: Collection<String> = emptyList(),
    ): SyncBundle {
        val effectiveSessions = options.syncSessions && provider.supportsSessions
        val (accounts, allStores, rawFiles) = provider.snapshot(effectiveSessions)
        val scope = SyncScope(provider, accounts, knownAccountIds)
        val rawStores = allStores.filter { scope.ownsStore(it.rawName) }
        val suffixes = accounts.map { it.suffix } + listOf("default", "_")
        val blobBytes = linkedMapOf<String, ByteArray>()
        val blobRefs = linkedMapOf<String, SyncBlobRef>()
        val stores = normalizeStores(rawStores, suffixes, options.syncMedia, blobBytes, blobRefs)
        val profileKeys = if (options.syncProfile) extractProfileKeys(rawStores, suffixes) else emptyMap()
        // 兼容仍提供完整文件列表的端，在公共层保留会话过滤。
        val files = rawFiles.filter { f ->
            if (!effectiveSessions && SyncSessionMerger.isSessionFile(f.relPath)) false
            else !isExcludedFileFamily(f.relPath) && scope.ownsFile(f.suffix, f.relPath)
        }
        val binaryFiles = if (options.syncMedia && provider.supportsBinaryFiles) {
            provider.readBinaryFiles().filter { scope.ownsFile(it.suffix, it.relPath) }.onEach { bf ->
                val sha = Sha256.hex(bf.bytes)
                blobBytes[sha] = bf.bytes
                val path = ArchivePaths.filePath(bf.suffix, bf.relPath)
                blobRefs[SyncValueCodec.blobRefKey(SyncValueCodec.KIND_BINARY_FILE, path)] = SyncBlobRef(
                    kind = SyncValueCodec.KIND_BINARY_FILE,
                    key = path,
                    sha256 = sha,
                    size = bf.bytes.size.toLong(),
                    mime = SyncValueCodec.mimeForPath(bf.relPath),
                )
            }
        } else {
            emptyList()
        }
        val bundle = SyncBundle(
            accounts = accounts,
            stores = stores,
            profileKeys = profileKeys,
            files = files,
            binaryFiles = binaryFiles,
            blobRefs = blobRefs,
            blobBytes = blobBytes,
        )
        return scope.splitShared(bundle).copy(held = SyncHeld())
    }

    fun normalizeStores(
        rawStores: List<StoreSnapshot>,
        suffixes: List<String>,
        syncMedia: Boolean,
        blobBytes: MutableMap<String, ByteArray>,
        blobRefs: MutableMap<String, SyncBlobRef>,
        preserveMediaEntries: Boolean = false,
    ): List<StoreSnapshot> {
        val ids = ArchiveNames.split(rawStores.map { it.rawName }, suffixes)
        return rawStores.zip(ids).mapNotNull { (snap, id) ->
            if (SyncValueCodec.isForbiddenStore(id.base, snap.rawName)) return@mapNotNull null
            val keys = linkedMapOf<String, StoreValue>()
            val writtenAt = linkedMapOf<String, Long>()
            snap.keys.forEach { (k, v) ->
                val cls = ArchiveRegistry.syncClassForKey(id.base, k)
                if (cls == SyncClass.CORE_SYNC) {
                    // 新增的督学名单在比较基线前就统一集合类型，避免网页字符串与 Android 集合反复互相覆盖。
                    // 其余已发布的 store 沿用旧哈希口径，以免存量基线误判删除。
                    keys[k] = if (id.base == "pidai_study") StoreArchive.declaredValue(id.base, k, v) else v
                    snap.writtenAt[k]?.let { writtenAt[k] = it }
                } else if (cls == SyncClass.OPTIONAL_HEAVY && id.base == "app_settings") {
                    if (syncMedia) {
                        keys[k] = normalizeMediaValue(id.base, k, v, blobBytes, blobRefs)
                        snap.writtenAt[k]?.let { writtenAt[k] = it }
                    } else if (preserveMediaEntries) {
                        keys[k] = v
                        snap.writtenAt[k]?.let { writtenAt[k] = it }
                    }
                }
            }
            if (keys.isEmpty()) null else StoreSnapshot(snap.rawName, keys, writtenAt)
        }
    }

    fun extractProfileKeys(
        rawStores: List<StoreSnapshot>,
        suffixes: List<String>,
    ): Map<String, Pair<StoreValue, Long?>> {
        val ids = ArchiveNames.split(rawStores.map { it.rawName }, suffixes)
        val out = linkedMapOf<String, Pair<StoreValue, Long?>>()
        rawStores.zip(ids).forEach { (snap, id) ->
            if (id.base != "app_settings" || id.suffix.isNotEmpty()) return@forEach
            snap.keys.forEach { (k, v) ->
                if (ArchiveRegistry.syncClassForKey(id.base, k) == SyncClass.PROFILE_SLOT) {
                    out[k] = v to snap.writtenAt[k]
                }
            }
        }
        return out
    }

    fun isExcludedFileFamily(relPath: String): Boolean {
        val root = relPath.substringBefore('/')
        return ArchiveRegistry.entryFor(root).syncClass == SyncClass.REBUILDABLE ||
            relPath == "media/download_tasks.json"
    }

    fun isFastUpToDate(
        base: SyncBaseline?,
        state: SyncState,
        local: SyncBundle,
        options: SyncOptions,
        formFactor: DeviceFormFactor,
        supportsBinaryFiles: Boolean = true,
        supportsSessions: Boolean = true,
        supportsRowFamily: (String) -> Boolean = { true },
    ): Boolean {
        if (base == null || base.rev != state.rev || base.sharedSha256 != state.sharedSha256) return false
        if (local.accountIds != state.accountIds || base.accountIds != state.accountIds) return false
        if (options.syncProfile) {
            if (state.profiles[formFactor.slotId]?.sha256.orEmpty() != base.profileSha256) return false
            if (local.profileKeys.keys != base.profileKeys.keys) return false
            if (!local.profileKeys.all { (k, v) -> base.profileKeys[k]?.hash == SyncValueCodec.hashValue(v.first) }) return false
        }
        val suffixes = (local.accounts.map { it.suffix } + listOf("default", "_")).distinct()
        val keyHashes = localKeyHashes(local, options)
        val baseKeys = if (options.syncMedia) base.keys else base.keys.filterKeys { !ThreeWayMerger.isSettingsMediaEntryKey(it, suffixes) }
        if (keyHashes.keys != baseKeys.keys) return false
        if (!keyHashes.all { (k, h) -> baseKeys[k]?.hash == h }) return false
        val fileHashes = local.files.filterNot { SyncRowMerger.isAnyRowFamily(it.relPath) }
            .associate { SyncValueCodec.fileKey(it.suffix, it.relPath) to SyncValueCodec.hashString(it.content) }
        val effectiveSessions = options.syncSessions && supportsSessions
        if (effectiveSessions && base.sessionsSkipped) return false
        val baseFiles = if (effectiveSessions) base.files else base.files.filterKeys { !isSessionKey(it) }
        if (fileHashes != baseFiles) return false
        if (options.syncMedia && supportsBinaryFiles) {
            val binHashes = local.binaryFiles.associate { SyncValueCodec.fileKey(it.suffix, it.relPath) to Sha256.hex(it.bytes) }
            if (binHashes != base.binaryHashes) return false
        }
        val localRowHashes = SyncRowMerger.hashLocalRows(local.files, supportsRowFamily)
        val baseRowHashes = base.rowHashes.filterKeys { SyncRowMerger.isSupportedHashKey(it, supportsRowFamily) }
        return localRowHashes == baseRowHashes
    }

    fun bundleDigest(bundle: SyncBundle): String {
        val sb = StringBuilder()
        bundle.accountIds.sorted().forEach { sb.append("a:").append(it).append('\n') }
        bundle.accounts.sortedBy { "${it.accountId}|${it.suffix}" }.forEach {
            sb.append("ac:").append(it.accountId).append('|').append(it.suffix).append('\n')
        }
        bundle.stores.sortedBy { it.rawName }.forEach { snap ->
            sb.append("s:").append(snap.rawName).append('\n')
            snap.keys.entries.sortedBy { it.key }.forEach { (k, v) ->
                sb.append("k:").append(k).append('=').append(SyncValueCodec.encodeValueJson(v, snap.writtenAt[k])).append('\n')
            }
        }
        bundle.profileKeys.entries.sortedBy { it.key }.forEach { (k, p) ->
            sb.append("p:").append(k).append('=').append(SyncValueCodec.encodeValueJson(p.first, p.second)).append('\n')
        }
        bundle.files.sortedWith(compareBy({ it.suffix }, { it.relPath })).forEach { f ->
            sb.append("f:").append(f.suffix).append('/').append(f.relPath).append('=').append(SyncValueCodec.hashString(f.content)).append('\n')
        }
        bundle.binaryFiles.sortedWith(compareBy({ it.suffix }, { it.relPath })).forEach { bf ->
            sb.append("b:").append(bf.suffix).append('/').append(bf.relPath).append('=').append(Sha256.hex(bf.bytes)).append('\n')
        }
        return Sha256.hex(sb.toString())
    }

    private fun localKeyHashes(local: SyncBundle, options: SyncOptions): Map<String, String> {
        val suffixes = local.accounts.map { it.suffix } + listOf("default", "_")
        val ids = ArchiveNames.split(local.stores.map { it.rawName }, suffixes)
        val out = linkedMapOf<String, String>()
        local.stores.zip(ids).forEach { (snap, id) ->
            if (SyncValueCodec.isForbiddenStore(id.base, snap.rawName)) return@forEach
            snap.keys.forEach { (k, v) ->
                val cls = ArchiveRegistry.syncClassForKey(id.base, k)
                if (cls == SyncClass.CORE_SYNC || (options.syncMedia && cls == SyncClass.OPTIONAL_HEAVY && id.base == "app_settings")) {
                    out[SyncValueCodec.entryKey(snap.rawName, k)] = SyncValueCodec.hashValue(v)
                }
            }
        }
        return out
    }

    private fun normalizeMediaValue(
        base: String,
        key: String,
        value: StoreValue,
        blobBytes: MutableMap<String, ByteArray>,
        blobRefs: MutableMap<String, SyncBlobRef>,
    ): StoreValue {
        if (value !is StoreValue.S || SyncValueCodec.blobShaOfMarker(value.v) != null) return value
        val (bytes, mime) = SyncValueCodec.decodeMediaBase64(value.v) ?: return value
        val sha = Sha256.hex(bytes)
        blobBytes[sha] = bytes
        val refKey = "$base/$key"
        blobRefs[SyncValueCodec.blobRefKey(SyncValueCodec.KIND_SETTINGS_MEDIA, refKey)] =
            SyncBlobRef(SyncValueCodec.KIND_SETTINGS_MEDIA, refKey, sha, bytes.size.toLong(), mime)
        return StoreValue.S(SyncValueCodec.toBlobMarker(sha))
    }

    private fun isSessionKey(key: String): Boolean {
        val slash = key.indexOf('/')
        return slash >= 0 && key.substring(slash + 1).startsWith("agent_sessions/")
    }
}
