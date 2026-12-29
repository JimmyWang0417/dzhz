package com.xjtu.toolbox.archive.sync

import com.xjtu.toolbox.archive.ArchiveNames
import com.xjtu.toolbox.archive.ArchiveRedLines
import com.xjtu.toolbox.archive.ArchiveRegistry
import com.xjtu.toolbox.archive.ArchiveRegistry.SyncClass
import com.xjtu.toolbox.archive.StoreSnapshot
import com.xjtu.toolbox.archive.StoreValue
import com.xjtu.toolbox.settings.l10n.SettingsStrings

/** 纯函数 `(base, local, remote)` 三方合并器：零 I/O、零凭据、保护红线与设备本地键。 */
object ThreeWayMerger {

    fun merge(base: SyncBaseline?, local: SyncBundle, remote: SyncBundle, config: MergeConfig): MergeOutcome {
        val localAcc = local.accountIds.toSet()
        val remoteAcc = remote.accountIds.toSet()
        val strings = SettingsStrings.current
        if (!config.force && localAcc.isNotEmpty() && remoteAcc.isNotEmpty() && localAcc != remoteAcc) {
            return MergeOutcome.NeedsConfirmation(
                reason = strings.syncConfirmAccountsMismatch,
                localAccounts = local.accountIds,
                remoteAccounts = remote.accountIds,
            )
        }
        val allAccounts = (local.accounts + remote.accounts)
            .distinctBy { "${it.accountId}|${it.suffix}" }
            .sortedBy { it.suffix }
        val suffixes = allAccounts.map { it.suffix } + listOf("default", "_")
        val allBlobs = linkedMapOf<String, ByteArray>().apply {
            putAll(remote.blobBytes)
            putAll(local.blobBytes)
        }
        val localKv = SyncLocalApply.flattenSharedStores(local.stores, suffixes, config.syncMedia)
        val remoteKv = SyncLocalApply.flattenSharedStores(remote.stores, suffixes, config.syncMedia)
        val kv = mergeKv(base?.keys.orEmpty(), localKv, remoteKv, allBlobs)
        val profile = mergeProfile(base?.profileKeys.orEmpty(), local.profileKeys, remote.profileKeys, config.syncProfile)
        val keyMutations = kv.mutations + profile.mutations
        val deletedKeys = keyMutations.count { it.value == null }
        val localTotal = localKv.size + if (config.syncProfile) local.profileKeys.size else 0
        if (!config.force && deletedKeys > 0 && localTotal >= 10 && deletedKeys * 10 > localTotal * 3) {
            return MergeOutcome.NeedsConfirmation(
                reason = strings.syncConfirmDeletesThreshold(deletedKeys, localTotal),
                deletedKeysCount = deletedKeys,
                localTotalKeys = localTotal,
                localAccounts = local.accountIds,
                remoteAccounts = remote.accountIds,
            )
        }
        val effectiveSessions = config.syncSessions && config.supportsSessions
        val sessions = SyncSessionMerger.mergeSessions(
            base?.files.orEmpty(),
            local.files,
            remote.files,
            effectiveSessions,
        )
        val rows = SyncRowMerger.merge(base?.rowHashes.orEmpty(), local.files, remote.files, config.supportsRowFamily)
        val plains = SyncFileAndBlobMerger.mergePlainFiles(base?.files.orEmpty(), local.files, remote.files)
        val bins = SyncFileAndBlobMerger.mergeBinaries(
            base?.binaryHashes.orEmpty(),
            local,
            remote,
            config.syncMedia,
            config.supportsBinaryFiles,
        )

        val mergedBlobs = linkedMapOf<String, SyncBlobRef>().apply {
            putAll(kv.blobRefs)
            putAll(bins.blobRefs)
        }
        if (!config.syncMedia) {
            remote.blobRefs.filterValues { it.kind == SyncValueCodec.KIND_SETTINGS_MEDIA }
                .forEach { (k, v) -> if (!mergedBlobs.containsKey(k)) mergedBlobs[k] = v }
        }
        val uploads = SyncFileAndBlobMerger.computeUploads(mergedBlobs, remote.blobRefs, allBlobs)
        val mergedAccountIds = (local.accountIds + remote.accountIds).distinct().sorted()
        val mergedFiles = (plains.mergedFiles + sessions.mergedFiles + rows.mergedFiles)
            .sortedWith(compareBy({ it.suffix }, { it.relPath }))
        val fileMutations = plains.mutations + sessions.localMutations
        val remoteChanged = kv.remoteChanged || profile.remoteChanged || sessions.remoteChanged ||
            rows.remoteChanged || plains.remoteChanged || bins.remoteChanged ||
            uploads.isNotEmpty() || mergedAccountIds != remote.accountIds
        val localChanged = keyMutations.isNotEmpty() || fileMutations.isNotEmpty() ||
            bins.mutations.isNotEmpty() || rows.localMutations.isNotEmpty()
        val mergedSharedStores = SyncLocalApply.rebuildStores(
            keepRemoteEntries(kv.mergedEntries, remote.stores, suffixes, config.syncMedia),
        )
        val nextKeys = if (config.syncMedia) kv.baseline else LinkedHashMap(kv.baseline).apply {
            base?.keys.orEmpty().forEach { (k, v) ->
                if (isSettingsMediaEntryKey(k, suffixes) && !containsKey(k)) put(k, v)
            }
        }
        return MergeOutcome.Ok(
            mergedAccounts = allAccounts,
            mergedAccountIds = mergedAccountIds,
            mergedSharedStores = mergedSharedStores,
            mergedSharedFiles = mergedFiles,
            mergedProfile = profile.merged,
            mergedBlobs = mergedBlobs,
            blobsToUpload = uploads,
            localKeyMutations = keyMutations,
            localFileMutations = fileMutations,
            localBinaryMutations = bins.mutations,
            localRowMutations = rows.localMutations,
            remoteChanged = remoteChanged,
            localChanged = localChanged,
            nextBaseline = SyncBaseline(
                keys = nextKeys,
                profileKeys = profile.baseline,
                files = plains.hashes + sessions.fileHashes,
                binaryHashes = bins.hashes,
                rowHashes = rows.rowHashes,
                accountIds = mergedAccountIds,
                sessionsSkipped = !effectiveSessions,
            ),
            deletedKeysCount = deletedKeys,
        )
    }

    internal fun isSettingsMediaEntryKey(entryKey: String, suffixes: List<String>): Boolean {
        val colon = entryKey.indexOf(':')
        if (colon <= 0) return false
        val len = entryKey.substring(0, colon).toIntOrNull() ?: return false
        val start = colon + 1
        val slash = start + len
        if (slash >= entryKey.length || entryKey[slash] != '/') return false
        val rawName = entryKey.substring(start, slash)
        val key = entryKey.substring(slash + 1)
        val base = ArchiveNames.split(listOf(rawName), suffixes).first().base
        return base == "app_settings" && ArchiveRegistry.syncClassForKey("app_settings", key) == SyncClass.OPTIONAL_HEAVY
    }

    private data class KvResult(
        val mergedEntries: Map<String, TypedEntry>,
        val mutations: List<KeyMutation>,
        val baseline: Map<String, BaselineKeyEntry>,
        val blobRefs: Map<String, SyncBlobRef>,
        val remoteChanged: Boolean,
    )

    private fun mergeKv(
        base: Map<String, BaselineKeyEntry>,
        local: Map<String, TypedEntry>,
        remote: Map<String, TypedEntry>,
        allBlobs: Map<String, ByteArray>,
    ): KvResult {
        val merged = linkedMapOf<String, TypedEntry>()
        val mutations = mutableListOf<KeyMutation>()
        val baseline = linkedMapOf<String, BaselineKeyEntry>()
        val blobRefs = linkedMapOf<String, SyncBlobRef>()
        var remoteChanged = false
        for (ek in (local.keys + remote.keys).distinct().sorted()) {
            val l = local[ek]
            val r = remote[ek]
            val winner = pickKvWinner(base[ek], l, r)
            if (winner == null) {
                val sample = l ?: r ?: continue
                if (l != null && (ArchiveRedLines.isProtected(sample.base) || ArchiveRedLines.isProtected(sample.rawName))) {
                    merged[ek] = l
                    baseline[ek] = BaselineKeyEntry(l.hash, l.at)
                    continue
                }
                if (l != null) mutations += KeyMutation(l.rawName, l.key, null, null)
                if (r != null) remoteChanged = true
                continue
            }
            merged[ek] = winner
            baseline[ek] = BaselineKeyEntry(winner.hash, winner.at)
            SyncLocalApply.registerMediaRef(winner, allBlobs, blobRefs)
            if (l == null || l.hash != winner.hash) {
                mutations += KeyMutation(winner.rawName, winner.key, SyncLocalApply.materializeForLocal(winner.value, allBlobs), winner.at)
            }
            if (r == null || r.hash != winner.hash) remoteChanged = true
        }
        return KvResult(merged, mutations, baseline, blobRefs, remoteChanged)
    }

    private fun pickKvWinner(b: BaselineKeyEntry?, l: TypedEntry?, r: TypedEntry?): TypedEntry? = when {
        l == null && r == null -> null
        l == null -> if (b != null && b.hash == r!!.hash) null else r
        r == null -> if (b != null && b.hash == l.hash) null else l
        l.hash == r.hash -> if (l.at != null) l else r
        b != null && l.hash == b.hash -> r
        b != null && r.hash == b.hash -> l
        r.at != null && l.at != null && r.at > l.at -> r
        else -> l
    }

    private data class ProfileResult(
        val merged: Map<String, Pair<StoreValue, Long?>>,
        val mutations: List<KeyMutation>,
        val baseline: Map<String, BaselineKeyEntry>,
        val remoteChanged: Boolean,
    )

    private fun mergeProfile(
        base: Map<String, BaselineKeyEntry>,
        local: Map<String, Pair<StoreValue, Long?>>,
        remote: Map<String, Pair<StoreValue, Long?>>,
        syncProfile: Boolean,
    ): ProfileResult {
        if (!syncProfile) return ProfileResult(remote, emptyList(), base, remoteChanged = false)
        val lMap = local.mapValues { (k, p) -> TypedEntry("app_settings", "app_settings", "", k, p.first, p.second, SyncValueCodec.hashValue(p.first)) }
        val rMap = remote.mapValues { (k, p) -> TypedEntry("app_settings", "app_settings", "", k, p.first, p.second, SyncValueCodec.hashValue(p.first)) }
        val kv = mergeKv(base, lMap, rMap, emptyMap())
        return ProfileResult(kv.mergedEntries.mapValues { (_, e) -> e.value to e.at }, kv.mutations, kv.baseline, kv.remoteChanged)
    }

    /**
     * 本机不参与同步、但远端得原样留着的：没开媒体同步时的图片，和旧版还在同步的手账计数
     * （从远端拿掉的话，还没升级的设备会当成被删，把自己那份也清掉）。
     */
    private fun keepRemoteEntries(
        merged: Map<String, TypedEntry>,
        remoteStores: List<StoreSnapshot>,
        suffixes: List<String>,
        syncMedia: Boolean,
    ): Map<String, TypedEntry> {
        val out = LinkedHashMap(merged)
        val ids = ArchiveNames.split(remoteStores.map { it.rawName }, suffixes)
        remoteStores.zip(ids).forEach { (snap, id) ->
            val counters = id.base in ArchiveRegistry.usageCounters
            if (!counters && (syncMedia || id.base != "app_settings")) return@forEach
            snap.keys.forEach { (k, v) ->
                if (counters || ArchiveRegistry.syncClassForKey("app_settings", k) == SyncClass.OPTIONAL_HEAVY) {
                    val ek = SyncValueCodec.entryKey(snap.rawName, k)
                    if (!out.containsKey(ek)) out[ek] = TypedEntry(snap.rawName, id.base, id.suffix, k, v, snap.writtenAt[k], SyncValueCodec.hashValue(v))
                }
            }
        }
        return out
    }
}
