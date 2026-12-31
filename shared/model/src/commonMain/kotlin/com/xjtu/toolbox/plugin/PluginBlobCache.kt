package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.platform.secureRandomInt
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.util.toHex
import kotlin.time.Clock

/** Metadata snapshot for a plugin-owned cached blob. */
data class BlobStat(
    val blobId: String,
    val size: Long,
    val mimeType: String,
    val name: String,
    val createdAtMs: Long,
)

/**
 * Thread-safe, pure-Kotlin per-plugin blob cache with strict `(pluginId, blobId)` ownership
 * isolation, per-plugin byte quotas, LRU eviction inside each plugin's own namespace, and
 * bounded range reads.
 */
class PluginBlobCache(
    val maxBytesPerPlugin: Long = DEFAULT_MAX_BYTES_PER_PLUGIN,
    val maxEntriesPerPlugin: Int = DEFAULT_MAX_ENTRIES_PER_PLUGIN,
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val idGenerator: () -> String = { ByteArray(16) { secureRandomInt(256).toByte() }.toHex() },
) {
    init {
        require(maxBytesPerPlugin > 0L) { "maxBytesPerPlugin must be positive" }
        require(maxEntriesPerPlugin > 0) { "maxEntriesPerPlugin must be positive" }
    }

    private class Entry(
        val blobId: String,
        var data: ByteArray,
        val mimeType: String,
        val name: String,
        val createdAtMs: Long,
    ) {
        fun toStat(): BlobStat = BlobStat(
            blobId = blobId,
            size = data.size.toLong(),
            mimeType = mimeType,
            name = name,
            createdAtMs = createdAtMs,
        )
    }

    private class Namespace {
        val entries = LinkedHashMap<String, Entry>()
        var usedBytes: Long = 0L
    }

    private val lock = Any()
    private val namespaces = mutableMapOf<String, Namespace>()

    fun put(
        pluginId: String,
        data: ByteArray,
        mimeType: String = DEFAULT_MIME_TYPE,
        name: String = "",
    ): BlobStat {
        validatePluginId(pluginId)
        val size = data.size.toLong()
        require(size <= maxBytesPerPlugin) {
            "Blob size $size exceeds per-plugin quota $maxBytesPerPlugin"
        }
        require(isValidMetadata(mimeType, name)) { "Invalid blob metadata" }
        val safeMime = mimeType.trim().ifBlank { DEFAULT_MIME_TYPE }
        return synchronizedBlock(lock) {
            val ns = namespaces.getOrPut(pluginId) { Namespace() }
            evictUntilFits(ns, additionalBytes = size, additionalEntries = 1, protectBlobId = null)
            var blobId = idGenerator()
            while (blobId.isBlank() || blobId in ns.entries) {
                blobId = idGenerator()
            }
            val entry = Entry(
                blobId = blobId,
                data = data.copyOf(),
                mimeType = safeMime,
                name = name,
                createdAtMs = nowMs(),
            )
            ns.entries[blobId] = entry
            ns.usedBytes += size
            entry.toStat()
        }
    }

    fun append(pluginId: String, blobId: String, chunk: ByteArray): BlobStat? {
        validatePluginId(pluginId)
        if (blobId.isEmpty()) return null
        return synchronizedBlock(lock) {
            val ns = namespaces[pluginId] ?: return@synchronizedBlock null
            val entry = ns.entries[blobId] ?: return@synchronizedBlock null
            val oldSize = entry.data.size.toLong()
            val chunkSize = chunk.size.toLong()
            val newSize = oldSize + chunkSize
            require(newSize <= maxBytesPerPlugin) {
                "Blob size $newSize exceeds per-plugin quota $maxBytesPerPlugin"
            }
            evictUntilFits(ns, additionalBytes = chunkSize, additionalEntries = 0, protectBlobId = blobId)
            val combined = ByteArray(newSize.toInt())
            entry.data.copyInto(combined, destinationOffset = 0)
            chunk.copyInto(combined, destinationOffset = entry.data.size)
            entry.data = combined
            ns.usedBytes += chunkSize
            touch(ns, blobId, entry)
            entry.toStat()
        }
    }

    fun stat(pluginId: String, blobId: String): BlobStat? {
        validatePluginId(pluginId)
        if (blobId.isEmpty()) return null
        return synchronizedBlock(lock) {
            namespaces[pluginId]?.entries?.get(blobId)?.toStat()
        }
    }

    fun readRange(pluginId: String, blobId: String, offset: Long, length: Int): ByteArray? {
        validatePluginId(pluginId)
        require(offset >= 0L) { "offset must be non-negative" }
        require(length in 0..MAX_RANGE_BYTES) { "length must be in 0..$MAX_RANGE_BYTES" }
        if (blobId.isEmpty()) return null
        return synchronizedBlock(lock) {
            val ns = namespaces[pluginId] ?: return@synchronizedBlock null
            val entry = ns.entries[blobId] ?: return@synchronizedBlock null
            touch(ns, blobId, entry)
            val size = entry.data.size.toLong()
            if (length == 0 || offset >= size) return@synchronizedBlock ByteArray(0)
            val start = offset.toInt()
            val end = minOf(size, offset + length.toLong()).toInt()
            entry.data.copyOfRange(start, end)
        }
    }

    fun release(pluginId: String, blobId: String): Boolean {
        validatePluginId(pluginId)
        if (blobId.isEmpty()) return false
        return synchronizedBlock(lock) {
            val ns = namespaces[pluginId] ?: return@synchronizedBlock false
            val removed = ns.entries.remove(blobId) ?: return@synchronizedBlock false
            ns.usedBytes -= removed.data.size.toLong()
            if (ns.entries.isEmpty()) namespaces.remove(pluginId)
            true
        }
    }

    fun clearPlugin(pluginId: String) {
        validatePluginId(pluginId)
        synchronizedBlock(lock) {
            namespaces.remove(pluginId)
        }
    }

    fun usedBytes(pluginId: String): Long {
        validatePluginId(pluginId)
        return synchronizedBlock(lock) {
            namespaces[pluginId]?.usedBytes ?: 0L
        }
    }

    private fun evictUntilFits(
        ns: Namespace,
        additionalBytes: Long,
        additionalEntries: Int,
        protectBlobId: String?,
    ) {
        while (ns.usedBytes + additionalBytes > maxBytesPerPlugin ||
            ns.entries.size + additionalEntries > maxEntriesPerPlugin
        ) {
            val victim = ns.entries.entries.firstOrNull { it.key != protectBlobId }
                ?: error("Cannot evict enough space in plugin blob namespace")
            ns.usedBytes -= victim.value.data.size.toLong()
            ns.entries.remove(victim.key)
        }
    }

    private fun touch(ns: Namespace, blobId: String, entry: Entry) {
        ns.entries.remove(blobId)
        ns.entries[blobId] = entry
    }

    private fun validatePluginId(pluginId: String) {
        require(PLUGIN_ID_PATTERN.matches(pluginId)) { "Invalid pluginId: $pluginId" }
    }

    companion object {
        const val DEFAULT_MAX_BYTES_PER_PLUGIN: Long = 32L * 1024 * 1024
        const val DEFAULT_MAX_ENTRIES_PER_PLUGIN: Int = 512
        const val MAX_RANGE_BYTES: Int = 8 * 1024 * 1024
        const val MAX_BLOB_NAME_BYTES: Int = 256
        const val MAX_MIME_TYPE_BYTES: Int = 128
        private const val DEFAULT_MIME_TYPE = "application/octet-stream"

        fun isValidMetadata(mimeType: String, name: String): Boolean {
            val effectiveMime = mimeType.trim().ifBlank { DEFAULT_MIME_TYPE }
            return isBoundedText(effectiveMime, MAX_MIME_TYPE_BYTES) &&
                isBoundedText(name, MAX_BLOB_NAME_BYTES)
        }

        private fun isBoundedText(value: String, maxBytes: Int): Boolean =
            value.none { it.isISOControl() } && value.encodeToByteArray().size <= maxBytes
    }
}
