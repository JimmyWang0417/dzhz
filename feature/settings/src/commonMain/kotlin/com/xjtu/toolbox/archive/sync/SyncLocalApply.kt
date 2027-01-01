package com.xjtu.toolbox.archive.sync

import com.xjtu.toolbox.profile.reloadPersonalSettings
import com.xjtu.toolbox.archive.ArchiveImportTarget
import com.xjtu.toolbox.archive.ArchiveNames
import com.xjtu.toolbox.archive.ArchiveRedLines
import com.xjtu.toolbox.archive.ArchiveRegistry
import com.xjtu.toolbox.archive.ArchiveRegistry.SyncClass
import com.xjtu.toolbox.archive.StoreSnapshot
import com.xjtu.toolbox.archive.StoreValue
import com.xjtu.toolbox.settings.l10n.SettingsStrings

internal data class TypedEntry(
    val rawName: String,
    val base: String,
    val suffix: String,
    val key: String,
    val value: StoreValue,
    val at: Long?,
    val hash: String,
)

/** 将合并结果回写到本地，并在应用前录制可撤销快照。 */
internal object SyncLocalApply {

    private class ApplyPlan(
        val target: ArchiveImportTarget,
        val keyMutations: List<KeyMutation>,
        val fileMutations: List<FileMutation>,
    )

    private fun plan(provider: SyncSnapshotProvider, ok: MergeOutcome.Ok): ApplyPlan? {
        if (!ok.localChanged) return null
        val target = provider.importTarget()
        val accountIdBySuffix = ok.mergedAccounts.associate { it.suffix to it.accountId.takeIf(String::isNotBlank) }
        val keyMutations = ok.localKeyMutations.filterNot { SyncValueCodec.isForbiddenStore(it.rawName, it.rawName) }
        val fileMutations = ok.localFileMutations.mapNotNull { it.forLocal(target, accountIdBySuffix[it.suffix]) }
        if (keyMutations.isEmpty() && fileMutations.isEmpty() && ok.localBinaryMutations.isEmpty() && ok.localRowMutations.isEmpty()) {
            return null
        }
        return ApplyPlan(target, keyMutations, fileMutations)
    }

    /** 换成本机的文件名和写法；本机写不了 ⇒ null。 */
    private fun FileMutation.forLocal(target: ArchiveImportTarget, accountId: String?): FileMutation? {
        val localRelPath = target.fileRelPath(suffix, accountId, relPath) ?: return null
        val localContent = content?.let { target.fileContent(suffix, accountId, relPath, it) ?: return null }
        return FileMutation(suffix, localRelPath, localContent)
    }

    /** 云端有、本机却写不进去的文件。不能记进基线，否则下次同步会当成本机删了。 */
    fun unwritableFiles(provider: SyncSnapshotProvider, ok: MergeOutcome.Ok): Set<String> {
        val target = provider.importTarget()
        val accountIdBySuffix = ok.mergedAccounts.associate { it.suffix to it.accountId.takeIf(String::isNotBlank) }
        return ok.localFileMutations.filter { it.content != null && it.forLocal(target, accountIdBySuffix[it.suffix]) == null }
            .mapTo(mutableSetOf()) { SyncValueCodec.fileKey(it.suffix, it.relPath) }
    }

    private fun record(rollbackStore: SyncRollbackStore, plan: ApplyPlan, ok: MergeOutcome.Ok, rev: Long, ts: Long) {
        rollbackStore.record(
            rollbackStore.captureBeforeApply(
                id = "sync-$rev-$ts", createdAtMs = ts, rev = rev, target = plan.target,
                keyMutations = plan.keyMutations, fileMutations = plan.fileMutations,
                binaryMutations = ok.localBinaryMutations, rowMutations = ok.localRowMutations,
                pending = true,
            )
        )
    }

    /**
     * 在发布远端 manifest 之前写入持久化的待应用日志（pending），
     * 这样提交后本地应用失败/进程中断时仍可恢复。无本地变更时返回 false。
     */
    fun recordJournal(
        rollbackStore: SyncRollbackStore,
        provider: SyncSnapshotProvider,
        ok: MergeOutcome.Ok,
        rev: Long,
        ts: Long,
    ): Result<Boolean> = runCatching {
        val p = plan(provider, ok) ?: return@runCatching false
        record(rollbackStore, p, ok, rev, ts)
        true
    }

    fun applyLocalChanges(
        rollbackStore: SyncRollbackStore,
        provider: SyncSnapshotProvider,
        ok: MergeOutcome.Ok,
        rev: Long,
        ts: Long,
        journaled: Boolean = false,
    ): Result<Unit> = runCatching {
        val p = plan(provider, ok) ?: return@runCatching
        val target = p.target
        val keyMutations = p.keyMutations
        val fileMutations = p.fileMutations
        if (!journaled) record(rollbackStore, p, ok, rev, ts)
        val strings = SettingsStrings.current
        keyMutations.forEach { m ->
            if (m.value == null) {
                if (!ArchiveRedLines.isProtected(m.rawName)) {
                    val removed = target.removeKey(m.rawName, m.key)
                    if (!removed && target.readStore(m.rawName)?.keys?.containsKey(m.key) == true) {
                        error(strings.syncErrRemoveKey(m.rawName, m.key))
                    }
                }
            } else {
                target.putKey(m.rawName, m.key, m.value, m.at)
            }
        }
        fileMutations.forEach { m ->
            if (m.content == null) {
                val removed = target.removeFile(m.suffix, m.relPath)
                if (!removed && target.readFile(m.suffix, m.relPath) != null) {
                    error(strings.syncErrRemoveFile(m.relPath))
                }
            } else {
                target.putFile(m.suffix, m.relPath, m.content)
            }
        }
        ok.localBinaryMutations.forEach { m ->
            if (m.bytes == null) {
                val removed = target.removeFile(m.suffix, m.relPath)
                if (!removed && target.readBinaryFile(m.suffix, m.relPath) != null) {
                    error(strings.syncErrRemoveBinary(m.relPath))
                }
            } else {
                target.putBinaryFile(m.suffix, m.relPath, m.bytes)
            }
        }
        ok.localRowMutations.forEach { m ->
            if (!SyncRowMerger.applyMutation(target, m)) {
                error(strings.syncErrWriteRows(m.relPath))
            }
        }
    }.also { reloadPersonalSettings() }

    fun flattenSharedStores(
        stores: List<StoreSnapshot>,
        suffixes: List<String>,
        syncMedia: Boolean,
    ): Map<String, TypedEntry> {
        val ids = ArchiveNames.split(stores.map { it.rawName }, suffixes)
        val out = linkedMapOf<String, TypedEntry>()
        stores.zip(ids).forEach { (snap, id) ->
            if (SyncValueCodec.isForbiddenStore(id.base, snap.rawName)) return@forEach
            snap.keys.forEach { (key, value) ->
                val cls = ArchiveRegistry.syncClassForKey(id.base, key)
                if (cls == SyncClass.CORE_SYNC || (syncMedia && cls == SyncClass.OPTIONAL_HEAVY && id.base == "app_settings")) {
                    out[SyncValueCodec.entryKey(snap.rawName, key)] =
                        TypedEntry(snap.rawName, id.base, id.suffix, key, value, snap.writtenAt[key], SyncValueCodec.hashValue(value))
                }
            }
        }
        return out
    }

    fun registerMediaRef(entry: TypedEntry, allBlobs: Map<String, ByteArray>, refs: MutableMap<String, SyncBlobRef>) {
        if (entry.base != "app_settings" || ArchiveRegistry.syncClassForKey(entry.base, entry.key) != SyncClass.OPTIONAL_HEAVY) return
        val sha = (entry.value as? StoreValue.S)?.let { SyncValueCodec.blobShaOfMarker(it.v) } ?: return
        val bytes = allBlobs[sha] ?: return
        val key = "${entry.base}/${entry.key}"
        refs[SyncValueCodec.blobRefKey(SyncValueCodec.KIND_SETTINGS_MEDIA, key)] =
            SyncBlobRef(SyncValueCodec.KIND_SETTINGS_MEDIA, key, sha, bytes.size.toLong(), SyncValueCodec.sniffMime(bytes))
    }

    fun materializeForLocal(value: StoreValue, allBlobs: Map<String, ByteArray>): StoreValue {
        val sha = (value as? StoreValue.S)?.let { SyncValueCodec.blobShaOfMarker(it.v) } ?: return value
        return allBlobs[sha]?.let { StoreValue.S(SyncValueCodec.encodeBase64(it)) } ?: value
    }

    fun rebuildStores(entries: Map<String, TypedEntry>): List<StoreSnapshot> =
        entries.values.groupBy { it.rawName }.entries.sortedBy { it.key }.map { (rawName, list) ->
            val keys = linkedMapOf<String, StoreValue>()
            val writtenAt = linkedMapOf<String, Long>()
            list.sortedBy { it.key }.forEach { e ->
                keys[e.key] = e.value
                e.at?.let { writtenAt[e.key] = it }
            }
            StoreSnapshot(rawName, keys, writtenAt)
        }
}
