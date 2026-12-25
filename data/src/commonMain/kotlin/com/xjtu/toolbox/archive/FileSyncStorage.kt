package com.xjtu.toolbox.archive

import com.xjtu.toolbox.archive.sync.SyncBaseline
import com.xjtu.toolbox.archive.sync.SyncBaselineStorage
import com.xjtu.toolbox.archive.sync.SyncRollbackStorage
import com.xjtu.toolbox.archive.sync.SyncZipCodec
import com.xjtu.toolbox.util.AppJson
import java.io.File

object ArchiveSyncZipCodec : SyncZipCodec {
    override fun encode(entries: Map<String, ByteArray>): ByteArray = ArchiveIo.zipBytes(entries)
    override suspend fun decode(bytes: ByteArray): Map<String, ByteArray> = ArchiveIo.unzipBytes(bytes)
}

class FileSyncBaselineStorage(
    private val file: File,
    private val canWrite: () -> Boolean = { true },
) : SyncBaselineStorage {
    private val lock = Any()

    override fun load(destinationKey: String): SyncBaseline? = synchronized(lock) { readAll()[destinationKey] }

    override fun save(destinationKey: String, baseline: SyncBaseline) = synchronized(lock) {
        if (!canWrite()) return@synchronized
        val next = readAll().toMutableMap().apply { put(destinationKey, baseline) }
        ArchiveIo.writeFile(file, AppJson.encodeToString(next).toByteArray(Charsets.UTF_8))
    }

    override fun clear(destinationKey: String) = synchronized(lock) {
        if (!canWrite()) return@synchronized
        val current = readAll()
        if (destinationKey !in current) return@synchronized
        ArchiveIo.writeFile(file, AppJson.encodeToString(current - destinationKey).toByteArray(Charsets.UTF_8))
    }

    private fun readAll(): Map<String, SyncBaseline> = runCatching {
        if (!file.isFile) return emptyMap()
        AppJson.decodeFromString<Map<String, SyncBaseline>>(file.readText(Charsets.UTF_8))
    }.getOrDefault(emptyMap())
}

class FileSyncRollbackStorage(
    private val file: File,
    private val canWrite: () -> Boolean = { true },
) : SyncRollbackStorage {
    override fun loadAll(): String? = runCatching { file.takeIf { it.isFile }?.readText(Charsets.UTF_8) }.getOrNull()

    override fun saveAll(json: String) {
        if (!canWrite()) return
        ArchiveIo.writeFile(file, json.toByteArray(Charsets.UTF_8))
    }
}
