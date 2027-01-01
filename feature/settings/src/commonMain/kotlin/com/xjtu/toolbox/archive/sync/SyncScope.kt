package com.xjtu.toolbox.archive.sync

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountPreferences
import com.xjtu.toolbox.archive.ArchiveAccount
import com.xjtu.toolbox.archive.ArchiveBinaryPaths
import com.xjtu.toolbox.archive.ArchiveCodec
import com.xjtu.toolbox.archive.ArchiveFile
import com.xjtu.toolbox.archive.ArchiveNames
import com.xjtu.toolbox.archive.ArchivePaths
import com.xjtu.toolbox.archive.ArchiveRowFamilies
import com.xjtu.toolbox.archive.ArchiveScoreReport
import com.xjtu.toolbox.archive.StoreSnapshot
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.Sha256
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * 一轮同步里哪些数据归本机管。
 *
 * 云端快照里还有没在本机登录的账号、别的端自己的存储和文件。引擎拿两边的差别推断删除，
 * 这些本机一直没有的会被当成用户删掉了，其他设备下次同步就真的删。所以读本机和读云端都先按这里筛一遍，
 * 归本机的才参与合并、写回和基线；云端其余的摘进 [SyncHeld]，上传时原样放回。
 *
 * [knownAccountIds] 是云端和基线里出现过的账号，用来认出存储名和键名末尾是谁的后缀。
 */
internal class SyncScope(
    private val provider: SyncSnapshotProvider,
    private val accounts: List<ArchiveAccount>,
    knownAccountIds: Collection<String>,
) {
    val accountIds: List<String> = accounts.map { it.accountId }.filter { it.isNotBlank() }.distinct().sorted()
    private val others = knownAccountIds.filter { it.isNotBlank() && !provider.ownsAccount(it, accounts) }.distinct()
    private val suffixOwned = mutableMapOf<String, Boolean>()
    private val storeOwned = mutableMapOf<String, Boolean>()
    private val otherSuffixes = others.flatMap { listOf(AccountContext.suffixFor(it), AccountContext.scheduleSuffix(it)) }
        .filterNot(::ownsSuffix).distinct()
    private val suffixes = accounts.map { it.suffix } + ANONYMOUS_SUFFIXES + otherSuffixes

    /** 同一份规则，再多认几个云端的账号。 */
    fun knowing(moreAccountIds: Collection<String>) = SyncScope(provider, accounts, others + moreAccountIds)

    private fun ownsSuffix(suffix: String): Boolean = suffixOwned.getOrPut(suffix) {
        suffix.isEmpty() || suffix in ANONYMOUS_SUFFIXES || provider.ownsSuffix(suffix, accounts)
    }

    fun ownsStore(rawName: String): Boolean = storeOwned.getOrPut(rawName) {
        val id = ArchiveNames.split(listOf(rawName), suffixes).single()
        // 自建日程整段存在一个键里，各账号混在一起，只按行同步，见 [splitShared]
        id.suffix !in otherSuffixes && id.base != ArchiveRowFamilies.Family.CUSTOM_COURSES.key &&
            provider.acceptsStore(id.base, id.suffix)
    }

    fun ownsKey(rawName: String, key: String): Boolean =
        others.none { AccountPreferences.isSharedKeyOf(rawName, key, it) } ||
            accountIds.any { AccountPreferences.isSharedKeyOf(rawName, key, it) }

    fun ownsFile(suffix: String, relPath: String): Boolean = ownsSuffix(suffix) && when {
        ArchiveRowFamilies.of(relPath) != null -> suffix.isEmpty()
        ArchiveScoreReport.isFamily(relPath) -> relPath == ArchiveScoreReport.CANONICAL_REL
        SyncSessionMerger.isSessionFile(relPath) -> SyncSessionMerger.isMergeable(relPath)
        else -> true
    } && provider.acceptsFile(suffix, relPath)

    /** 行里没写账号的归本机。 */
    private fun ownsRowOf(accountId: String?): Boolean = accountId.isNullOrBlank() || provider.ownsAccount(accountId, accounts)

    private fun ownsEntry(path: String): Boolean {
        if (path == MANIFEST) return true
        ArchivePaths.parseStorePath(path)?.let { (base, suffix) ->
            return ownsSuffix(suffix) && ownsStore(ArchivePaths.rawStoreName(base, suffix))
        }
        return ArchivePaths.parseFilePath(path)?.let { (relPath, suffix) -> ownsFile(suffix, relPath) } == true
    }

    private fun ownsBlob(ref: SyncBlobRef): Boolean = ref.kind != SyncValueCodec.KIND_BINARY_FILE || ownsEntry(ref.key)

    /** 把快照的条目分成归本机的和要原样留着的。凭据和不进快照的文件两边都不要，图片另外按内容存。 */
    fun split(entries: Map<String, ByteArray>): Pair<Map<String, ByteArray>, SyncHeld> {
        val (mine, rest) = entries.entries.partition { ownsEntry(it.key) }
        val held = rest.filter { (path, _) ->
            val store = ArchivePaths.parseStorePath(path)
            val file = ArchivePaths.parseFilePath(path)
            when {
                store != null -> !SyncValueCodec.isForbiddenStore(store.first, ArchivePaths.rawStoreName(store.first, store.second))
                file != null -> !ArchiveBinaryPaths.isBinaryRelPath(file.first) && !SyncBundleBuilder.isExcludedFileFamily(file.first)
                else -> true
            }
        }
        return mine.associate { it.key to it.value } to SyncHeld(entries = held.associate { it.key to it.value })
    }

    /** 云端的图片引用：归本机的，和要原样留着的。 */
    fun splitBlobs(blobs: Map<String, SyncBlobRef>): Pair<Map<String, SyncBlobRef>, Map<String, SyncBlobRef>> {
        val (mine, rest) = blobs.entries.partition { ownsBlob(it.value) }
        return mine.associate { it.key to it.value } to rest.associate { it.key to it.value }
    }

    /** 几个账号合在一起存的内容逐条分：全局存储里按账号起名的键、带账号列的表行。 */
    fun splitShared(bundle: SyncBundle): SyncBundle {
        val heldStores = mutableListOf<StoreSnapshot>()
        val stores = bundle.stores.mapNotNull { store ->
            val rest = store.keys.keys.filterNot { ownsKey(store.rawName, it) }.toSet()
            if (rest.isEmpty()) return@mapNotNull store
            heldStores += store.only { it in rest }
            store.only { it !in rest }.takeIf { it.keys.isNotEmpty() }
        }
        val heldRows = mutableMapOf<String, List<JsonObject>>()
        val files = bundle.files.map { file ->
            val family = ArchiveRowFamilies.Family.CUSTOM_COURSES
            if (file.relPath != family.relPath) return@map file
            // 解不开的留给合并去报错
            val rows = runCatching { AppJson.parseToJsonElement(file.content) as? JsonArray }.getOrNull() ?: return@map file
            val (rest, mine) = rows.partition { it is JsonObject && !ownsRowOf(ArchiveRowFamilies.ownerOf(family, it)) }
            heldRows[file.relPath] = rest.filterIsInstance<JsonObject>()
            if (rest.isEmpty()) file else file.copy(content = JsonArray(mine).toString())
        }
        return bundle.copy(stores = stores, files = files, held = bundle.held.copy(stores = heldStores, rows = heldRows))
    }

    /**
     * 把上次的基线换成这次能用的：
     * - 不归本机的条目去掉，以后登录了那个账号，按两边都保留来合并；
     * - 有账号从本机拿掉了，它的内容（包括书架这种不写账号的）是跟着账号走的，本机缺的都不算用户删的；
     * - 旧版本的基线没记当时本机有哪些账号，两边少的可能都是旧版本误删的，哪边缺了都不算；
     * - 上次之后才登录的账号，本机若留着旧副本又没有写入时间，当作没改过，以云端为准；
     * - 旧版 Serve 把自建日程整段当一个键同步，没有按行的基线，本机的行同样当作没改过。
     */
    fun rebase(base: SyncBaseline, local: SyncBundle, remote: SyncBundle): SyncBaseline {
        val saved = base.localAccountIds
        val trustRemote = saved != null
        val trustLocal = saved != null && accountIds.containsAll(saved)
        val mine = Contents(local)
        val theirs = Contents(remote)
        fun <V> Map<String, V>.usable(here: Set<String>, there: Set<String>, owns: (String, String) -> Boolean) = filterKeys { key ->
            val (space, item) = SyncValueCodec.splitEntryKey(key) ?: return@filterKeys false
            owns(space, item) && (trustLocal || key in here) && (trustRemote || key in there)
        }
        val trimmed = base.copy(
            keys = base.keys.usable(mine.keys.keys, theirs.keys.keys) { store, key -> ownsStore(store) && ownsKey(store, key) },
            files = base.files.usable(mine.files.keys, theirs.files.keys, ::ownsFile),
            binaryHashes = base.binaryHashes.usable(mine.binaries.keys, theirs.binaries.keys, ::ownsFile),
            rowHashes = base.rowHashes.usable(mine.rowKeys, theirs.rowKeys, ::ownsRowKey),
        )
        if (coursesSyncedAsOneKey(base)) return trimmed.copy(rowHashes = mine.rows.filterKeys { it in theirs.rows })
        if (saved == null || accountIds.all { it in saved }) return trimmed

        val before = SyncScope(provider, accounts.filter { it.accountId in saved }, others + accountIds)
        fun <V> stale(here: Map<String, V>, there: Map<String, V>, owned: (String, String) -> Boolean) = here.filter { (key, _) ->
            val (space, item) = SyncValueCodec.splitEntryKey(key) ?: return@filter false
            key in there && !owned(space, item)
        }
        return trimmed.copy(
            keys = trimmed.keys + stale(mine.keys, theirs.keys) { store, key -> before.ownsStore(store) && before.ownsKey(store, key) }
                .filter { (key, entry) -> entry.at == null || theirs.keys[key]?.at == null }
                .mapValues { BaselineKeyEntry(it.value.hash, it.value.at) },
            // 对话有更新时间，合并时会比
            files = trimmed.files + stale(mine.files, theirs.files, before::ownsFile)
                .filterKeys { key -> SyncValueCodec.splitEntryKey(key)?.let { SyncSessionMerger.isSessionFile(it.second) } != true }
                .mapValues { SyncValueCodec.hashString(it.value) },
            binaryHashes = trimmed.binaryHashes + stale(mine.binaries, theirs.binaries, before::ownsFile).mapValues { Sha256.hex(it.value) },
            rowHashes = trimmed.rowHashes + stale(mine.rows, theirs.rows, before::ownsRowKey),
        )
    }

    private fun coursesSyncedAsOneKey(base: SyncBaseline): Boolean {
        val courses = ArchiveRowFamilies.Family.CUSTOM_COURSES
        return base.rowHashes.isEmpty() && base.keys.keys.any { SyncValueCodec.splitEntryKey(it)?.first == courses.key }
    }

    private fun ownsRowKey(relPath: String, businessKey: String): Boolean =
        ownsRowOf(ArchiveRowFamilies.ownerOfKey(relPath, businessKey))

    /** 一边现有的内容，键和基线里的写法一样。 */
    private class Contents(bundle: SyncBundle) {
        val keys = SyncLocalApply.flattenSharedStores(
            bundle.stores, bundle.accounts.map { it.suffix } + ANONYMOUS_SUFFIXES, syncMedia = true,
        )
        val files = bundle.files.associate { SyncValueCodec.fileKey(it.suffix, it.relPath) to it.content }
        val binaries = bundle.binaryFiles.associate { SyncValueCodec.fileKey(it.suffix, it.relPath) to it.bytes }
        val rows by lazy { SyncRowMerger.hashLocalRows(bundle.files) }
        val rowKeys by lazy { rows.keys + SyncRowMerger.sectionKeys(bundle.files) }
    }

    companion object {
        const val MANIFEST = "manifest.json"
        /** 没登录时留下的数据，哪台设备都认。 */
        private val ANONYMOUS_SUFFIXES = listOf("default", "_")
    }
}

/** 云端快照里不归本机管、上传时要原样放回的内容。 */
data class SyncHeld(
    /** 整个条目：路径 → 原始字节。 */
    val entries: Map<String, ByteArray> = emptyMap(),
    /** 全局存储里属于别的账号的键。 */
    val stores: List<StoreSnapshot> = emptyList(),
    /**
     * 自建日程里属于别的账号的行。云端有这个文件就记上，没有别人的行时是空表：
     * 自己的行删完了文件也要留着，预览靠它知道旧的整段存储已经过时。
     */
    val rows: Map<String, List<JsonObject>> = emptyMap(),
    val blobs: Map<String, SyncBlobRef> = emptyMap(),
) {
    fun addKeysTo(stores: List<StoreSnapshot>): List<StoreSnapshot> {
        val byName = stores.associateByTo(linkedMapOf()) { it.rawName }
        for (held in this.stores) {
            val own = byName[held.rawName]
            byName[held.rawName] = if (own == null) held
                else StoreSnapshot(held.rawName, held.keys + own.keys, held.writtenAt + own.writtenAt)
        }
        return byName.values.toList()
    }

    fun addRowsTo(files: List<ArchiveFile>): List<ArchiveFile> = rows.entries.fold(files) { all, (relPath, held) ->
        val family = checkNotNull(ArchiveRowFamilies.of(relPath))
        val own = all.firstOrNull { it.suffix.isEmpty() && it.relPath == relPath }
        val ownRows = own?.let { AppJson.parseToJsonElement(it.content) as JsonArray }.orEmpty()
        all.filterNot { it === own } + ArchiveFile("", relPath, ArchiveRowFamilies.sort(family, JsonArray(ownRows + held)).toString())
    }

    /** 整个条目放回编好的快照里，清单也列上。 */
    fun addEntriesTo(snapshot: Map<String, ByteArray>): Map<String, ByteArray> {
        if (entries.isEmpty()) return snapshot
        val manifest = ArchiveCodec.decodeManifest(snapshot.getValue(SyncScope.MANIFEST).decodeToString())
        val listed = manifest.copy(
            stores = (manifest.stores + entries.keys.mapNotNull { ArchivePaths.parseStorePath(it)?.first }).distinct().sorted(),
            files = (manifest.files + entries.keys.mapNotNull { ArchivePaths.parseFilePath(it)?.first }).distinct().sorted(),
        )
        return snapshot + entries + (SyncScope.MANIFEST to ArchiveCodec.encodeManifest(listed).encodeToByteArray())
    }
}

private inline fun StoreSnapshot.only(keep: (String) -> Boolean) =
    copy(keys = keys.filterKeys(keep), writtenAt = writtenAt.filterKeys(keep))
