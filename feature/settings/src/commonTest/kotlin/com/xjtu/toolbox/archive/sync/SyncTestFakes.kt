package com.xjtu.toolbox.archive.sync

import com.xjtu.toolbox.archive.ArchiveAccount
import com.xjtu.toolbox.archive.ArchiveBinaryFile
import com.xjtu.toolbox.archive.ArchiveBinaryPaths
import com.xjtu.toolbox.archive.ArchiveFile
import com.xjtu.toolbox.archive.ArchiveImportTarget
import com.xjtu.toolbox.archive.ArchiveRowFamilies
import com.xjtu.toolbox.archive.StoreSnapshot
import com.xjtu.toolbox.archive.StoreValue
import com.xjtu.toolbox.core.net.webdav.RemoteBackupMeta
import com.xjtu.toolbox.core.net.webdav.WebDavConfig
import com.xjtu.toolbox.core.net.webdav.WebDavNotFoundException
import com.xjtu.toolbox.core.net.webdav.WebDavObjectResult
import com.xjtu.toolbox.core.net.webdav.WebDavPreconditionFailedException
import com.xjtu.toolbox.util.AppJson
import io.ktor.http.ContentType
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal class MemoryBaselineStorage : SyncBaselineStorage {
    private val data = mutableMapOf<String, SyncBaseline>()
    override fun load(destinationKey: String): SyncBaseline? = data[destinationKey]
    override fun save(destinationKey: String, baseline: SyncBaseline) { data[destinationKey] = baseline }
    override fun clear(destinationKey: String) { data.remove(destinationKey) }
}

internal class MemoryRollbackStorage : SyncRollbackStorage {
    private var raw: String? = null
    override fun loadAll(): String? = raw
    override fun saveAll(json: String) { raw = json }
}

@OptIn(ExperimentalEncodingApi::class)
internal class JsonZipCodec : SyncZipCodec {
    override fun encode(entries: Map<String, ByteArray>): ByteArray =
        AppJson.encodeToString(entries.mapValues { Base64.Default.encode(it.value) }).encodeToByteArray()

    override suspend fun decode(bytes: ByteArray): Map<String, ByteArray> =
        AppJson.decodeFromString<Map<String, String>>(bytes.decodeToString())
            .mapValues { Base64.Default.decode(it.value) }
}

internal class FakeSyncTransport : SyncTransport {
    data class Obj(val bytes: ByteArray, val etag: String)
    val objects = linkedMapOf<String, Obj>()
    val getPaths = mutableListOf<String>()
    val putPaths = mutableListOf<String>()
    var etagCounter = 1
    var stateConflictBudget = 0
    var statePutAttempts = 0
    var failNextWith: Throwable? = null
    var omitEtagOnGet = false
    var onGetShared: (() -> Unit)? = null
    var onBeforeStatePut: (() -> Unit)? = null
    var onAfterStatePut: (() -> Unit)? = null

    fun putDirect(path: String, bytes: ByteArray) {
        objects[path] = Obj(bytes.copyOf(), "\"e${etagCounter++}\"")
    }

    override suspend fun getObject(config: WebDavConfig, relativePath: String, maxBytes: Long): Result<WebDavObjectResult> {
        failNextWith?.let { err -> failNextWith = null; return Result.failure(err) }
        getPaths += relativePath
        val obj = objects[relativePath] ?: return Result.failure(WebDavNotFoundException("404: $relativePath"))
        if (relativePath.startsWith("shared/")) onGetShared?.invoke()
        return Result.success(WebDavObjectResult(obj.bytes.copyOf(), if (omitEtagOnGet && relativePath == SyncPaths.STATE_FILE) null else obj.etag))
    }

    override suspend fun headObject(config: WebDavConfig, relativePath: String): Result<RemoteBackupMeta> {
        val obj = objects[relativePath] ?: return Result.success(RemoteBackupMeta(exists = false, fileName = relativePath))
        return Result.success(RemoteBackupMeta(exists = true, fileName = relativePath, sizeBytes = obj.bytes.size.toLong(), etag = obj.etag))
    }

    override suspend fun putObject(
        config: WebDavConfig, relativePath: String, bytes: ByteArray, contentType: ContentType,
        ifMatch: String?, ifNoneMatch: String?, maxBytes: Long,
    ): Result<RemoteBackupMeta> {
        if (relativePath == SyncPaths.STATE_FILE) {
            onBeforeStatePut?.invoke()
            statePutAttempts++
            if (stateConflictBudget > 0) {
                stateConflictBudget--
                return Result.failure(WebDavPreconditionFailedException("412 simulated"))
            }
        }
        val existing = objects[relativePath]
        if (ifMatch != null && existing?.etag != ifMatch) return Result.failure(WebDavPreconditionFailedException("412 etag mismatch"))
        if (ifNoneMatch == "*" && existing != null) return Result.failure(WebDavPreconditionFailedException("412 already exists"))
        val etag = "\"e${etagCounter++}\""
        objects[relativePath] = Obj(bytes.copyOf(), etag)
        putPaths += relativePath
        if (relativePath == SyncPaths.STATE_FILE) onAfterStatePut?.invoke()
        return Result.success(RemoteBackupMeta(exists = true, fileName = relativePath, sizeBytes = bytes.size.toLong(), etag = etag))
    }

    override suspend fun deleteObject(config: WebDavConfig, relativePath: String): Result<Boolean> =
        Result.success(objects.remove(relativePath) != null)
}

/**
 * 仿手机端：对话、头像和自建日程只读得到 [saved] 里的账号的，写入时不挑账号，别的账号留在本机的内容还在，只是读不到。
 * 没有落点的文件写了等于没写。[perAccountStores] 里的存储也只读本机账号的。
 */
internal class AccountDevice(
    var saved: List<ArchiveAccount>,
    private val perAccountStores: List<String> = emptyList(),
) : SyncSnapshotProvider {
    val stores = linkedMapOf<String, StoreSnapshot>()
    val files = linkedMapOf<Pair<String, String>, String>()
    val avatars = linkedMapOf<String, ByteArray>()
    var rows = emptyList<JsonObject>()

    override val createdBy = "test"
    override val appVersion = "1.0"
    override fun accounts(): List<ArchiveAccount> = saved
    override fun readStores(): List<StoreSnapshot> = stores.values.filter { store ->
        perAccountStores.none(store.rawName::startsWith) || saved.any { store.rawName.endsWith(it.suffix) }
    }
    override fun readFiles(): List<ArchiveFile> =
        files.filterKeys { (suffix, _) -> saved.any { it.suffix == suffix } }.map { (key, text) -> ArchiveFile(key.first, key.second, text) } +
            ArchiveFile("", ArchiveRowFamilies.CUSTOM_COURSES_REL, JsonArray(rows.filter(::isVisible)).toString())
    override fun readBinaryFiles(): List<ArchiveBinaryFile> = saved.mapNotNull { account ->
        avatars[account.suffix]?.let { ArchiveBinaryFile(account.suffix, ArchiveBinaryPaths.CUSTOM_AVATAR_REL, it) }
    }
    override fun importTarget(): ArchiveImportTarget = target

    private fun isVisible(row: JsonObject): Boolean =
        ownerOf(row).let { owner -> owner.isEmpty() || saved.any { it.accountId == owner } }

    private fun keyOf(row: JsonObject) = ArchiveRowFamilies.businessKey(ArchiveRowFamilies.Family.CUSTOM_COURSES, row)

    private val target = object : ArchiveImportTarget {
        override fun readStore(rawName: String): StoreSnapshot? = stores[rawName]
        override fun putKey(rawName: String, key: String, value: StoreValue, at: Long?) {
            val old = stores[rawName] ?: StoreSnapshot(rawName, emptyMap())
            stores[rawName] = old.copy(
                keys = old.keys + (key to value),
                writtenAt = if (at == null) old.writtenAt - key else old.writtenAt + (key to at),
            )
        }
        override fun removeKey(rawName: String, key: String): Boolean {
            val old = stores[rawName] ?: return false
            stores[rawName] = old.copy(keys = old.keys - key, writtenAt = old.writtenAt - key)
            return true
        }
        override fun supportsRowFamily(relPath: String) = relPath == ArchiveRowFamilies.CUSTOM_COURSES_REL
        override fun readFile(suffix: String, relPath: String): String? =
            if (relPath != ArchiveRowFamilies.CUSTOM_COURSES_REL) files[suffix to relPath]
            else rows.filter(::isVisible).takeIf { it.isNotEmpty() }?.let { JsonArray(it).toString() }
        override fun putFile(suffix: String, relPath: String, content: String) {
            if (relPath.startsWith("agent_sessions/") || relPath.startsWith("schedule/")) files[suffix to relPath] = content
        }
        override fun applyRowFile(suffix: String, relPath: String, content: String): Boolean {
            val incoming = (AppJson.parseToJsonElement(content) as JsonArray).map { it as JsonObject }
            val keys = incoming.map(::keyOf)
            rows = rows.filterNot { isVisible(it) || keyOf(it) in keys } + incoming
            return true
        }
        override fun deleteRowFile(suffix: String, relPath: String): Boolean {
            rows = rows.filterNot(::isVisible)
            return true
        }
        override fun readBinaryFile(suffix: String, relPath: String): ByteArray? = avatars[suffix]
        override fun putBinaryFile(suffix: String, relPath: String, bytes: ByteArray) { avatars[suffix] = bytes }
        override fun removeFile(suffix: String, relPath: String): Boolean =
            if (relPath == ArchiveBinaryPaths.CUSTOM_AVATAR_REL) avatars.remove(suffix) != null
            else files.remove(suffix to relPath) != null
    }

    companion object {
        fun ownerOf(row: JsonObject): String = (row["accountId"] as? JsonPrimitive)?.content.orEmpty()
    }
}
